package dev.nquangit.corestra.ui.errors;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.StyledButton;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;

/** Errors tab: read-only view of the in-memory {@link CorestraLog}, refreshed in batches off a Swing timer. */
public final class ErrorLogPanel extends JPanel implements AutoCloseable {
    static final int REFRESH_MILLIS = 250;
    private static final String ALL_AREAS = "All areas";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);

    private final CorestraLog log;
    private final ZoneId zone;
    private final Model model = new Model();
    private final JTable table = EmptyHint.table(model, "No errors. Runtime errors from every Corestra feature appear here.");
    private final JComboBox<Object> areaFilter = new JComboBox<>();
    private final JTextField search = new JTextField(24);
    private final JTextArea detail = new JTextArea();
    private final JLabel countLabel = new JLabel();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final Runnable logListener = () -> dirty.set(true);
    private final Timer timer;
    private long seenCount;
    private LongConsumer unseenListener = unseen -> { };

    /** Creates the panel; call {@link #close()} on unload to stop its timer. */
    public ErrorLogPanel(CorestraLog log) {
        this(log, ZoneId.systemDefault());
    }

    ErrorLogPanel(CorestraLog log, ZoneId zone) {
        super(new BorderLayout(0, 4));
        this.log = Objects.requireNonNull(log, "log");
        this.zone = Objects.requireNonNull(zone, "zone");

        areaFilter.addItem(ALL_AREAS);
        for (CorestraLog.Area area : CorestraLog.Area.values()) areaFilter.addItem(area);
        areaFilter.addActionListener(event -> refresh());
        search.setToolTipText("Filter by text in source or message");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refresh(); }
            @Override public void removeUpdate(DocumentEvent e) { refresh(); }
            @Override public void changedUpdate(DocumentEvent e) { refresh(); }
        });
        StyledButton clear = StyledButton.neutral("Clear");
        clear.setToolTipText("Remove every entry (errors are never saved with the project)");
        clear.addActionListener(event -> log.clear());

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        toolbar.add(new JLabel("Area:"));
        toolbar.add(areaFilter);
        toolbar.add(new JLabel("Search:"));
        toolbar.add(search);
        toolbar.add(clear);
        toolbar.add(countLabel);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showDetail();
        });
        int[] widths = {100, 110, 220, 640, 50};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);

        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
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

    /** Receives the unseen error count whenever it changes (call on the EDT). */
    public void setUnseenListener(LongConsumer listener) {
        unseenListener = Objects.requireNonNull(listener, "listener");
        listener.accept(unseenCount());
    }

    /** Marks every reported error as seen (the tab was shown). */
    public void markSeen() {
        seenCount = log.reportedCount();
        unseenListener.accept(0);
    }

    long unseenCount() {
        return Math.max(0, log.reportedCount() - seenCount);
    }

    /** Rebuilds the table from the log, keeping the selected entry. Call on the EDT. */
    void refresh() {
        dirty.set(false);
        CorestraLog.Entry selected = selectedEntry();
        Object area = areaFilter.getSelectedItem();
        String needle = search.getText().strip().toLowerCase(Locale.ROOT);
        List<CorestraLog.Entry> all = log.snapshot();
        List<CorestraLog.Entry> rows = new ArrayList<>();
        for (CorestraLog.Entry entry : all) {
            if (area instanceof CorestraLog.Area wanted && entry.area() != wanted) continue;
            if (!needle.isEmpty() && !entry.source().toLowerCase(Locale.ROOT).contains(needle)
                    && !entry.message().toLowerCase(Locale.ROOT).contains(needle)) continue;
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

    private static int indexOf(List<CorestraLog.Entry> rows, CorestraLog.Entry wanted) {
        for (int i = 0; i < rows.size(); i++) {
            CorestraLog.Entry row = rows.get(i);
            if (row.firstAtMillis() == wanted.firstAtMillis() && row.area() == wanted.area()
                    && row.source().equals(wanted.source()) && row.message().equals(wanted.message())) return i;
        }
        return -1;
    }

    private CorestraLog.Entry selectedEntry() {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.rows.size() ? null : model.rows.get(row);
    }

    private void showDetail() {
        CorestraLog.Entry entry = selectedEntry();
        if (entry == null) {
            detail.setText("");
            return;
        }
        StringBuilder text = new StringBuilder();
        text.append("Time: ").append(format(FULL, entry.lastAtMillis()));
        if (entry.count() > 1) {
            text.append("  (×").append(entry.count()).append(", first at ").append(format(FULL, entry.firstAtMillis())).append(')');
        }
        text.append("\nArea: ").append(entry.area());
        if (!entry.source().isEmpty()) text.append("\nSource: ").append(entry.source());
        text.append("\n\n").append(entry.message());
        detail.setText(text.toString());
        detail.setCaretPosition(0);
    }

    private String format(DateTimeFormatter formatter, long millis) {
        return formatter.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    @Override
    public void close() {
        timer.stop();
        log.removeListener(logListener);
    }

    JTable table() { return table; }

    JTextArea detail() { return detail; }

    JComboBox<Object> areaFilter() { return areaFilter; }

    JTextField search() { return search; }

    private final class Model extends AbstractTableModel {
        private static final String[] COLUMNS = {"Time", "Area", "Source", "Message", "×N"};
        private List<CorestraLog.Entry> rows = List.of();

        void setRows(List<CorestraLog.Entry> updated) {
            rows = List.copyOf(updated);
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return COLUMNS.length; }

        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override public Class<?> getColumnClass(int column) { return column == 4 ? Integer.class : String.class; }

        @Override
        public Object getValueAt(int row, int column) {
            CorestraLog.Entry entry = rows.get(row);
            return switch (column) {
                case 0 -> format(TIME, entry.lastAtMillis());
                case 1 -> entry.area().toString();
                case 2 -> entry.source();
                case 3 -> firstLine(entry.message());
                default -> entry.count();
            };
        }

        private static String firstLine(String message) {
            int newline = message.indexOf('\n');
            return newline < 0 ? message : message.substring(0, newline).stripTrailing() + " …";
        }
    }
}
