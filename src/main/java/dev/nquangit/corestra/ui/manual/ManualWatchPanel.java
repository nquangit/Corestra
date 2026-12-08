package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualWatchHook;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.watch.WatchResult;

import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Manual Testing "Watch" details tab: the runtime toggle, "Probe as" and one table row per Watch key of
 * every manual send that ran a Watch. Values are shown raw; the selected row's full values and the
 * result notes are shown wrapped below. PASS/FAIL only come from the user's Watch expectations.
 */
public final class ManualWatchPanel extends JPanel {
    static final int MAX_LINES = 500;
    private static final String[] COLUMNS = {"Lane", "Key", "Before", "After", "Δ", "Expectation", "Result"};

    private final ManualWatchHook hook;
    private final List<Line> lines = new ArrayList<>();
    private final Map<String, String> fallbackNames = new LinkedHashMap<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JTextArea detail = new JTextArea(4, 40);
    private final JComboBox<Choice> probeAs = new JComboBox<>();
    private Function<String, String> laneNames = key -> null;

    /** Creates the tab over the shared hook and subscribes to its results. */
    public ManualWatchPanel(ManualWatchHook hook) {
        super(new BorderLayout(4, 4));
        this.hook = Objects.requireNonNull(hook);
        JCheckBox enabled = new JCheckBox("Run Watch on manual sends", hook.isEnabled());
        enabled.setName("manualRunWatch");
        enabled.setToolTipText("Runs the first enabled Watch whose scope matches around each manual send (BEFORE probe, send, AFTER probe). Slows matching sends; runtime only.");
        enabled.addActionListener(e -> hook.setEnabled(enabled.isSelected()));
        probeAs.setToolTipText("Headers the probe inherits: the sending lane itself, or the last request an owner lane sent to the same origin.");
        reloadChoices();
        probeAs.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) { reloadChoices(); }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(PopupMenuEvent e) { }
        });
        probeAs.addActionListener(e -> {
            if (probeAs.getSelectedItem() instanceof Choice choice) hook.setProbeAs(choice.key);
        });
        JButton clear = new JButton("Clear");
        clear.setToolTipText("Clear the results shown here");
        clear.addActionListener(e -> { lines.clear(); model.fireTableDataChanged(); detail.setText(""); });
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        top.add(enabled); top.add(new JLabel("Probe as")); top.add(probeAs); top.add(clear);
        add(top, BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getSelectionModel().addListSelectionListener(e -> showDetail());
        detail.setEditable(false); detail.setLineWrap(true); detail.setWrapStyleWord(false);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                EmptyHint.wrap(table, "Enable \"Run Watch on manual sends\" and send a request in a Watch scope"), new JScrollPane(detail));
        split.setResizeWeight(.7);
        add(split, BorderLayout.CENTER);
        hook.addListener(result -> SwingUtilities.invokeLater(() -> show(result)));
    }

    /** Sets how lane keys are displayed (null name = "Run N"); the lane UI wires lane names here. */
    public void setLaneNames(Function<String, String> names) {
        laneNames = names == null ? key -> null : names;
        model.fireTableDataChanged(); reloadChoices();
    }

    /** Adds one result (EDT). */
    void show(ManualWatchHook.Result result) {
        WatchResult watch = result.result();
        if (watch.rows().isEmpty()) lines.add(new Line(result.laneKey(), "—", "", "", "", "", watch.status().name(), watch));
        for (WatchResult.Row row : watch.rows()) {
            lines.add(new Line(result.laneKey(), row.key(), raw(row.beforeRaw()), raw(row.afterRaw()), delta(row.delta()),
                    row.explanation(), verdict(row), watch));
        }
        while (lines.size() > MAX_LINES) lines.removeFirst();
        model.fireTableDataChanged();
        int last = lines.size() - 1;
        if (last >= 0) table.setRowSelectionInterval(last, last);
    }

    static String verdict(WatchResult.Row row) {
        return switch (row.verdict()) {
            case OK -> "PASS";
            case FAIL -> "FAIL";
            case ERROR -> "ERROR";
            case INFO -> row.changed() ? "CHANGED" : "NO CHANGE";
        };
    }

    private static String raw(String value) { return value == null ? "(absent)" : value; }

    private static String delta(BigDecimal delta) {
        if (delta == null) return "";
        return (delta.signum() > 0 ? "+" : "") + delta.toPlainString();
    }

    private String laneLabel(String key) {
        String name = laneNames.apply(key);
        if (name != null && !name.isBlank()) return name;
        return fallbackNames.computeIfAbsent(key, k -> "Run " + (fallbackNames.size() + 1));
    }

    private void reloadChoices() {
        Object selected = probeAs.getSelectedItem();
        String key = selected instanceof Choice choice ? choice.key : hook.probeAs();
        DefaultComboBoxModel<Choice> choices = new DefaultComboBoxModel<>();
        choices.addElement(new Choice("", "This lane"));
        for (String lane : hook.knownLanes()) choices.addElement(new Choice(lane, "Owner lane: " + laneLabel(lane)));
        if (!key.isEmpty() && !hook.knownLanes().contains(key)) choices.addElement(new Choice(key, "Owner lane: " + laneLabel(key)));
        for (int i = 0; i < choices.getSize(); i++) if (choices.getElementAt(i).key.equals(key)) choices.setSelectedItem(choices.getElementAt(i));
        probeAs.setModel(choices);
    }

    private void showDetail() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= lines.size()) { detail.setText(""); return; }
        Line line = lines.get(row);
        StringBuilder text = new StringBuilder();
        text.append(laneLabel(line.lane)).append(" · ").append(line.result.watchName()).append(" · ").append(line.result.status())
                .append(line.result.settled() ? " · settled after " + line.result.settleMillis() + " ms" : " · not settled").append('\n');
        text.append("Key: ").append(line.key).append("\nBefore: ").append(line.before).append("\nAfter: ").append(line.after).append('\n');
        if (!line.expectation.isEmpty()) text.append("Expectation: ").append(line.expectation).append('\n');
        for (String note : line.result.notes()) text.append("Note: ").append(note).append('\n');
        detail.setText(text.toString()); detail.setCaretPosition(0);
    }

    private record Line(String lane, String key, String before, String after, String delta, String expectation,
                        String verdict, WatchResult result) { }

    private record Choice(String key, String label) {
        @Override public String toString() { return label; }
    }

    private final class Model extends AbstractTableModel {
        @Override public int getRowCount() { return lines.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public Object getValueAt(int row, int column) {
            Line line = lines.get(row);
            return switch (column) {
                case 0 -> laneLabel(line.lane);
                case 1 -> line.key;
                case 2 -> line.before;
                case 3 -> line.after;
                case 4 -> line.delta;
                case 5 -> line.expectation;
                default -> line.verdict;
            };
        }
    }
}
