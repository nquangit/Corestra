package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** "Flows" pane of the Manual Testing sidebar: filter, last-run dot, inline rename and per-flow row actions. */
final class ManualFlowListPanel extends JPanel {
    /** What the pane asks the workspace to do; the workspace calls {@link #setFlows} back after any change. */
    interface Actions {
        void select(FlowDefinition flow);
        /** Called only for a non-blank, changed (stripped) name. */
        void rename(FlowDefinition flow, String name);
        void duplicate(FlowDefinition flow);
        void delete(FlowDefinition flow);
        void analyze(FlowDefinition flow);
        JPopupMenu createMenu();
    }

    private static final int STATUS = 0, NAME = 1, STEPS = 2;
    private final Actions actions;
    /** Last-run state per actor lane, in lane order; null/empty or null entries = not run. */
    private final Function<String, List<ManualRunProgress.State>> lastRun;
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final TableRowSorter<Model> sorter = new TableRowSorter<>(model);
    private final JTextField filter = new JTextField();
    private final JButton create = StyledButton.neutral("＋ ▾");
    private boolean updating, editable = true;
    private int dots = 1;

    ManualFlowListPanel(Actions actions, Function<String, List<ManualRunProgress.State>> lastRun) {
        super(new BorderLayout());
        this.actions = actions; this.lastRun = lastRun;
        JPanel header = new JPanel(new BorderLayout(4, 0));
        header.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 3));
        JLabel title = new JLabel("Flows"); title.setFont(title.getFont().deriveFont(Font.BOLD));
        create.setToolTipText("New flow or copy from Flowise");
        create.addActionListener(e -> actions.createMenu().show(create, 0, create.getHeight()));
        header.add(title, BorderLayout.WEST); header.add(create, BorderLayout.EAST);
        filter.putClientProperty("JTextField.placeholderText", "Filter flows…");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
        });
        JPanel north = new JPanel(new BorderLayout(0, 2)); north.add(header, BorderLayout.NORTH); north.add(filter, BorderLayout.SOUTH);
        north.setBorder(BorderFactory.createEmptyBorder(0, 0, 3, 0));

        table.setRowSorter(sorter);
        for (int i = 0; i < model.getColumnCount(); i++) sorter.setSortable(i, false);
        table.setTableHeader(null); table.setShowGrid(false); table.setIntercellSpacing(new Dimension(0, 0));
        table.setRowHeight(22); table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("JTable.autoStartsEdit", Boolean.FALSE);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setName("manualFlowList");
        fixedWidth(STATUS, 20); fixedWidth(STEPS, 34);
        table.getColumnModel().getColumn(STATUS).setCellRenderer(new StatusRenderer());
        table.getColumnModel().getColumn(NAME).setCellRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(t, "", selected, focus, row, column);
                int index = t.convertRowIndexToModel(row);
                setText(model.labels.get(index)); setToolTipText(model.flows.get(index).name() + " — double-click or F2 to rename");
                return this;
            }
        });
        table.getColumnModel().getColumn(NAME).setCellEditor(new DefaultCellEditor(new JTextField()) {
            @Override public Component getTableCellEditorComponent(JTable t, Object value, boolean selected, int row, int column) {
                // The editor shows the raw name, never the "#2" disambiguation label.
                return super.getTableCellEditorComponent(t, ((FlowDefinition) value).name(), selected, row, column);
            }
        });
        DefaultTableCellRenderer steps = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                if (!selected) setForeground(UiTheme.pick(new Color(0x7A7A7A), new Color(0x9AA3AD)));
                setToolTipText(value + " request(s)");
                return this;
            }
        };
        steps.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(STEPS).setCellRenderer(steps);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (updating || e.getValueIsAdjusting()) return;
            FlowDefinition flow = selected();
            if (flow != null) actions.select(flow);
        });
        RowActions.on(table)
                .edit("Rename", () -> { int row = table.getSelectedRow(); if (row >= 0 && editable) { table.editCellAt(row, NAME); focusEditor(); } })
                .item("Duplicate", () -> ifSelected(actions::duplicate))
                .item("Analyze & apply rules…", () -> ifSelected(actions::analyze))
                .separator()
                .remove("Delete", () -> ifSelected(actions::delete))
                .install();
        add(north, BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No manual flows. Use ＋ to create one or copy from Flowise."), BorderLayout.CENTER);
    }

    /** Rebuilds the rows, keeps the filter, and selects {@code activeFlowId} without reporting a selection. */
    void setFlows(List<FlowDefinition> flows, String activeFlowId) {
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        updating = true;
        try {
            model.flows = List.copyOf(flows);
            model.labels = UniqueLabels.of(flows.stream().map(FlowDefinition::name).toList());
            model.fireTableDataChanged();
            table.clearSelection();
            for (int i = 0; i < flows.size(); i++) {
                if (!flows.get(i).id().equals(activeFlowId)) continue;
                int view = table.convertRowIndexToView(i);
                if (view >= 0) { table.setRowSelectionInterval(view, view); table.scrollRectToVisible(table.getCellRect(view, 0, true)); }
            }
        } finally { updating = false; }
    }

    /** Locks rows and the create menu during a run; the filter stays usable. */
    void setEditable(boolean value) {
        editable = value;
        if (!value && table.isEditing()) table.getCellEditor().cancelCellEditing();
        table.setEnabled(value); create.setEnabled(value);
    }

    /** Widens the dot column for the largest actor count of any flow. */
    void setMaxDots(int count) {
        if (count == dots) return;
        dots = Math.max(1, count);
        table.getColumnModel().getColumn(STATUS).setMaxWidth(Integer.MAX_VALUE); // let the min grow past the old max
        fixedWidth(STATUS, Math.max(20, dots * 9 + 4));
    }

    JTable table() { return table; }
    JTextField filterField() { return filter; }

    private void applyFilter() {
        String query = filter.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(query.isEmpty() ? null : new RowFilter<>() {
            @Override public boolean include(Entry<? extends Model, ? extends Integer> entry) {
                return model.flows.get(entry.getIdentifier()).name().toLowerCase(Locale.ROOT).contains(query);
            }
        });
    }
    private FlowDefinition selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.flows.get(table.convertRowIndexToModel(row));
    }
    private void ifSelected(java.util.function.Consumer<FlowDefinition> action) { FlowDefinition flow = selected(); if (flow != null && editable) action.accept(flow); }
    private void focusEditor() { if (table.getEditorComponent() instanceof JTextField field) { field.requestFocusInWindow(); field.selectAll(); } }
    private void fixedWidth(int column, int width) {
        var c = table.getColumnModel().getColumn(column); c.setMinWidth(width); c.setMaxWidth(width); c.setPreferredWidth(width);
    }

    private final class Model extends AbstractTableModel {
        private List<FlowDefinition> flows = List.of();
        private List<String> labels = List.of();
        @Override public int getRowCount() { return flows.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public Object getValueAt(int row, int column) { return column == STEPS ? flows.get(row).steps().size() : flows.get(row); }
        @Override public boolean isCellEditable(int row, int column) { return column == NAME && editable; }
        @Override public void setValueAt(Object value, int row, int column) {
            FlowDefinition flow = flows.get(row);
            String name = value == null ? "" : value.toString().strip();
            // Deferred: renaming refreshes the rows, which must not happen while JTable is still closing the editor.
            if (!name.isEmpty() && !name.equals(flow.name())) SwingUtilities.invokeLater(() -> actions.rename(flow, name));
        }
    }

    private final class StatusRenderer extends DefaultTableCellRenderer {
        private List<Color> colors = List.of();
        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(t, "", selected, focus, row, column);
            List<ManualRunProgress.State> states = lastRun.apply(((FlowDefinition) value).id());
            if (states == null || states.isEmpty()) states = java.util.Collections.singletonList(null);
            colors = states.stream().map(StatusRenderer::color).toList();
            List<String> labels = states.stream().map(s -> s == null ? "Not run" : s.label()).toList();
            setToolTipText(states.size() > 1 ? "Last run per actor: " + String.join(" · ", labels)
                    : states.getFirst() == null ? "Not run" : "Last run: " + labels.getFirst());
            return this;
        }
        private static Color color(ManualRunProgress.State state) {
            Color color = state == null ? null : switch (state) {
                case COMPLETED -> UiTheme.pick(new Color(0x2E9D4F), new Color(0x5CC77F));
                case FAILED -> UiTheme.pick(new Color(0xD13B3B), new Color(0xFF7A7A));
                case RUNNING -> UiTheme.pick(new Color(0xE0A400), new Color(0xF5CE68));
                default -> null;
            };
            return color != null ? color : UiTheme.pick(new Color(0xA9A9A9), new Color(0x6F7782));
        }
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int d = colors.size() > 1 ? 7 : 9, step = d + 2, x = (getWidth() - (colors.size() * step - 2)) / 2;
            for (Color color : colors) { g2.setColor(color); g2.fillOval(x, (getHeight() - d) / 2, d, d); x += step; }
            g2.dispose();
        }
    }
}
