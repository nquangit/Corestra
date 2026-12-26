package dev.nquangit.corestra.ui.flowise;

import javax.swing.table.TableRowSorter;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.extract.ResponseExtractionSuggestionService;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Reviews response-only extraction suggestions before explicitly creating ordinary editable rules. */
public final class ResponseExtractionDialog {
    private ResponseExtractionDialog() { }

    /** Snapshots the response actually displayed, without binary-to-text transformations or any HTTP send. */
    public static Optional<HttpMessageSnapshot> snapshot(HttpResponse response) {
        if (response == null || response.statusCode() < 100) return Optional.empty();
        return Optional.of(new HttpMessageSnapshot(dev.nquangit.corestra.integration.HttpMessageSnapshots.statusLine(response),
                response.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), response.bodyToString()));
    }

    /** Returns an immutable response reference without reading its body on the UI thread. */
    public static Optional<HttpResponse> available(HttpResponse response) {
        return response == null || response.statusCode() < 100 ? Optional.empty() : Optional.of(response);
    }

    /** Opens a bounded background analysis and a checkbox table; cancelling never changes existing rules. */
    public static void open(Component parent, HttpMessageSnapshot response, List<ExtractRule> existing,
                            Consumer<List<ExtractRule>> apply) {
        open(parent, () -> response, existing, apply);
    }

    /** Reads and analyzes an immutable response off the EDT, then presents the review table on the EDT. */
    public static void open(Component parent, Supplier<HttpMessageSnapshot> response, List<ExtractRule> existing,
                            Consumer<List<ExtractRule>> apply) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), "Auto extract — response only", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        DefaultTableModel model = new DefaultTableModel(new String[]{"Use", "Type", "Selector", "Sample value", "Variable (editable)"}, 0) {
            @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int row, int column) { return column == 0 || column == 4; }
        };
        JTable table = new JTable(model); table.setAutoCreateRowSorter(true); table.setFillsViewportHeight(true);
        FilterField[] filter = new FilterField[1];
        table.getColumnModel().getColumn(0).setMaxWidth(45);
        table.getColumnModel().getColumn(2).setPreferredWidth(240);
        table.getColumnModel().getColumn(3).setPreferredWidth(260);
        table.getColumnModel().getColumn(3).setCellRenderer((values, value, selected, focus, row, column) -> {
            WrappedText text = new WrappedText(Objects.toString(value, ""), 260);
            text.setOpaque(true);
            text.setBackground(selected ? values.getSelectionBackground() : values.getBackground());
            text.setForeground(selected ? values.getSelectionForeground() : values.getForeground());
            int height = text.getPreferredSize().height;
            if (values.getRowHeight(row) != height) values.setRowHeight(row, height);
            return text;
        });
        table.getColumnModel().getColumn(4).setPreferredWidth(170);
        JTextArea notes = new JTextArea("Analyzing the displayed response… No request is sent.", 3, 70);
        notes.setLineWrap(true); notes.setWrapStyleWord(true); notes.setEditable(false); notes.setOpaque(false);
        JPanel content = new JPanel(new BorderLayout(6, 6)); content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        filter[0] = new FilterField("Filter fields", content, text -> {
            if (table.isEditing()) table.getCellEditor().stopCellEditing();
            ((TableRowSorter<?>) table.getRowSorter()).setRowFilter(text.isEmpty() ? null : new RowFilter<Object, Object>() {
                @Override public boolean include(Entry<?, ?> row) {
                    for (int column = 1; column < row.getValueCount(); column++)
                        if (row.getStringValue(column).toLowerCase(Locale.ROOT).contains(text)) return true;
                    return false;
                }
            });
            filter[0].setCount(table.getRowCount(), model.getRowCount());
        });
        filter[0].setVisible(false);
        JPanel head = new JPanel(new BorderLayout(6, 0));
        head.add(new JLabel("Select fields, edit variable names, then Apply. Samples use the same extraction logic as execution."), BorderLayout.CENTER);
        head.add(filter[0], BorderLayout.EAST);
        content.add(head, BorderLayout.NORTH);
        content.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout()); footer.add(notes, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var all = StyledButton.neutral("Select all"); var none = StyledButton.neutral("Clear selection");
        all.addActionListener(e -> { for (int row = 0; row < table.getRowCount(); row++) table.setValueAt(true, row, 0); }); // only the rows shown
        none.addActionListener(e -> { for (int row = 0; row < model.getRowCount(); row++) model.setValueAt(false, row, 0); });
        var save = StyledButton.primary("Apply selected"); save.setEnabled(false); save.setToolTipText("Waiting for the analysis");
        JLabel problem = new JLabel(" ") {
            @Override public Color getForeground() { return UiPalette.Tone.BAD.foreground(); }
        };
        footer.add(problem, BorderLayout.NORTH);
        List<ResponseExtractionSuggestionService.Candidate> candidates = new ArrayList<>();
        Runnable close = () -> {
            if (!edited(table, candidates) || MessageDialogs.showOptionDialog(dialog, "Your picks and names are not applied yet.",
                    "Auto extract", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null,
                    new Object[] {"Discard", "Keep editing"}, "Keep editing") == 0) dialog.dispose();
        };
        dialog.getRootPane().registerKeyboardAction(e -> close.run(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT); // an open cell takes the first Esc
        var cancel = StyledButton.neutral("Cancel"); cancel.addActionListener(e -> close.run());
        buttons.add(all); buttons.add(none); buttons.add(save); buttons.add(cancel); footer.add(buttons, BorderLayout.SOUTH);
        content.add(footer, BorderLayout.SOUTH); dialog.setContentPane(content);
        save.addActionListener(e -> {
            try {
                if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
                List<ExtractRule> chosen = new ArrayList<>();
                for (int row = 0; row < model.getRowCount(); row++) if (Boolean.TRUE.equals(model.getValueAt(row, 0)))
                    chosen.add(candidates.get(row).toRule(Objects.toString(model.getValueAt(row, 4), "")));
                if (chosen.isEmpty()) throw new IllegalArgumentException("Select at least one field.");
                apply.accept(chosen); dialog.dispose();
            } catch (RuntimeException invalid) { problem.setText("Nothing applied: " + invalid.getMessage()); }
        });
        SwingWorker<ResponseExtractionSuggestionService.Analysis, Void> worker = new SwingWorker<>() {
            @Override protected ResponseExtractionSuggestionService.Analysis doInBackground() {
                return new ResponseExtractionSuggestionService().analyze(response.get(), existing);
            }
            @Override protected void done() {
                if (isCancelled() || !dialog.isDisplayable()) return;
                try {
                    var result = get(); candidates.addAll(result.candidates());
                    for (var c : candidates) model.addRow(new Object[]{false, EnumLabels.label(c.type()), c.selector(), c.preview(), c.variable()});
                    filter[0].setVisible(candidates.size() >= FilterField.FROM);
                    notes.setText(candidates.size() + " suggestion(s). " + String.join("\n", result.notes()));
                    save.setEnabled(!candidates.isEmpty());
                    save.setToolTipText(candidates.isEmpty() ? "Nothing found to extract" : null);
                } catch (Exception failed) {
                    Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                    notes.setText("Existing rules are unchanged.");
                    problem.setText("Could not analyze this response: " + cause);
                    save.setToolTipText("The analysis failed");
                }
            }
        };
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { close.run(); }
            @Override public void windowClosed(WindowEvent e) { worker.cancel(true); }
        });
        dialog.setSize(1000, 560); dialog.setMinimumSize(new Dimension(700, 360)); dialog.setLocationRelativeTo(parent);
        worker.execute(); dialog.setVisible(true);
    }

    /** A ticked row or a changed name, also one still being typed. */
    private static boolean edited(JTable table, List<ResponseExtractionSuggestionService.Candidate> candidates) {
        if (table.isEditing() && !Objects.equals(table.getCellEditor().getCellEditorValue(),
                table.getValueAt(table.getEditingRow(), table.getEditingColumn()))) return true;
        for (int row = 0; row < candidates.size(); row++) {
            if (Boolean.TRUE.equals(table.getModel().getValueAt(row, 0))
                    || !candidates.get(row).variable().equals(table.getModel().getValueAt(row, 4))) return true;
        }
        return false;
    }
}
