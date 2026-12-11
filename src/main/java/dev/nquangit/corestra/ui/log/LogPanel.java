package dev.nquangit.corestra.ui.log;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.CorestraLog.Level;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiTheme;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * Log tab: read-only view of the in-memory {@link CorestraLog} with level/area/text/trace filters, refreshed in
 * batches off a Swing timer (a dirty flag set by the log listener), so DEBUG bursts never rebuild the model per entry.
 */
public final class LogPanel extends JPanel implements AutoCloseable {
    static final int REFRESH_MILLIS = 250;
    private static final String ALL_AREAS = "All areas";
    private static final String ALL_LEVELS = "All levels";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT);
    private static final int LEVEL_COLUMN = 1;

    private final CorestraLog log;
    private final ZoneId zone;
    private final Model model = new Model();
    private final JTable table = EmptyHint.table(model, "Nothing logged yet. Everything Corestra does at runtime appears here.");
    private final JComboBox<Level> recordLevel = new JComboBox<>(Level.values());
    private final JComboBox<Object> showLevel = new JComboBox<>(new Object[]{ALL_LEVELS, Level.ERROR, Level.WARN, Level.INFO});
    private final JComboBox<Object> areaFilter = new JComboBox<>();
    private final JTextField search = new JTextField(18);
    private final JButton traceChip = StyledButton.neutral("");
    private final JTextArea detail = new JTextArea();
    private final JLabel countLabel = new JLabel();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final Runnable logListener = () -> dirty.set(true);
    private final Timer timer;
    private final RowActions rowActions;
    private String traceFilter = "";
    private Consumer<String> clipboard = text -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new java.awt.datatransfer.StringSelection(text), null);
    private long seenCount;
    private LongConsumer unseenListener = unseen -> { };

    /**
     * Creates the panel; call {@link #close()} on unload to stop its timer.
     *
     * @param recordLevelSaver persists the record level the user picks
     */
    public LogPanel(CorestraLog log, Consumer<Level> recordLevelSaver) {
        this(log, recordLevelSaver, ZoneId.systemDefault());
    }

    LogPanel(CorestraLog log, Consumer<Level> recordLevelSaver, ZoneId zone) {
        super(new BorderLayout(0, 4));
        this.log = Objects.requireNonNull(log, "log");
        this.zone = Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(recordLevelSaver, "recordLevelSaver");

        recordLevel.setSelectedItem(log.recordLevel());
        recordLevel.setRenderer(labels());
        recordLevel.setToolTipText("Lowest level that is recorded. Debug records every decision on every request.");
        recordLevel.addActionListener(event -> {
            if (recordLevel.getSelectedItem() instanceof Level level && level != log.recordLevel()) {
                log.setRecordLevel(level);
                recordLevelSaver.accept(level);
            }
        });
        showLevel.setRenderer(labels());
        showLevel.setToolTipText("Show entries at this level and more severe");
        showLevel.addActionListener(event -> refresh());
        areaFilter.addItem(ALL_AREAS);
        for (CorestraLog.Area area : CorestraLog.Area.values()) areaFilter.addItem(area);
        areaFilter.addActionListener(event -> refresh());
        search.setToolTipText("Filter by text in source, message, details or trace");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refresh(); }
            @Override public void removeUpdate(DocumentEvent e) { refresh(); }
            @Override public void changedUpdate(DocumentEvent e) { refresh(); }
        });
        traceChip.setToolTipText("Showing one trace; click to show every entry again");
        traceChip.setVisible(false);
        traceChip.addActionListener(event -> setTraceFilter(""));
        StyledButton copyTrace = StyledButton.neutral("Copy trace");
        copyTrace.setToolTipText("Copy every entry of the shown trace (or of the selected entry's trace) as text");
        copyTrace.addActionListener(event -> {
            CorestraLog.Entry selected = selectedEntry();
            String trace = !traceFilter.isEmpty() ? traceFilter : selected == null ? "" : selected.trace();
            if (trace.isEmpty()) Toast.show(this, "Select an entry with a trace first");
            else copyTrace(trace);
        });
        StyledButton clear = StyledButton.neutral("Clear");
        clear.setToolTipText("Remove every entry (the log is never saved with the project)");
        clear.addActionListener(event -> log.clear());

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        toolbar.add(new JLabel("Record:"));
        toolbar.add(recordLevel);
        toolbar.add(new JLabel("Show:"));
        toolbar.add(showLevel);
        toolbar.add(new JLabel("Area:"));
        toolbar.add(areaFilter);
        toolbar.add(new JLabel("Search:"));
        toolbar.add(search);
        toolbar.add(traceChip);
        toolbar.add(copyTrace);
        toolbar.add(clear);
        toolbar.add(countLabel);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showDetail();
        });
        int[] widths = {90, 55, 100, 180, 560, 60, 40};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.getColumnModel().getColumn(LEVEL_COLUMN).setCellRenderer(new LevelRenderer());
        rowActions = RowActions.on(table)
                .item("Show trace", this::showSelectedTrace).group(MenuGroup.EDIT)
                .shownAs(() -> selectedEntry() == null || selectedEntry().trace().isEmpty() ? "Show trace"
                        : "Show trace " + selectedEntry().trace())
                .copyReported("Copy row", false, row -> new RowActions.Copied(rowText(model.rows.get(row)), "Copied row"))
                .item("Copy trace", () -> {
                    CorestraLog.Entry entry = selectedEntry();
                    if (entry != null && !entry.trace().isEmpty()) copyTrace(entry.trace());
                    else Toast.show(this, "This entry has no trace");
                }).group(MenuGroup.CLIPBOARD)
                .item("Show only this area", this::showSelectedArea)
                .shownAs(() -> selectedEntry() == null ? "Show only this area" : "Show only " + selectedEntry().area())
                .clipboard(text -> clipboard.accept(text));
        rowActions.install();

        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, detail.getFont().getSize()));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), new JScrollPane(detail));
        split.setResizeWeight(0.7);

        add(toolbar, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);

        log.addListener(logListener);
        timer = new Timer(REFRESH_MILLIS, event -> {
            if (dirty.getAndSet(false)) refresh();
        });
        timer.start();
        refresh();
    }

    /** Receives the unseen ERROR+WARN count whenever it changes (call on the EDT). */
    public void setUnseenListener(LongConsumer listener) {
        unseenListener = Objects.requireNonNull(listener, "listener");
        listener.accept(unseenCount());
    }

    /** Marks every reported ERROR/WARN as seen (the tab was shown). */
    public void markSeen() {
        seenCount = log.reportedCount();
        unseenListener.accept(0);
    }

    long unseenCount() {
        return Math.max(0, log.reportedCount() - seenCount);
    }

    /** Shows only entries of {@code trace}; blank shows every trace. Call on the EDT. */
    void setTraceFilter(String trace) {
        traceFilter = trace == null ? "" : trace.strip();
        traceChip.setText("Trace " + traceFilter + " ✕");
        traceChip.setVisible(!traceFilter.isEmpty());
        refresh();
    }

    String traceFilter() {
        return traceFilter;
    }

    void showSelectedTrace() {
        CorestraLog.Entry entry = selectedEntry();
        if (entry == null) return;
        if (entry.trace().isEmpty()) Toast.show(this, "This entry has no trace");
        else setTraceFilter(entry.trace());
    }

    void showSelectedArea() {
        CorestraLog.Entry entry = selectedEntry();
        if (entry != null) areaFilter.setSelectedItem(entry.area());
    }

    /** Copies every retained entry of {@code trace}, oldest first, as plain text. */
    void copyTrace(String trace) {
        List<String> lines = new ArrayList<>();
        for (CorestraLog.Entry entry : log.snapshot().reversed()) {
            if (entry.trace().equals(trace)) lines.add(rowText(entry));
        }
        if (lines.isEmpty()) {
            Toast.show(this, "Trace " + trace + " has no entries left");
            return;
        }
        try {
            clipboard.accept(String.join("\n", lines));
        } catch (IllegalStateException busy) {
            Toast.show(this, "Clipboard is busy, try again");
            return;
        }
        Toast.show(this, "Copied trace " + trace + " (" + lines.size() + (lines.size() == 1 ? " entry)" : " entries)"));
    }

    /** {@code HH:mm:ss.SSS LEVEL Area [source] message (×N)}, then message continuation and details indented. */
    private String rowText(CorestraLog.Entry entry) {
        StringBuilder text = new StringBuilder(format(entry.lastAtMillis())).append(' ').append(entry.level())
                .append(' ').append(entry.area());
        if (!entry.source().isEmpty()) text.append(" [").append(entry.source()).append(']');
        String[] message = entry.message().split("\n", -1);
        text.append(' ').append(message[0]);
        if (entry.count() > 1) text.append(" (×").append(entry.count()).append(')');
        for (int i = 1; i < message.length; i++) text.append("\n    ").append(message[i]);
        if (!entry.details().isEmpty()) {
            for (String line : entry.details().split("\n", -1)) text.append("\n    ").append(line);
        }
        return text.toString();
    }

    /** Rebuilds the table from the log, keeping the selected entry. Call on the EDT. */
    void refresh() {
        dirty.set(false);
        CorestraLog.Entry selected = selectedEntry();
        Object area = areaFilter.getSelectedItem();
        Object shown = showLevel.getSelectedItem();
        String needle = search.getText().strip().toLowerCase(Locale.ROOT);
        List<CorestraLog.Entry> all = log.snapshot();
        List<CorestraLog.Entry> rows = new ArrayList<>();
        for (CorestraLog.Entry entry : all) {
            if (shown instanceof Level wanted && !entry.level().within(wanted)) continue;
            if (area instanceof CorestraLog.Area wanted && entry.area() != wanted) continue;
            if (!traceFilter.isEmpty() && !entry.trace().equals(traceFilter)) continue;
            if (!needle.isEmpty() && !contains(entry.source(), needle) && !contains(entry.message(), needle)
                    && !contains(entry.details(), needle) && !contains(entry.trace(), needle)) continue;
            rows.add(entry);
        }
        model.setRows(rows);
        countLabel.setText(rows.size() == all.size() ? all.size() + " entries" : rows.size() + " of " + all.size() + " entries");
        int index = selected == null ? -1 : indexOf(rows, selected);
        if (index >= 0) table.setRowSelectionInterval(index, index);
        else showDetail();
        if (isShowing()) markSeen();
        else unseenListener.accept(unseenCount());
    }

    private static boolean contains(String text, String needle) {
        return text.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static int indexOf(List<CorestraLog.Entry> rows, CorestraLog.Entry wanted) {
        for (int i = 0; i < rows.size(); i++) {
            CorestraLog.Entry row = rows.get(i);
            if (row.firstAtMillis() == wanted.firstAtMillis() && row.level() == wanted.level() && row.area() == wanted.area()
                    && row.source().equals(wanted.source()) && row.message().equals(wanted.message())
                    && row.trace().equals(wanted.trace())) return i;
        }
        return -1;
    }

    private CorestraLog.Entry selectedEntry() {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.rows.size() ? null : model.rows.get(row);
    }

    /** First line {@code time LEVEL Area · trace X}, then the message, then the details. */
    private void showDetail() {
        CorestraLog.Entry entry = selectedEntry();
        if (entry == null) {
            detail.setText("");
            return;
        }
        StringBuilder text = new StringBuilder(format(entry.lastAtMillis())).append(' ').append(entry.level())
                .append(' ').append(entry.area());
        if (!entry.trace().isEmpty()) text.append(" · trace ").append(entry.trace());
        if (entry.count() > 1) text.append(" · ×").append(entry.count()).append(" since ").append(format(entry.firstAtMillis()));
        text.append('\n').append(entry.message());
        if (!entry.details().isEmpty()) text.append('\n').append(entry.details());
        detail.setText(text.toString());
        detail.setCaretPosition(0);
    }

    private String format(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    private static String label(Object value) {
        if (!(value instanceof Level level)) return String.valueOf(value);
        return switch (level) {
            case ERROR -> "Errors";
            case WARN -> "Warnings";
            case INFO -> "Info";
            case DEBUG -> "Debug";
        };
    }

    private static DefaultListCellRenderer labels() {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, label(value), index, selected, focus);
            }
        };
    }

    @Override
    public void close() {
        timer.stop();
        log.removeListener(logListener);
    }

    JTable table() { return table; }

    JTextArea detail() { return detail; }

    JComboBox<Object> areaFilter() { return areaFilter; }

    JComboBox<Object> showLevel() { return showLevel; }

    JComboBox<Level> recordLevel() { return recordLevel; }

    JTextField search() { return search; }

    JButton traceChip() { return traceChip; }

    JLabel countLabel() { return countLabel; }

    RowActions rowActions() { return rowActions; }

    void setClipboard(Consumer<String> clipboard) { this.clipboard = Objects.requireNonNull(clipboard, "clipboard"); }

    /** Runs the table's Ctrl+C binding (Copy row). */
    void copySelectedRow() {
        table.getActionMap().get("copy").actionPerformed(new ActionEvent(table, ActionEvent.ACTION_PERFORMED, "copy"));
    }

    /** Small coloured level tag. */
    private static final class LevelRenderer extends DefaultTableCellRenderer {
        LevelRenderer() {
            setHorizontalAlignment(SwingConstants.CENTER);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setFont(getFont().deriveFont(Font.BOLD, getFont().getSize2D() - 1f));
            if (!selected && value instanceof Level level) {
                Color[] colors = switch (level) {
                    case ERROR -> new Color[]{UiTheme.pick(new Color(0xFDE2E1), new Color(0x5C1F22)), UiTheme.pick(new Color(0xA4161A), new Color(0xFFB4B0))};
                    case WARN -> new Color[]{UiTheme.pick(new Color(0xFFF1D6), new Color(0x4F3B12)), UiTheme.pick(new Color(0x8A5300), new Color(0xFFD27F))};
                    case INFO -> new Color[]{UiTheme.pick(new Color(0xE4ECFB), new Color(0x1F3354)), UiTheme.pick(new Color(0x1F4FA3), new Color(0xA9C4F5))};
                    case DEBUG -> new Color[]{UiTheme.pick(new Color(0xECEEF1), new Color(0x3A3D42)), UiTheme.pick(new Color(0x555555), new Color(0xBBBBBB))};
                };
                setBackground(colors[0]);
                setForeground(colors[1]);
            }
            return this;
        }
    }

    private final class Model extends AbstractTableModel {
        private static final String[] COLUMNS = {"Time", "Level", "Area", "Source", "Message", "Trace", "×N"};
        private List<CorestraLog.Entry> rows = List.of();

        void setRows(List<CorestraLog.Entry> updated) {
            rows = List.copyOf(updated);
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return COLUMNS.length; }

        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override
        public Class<?> getColumnClass(int column) {
            return switch (column) {
                case LEVEL_COLUMN -> Level.class;
                case 6 -> Integer.class;
                default -> String.class;
            };
        }

        @Override
        public Object getValueAt(int row, int column) {
            CorestraLog.Entry entry = rows.get(row);
            return switch (column) {
                case 0 -> format(entry.lastAtMillis());
                case LEVEL_COLUMN -> entry.level();
                case 2 -> entry.area().toString();
                case 3 -> entry.source();
                case 4 -> firstLine(entry.message());
                case 5 -> entry.trace();
                default -> entry.count();
            };
        }

        private static String firstLine(String message) {
            int newline = message.indexOf('\n');
            return newline < 0 ? message : message.substring(0, newline).stripTrailing() + " …";
        }
    }
}
