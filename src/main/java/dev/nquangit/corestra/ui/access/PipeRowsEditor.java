package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;

/**
 * Structured editor for pipe-separated rule text: a table with one column per field (enum combos, checkboxes)
 * and an "Edit as text…" toggle showing the exact stored text. {@link #text()} always returns the stored format.
 * Problems are listed under the editor instead of in message boxes.
 */
final class PipeRowsEditor extends JPanel {
    private static final String TABLE = "table";
    private static final String TEXT = "text";

    private final PipeRows.Format format;
    private final DefaultTableModel model;
    private final JTable table;
    private final JTextArea textArea = new JTextArea(6, 40);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final StyledButton toggle = StyledButton.ghost("Edit as text…");
    private final WrappedText problems = new WrappedText(" ", 520) {
        @Override
        public Color getForeground() {
            return UiPalette.Tone.BAD.foreground();
        }
    };
    private final List<Runnable> listeners = new ArrayList<>();
    private final UndoSlot removed = new UndoSlot();
    private boolean textMode;
    private boolean loading;

    PipeRowsEditor(PipeRows.Format format, String emptyHint) {
        super(new BorderLayout(0, 4));
        setOpaque(false);
        this.format = format;
        List<PipeRows.Column> columns = format.columns();
        model = new DefaultTableModel(columns.stream().map(PipeRows.Column::title).toArray(), 0) {
            @Override
            public Class<?> getColumnClass(int column) {
                PipeRows.Column spec = columns.get(column);
                return switch (spec.kind()) {
                    case BOOL -> Boolean.class;
                    case ENUM -> spec.enumType();
                    case TEXT -> String.class;
                };
            }
        };
        table = AccessTables.table(model, null);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        for (int column = 0; column < columns.size(); column++) {
            PipeRows.Column spec = columns.get(column);
            if (spec.kind() == PipeRows.Kind.ENUM) {
                JComboBox<Object> combo = new JComboBox<>(spec.constants());
                EnumLabels.install(combo);
                table.getColumnModel().getColumn(column).setCellEditor(new DefaultCellEditor(combo));
                table.getColumnModel().getColumn(column).setPreferredWidth(150);
            }
            if (spec.kind() == PipeRows.Kind.BOOL) {
                table.getColumnModel().getColumn(column).setMaxWidth(70);
            }
        }
        table.getTableHeader().setToolTipText(Tooltips.text(String.join(" · ", columns.stream()
                .filter(column -> !column.tooltip().isBlank())
                .map(column -> column.title() + ": " + column.tooltip()).toList())));
        RowActions.on(table)
                .add("Add row", this::addRow)
                .item("Duplicate", () -> withRow(row -> {
                    Object[] copy = new Object[model.getColumnCount()];
                    for (int c = 0; c < copy.length; c++) copy[c] = model.getValueAt(row, c);
                    model.insertRow(row + 1, copy);
                }))
                .item("Move up", () -> withRow(row -> moveRow(row, -1)))
                .item("Move down", () -> withRow(row -> moveRow(row, 1)))
                .remove(() -> AccessTables.removeSelected(table, removed, "row", 0)).undo(removed)
                .clearAll("rows", () -> {
                    FormDialogs.commitEdits(table);
                    model.setRowCount(0);
                })
                .install();
        model.addTableModelListener(event -> changed());

        textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, textArea.getFont().getSize()));
        textArea.setToolTipText(Tooltips.text("Stored format: " + String.join("|", columns.stream().map(PipeRows.Column::title).toList())
                + (";".equals(format.separator()) ? ", items separated by ';'" : ", one per line")));
        textArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }
        });

        body.add(EmptyHint.wrap(table, emptyHint, EmptyHint.action("+ Add row", this::addRow)), TABLE);
        body.add(new JScrollPane(textArea), TEXT);
        body.setPreferredSize(new Dimension(520, 140));

        toggle.setToolTipText("Switch between the table and the stored text format");
        toggle.addActionListener(event -> setTextMode(!textMode));
        StyledButton add = StyledButton.icon("+", "Add row");
        add.addActionListener(event -> addRow());
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        tools.setOpaque(false);
        tools.add(add);
        tools.add(toggle);
        problems.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 0));
        add(tools, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(problems, BorderLayout.SOUTH);
        refreshProblems();
    }

    /** Loads stored text; text with problems opens in the text view so nothing is lost. */
    void setText(String text) {
        loading = true;
        try {
            PipeRows.Parsed parsed = PipeRows.parse(format, text);
            textArea.setText(text == null ? "" : text);
            textArea.setCaretPosition(0);
            loadRows(parsed.rows());
            showCard(!parsed.ok());
        } finally {
            loading = false;
        }
        refreshProblems();
    }

    /** The rules in the stored format. @throws IllegalArgumentException naming the first problem */
    String text() {
        String problem = error();
        if (problem != null) throw new IllegalArgumentException(problem);
        return textMode ? PipeRows.print(format, PipeRows.parse(format, textArea.getText()).rows())
                : PipeRows.print(format, rows());
    }

    /** First problem, or {@code null} when the rules can be saved. */
    String error() {
        List<String> errors = currentErrors();
        return errors.isEmpty() ? null : errors.getFirst();
    }

    /** Called after every edit (table or text). */
    void addChangeListener(Runnable listener) {
        listeners.add(listener);
    }

    /** Number of non-blank rules (for badges). */
    int ruleCount() {
        return textMode ? PipeRows.parse(format, textArea.getText()).rows().size()
                : (int) rows().stream().filter(row -> row.stream().anyMatch(value -> !value.isBlank())).count();
    }

    boolean isTextMode() {
        return textMode;
    }

    void setTextMode(boolean wanted) {
        if (wanted == textMode) return;
        if (wanted) {
            FormDialogs.commitEdits(table);
            loading = true;
            try {
                textArea.setText(PipeRows.print(format, rows()));
                textArea.setCaretPosition(0);
            } finally {
                loading = false;
            }
            showCard(true);
        } else {
            PipeRows.Parsed parsed = PipeRows.parse(format, textArea.getText());
            if (!parsed.ok()) {
                refreshProblems();
                return; // stay in the text view until the problems listed below are fixed
            }
            loading = true;
            try {
                loadRows(parsed.rows());
            } finally {
                loading = false;
            }
            showCard(false);
        }
        refreshProblems();
    }

    private void showCard(boolean text) {
        textMode = text;
        cards.show(body, text ? TEXT : TABLE);
        toggle.setText(text ? "Edit as table" : "Edit as text…");
    }

    private void loadRows(List<List<String>> rows) {
        removed.clear(); // it belonged to the rows shown before
        model.setRowCount(0);
        for (List<String> row : rows) {
            Object[] cells = new Object[format.columns().size()];
            for (int column = 0; column < cells.length; column++) {
                PipeRows.Column spec = format.columns().get(column);
                String value = column < row.size() ? row.get(column) : "";
                cells[column] = switch (spec.kind()) {
                    case BOOL -> Boolean.parseBoolean(value);
                    case ENUM -> spec.constant(value) == null ? value : spec.constant(value);
                    case TEXT -> value;
                };
            }
            model.addRow(cells);
        }
    }

    private List<List<String>> rows() {
        List<List<String>> rows = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            List<String> cells = new ArrayList<>();
            for (int column = 0; column < model.getColumnCount(); column++) {
                Object value = AccessTables.liveValue(table, row, column);
                cells.add(value instanceof Enum<?> constant ? constant.name() : value == null ? "" : value.toString());
            }
            rows.add(cells);
        }
        return rows;
    }

    private List<String> currentErrors() {
        return textMode ? PipeRows.parse(format, textArea.getText()).errors() : PipeRows.errors(format, rows());
    }

    private void addRow() {
        FormDialogs.commitEdits(table);
        if (textMode) setTextMode(false);
        if (textMode) return;
        Object[] cells = new Object[format.columns().size()];
        for (int column = 0; column < cells.length; column++) {
            PipeRows.Column spec = format.columns().get(column);
            cells[column] = switch (spec.kind()) {
                case BOOL -> Boolean.FALSE;
                case ENUM -> spec.constants()[0];
                case TEXT -> "";
            };
        }
        model.addRow(cells);
        int row = model.getRowCount() - 1;
        table.setRowSelectionInterval(row, row);
        table.editCellAt(row, Math.min(1, cells.length - 1));
    }

    private void withRow(java.util.function.IntConsumer action) {
        FormDialogs.commitEdits(table);
        int row = table.getSelectedRow();
        if (row >= 0) action.accept(table.convertRowIndexToModel(row));
    }

    private void moveRow(int row, int delta) {
        int target = row + delta;
        if (target < 0 || target >= model.getRowCount()) return;
        model.moveRow(row, row, target);
        table.setRowSelectionInterval(target, target);
    }

    private void changed() {
        if (loading) return;
        refreshProblems();
        listeners.forEach(Runnable::run);
    }

    private void refreshProblems() {
        List<String> errors = currentErrors();
        problems.setText(errors.isEmpty() ? " " : String.join("\n", errors.subList(0, Math.min(4, errors.size())))
                + (errors.size() > 4 ? "\n… " + (errors.size() - 4) + " more" : ""));
        problems.revalidate();
    }
}
