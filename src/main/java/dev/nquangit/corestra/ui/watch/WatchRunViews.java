package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.watch.WatchDefinition;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;

/**
 * The Run and Transfers tabs of the Watch detail: what each account had before and after one request, and every
 * request on one line. Display only: no sums across accounts, no conversion, no verdict.
 */
final class WatchRunViews {
    private final RunModel runModel = new RunModel();
    private final JTable runTable = EmptyHint.table(runModel, "");
    private final JPanel runHeader = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 2));
    private final JPanel runPanel = new JPanel(new BorderLayout(2, 2));
    private final LedgerModel ledgerModel = new LedgerModel();
    private final JTable ledgerTable = EmptyHint.table(ledgerModel, "");
    private final JCheckBox hideUnchanged = new JCheckBox("Hide unchanged columns", true);
    private final JPanel ledgerPanel = new JPanel(new BorderLayout(2, 2));
    private WatchDefinition watch;
    private List<WatchResultHistory.Entry> timeline = List.of();
    private WatchResultHistory.Entry pinned;
    private WatchResultHistory.Entry shownRun;

    WatchRunViews() {
        runTable.setName("watchRunTable");
        runTable.setAutoCreateRowSorter(false);
        runTable.getTableHeader().setReorderingAllowed(false);
        runTable.setDefaultRenderer(Object.class, new CellRenderer(runModel::tone, runModel::emphasis));
        runTable.getTableHeader().setToolTipText("One row per account: each observation before and after the request, and"
                + " after − before. Values are the server's text; nothing is summed or converted.");
        runHeader.setOpaque(false);
        runHeader.setName("watchRunRequest");
        runPanel.add(runHeader, BorderLayout.NORTH);
        runPanel.add(EmptyHint.wrap(runTable, "No request yet: send one that matches this watch from Repeater (or a manual"
                + " lane). Each account's before → after shows here."), BorderLayout.CENTER);

        ledgerTable.setName("watchLedgerTable");
        ledgerTable.getTableHeader().setReorderingAllowed(false);
        ledgerTable.setDefaultRenderer(Object.class, new CellRenderer(ledgerModel::tone, (row, column) -> false));
        ledgerTable.getTableHeader().setToolTipText("One line per request (newest first): its parameters as sent and each"
                + " account's change (after − before). Sort by a column; right-click to copy as CSV.");
        TableRowSorter<LedgerModel> sorter = new TableRowSorter<>(ledgerModel);
        ledgerTable.setRowSorter(sorter);
        RowActions.on(ledgerTable)
                .add("Copy all as CSV", this::copyCsv).group(MenuGroup.CLIPBOARD)
                .install();
        hideUnchanged.setName("watchLedgerHideUnchanged");
        hideUnchanged.setToolTipText("Leave out account × observation columns that never changed in these requests");
        hideUnchanged.addActionListener(e -> refreshLedger());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        bar.add(hideUnchanged);
        ledgerPanel.add(bar, BorderLayout.NORTH);
        ledgerPanel.add(EmptyHint.wrap(ledgerTable, "No request yet: every matching Repeater or manual send adds a line here."),
                BorderLayout.CENTER);
    }

    JComponent runPanel() {
        return runPanel;
    }

    JComponent ledgerPanel() {
        return ledgerPanel;
    }

    /** The run the Run tab shows, or null. */
    WatchResultHistory.Entry shownRun() {
        return shownRun;
    }

    JTable runTable() {
        return runTable;
    }

    JTable ledgerTable() {
        return ledgerTable;
    }

    /**
     * Shows a watch's runs.
     *
     * @param definition the watch, or null
     * @param runs       its history, oldest first
     * @param selected   a run picked in History (shown in Run when it belongs to this watch), or null = the last request
     */
    void show(WatchDefinition definition, List<WatchResultHistory.Entry> runs, WatchResultHistory.Entry selected) {
        watch = definition;
        timeline = runs == null ? List.of() : List.copyOf(runs);
        pinned = selected != null && definition != null && selected.result().watchId().equals(definition.id()) ? selected : null;
        refreshRun();
        refreshLedger();
    }

    private void refreshRun() {
        WatchResultHistory.Entry entry = pinned != null ? pinned : WatchRuns.lastRequest(timeline);
        shownRun = watch == null ? null : entry;
        runHeader.removeAll();
        if (watch == null || entry == null) {
            runModel.set(null);
        } else {
            WatchRuns.RunTable table = WatchRuns.runTable(watch, entry);
            runModel.set(table);
            fit(runTable, 0);
            JLabel title = new JLabel(table.request() + (table.sender().isEmpty() ? "" : " · from ➜ " + table.sender())
                    + " · " + table.time());
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            title.setToolTipText(Tooltips.text(table.request()));
            runHeader.add(title);
            for (String param : table.params()) {
                StatusPill chip = new StatusPill(param, Tone.INFO);
                chip.setToolTipText(Tooltips.text("Request parameter as sent: " + param));
                runHeader.add(chip);
            }
        }
        runHeader.revalidate();
        runHeader.repaint();
    }

    private void refreshLedger() {
        ledgerModel.set(watch == null ? null : WatchRuns.ledger(watch, timeline, hideUnchanged.isSelected()));
        fit(ledgerTable, LedgerModel.FIXED);
    }

    /**
     * Columns as wide as their title and values: "x before" and "x after" differ only at the end. The first {@code texts}
     * columns (request, parameters) stay short so that the changes beside them are in sight.
     */
    private static void fit(JTable table, int texts) {
        FontMetrics metrics = table.getFontMetrics(table.getFont());
        for (int c = 0; c < table.getColumnCount(); c++) {
            int width = metrics.stringWidth(table.getColumnName(c)) + 14; // room for the sort arrow
            for (int r = 0; r < table.getRowCount(); r++) {
                width = Math.max(width, metrics.stringWidth(String.valueOf(table.getValueAt(r, c))) * 11 / 10); // changed values are bold
            }
            int fitted = Math.min(width, c < texts ? 140 : 260) + 14;
            table.getColumnModel().getColumn(c).setMinWidth(fitted);
            table.getColumnModel().getColumn(c).setPreferredWidth(fitted);
        }
    }

    private void copyCsv() {
        if (ledgerModel.ledger == null || ledgerModel.ledger.rows().isEmpty()) {
            Toast.info(ledgerTable, "No request to copy yet.");
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(WatchRuns.csv(ledgerModel.ledger)), null);
        Toast.success(ledgerTable, "Copied " + ledgerModel.ledger.rows().size() + " requests as CSV");
    }

    // ── Models ────────────────────────────────────────────────────────────────────────────────────

    interface CellTone {
        Tone tone(int row, int column);
    }

    interface CellEmphasis {
        boolean emphasis(int row, int column);
    }

    /** Account | per observation: before, after, change. Numbers aligned on the decimal point per column. */
    static final class RunModel extends AbstractTableModel {
        private WatchRuns.RunTable table;
        private List<List<String>> text = List.of();

        void set(WatchRuns.RunTable value) {
            table = value;
            List<List<String>> columns = new ArrayList<>();
            int count = value == null ? 0 : 1 + 3 * value.observations().size();
            for (int c = 0; c < count; c++) {
                List<String> column = new ArrayList<>();
                for (int r = 0; r < value.accounts().size(); r++) column.add(raw(r, c));
                columns.add(c == 0 ? column : WatchRuns.alignDecimals(column));
            }
            text = columns;
            fireTableStructureChanged();
        }

        private String raw(int row, int column) {
            WatchRuns.Account account = table.accounts().get(row);
            if (column == 0) return account.name().isEmpty() ? "(probe)" : (account.triggering() ? "➜ " : "") + account.name();
            WatchRuns.Cell cell = table.cells().get(row).get((column - 1) / 3);
            return switch ((column - 1) % 3) {
                case 0 -> cell.before();
                case 1 -> cell.after();
                default -> WatchRuns.signed(cell);
            };
        }

        @Override public int getRowCount() { return table == null ? 0 : table.accounts().size(); }

        @Override public int getColumnCount() { return table == null ? 0 : 1 + 3 * table.observations().size(); }

        @Override public String getColumnName(int column) {
            if (column == 0) return "Account";
            String name = table.observations().get((column - 1) / 3);
            return switch ((column - 1) % 3) {
                case 0 -> name + " before";
                case 1 -> name + " after";
                default -> "Δ " + name;
            };
        }

        @Override public Object getValueAt(int row, int column) { return text.get(column).get(row); }

        Tone tone(int row, int column) {
            if (column == 0 || (column - 1) % 3 != 2) return null;
            return table.cells().get(row).get((column - 1) / 3).tone();
        }

        /** The sender's name and every changed value stand out; the rest is plain. */
        boolean emphasis(int row, int column) {
            if (column == 0) return table.accounts().get(row).triggering();
            return !table.cells().get(row).get((column - 1) / 3).zero();
        }
    }

    /** Time | Request | From | Parameters | one change column per account × observation. */
    static final class LedgerModel extends AbstractTableModel {
        private static final int FIXED = 4;
        private WatchRuns.Ledger ledger;
        private List<List<String>> changes = List.of();

        void set(WatchRuns.Ledger value) {
            ledger = value;
            List<List<String>> columns = new ArrayList<>();
            if (value != null) {
                for (int c = 0; c < value.columns().size(); c++) {
                    List<String> column = new ArrayList<>();
                    for (WatchRuns.LedgerRow row : value.rows()) column.add(WatchRuns.signed(row.cells().get(c)));
                    columns.add(WatchRuns.alignDecimals(column));
                }
            }
            changes = columns;
            fireTableStructureChanged();
        }

        @Override public int getRowCount() { return ledger == null ? 0 : ledger.rows().size(); }

        @Override public int getColumnCount() { return ledger == null ? 0 : FIXED + ledger.columns().size(); }

        @Override public String getColumnName(int column) {
            return column < FIXED ? List.of("Time", "Request", "From", "Parameters").get(column)
                    : ledger.columns().get(column - FIXED).title();
        }

        @Override public Object getValueAt(int row, int column) {
            WatchRuns.LedgerRow line = ledger.rows().get(row);
            return switch (column) {
                case 0 -> line.time();
                case 1 -> line.request();
                case 2 -> line.sender().isEmpty() ? "" : "➜ " + line.sender();
                case 3 -> line.params();
                default -> changes.get(column - FIXED).get(row);
            };
        }

        Tone tone(int row, int column) {
            if (column < FIXED) return null;
            WatchRuns.Cell cell = ledger.rows().get(row).cells().get(column - FIXED);
            return cell == null ? Tone.MUTED : cell.tone();
        }
    }

    /** Numbers right-aligned; changes coloured (out red, in green), unchanged muted; emphasis in bold. */
    private static final class CellRenderer extends DefaultTableCellRenderer {
        private final CellTone tones;
        private final CellEmphasis emphasis;

        CellRenderer(CellTone tones, CellEmphasis emphasis) {
            this.tones = tones;
            this.emphasis = emphasis;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            int modelRow = table.convertRowIndexToModel(row), modelColumn = table.convertColumnIndexToModel(column);
            Tone tone = tones.tone(modelRow, modelColumn);
            String text = value == null ? "" : value.toString();
            boolean numeric = !text.isEmpty() && (Character.isDigit(text.charAt(0)) || "+-—".indexOf(text.charAt(0)) >= 0);
            setHorizontalAlignment(numeric && modelColumn > 0 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            Font font = table.getFont();
            setFont(emphasis.emphasis(modelRow, modelColumn) || tone == Tone.OK || tone == Tone.BAD ? font.deriveFont(Font.BOLD) : font);
            if (!selected) {
                Color color = tone == null ? table.getForeground() : tone == Tone.MUTED ? UiPalette.muted() : tone.foreground();
                setForeground(color);
            }
            setToolTipText(text.length() > 24 ? Tooltips.text(text) : null);
            setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            return this;
        }
    }
}
