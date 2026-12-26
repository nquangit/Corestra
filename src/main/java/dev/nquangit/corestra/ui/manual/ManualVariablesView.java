package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.Tooltips;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.RowFilter;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * The Manual Testing "Variables" table helpers: source badge (Credentials / Auth / Data / Session / Variable) with
 * rows ordered by source, a key column that fits the longest key until the user drags it, a filter, a "changed by
 * the last run" marker and a detail pane that shows the selected value in full (JWT payload and JSON pretty-printed).
 */
final class ManualVariablesView {
    /** Where a variable comes from, read from its key prefix; ordered as rows are shown. */
    enum Source {
        CREDENTIALS("C", "Credentials (Auth Profile)", 0x7C3AED, 0xA78BFA),
        AUTH("A", "Auth state", 0x2563EB, 0x60A5FA),
        DATA("D", "Data profile", 0x16A34A, 0x4ADE80),
        SESSION("S", "Session", 0x0D9488, 0x2DD4BF),
        VARIABLE("V", "Run / added variable", 0x6B7280, 0x9CA3AF);

        final String letter, label; final int light, dark;
        Source(String letter, String label, int light, int dark) { this.letter = letter; this.label = label; this.light = light; this.dark = dark; }
        Color color() { return UiTheme.pick(new Color(light), new Color(dark)); }

        static Source of(String key) {
            String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
            if (k.startsWith("credentials.")) return CREDENTIALS;
            if (k.startsWith("auth.")) return AUTH;
            if (k.startsWith("data.")) return DATA;
            if (k.startsWith("session.")) return SESSION;
            return VARIABLE;
        }
    }

    /** Source first, then key. */
    static final Comparator<Map.Entry<String, String>> ORDER = Comparator
            .comparing((Map.Entry<String, String> e) -> Source.of(e.getKey()).ordinal())
            .thenComparing(Map.Entry::getKey);

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    /** Text for the detail pane: where it comes from, then the full value, then a decoded view when it is a JWT or JSON. */
    static String inspect(String key, String value, String previous) {
        StringBuilder out = new StringBuilder();
        out.append(Source.of(key).label);
        if (previous != null) out.append(" · changed by the last run (was: ").append(clip(previous, 80)).append(')');
        out.append("\n\n").append(value == null ? "" : value);
        String decoded = decode(value);
        if (decoded != null) out.append("\n\n").append(decoded);
        return out.toString();
    }

    /** JWT payload or pretty JSON, else null. */
    static String decode(String value) {
        if (value == null) return null;
        String v = value.strip();
        if (v.regionMatches(true, 0, "Bearer ", 0, 7)) v = v.substring(7).strip();
        String[] parts = v.split("\\.");
        if (parts.length == 3 && v.startsWith("eyJ")) {
            try {
                String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
                return "JWT payload:\n" + JSON.writeValueAsString(JSON.readTree(payload));
            } catch (Exception ignored) { return null; }
        }
        if ((v.startsWith("{") && v.endsWith("}")) || (v.startsWith("[") && v.endsWith("]"))) {
            try {
                JsonNode node = JSON.readTree(v);
                return "JSON:\n" + JSON.writeValueAsString(node);
            } catch (Exception ignored) { return null; }
        }
        return null;
    }

    /** Key column width: the longest key plus badge and padding, at least 140 px, at most 45% of the table. */
    static int keyColumnWidth(FontMetrics metrics, Iterable<String> keys, int tableWidth) {
        int widest = 0;
        for (String key : keys) widest = Math.max(widest, metrics.stringWidth(Objects.toString(key, "")));
        int wanted = widest + 18 + 20;
        int cap = tableWidth > 0 ? (int) (tableWidth * 0.45) : Integer.MAX_VALUE;
        return Math.max(140, Math.min(wanted, cap));
    }

    /** A wrapping text area freezes on one long line, so the detail shows this much at most. */
    static final int SHOWN = 64 * 1024;
    /** Longer JSON is not decoded for display. */
    static final int DECODED = 1024 * 1024;

