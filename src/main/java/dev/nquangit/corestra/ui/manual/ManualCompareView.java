package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.manual.ManualLaneComparison;
import dev.nquangit.corestra.manual.ManualMark;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Compare tab: two lanes side by side per step (status, size, Δ length, body identical/different) plus the
 * tester's own mark and note. Shows raw facts only; there is no automatic verdict.
 */
public final class ManualCompareView extends JPanel {
    /** One lane as the panel knows it: raw responses (status line + headers + body) by step id. */
    public record LaneData(String laneId, String name, Map<String, byte[]> responses) {
        @Override public String toString() { return name; }
    }

    private final JComboBox<LaneData> laneA = new JComboBox<>(), laneB = new JComboBox<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel(" ");
    private final BiConsumer<byte[], byte[]> comparer;
    private List<FlowStep> steps = List.of();
    private Map<String, ManualMark> marks = new java.util.HashMap<>();
    private boolean updating;

    /**
     * @param comparer receives (response A, response B) for "Diff selected step"; the coordinator maps it to
     *                 {@code api.comparer().sendToComparer(ByteArray.byteArray(a), ByteArray.byteArray(b))}
     */
    public ManualCompareView(BiConsumer<byte[], byte[]> comparer) {
        super(new BorderLayout(0, 4));
        this.comparer = Objects.requireNonNull(comparer, "comparer");
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        top.add(new JLabel("Compare")); top.add(laneA); top.add(new JLabel("with")); top.add(laneB);
        JButton diff = StyledButton.neutral("Diff selected step");
        diff.setToolTipText("Send both responses of the selected step to Burp Comparer");
        diff.addActionListener(e -> diffSelected());
        top.add(diff);
        laneA.addActionListener(e -> refresh()); laneB.addActionListener(e -> refresh());
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(Model.MARK).setCellEditor(new DefaultCellEditor(new JComboBox<>(ManualMark.Kind.values())));
        add(top, BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "Run at least two actors to compare their responses."), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    /**
     * Shows a flow's lanes. {@code marks} (step id → mark) is owned by the caller and edited in place, so
     * marks survive refreshes; they are runtime only.
     */
    public void setData(List<FlowStep> steps, List<LaneData> lanes, Map<String, ManualMark> marks) {
        this.steps = List.copyOf(steps);
        this.marks = Objects.requireNonNull(marks, "marks");
        updating = true;
        Object a = laneA.getSelectedItem(), b = laneB.getSelectedItem();
        laneA.removeAllItems(); laneB.removeAllItems();
        lanes.forEach(l -> { laneA.addItem(l); laneB.addItem(l); });
        reselect(laneA, a, 0); reselect(laneB, b, 1);
        // With one actor both combos fall on it; once a second actor exists, never compare an actor with itself.
        if (laneB.getItemCount() > 1 && laneB.getSelectedIndex() == laneA.getSelectedIndex())
            laneB.setSelectedIndex(laneA.getSelectedIndex() == 0 ? 1 : 0);
        updating = false;
        refresh();
    }

    /** The current mark map (same instance the caller passed). */
    public Map<String, ManualMark> marks() { return marks; }

    /** Rows currently shown, for tests and the promote dialog. */
    List<ManualLaneComparison.Row> rows() { return model.rows; }

    private static void reselect(JComboBox<LaneData> combo, Object previous, int fallback) {
        for (int i = 0; i < combo.getItemCount(); i++)
            if (previous instanceof LaneData p && combo.getItemAt(i).laneId().equals(p.laneId())) { combo.setSelectedIndex(i); return; }
        if (combo.getItemCount() > fallback) combo.setSelectedIndex(fallback);
    }

    private void refresh() {
        if (updating) return;
        LaneData a = (LaneData) laneA.getSelectedItem(), b = (LaneData) laneB.getSelectedItem();
        model.rows = a == null || b == null ? List.of() : ManualLaneComparison.compare(steps, a.responses(), b.responses());
        model.fireTableDataChanged();
        status.setText(a != null && a == b ? "Pick two different actors." : " ");
    }

    void diffSelected() {
        int row = table.getSelectedRow();
        LaneData a = (LaneData) laneA.getSelectedItem(), b = (LaneData) laneB.getSelectedItem();
        if (row < 0 || a == null || b == null) { status.setText("Select a step first."); return; }
        String stepId = model.rows.get(table.convertRowIndexToModel(row)).stepId();
        byte[] ra = a.responses().get(stepId), rb = b.responses().get(stepId);
        if (ra == null || rb == null) { status.setText("Both actors need a response for this step."); return; }
        comparer.accept(ra, rb);
        status.setText("Sent both responses to Comparer.");
    }

    private final class Model extends AbstractTableModel {
        static final int MARK = 7;
        private final String[] columns = {"Step", "Status A", "Status B", "Size A", "Size B", "Δ length", "Body", "Your mark", "Note"};
        List<ManualLaneComparison.Row> rows = List.of();

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public boolean isCellEditable(int row, int column) { return column >= MARK; }

        @Override public Object getValueAt(int row, int column) {
            var r = rows.get(row);
            ManualMark mark = marks.getOrDefault(r.stepId(), ManualMark.NONE);
            return switch (column) {
                case 0 -> r.stepName();
                case 1 -> r.statusA() < 0 ? "—" : r.statusA();
                case 2 -> r.statusB() < 0 ? "—" : r.statusB();
                case 3 -> r.sizeA() < 0 ? "—" : r.sizeA();
                case 4 -> r.sizeB() < 0 ? "—" : r.sizeB();
                case 5 -> r.deltaLength() == null ? "—" : (r.deltaLength() > 0 ? "+" : "") + r.deltaLength();
                case 6 -> switch (r.body()) {
                    case IDENTICAL -> "identical";
                    case DIFFERENT -> "different";
                    case MISSING -> "—";
                };
                case MARK -> mark.kind();
                default -> mark.note();
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            String stepId = rows.get(row).stepId();
            ManualMark old = marks.getOrDefault(stepId, ManualMark.NONE);
            ManualMark updated = column == MARK ? new ManualMark((ManualMark.Kind) value, old.note()) : new ManualMark(old.kind(), Objects.toString(value, ""));
            if (updated.isEmpty()) marks.remove(stepId); else marks.put(stepId, updated);
            fireTableRowsUpdated(row, row);
        }
    }
}
