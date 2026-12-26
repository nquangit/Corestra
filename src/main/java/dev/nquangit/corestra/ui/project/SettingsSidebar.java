package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.ThemeChanges;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.border.TitledBorder;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Settings laid out like Burp's Settings window: a searchable list of pages, grouped by where they are saved,
 * beside the selected page.
 */
public final class SettingsSidebar extends JPanel {
    private record Page(String group, String name, JComponent content) { }
    /** A list row: a group header (not selectable) or a page. */
    private record Row(String group, Page page) {
        boolean header() { return page == null; }
        @Override public String toString() { return header() ? group : page.name(); }
    }

    private final Map<String, Page> pages = new LinkedHashMap<>();
    private final DefaultListModel<Row> rows = new DefaultListModel<>();
    private final JList<Row> list = EmptyHint.list(rows, "No page has this");
    private final FilterField search = new FilterField("Search settings", this, this::filter);
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cards = new JPanel(cardLayout);
    private String selected;
    private boolean rebuilding;

    public SettingsSidebar() {
        super(new BorderLayout());
        search.setToolTipText("Search settings: page names and the labels on each page");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean focus) {
                Row row = (Row) value;
                JLabel label = (JLabel) super.getListCellRendererComponent(l, value, index, isSelected && !row.header(), focus && !row.header());
                if (row.header()) {
                    label.setText(row.group());
                    label.setForeground(UiPalette.muted());
                    label.setBorder(BorderFactory.createEmptyBorder(index == 0 ? 2 : 10, 6, 2, 6));
                } else {
                    label.setBorder(BorderFactory.createEmptyBorder(3, 16, 3, 6));
                }
                return label;
            }
        });
        list.addListSelectionListener(event -> {
            if (rebuilding || event.getValueIsAdjusting()) return;
            Row row = list.getSelectedValue();
            if (row == null) return;
            if (row.header()) { selectVisible(selected); return; } // headers are labels, not pages
            show(row.page().name());
        });

        JPanel nav = new JPanel(new BorderLayout(0, 6));
        nav.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 0));
        nav.add(search, BorderLayout.NORTH);
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setPreferredSize(new Dimension(200, 10));
        nav.add(listScroll, BorderLayout.CENTER);
        add(nav, BorderLayout.WEST);
        cards.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        add(cards, BorderLayout.CENTER);
    }

    /**
     * Adds a page under {@code group}. {@code fill} pages (tables, the note area) take the whole height; others sit
     * at the top and scroll when the window is short.
     */
    public void addPage(String group, String name, String description, JComponent content, boolean fill) {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(content, "content");
        if (pages.containsKey(Objects.requireNonNull(name, "name"))) throw new IllegalArgumentException("Duplicate page " + name);
        JPanel page = new JPanel(new BorderLayout(0, 8));
        JPanel title = new JPanel(new BorderLayout(0, 2));
        JLabel heading = new JLabel(name);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, heading.getFont().getSize2D() + 2f));
        title.add(heading, BorderLayout.NORTH);
        if (description != null && !description.isBlank()) {
            JLabel note = new JLabel(description);
            ThemeChanges.foreground(note, UiPalette::muted);
            title.add(note, BorderLayout.SOUTH);
        }
        page.add(title, BorderLayout.NORTH);
        if (fill) {
            page.add(content, BorderLayout.CENTER);
            cards.add(page, name);
        } else {
            JPanel top = new JPanel(new BorderLayout());
            top.add(content, BorderLayout.NORTH);
            page.add(top, BorderLayout.CENTER);
            JScrollPane scroll = new JScrollPane(page);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            cards.add(scroll, name);
        }
        pages.put(name, new Page(group, name, content));
        filter(search.getText());
        if (selected == null) show(name);
    }

    /** Shows page {@code name}. */
    public void show(String name) {
        if (!pages.containsKey(name)) return;
        selected = name;
        cardLayout.show(cards, name);
        selectVisible(name);
    }

    /** Every page name in insertion order. */
    public List<String> pageNames() {
        return List.copyOf(pages.keySet());
    }

    /** The page shown now. */
    public String selectedPage() {
        return selected;
    }

    /** Page names the list shows now, in order (headers excluded). */
    List<String> visiblePages() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) if (!rows.get(i).header()) names.add(rows.get(i).page().name());
        return names;
    }

    /** Keeps pages whose name or labels contain every word of {@code text}; shows the first match if needed. */
    void filter(String text) {
        List<String> words = new ArrayList<>();
        for (String word : text.toLowerCase(Locale.ROOT).split("\\s+")) if (!word.isBlank()) words.add(word);
        rebuilding = true;
        try {
            rows.clear();
            String group = null;
            for (Page page : pages.values()) {
                if (!words.isEmpty()) {
                    String haystack = (page.name() + "\n" + searchableText(page.content())).toLowerCase(Locale.ROOT);
                    if (!words.stream().allMatch(haystack::contains)) continue;
                }
                if (!page.group().equals(group)) { group = page.group(); rows.addElement(new Row(group, null)); }
                rows.addElement(new Row(group, page));
            }
        } finally {
            rebuilding = false;
        }
        List<String> visible = visiblePages();
        if (!visible.isEmpty() && !visible.contains(selected)) show(visible.getFirst());
        else selectVisible(selected);
    }

    private void selectVisible(String name) {
        rebuilding = true;
        try {
            list.clearSelection();
            for (int i = 0; i < rows.size(); i++) {
                if (!rows.get(i).header() && rows.get(i).page().name().equals(name)) { list.setSelectedIndex(i); break; }
            }
        } finally {
            rebuilding = false;
        }
    }

    /** Text a user could search for on a page: labels, buttons, titled borders and table cells. */
    static String searchableText(Component component) {
        StringBuilder text = new StringBuilder();
        collect(component, text);
        return text.toString();
    }

    private static void collect(Component component, StringBuilder text) {
        if (component instanceof JLabel label && label.getText() != null) text.append(label.getText()).append('\n');
        if (component instanceof AbstractButton button && button.getText() != null) text.append(button.getText()).append('\n');
        if (component instanceof JComponent c && c.getBorder() instanceof TitledBorder border) text.append(border.getTitle()).append('\n');
        if (component instanceof JTable table) {
            for (int row = 0; row < table.getModel().getRowCount(); row++) {
                for (int column = 0; column < table.getModel().getColumnCount(); column++) {
                    Object value = table.getModel().getValueAt(row, column);
                    if (value instanceof String s) text.append(s).append('\n');
                }
            }
        }
        if (component instanceof dev.nquangit.corestra.ui.component.WrappedText wrapped) text.append(wrapped.getText()).append('\n');
        if (component instanceof Container container) for (Component child : container.getComponents()) collect(child, text);
    }
}