    private static String clip(String text, int max) { return text.length() <= max ? text : text.substring(0, max) + "…"; }

    private final JTable table;
    private final DefaultTableModel model;
    private final FilterField filter;
    private final StyledButton showAll = StyledButton.ghost("");
    private final JPanel head = new JPanel(new BorderLayout());
    private long shown; // a slow decode of an earlier selection must not land on a later one
    private final JLabel detailTitle = new JLabel(" ");
    private final JTextArea detail = new JTextArea();
    private final IntConsumer openFull;
    private final Map<String, String> previous = new HashMap<>();
    private boolean userSizedKey, headerPressed, refreshQueued;
    private int fittedWidth = -1;

    /** {@code scope}: where Ctrl+F reaches the filter; {@code openFull} opens the whole value of a model row. */
    ManualVariablesView(JTable table, DefaultTableModel model, JComponent scope, IntConsumer openFull) {
        this.table = table;
        this.model = model;
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        this.openFull = openFull;
        filter = new FilterField("Filter variables", scope, text -> applyFilter(sorter));
        filter.setName("manualVariableFilter");
        filter.setToolTipText("Shows rows whose name or value contains this text");
        showAll.setName("manualVariableShowAll");
        showAll.addActionListener(e -> clearFilter());
        updateFilter();
        table.getColumnModel().getColumn(0).setCellRenderer(new KeyRenderer());
        table.getColumnModel().getColumn(1).setCellRenderer(new ValueRenderer());
        if (table.getTableHeader() != null) table.getTableHeader().addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { headerPressed = true; }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                headerPressed = false;
                if (fittedWidth >= 0 && table.getColumnModel().getColumn(0).getWidth() != fittedWidth) userSizedKey = true; // the user dragged the key edge
            }
        });
        // This listener runs before JTable and its sorter see the change (listeners fire newest first), so the view
        // still has the old rows here: refresh after Swing has finished with the event, once per burst of changes.
        model.addTableModelListener(e -> {
            if (refreshQueued) return;
            refreshQueued = true;
            javax.swing.SwingUtilities.invokeLater(() -> { refreshQueued = false; updateFilter(); fitKeyColumn(); showSelected(); });
        });
        table.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { fitKeyColumn(); }
        });
        table.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) showSelected(); });
        detail.setName("manualVariableDetail");
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(false);
        detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, detail.getFont().getSize()));
        detail.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        detailTitle.setFont(detailTitle.getFont().deriveFont(Font.BOLD));
        detailTitle.setBorder(BorderFactory.createEmptyBorder(4, 6, 2, 6));
        showSelected();
    }

    FilterField filterField() { return filter; }

    boolean filtering() { return !filter.filter().isEmpty(); }

    /** The value of view row {@code row} is not editable in its cell. */
    boolean tooLong(int row) { return row >= 0 && Objects.toString(model.getValueAt(table.convertRowIndexToModel(row), 1), "").length() > SHOWN; }

    /** Empties the filter (e.g. before adding a blank row, which a filter would hide). */
    void clearFilter() { filter.setText(""); }

    /** Below this width the value detail goes under the table instead of beside it. */
    static final int STACK_BELOW = 600;
    /** Smallest detail pane height when stacked. */
    static final int MIN_DETAIL = 120;

    static boolean stackedAt(int width) { return width < STACK_BELOW; }

    /** Stacked divider: the user's last distance from the bottom, else ~45% for the detail; the detail keeps {@link #MIN_DETAIL}. */
    static int stackedDivider(int height, int userDetailHeight) {
        int detailHeight = userDetailHeight > 0 ? userDetailHeight : Math.max(MIN_DETAIL, height * 45 / 100);
        return Math.max(60, height - Math.max(MIN_DETAIL, detailHeight));
    }

    /** Table with the detail pane beside it (wide) or under it (narrow, e.g. the ~450 px left column). */
    JSplitPane withDetail(Component tableView) {
        JPanel right = new JPanel(new BorderLayout());
        head.add(detailTitle, BorderLayout.NORTH);
        right.add(head, BorderLayout.NORTH);
        right.add(new JScrollPane(detail), BorderLayout.CENTER);
        right.setMinimumSize(new java.awt.Dimension(120, MIN_DETAIL));
        JPanel list = new JPanel(new BorderLayout());
        list.add(tableView, BorderLayout.CENTER);
        list.add(showAll, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, list, right);
        split.setResizeWeight(0.65);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setName("manualVariableSplit");
        int[] userDetail = {0}; // stacked detail height the user dragged to; kept while this view lives
        boolean[] placing = {false};
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
            if (!placing[0] && split.getOrientation() == JSplitPane.VERTICAL_SPLIT && split.getHeight() > 0)
                userDetail[0] = split.getHeight() - split.getDividerLocation();
        });
        split.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                if (split.getWidth() <= 0) return;
                boolean stacked = stackedAt(split.getWidth());
                placing[0] = true;
                try {
                    if (stacked) {
                        split.setOrientation(JSplitPane.VERTICAL_SPLIT);
                        split.setResizeWeight(1); // extra height goes to the table; the detail keeps its size
                        split.setDividerLocation(stackedDivider(split.getHeight(), userDetail[0]));
                    } else if (split.getOrientation() != JSplitPane.HORIZONTAL_SPLIT) {
                        split.setOrientation(JSplitPane.HORIZONTAL_SPLIT);
                        split.setResizeWeight(0.65);
                        split.setDividerLocation(0.62);
                    }
                } finally { placing[0] = false; }
            }
        });
        return split;
    }

    /** Remembers the values before a run; keys whose value then differs are marked as changed until the next run. */
    void markChanges(Map<String, String> before, Map<String, String> after) {
        previous.clear();
        after.forEach((k, v) -> {
            String old = before.get(k);
            if (!Objects.equals(old, v)) previous.put(k, old == null ? "(not set)" : old);
        });
        table.repaint();
    }

    void clearChanges() { previous.clear(); table.repaint(); }

    boolean changed(String key) { return previous.containsKey(key); }

    private void applyFilter(TableRowSorter<DefaultTableModel> sorter) {
        String text = filter.filter();
        sorter.setRowFilter(text.isEmpty() ? null : new RowFilter<>() {
            @Override public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> row) {
                return row.getStringValue(0).toLowerCase(Locale.ROOT).contains(text) || row.getStringValue(1).toLowerCase(Locale.ROOT).contains(text);
            }
        });
        updateFilter();
    }

    /** The field appears with enough rows to need it; what it hides is counted and one click away. */
    private void updateFilter() {
        int total = model.getRowCount(), visible = table.getRowCount();
        filter.setVisible(total >= FilterField.FROM || filtering());
        filter.setCount(visible, total);
        showAll.setText((total - visible) + " hidden · Show all");
        showAll.setVisible(filtering() && visible < total);
    }

    private void fitKeyColumn() {
        if (userSizedKey || table.getColumnCount() < 2) return;
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) keys.add(Objects.toString(model.getValueAt(row, 0), ""));
        int width = keyColumnWidth(table.getFontMetrics(table.getFont()), keys, table.getWidth());
        TableColumn column = table.getColumnModel().getColumn(0), value = table.getColumnModel().getColumn(1);
        if (column.getWidth() == width && column.getPreferredWidth() == width) return;
        // Burp's header can keep a column marked as "resizing" after layout; JTable then copies the widths it
        // squeezed into the preferred widths. Outside a real header press that mark is stale, so drop it.
        if (headerPressed) return;
        if (table.getTableHeader() != null) table.getTableHeader().setResizingColumn(null);
        fittedWidth = width;
        // JTable spreads spare width over every column by preferred width, so both are set
        column.setPreferredWidth(width);
        value.setPreferredWidth(Math.max(60, table.getWidth() - width));
        table.doLayout();
    }

    private void showSelected() {
        shown++;
        clearNote();
        int view = table.getSelectedRow();
        if (view < 0 || view >= table.getRowCount()) {
            detailTitle.setText("Select a variable");
            detail.setText(model.getRowCount() == 0 ? "" : "The full value, where it comes from and a decoded view (JWT, JSON) appear here.");
            return;
        }
        int row = table.convertRowIndexToModel(view);
        if (row < 0 || row >= model.getRowCount()) return;
        String key = Objects.toString(model.getValueAt(row, 0), ""), value = Objects.toString(model.getValueAt(row, 1), "");
        detailTitle.setText(key.isEmpty() ? "(new variable)" : key);
        if (value.length() <= SHOWN) { show(inspect(key, value, previous.get(key))); return; }
        String size = ManualCompareView.size(value.length()), lead = inspect(key, "", previous.get(key));
        cutNote(value.length() > DECODED ? "Showing the first 64 KB of " + size + ", not decoded" : "Showing the first 64 KB of " + size, row);
        show(lead + value.substring(0, SHOWN));
        if (value.length() > DECODED) return;
        long mine = shown;
        new SwingWorker<String, Void>() {
            @Override protected String doInBackground() { return decode(value); }
            @Override protected void done() {
                String decoded;
                try { decoded = get(); } catch (Exception failed) { return; } // the raw text stays
                if (decoded == null || mine != shown) return;
                cutNote("Showing the first 64 KB of " + size + ", decoded", row);
                show(lead + clip(decoded, SHOWN));
            }
        }.execute();
    }

    private void show(String text) {
        detail.setText(text);
        detail.setCaretPosition(0);
    }

    private void cutNote(String text, int row) {
        clearNote();
        InlineMessage note = new InlineMessage(UiPalette.Tone.INFO, text, "Open full value", () -> openFull.accept(row));
        note.setName("manualVariableCut");
        head.add(note, BorderLayout.CENTER);
        head.revalidate();
    }

    private void clearNote() {
        if (head.getLayout() instanceof BorderLayout layout && layout.getLayoutComponent(BorderLayout.CENTER) != null) {
            head.remove(layout.getLayoutComponent(BorderLayout.CENTER));
            head.revalidate();
        }
    }

    /** Key cell: coloured source badge, key, left bar when the last run changed it. */
    private final class KeyRenderer extends DefaultTableCellRenderer {
        private boolean changedRow;
        private Color bar;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(t, value, selected, focus, row, column);
            String key = Objects.toString(value, "");
            Source source = Source.of(key);
            setIcon(new Badge(source));
            setIconTextGap(5);
            changedRow = previous.containsKey(key);
            bar = UiPalette.Tone.WARN.foreground();
            setToolTipText(Tooltips.text(changedRow ? source.label + " · changed by the last run (was: " + clip(previous.get(key), 60) + ")" : null));
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (changedRow) { g.setColor(bar); g.fillRect(0, 0, 3, getHeight()); }
        }
    }

    /** Value cell: one line; the full text is in the detail pane, so a tooltip only when cut. */
    private static final class ValueRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            String text = clip(Objects.toString(value, ""), 1000); // measuring megabytes on every paint freezes the table
            super.getTableCellRendererComponent(t, text, selected, focus, row, column);
            int width = t.getColumnModel().getColumn(column).getWidth();
            setToolTipText(Tooltips.text(getFontMetrics(getFont()).stringWidth(text) > width - 8 ? clip(text, 300) : null));
            return this;
        }
    }

    /** 14x14 rounded square with the source letter. */
    private record Badge(Source source) implements Icon {
        @Override public int getIconWidth() { return 14; }
        @Override public int getIconHeight() { return 14; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Color color = source.color();
            g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 45));
            g2.fillRoundRect(x, y, 14, 14, 5, 5);
            g2.setColor(color);
            g2.setFont(c.getFont().deriveFont(Font.BOLD, 9.5f));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(source.letter, x + (14 - fm.stringWidth(source.letter)) / 2, y + (14 + fm.getAscent() - fm.getDescent()) / 2);
            g2.dispose();
        }
    }
}
