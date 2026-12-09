package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** "Flows" pane of the Manual Testing sidebar: filter, last-run dot, inline rename, drag-to-reorder and per-flow row actions. */
final class ManualFlowListPanel extends JPanel {
    /** What the pane asks the workspace to do; the workspace calls {@link #setFlows} back after any change. */
    interface Actions {
        void select(FlowDefinition flow);
        /** Called only for a non-blank, changed (stripped) name. */
        void rename(FlowDefinition flow, String name);
        void duplicate(FlowDefinition flow);
        void delete(FlowDefinition flow);
        void analyze(FlowDefinition flow);
        void newFlow();
        void copyFromFlowise();
        /** Moves the flow to {@code toIndex} of the full (unfiltered) list. */
        void move(FlowDefinition flow, int toIndex);
    }

    private static final int STATUS = 0, NAME = 1, STEPS = 2, ROW_HEIGHT = 22;
    private final Actions actions;
    /** Last-run state per actor lane, in lane order; null/empty or null entries = not run. */
    private final Function<String, List<ManualRunProgress.State>> lastRun;
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final TableRowSorter<Model> sorter = new TableRowSorter<>(model);
    private final JTextField filter = new JTextField();
    private final RowActions rowActions;
    private boolean updating, editable = true;

    ManualFlowListPanel(Actions actions, Function<String, List<ManualRunProgress.State>> lastRun) {
        super(new BorderLayout());
        this.actions = actions; this.lastRun = lastRun;
        JPanel header = new JPanel(new BorderLayout(4, 0));
        header.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 3));
        JLabel title = new JLabel("Flows"); title.setFont(title.getFont().deriveFont(Font.BOLD));
        header.add(title, BorderLayout.WEST);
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
        table.setRowHeight(ROW_HEIGHT); table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("JTable.autoStartsEdit", Boolean.FALSE);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setName("manualFlowList");
        fixedWidth(STATUS, 20); fixedWidth(STEPS, 34);
        table.getColumnModel().getColumn(STATUS).setCellRenderer(new StatusRenderer());
        DefaultTableCellRenderer name = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(t, "", selected, focus, row, column);
                int index = t.convertRowIndexToModel(row);
                setText(model.labels.get(index)); setToolTipText(model.flows.get(index).name() + " — double-click or F2 to rename; drag to reorder");
                return this;
            }
        };
        // Two or more actors: per-actor dots get their own line under the name, so they never squeeze it.
        LaneDots laneDots = new LaneDots();
        JPanel twoLines = new JPanel(new BorderLayout());
        twoLines.add(laneDots, BorderLayout.SOUTH);
        table.getColumnModel().getColumn(NAME).setCellRenderer((t, value, selected, focus, row, column) -> {
            Component label = name.getTableCellRendererComponent(t, value, selected, focus, row, column);
            List<ManualRunProgress.State> states = lastRun.apply(((FlowDefinition) value).id());
            if (states == null || states.size() < 2) return label;
            laneDots.states = states;
            twoLines.add(label, BorderLayout.CENTER); twoLines.setBackground(label.getBackground());
            twoLines.setToolTipText(((JComponent) label).getToolTipText() + ". " + StatusRenderer.tooltip(states));
            return twoLines;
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
        rowActions = RowActions.on(table)
                .edit("Rename", () -> { int row = table.getSelectedRow(); if (row >= 0 && editable) { table.editCellAt(row, NAME); focusEditor(); } })
                .item("Duplicate", () -> ifSelected(actions::duplicate))
                .item("Analyze & apply rules…", () -> ifSelected(actions::analyze))
                .separator()
                .item("Move up", KeyStroke.getKeyStroke(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK), () -> moveSelected(-1))
                .item("Move down", KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK), () -> moveSelected(1))
                .separator()
                .add("New flow…", () -> { if (editable) actions.newFlow(); })
                .add("Copy from Flowise…", () -> { if (editable) actions.copyFromFlowise(); })
                .separator()
                .remove("Delete", () -> ifSelected(actions::delete));
        rowActions.install();
        // TransferHandler, not a mouse listener: a press must keep selecting (and opening) the flow.
        if (!GraphicsEnvironment.isHeadless()) table.setDragEnabled(true); // throws HeadlessException in headless tests
        table.setDropMode(DropMode.INSERT_ROWS);
        table.setTransferHandler(new ReorderHandler());
        add(north, BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No manual flows. Right-click to create or copy from Flowise."), BorderLayout.CENTER);
    }

    /** Rebuilds the rows, keeps the filter, and selects {@code activeFlowId} without reporting a selection. */
    void setFlows(List<FlowDefinition> flows, String activeFlowId) {
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        updating = true;
        try {
            model.flows = List.copyOf(flows);
            model.labels = UniqueLabels.of(flows.stream().map(FlowDefinition::name).toList());
            model.fireTableDataChanged();
            updateRowHeights();
            table.clearSelection();
            for (int i = 0; i < flows.size(); i++) {
                if (!flows.get(i).id().equals(activeFlowId)) continue;
                int view = table.convertRowIndexToView(i);
                if (view >= 0) { table.setRowSelectionInterval(view, view); table.scrollRectToVisible(table.getCellRect(view, 0, true)); }
            }
        } finally { updating = false; }
    }

    /** Locks rows, menus and reordering during a run; the filter stays usable. */
    void setEditable(boolean value) {
        editable = value;
        if (!value && table.isEditing()) table.getCellEditor().cancelCellEditing();
        table.setEnabled(value);
    }

    /** Actor counts changed: multi-actor rows get a second line for their per-actor dots. */
    void setMaxDots(int count) { updateRowHeights(); }

    private void updateRowHeights() {
        for (int row = 0; row < table.getRowCount(); row++) {
            var states = lastRun.apply(model.flows.get(table.convertRowIndexToModel(row)).id());
            int height = states != null && states.size() > 1 ? ROW_HEIGHT + 12 : ROW_HEIGHT;
            if (table.getRowHeight(row) != height) table.setRowHeight(row, height);
        }
    }

    JTable table() { return table; }
    JTextField filterField() { return filter; }
    /** The row / empty-area context menu as it would open with the current selection. */
    JPopupMenu menu() { return rowActions.menu(); }

    /**
     * Drops the flow at model row {@code from} before view row {@code dropRow} (insert semantics); false when it cannot
     * move (filter active, run active, no change).
     */
    boolean drop(int from, int dropRow) {
        if (!canReorder() || from < 0 || from >= model.flows.size()) return false;
        int to = Math.max(0, Math.min(dropRow > from ? dropRow - 1 : dropRow, model.flows.size() - 1));
        if (to == from) return false;
        actions.move(model.flows.get(from), to);
        return true;
    }

    private boolean canReorder() { return editable && filter.getText().strip().isEmpty(); }
    private void moveSelected(int delta) {
        int row = table.getSelectedRow(); if (row < 0 || !editable) return;
        int from = table.convertRowIndexToModel(row), to = from + delta;
        if (to >= 0 && to < model.flows.size()) actions.move(model.flows.get(from), to);
    }
    private void applyFilter() {
        String query = filter.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(query.isEmpty() ? null : new RowFilter<>() {
            @Override public boolean include(Entry<? extends Model, ? extends Integer> entry) {
                return model.flows.get(entry.getIdentifier()).name().toLowerCase(Locale.ROOT).contains(query);
            }
        });
        updateRowHeights(); // per-row heights follow view rows, which the filter just replaced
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

    /** Drag a row to a new position; the payload is the dragged model row. */
    private final class ReorderHandler extends TransferHandler {
        @Override public int getSourceActions(JComponent c) { return canReorder() ? MOVE : NONE; }
        @Override protected Transferable createTransferable(JComponent c) {
            int row = table.getSelectedRow();
            return row < 0 ? null : new StringSelection(Integer.toString(table.convertRowIndexToModel(row)));
        }
        @Override public boolean canImport(TransferSupport support) {
            return support.isDrop() && support.getComponent() == table && canReorder() && support.isDataFlavorSupported(DataFlavor.stringFlavor);
        }
        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            try {
                int from = Integer.parseInt((String) support.getTransferable().getTransferData(DataFlavor.stringFlavor));
                return drop(from, ((JTable.DropLocation) support.getDropLocation()).getRow());
            } catch (Exception invalid) { return false; }
        }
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

    /** Per-actor last-run dots on the second line of a multi-actor flow row (at most 8, so they fit one line). */
    private static final class LaneDots extends JComponent {
        private List<ManualRunProgress.State> states = List.of();
        LaneDots() { setName("flowLaneDots"); setPreferredSize(new Dimension(8 * 9, 10)); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int x = 2;
            for (var state : states) { g2.setColor(StatusRenderer.color(state)); g2.fillOval(x, 1, 7, 7); x += 9; }
            g2.dispose();
        }
    }

    /** One dot per flow: its own state, or the most severe actor state; per-actor dots sit under the name. */
    private final class StatusRenderer extends DefaultTableCellRenderer {
        private Color color;
        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(t, "", selected, focus, row, column);
            List<ManualRunProgress.State> states = lastRun.apply(((FlowDefinition) value).id());
            if (states == null || states.isEmpty()) states = java.util.Collections.singletonList(null);
            color = color(mostSevere(states));
            setToolTipText(tooltip(states));
            return this;
        }
        static String tooltip(List<ManualRunProgress.State> states) {
            List<String> labels = states.stream().map(s -> s == null ? "Not run" : s.label()).toList();
            return states.size() > 1 ? "Last run per actor: " + String.join(" · ", labels)
                    : states.getFirst() == null ? "Not run" : "Last run: " + labels.getFirst();
        }
        private static ManualRunProgress.State mostSevere(List<ManualRunProgress.State> states) {
            for (var state : List.of(ManualRunProgress.State.FAILED, ManualRunProgress.State.RUNNING, ManualRunProgress.State.COMPLETED))
                if (states.contains(state)) return state;
            return null;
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
            g2.setColor(color); g2.fillOval((getWidth() - 9) / 2, (getHeight() - 9) / 2, 9, 9);
            g2.dispose();
        }
    }
}
