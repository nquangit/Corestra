package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A narrow vertical strip of view icons (VS Code activity-bar style) at the right edge of Corestra, outside its
 * {@link OverlayHost} so no drawer ever covers it.
 *
 * <ul>
 *   <li>Very top: a search button that opens the command palette ({@link #setPaletteAction}).</li>
 *   <li>Global views ({@link #addView(String, Icon, String, JComponent)}) in fixed sections ({@link #arrange}): they
 *       keep their place whichever tab is selected; their drawers are {@link Drawer.Spec#global global}.</li>
 *   <li>Views of the selected root tab ({@link #addView(String, Icon, String, JComponent, Component,
 *       Component)} with a tab), shown only while that tab is selected.</li>
 *   <li>A temporary item for a stashed drawer that was not opened from the rail (e.g. Flow settings);
 *       a click brings it back, it disappears once that drawer is back or closed.</li>
 *   <li>Very bottom: a button that chooses when names are shown ({@link Labels}).</li>
 * </ul>
 *
 * <p>Names slide out to the left of the icons, which never move: a row that shifted under the pointer while the rail
 * opens on hover would make the click land on another view.</p>
 *
 * <p>Clicking an icon opens its view in a {@link Drawer}; clicking the icon of the view on screen (or Esc) hides
 * (stashes) it, and clicking a stashed one (outlined) brings it back. The same component instance is moved into each
 * new drawer, so a view keeps its state. A dot marks news in a view that is not on screen. Pinned state and width are
 * remembered per view. A small neutral pill with a number ({@link #setCount}) says how much a view holds (e.g. rules).</p>
 *
 * <p>Look: Burp's panel colour a shade darker with a separator on its left; every icon sits on a grey tile, the view on
 * screen on a Burp-orange tile with a white glyph; a stashed one gets an accent
 * outline; news = amber dot bottom-right, a lasting alert = amber disc with "!" there, count = pill top-right.</p>
 */
public final class ViewRail extends JPanel {
    /** Width of the rail in pixels. */
    public static final int WIDTH = 36;
    /** Height of a section's heading; the same gap holds a line while names are hidden, so rows keep their place. */
    private static final int HEADING = 22;
    private static final int MAX_WAITING_NAME = 240;
    /** Hover: how long the pointer rests on the rail before it opens, and stays away before it closes. */
    private static final int TICK_MS = 50, OPEN_TICKS = 5, CLOSE_TICKS = 6;
    static final String LABELS_PREF = "corestra.rail.labels";
    /** Component name of the button that chooses when names are shown. */
    static final String LABELS_ITEM = "rail.labels";
    /** Component name of the temporary item for a stashed drawer not opened from the rail. */
    static final String STASHED_ITEM = "rail.stashedDrawer";
    /** Component name of the command palette button. */
    static final String PALETTE_ITEM = "rail.palette";

    private final OverlayHost host;
    private final JTabbedPane tabs;
    private final Map<String, Item> items = new LinkedHashMap<>();
    /** Temporary items, one per stashed drawer not opened from the rail (reused between layouts). */
    private final List<Item> stashedItems = new ArrayList<>();
    private Item paletteItem;
    private final Item labelsItem;
    private Labels labels = Labels.HOVER;
    private java.util.function.BiConsumer<String, String> preferenceWriter = (key, value) -> { };
    /** Hover mode: names are out, over the content. */
    private boolean hoverOpen;
    /** A click on the bare icons: the user knows the icon, so names stay in until the pointer has left. */
    private boolean clickedClosed;
    private int insideTicks, outsideTicks;
    private final javax.swing.Timer hoverTimer = new javax.swing.Timer(TICK_MS, e -> hoverTick(pointerInside()));
    /** Global views by section, in order; names resolved at layout time (views install later). */
    private final List<Map.Entry<String, List<String>>> sections = new ArrayList<>();
    /** Section headings by y, computed by doLayout; painted as text, or as a line while names are hidden. */
    private final List<Map.Entry<Integer, String>> headings = new ArrayList<>();

    /** A rail for drawers in {@code host} over the root {@code tabs}. */
    public ViewRail(OverlayHost host, JTabbedPane tabs) {
        this.host = Objects.requireNonNull(host, "host");
        this.tabs = Objects.requireNonNull(tabs, "tabs");
        setLayout(null); // fixed slots, laid out in doLayout (no layout manager or theme can shrink them)
        setOpaque(true);
        setName("viewRail");
        tabs.addChangeListener(e -> relayout());
        host.addDrawerListener(this::relayout);
        labelsItem = new Item(null, Icon.LABELS, "View names: hidden, on hover or always shown", null, null, null);
        labelsItem.label = "View names";
        labelsItem.action = () -> labelsMenu().show(labelsItem, 0, 0);
        labelsItem.setName(LABELS_ITEM);
        add(labelsItem);
        addMouseListener(new MouseAdapter() { // also keeps the pointer from reaching the content under the open rail
            @Override public void mouseEntered(MouseEvent e) { pointerEntered(e); }
        });
    }

    /** When the views' names are shown next to their icons. */
    public enum Labels {
        NEVER("Icons only"), HOVER("Show names on hover"), ALWAYS("Always show names");

        final String text;

        Labels(String text) { this.text = text; }
    }

    /** Shows names per {@code labels}; ALWAYS takes room from the content, HOVER opens over it. */
    public void setLabels(Labels labels) {
        this.labels = Objects.requireNonNull(labels, "labels");
        hoverOpen = false;
        clickedClosed = false;
        resized();
    }

    public Labels labels() {
        return labels;
    }

    /** Reads and then keeps the choice of names in user preferences (bootstrap: Burp preferences). */
    public void usePreferences(java.util.function.Function<String, String> reader,
                               java.util.function.BiConsumer<String, String> writer) {
        String stored = reader.apply(LABELS_PREF);
        for (Labels choice : Labels.values()) if (choice.name().equals(stored)) setLabels(choice);
        preferenceWriter = Objects.requireNonNull(writer, "writer");
    }

    private javax.swing.JPopupMenu labelsMenu() {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        for (Labels choice : Labels.values()) {
            javax.swing.JMenuItem item = new javax.swing.JRadioButtonMenuItem(choice.text, choice == labels);
            item.addActionListener(e -> {
                setLabels(choice);
                preferenceWriter.accept(LABELS_PREF, choice.name());
            });
            entries.add(new MenuGroup.Entry(MenuGroup.EDIT, item));
        }
        return MenuGroup.popup(entries);
    }

    /** Names are on screen now. */
    private boolean labelled() {
        return labels == Labels.ALWAYS || hoverOpen;
    }

    /** Hover mode, names out: the rail covers part of the content instead of taking room from it. */
    public boolean overlaying() {
        return hoverOpen;
    }

    /** Called by the parent after its own layout (which gives the rail its icon width): widens an open rail leftwards. */
    public void placeOverlay() {
        if (hoverOpen) setBounds(getX() + getWidth() - labelledWidth(), getY(), labelledWidth(), getHeight());
    }

    private void resized() {
        if (getParent() != null) getParent().repaint();
        relayout();
    }

    private void pointerEntered(MouseEvent e) {
        boolean dragging = (e.getModifiersEx() & (MouseEvent.BUTTON1_DOWN_MASK | MouseEvent.BUTTON2_DOWN_MASK
                | MouseEvent.BUTTON3_DOWN_MASK)) != 0;
        if (!dragging) watchPointer();
    }

    private void watchPointer() {
        if (labels == Labels.HOVER && !hoverTimer.isRunning()) {
            insideTicks = 0;
            hoverTimer.start();
        }
    }

    /** Polled, not mouseExited: the pointer may leave over a child, a menu or another window without telling the rail. */
    private boolean pointerInside() {
        java.awt.PointerInfo pointer = isShowing() ? java.awt.MouseInfo.getPointerInfo() : null;
        if (pointer == null) return false;
        java.awt.Point point = pointer.getLocation();
        SwingUtilities.convertPointFromScreen(point, this);
        return contains(point);
    }

    /** The rail is following the pointer, so it will notice it leaving. */
    boolean watchingPointer() {
        return hoverTimer.isRunning();
    }

    /** One step of the hover timer. */
    void hoverTick(boolean inside) {
        if (labels != Labels.HOVER) {
            hoverTimer.stop();
            return;
        }
        if (inside) {
            outsideTicks = 0;
            if (!hoverOpen && !clickedClosed && ++insideTicks >= OPEN_TICKS) {
                hoverOpen = true;
                resized();
            }
            return;
        }
        insideTicks = 0;
        clickedClosed = false;
        if (!hoverOpen) {
            hoverTimer.stop();
        } else if (++outsideTicks >= CLOSE_TICKS) {
            hoverOpen = false;
            hoverTimer.stop();
            resized();
        }
    }

    @Override
    public void removeNotify() { // extension unloaded or tab detached: no timer left behind
        hoverTimer.stop();
        hoverOpen = false;
        super.removeNotify();
    }

    /** Puts the named global views in a section under {@code heading} (shown with labels), in this order. */
    public void arrange(String heading, String... names) {
        sections.add(Map.entry(heading, List.of(names)));
        relayout();
    }

    /** Painted icons (no font glyphs: Burp's fonts lack most symbols). {@link #DRAWER} = a hidden drawer. */
    public enum Icon { COMPARE, BRANCH, EYE, PULSE, LOG, RETRY, DRAWER, TARGET, TRIGGER, SESSION, SEARCH, CHECKLIST, SHADOW, LABELS }

    /** A search button at the very top that runs {@code open} (the command palette); its tooltip names {@code key}. */
    public void setPaletteAction(Runnable open, HotkeyAction key) {
        if (paletteItem != null) remove(paletteItem);
        paletteItem = new Item(null, Icon.SEARCH, "Command palette: go to a tab, flow, profile or settings page, or run an action",
                null, null, null);
        paletteItem.action = Objects.requireNonNull(open, "open");
        paletteItem.hotkey = key;
        paletteItem.setName(PALETTE_ITEM);
        paletteItem.label = "Search";
        add(paletteItem);
        relayout();
    }

    /** A click on a rail item (for tests). */
    void click(Component item) {
        if (item instanceof Item i) i.click();
    }

    /** Adds a global view (shown over any root tab, bottom group). */
    public void addView(String name, Icon icon, String title, JComponent view) {
        addView(name, icon, title, view, null, null);
    }

    /**
     * Adds a view: {@code icon} is painted, {@code title} is the drawer title and tooltip. {@code tab} = the root
     * tab it belongs to (its icon shows only while that tab is selected; null = global); unpinned it floats over
     * {@code region} (null = the whole tab).
     */
    public void addView(String name, Icon icon, String title, JComponent view, Component tab, Component region) {
        if (items.containsKey(Objects.requireNonNull(name, "name"))) throw new IllegalArgumentException("Duplicate rail view: " + name); // names key prefs and lookups
        Item item = new Item(name, icon, title, view, tab, region);
        items.put(name, item);
        add(item);
        relayout();
    }

    /** The name shown next to the icon when it differs from the view's (unique) name. */
    public void setLabel(String name, String label) {
        Item item = items.get(name);
        if (item != null) item.label = Objects.requireNonNull(label, "label");
    }

    /** Shows {@code action}'s key in the view's tooltip (the caller binds the key itself). */
    public void setHotkey(String name, HotkeyAction action) {
        Item item = items.get(name);
        if (item != null) item.hotkey = action;
    }

    /** Opens (or brings back) a view by name; returns it, or null when there is none. */
    public JComponent show(String name) {
        Item item = items.get(name);
        if (item == null) return null;
        if (!shown(item)) toggle(item);
        return item.view;
    }

    /**
     * Hands a view to a caller that shows it in its own window: its drawer closes (the view keeps its state, also an
     * unsaved edit) and until {@link #giveBack} its icon runs {@code focus} instead of opening a drawer.
     */
    public JComponent lend(String name, Runnable focus) {
        Item item = items.get(name);
        if (item == null) return null;
        Drawer.Live live = item.live();
        if (live != null) host.forceClose(live);
        item.elsewhere = Objects.requireNonNull(focus, "focus");
        host.refreshIfStale(item.view); // off screen during a theme switch, as a drawer's content is
        relayout();
        return item.view;
    }

    /** Ends {@link #lend}: the icon opens the view's drawer again. */
    public void giveBack(String name) {
        Item item = items.get(name);
        if (item != null) item.elsewhere = null;
    }

    /** The name shown for a view ({@link #setLabel}). */
    public String label(String name) {
        Item item = items.get(name);
        return item == null ? name : item.label;
    }

    /** Opens the view, or hides it when it is on screen (the rail click). Unknown names are ignored. */
    public void toggle(String name) {
        Item item = items.get(name);
        if (item != null) toggle(item);
    }

    /** Marks news in a view (ignored while that view is on screen). */
    public void setNews(String name, boolean news) {
        setNews(name, news ? "" : null);
    }

    /** Marks news in a view with a note for its tooltip (e.g. "3 new errors/warnings"); null = no news. */
    public void setNews(String name, String note) {
        Item item = items.get(name);
        if (item == null) return;
        item.news = note != null && !shown(item);
        item.newsNote = note == null ? "" : note.strip();
        item.repaint();
    }

    /** A lasting warning on a view's icon (dot + tooltip note), kept while the view is open, e.g. "paused"; null = none. */
    public void setAlert(String name, String note) {
        Item item = items.get(name);
        if (item == null) return;
        item.alert = note == null || note.isBlank() ? null : note.strip();
        item.repaint();
    }

    /** The alert note of a view, or null without one. */
    String alert(String name) {
        Item item = items.get(name);
        return item == null ? null : item.alert;
    }

    /** Number badge on a view's icon (e.g. its rule count); 0 or less = none, above 9 = "9+". */
    public void setCount(String name, int count) {
        Item item = items.get(name);
        if (item == null || item.count == count) return;
        item.count = count;
        item.repaint();
    }

    /** The badge text of a view ("3", "9+"), or null without one. */
    String countText(String name) {
        Item item = items.get(name);
        return item == null ? null : countLabel(item.count);
    }

    static String countLabel(int count) {
        return count <= 0 ? null : count > 9 ? "9+" : Integer.toString(count);
    }

    /** {@code true} while this view's drawer is open and not stashed. */
    public boolean shown(String name) {
        Item item = items.get(name);
        return item != null && shown(item);
    }

    private boolean shown(Item item) {
        Drawer.Live live = item.live();
        return live != null && !live.stashed && live == host.shownDrawer();
    }

    /** Hidden → open (or bring back); on screen → hide: stashed when it has unsaved edits, otherwise closed. */
    private void toggle(Item item) {
        if (item.elsewhere != null) {
            item.elsewhere.run();
            return;
        }
        Drawer.Live live = item.live();
        if (live != null && shown(item)) {
            host.dismiss(live);
        } else if (live != null) {
            host.reveal(live);
        } else {
            boolean global = item.tab == null;
            Drawer.open(host, new Drawer.Spec(item.title).body(item.view).region(item.region)
                    .global(global).escapeStashes(true).key(item.key())
                    .width(global ? 0.55 : 0.6, 360, global ? 1300 : 1100)
                    .footerText("Drag the left edge to resize · Esc or a click outside closes (unless pinned)")
                    .onStateChange(this::stateChanged)
                    .onClosed(this::relayout));
        }
        if (shown(item)) item.news = false;
        relayout();
    }

    private void stateChanged() {
        for (Item item : items.values()) if (shown(item)) item.news = false;
        repaint();
    }

    private void relayout() {
        revalidate();
        repaint();
    }

    @Override
    public void doLayout() {
        int size = WIDTH - 4, width = getWidth() - 4, y = 4;
        headings.clear();
        if (paletteItem != null) {
            paletteItem.setBounds(2, y, width, size);
            y += size;
        }
        // Global views first, in fixed sections: they keep their place whichever tab is selected.
        List<Item> placed = new ArrayList<>();
        List<Map.Entry<String, List<Item>>> groups = new ArrayList<>();
        for (Map.Entry<String, List<String>> section : sections) {
            List<Item> members = new ArrayList<>();
            for (String name : section.getValue()) {
                Item item = items.get(name);
                if (item != null && item.tab == null) { members.add(item); placed.add(item); }
            }
            groups.add(Map.entry(section.getKey(), members));
        }
        List<Item> rest = new ArrayList<>();
        for (Item item : items.values()) if (item.tab == null && !placed.contains(item)) rest.add(item);
        groups.add(Map.entry("More", rest));
        List<Item> tabItems = new ArrayList<>();
        for (Item item : items.values()) {
            if (item.tab == null) continue;
            boolean visible = item.tab == tabs.getSelectedComponent();
            item.setVisible(visible);
            if (visible) tabItems.add(item);
        }
        int selected = tabs.getSelectedIndex();
        groups.add(Map.entry(selected < 0 ? "This tab" : tabs.getTitleAt(selected), tabItems));
        for (Map.Entry<String, List<Item>> group : groups) {
            if (group.getValue().isEmpty()) continue;
            headings.add(Map.entry(y, group.getKey()));
            y += HEADING;
            for (Item item : group.getValue()) {
                item.setBounds(2, y, width, size);
                y += size + 2;
            }
        }
        List<Drawer.Live> stashes = waiting();
        while (stashedItems.size() < stashes.size()) {
            Item item = new Item(null, Icon.DRAWER, "", null, null, null);
            stashedItems.add(item);
            add(item);
        }
        if (!stashes.isEmpty()) {
            headings.add(Map.entry(y, "Waiting"));
            y += HEADING;
        }
        for (int i = 0; i < stashedItems.size(); i++) {
            Item item = stashedItems.get(i);
            item.stash = i < stashes.size() ? stashes.get(i) : null;
            item.title = item.stash == null ? "" : item.stash.spec.title();
            item.label = item.title;
            item.setVisible(item.stash != null);
            if (item.stash != null) { item.setBounds(2, y, width, size); y += size + 2; }
        }
        labelsItem.setBounds(2, Math.max(y, getHeight() - 4 - size), width, size);
    }

    /** Stashed drawers that were not opened from the rail: each gets a temporary item. */
    private List<Drawer.Live> waiting() {
        List<Drawer.Live> stashes = new ArrayList<>();
        for (Drawer.Live live : host.stashes()) {
            String key = live.spec.key();
            if (key == null || !key.startsWith(KEY_PREFIX) || !items.containsKey(key.substring(KEY_PREFIX.length()))) stashes.add(live);
        }
        return stashes;
    }

    /** Titles of the temporary items on screen (stashed drawers not opened from the rail). */
    List<String> stashedItemTitles() {
        doLayout();
        return stashedItems.stream().filter(Item::isVisible).map(item -> item.title).toList();
    }

    private static final String KEY_PREFIX = "rail.";

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(labels == Labels.ALWAYS ? labelledWidth() : WIDTH, 24 + (items.size() + 6) * (WIDTH - 2));
    }

    /**
     * Fits the longest name in the current font, whichever tab is selected (so the width does not jump), and a waiting
     * drawer's title: it ends with the record's name, the part that tells two of them apart.
     */
    private int labelledWidth() {
        java.awt.FontMetrics names = getFontMetrics(nameFont()), titles = getFontMetrics(headingFont());
        int widest = names.stringWidth(labelsItem.label);
        for (Item item : items.values()) widest = Math.max(widest, names.stringWidth(item.label));
        for (Drawer.Live live : waiting()) {
            widest = Math.max(widest, Math.min(MAX_WAITING_NAME, names.stringWidth(live.spec.title())));
        }
        for (Map.Entry<String, List<String>> section : sections) widest = Math.max(widest, titles.stringWidth(headingText(section.getKey())));
        for (Item item : items.values()) {
            int tab = item.tab == null ? -1 : tabs.indexOfComponent(item.tab);
            if (tab >= 0) widest = Math.max(widest, titles.stringWidth(headingText(tabs.getTitleAt(tab))));
        }
        return WIDTH + widest + 22;
    }

    /** As the category titles in a drawer's list: small capitals, then a line. */
    private static String headingText(String heading) {
        return heading.toUpperCase(java.util.Locale.ROOT);
    }

    java.awt.Font nameFont() {
        java.awt.Font label = javax.swing.UIManager.getFont("Label.font");
        return (label == null ? getFont() : label).deriveFont(java.awt.Font.PLAIN);
    }

    java.awt.Font headingFont() {
        return nameFont().deriveFont(Math.max(9f, nameFont().getSize2D() - 2f));
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(WIDTH, 0);
    }

    @Override
    protected void paintComponent(Graphics g) {
        g.setColor(KitColors.rail());
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setColor(KitColors.railEdge());
        g.fillRect(0, 0, 1, getHeight());
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(headingFont());
        java.awt.FontMetrics fm = g2.getFontMetrics();
        for (Map.Entry<Integer, String> heading : headings) {
            int left = 10, middle = heading.getKey() + HEADING / 2;
            if (labelled()) { // title on the left, away from the names on the right
                String title = headingText(heading.getValue());
                g2.setColor(KitColors.railHeading());
                g2.drawString(title, left, middle + fm.getAscent() / 2 - 1);
                left += fm.stringWidth(title) + 8;
            }
            g2.setColor(KitColors.railRule());
            g2.fillRect(left, middle, getWidth() - 9 - left, 1);
        }
        g2.dispose();
    }

    /** One icon button: glyph, selection fill + bar while shown, outline while stashed, count pill, news dot. */
    private final class Item extends JComponent implements javax.swing.SwingConstants {
        final String name;
        final Icon icon;
        final JComponent view;
        final Component tab, region;
        String title;
        String label;
        String newsNote = "";
        String alert;
        HotkeyAction hotkey;
        int count;
        boolean news, hover;
        /** For a temporary item: the stashed drawer it brings back. */
        Drawer.Live stash;
        /** For the palette button: what a click runs. */
        Runnable action;
        /** Set while the view is lent to another window: brings that window to front. */
        Runnable elsewhere;

        Item(String name, Icon icon, String title, JComponent view, Component tab, Component region) {
            this.tab = tab;
            this.region = region;
            this.name = name;
            this.icon = icon;
            this.title = title;
            this.label = name == null ? title : name;
            this.view = view;
            setToolTipText(title);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setName(name == null ? STASHED_ITEM : "rail." + name);
            addMouseListener(new MouseAdapter() {
                @Override public void mouseReleased(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e) && contains(e.getPoint())) click();
                }

                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); pointerEntered(e); }

                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        void click() {
            clickedClosed = !hoverOpen;
            watchPointer(); // to clear it once the pointer leaves, also when it came in with a button down
            if (action != null) {
                action.run();
            } else if (name == null) {
                if (stash != null) host.reveal(stash);
            } else {
                toggle(this);
            }
        }

        String key() {
            return KEY_PREFIX + name;
        }

        /** This view's drawer held by the host (shown or stashed), or null. */
        Drawer.Live live() {
            return name == null ? stash : host.byKey(key());
        }

        boolean open() {
            return live() != null;
        }

        boolean isStashed() {
            Drawer.Live live = live();
            return live != null && live.stashed;
        }

        @Override
        public String getToolTipText() {
            if (action != null) return Tooltips.text(title + (hotkey == null ? "" : Hotkeys.hint(hotkey)));
            if (name == null) return Tooltips.text("Bring back " + title + Hotkeys.hint(HotkeyAction.DRAWER_STASH));
            String state = elsewhere != null ? " — in the detail window" : !open() ? "" : isStashed() ? " — unsaved edits, click to bring back" : " — click to hide";
            String note = (alert == null ? "" : " — " + alert) + (news && !newsNote.isEmpty() ? " — " + newsNote : "");
            return Tooltips.text(title + note + (hotkey == null ? "" : Hotkeys.hint(hotkey)) + state);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = ViewRail.WIDTH - 4, h = getHeight(), names = getWidth() - w; // the icon keeps the right end of the row; Component has a WIDTH too
            boolean selected = open() && !isStashed();
            // Every icon sits on a tile (reads as a button at rest); the open view's tile is Burp orange. With names the
            // tile spans the whole row once it means something (hover, open), so name and icon read as one button.
            boolean wholeRow = names > 0 && (selected || hover || isStashed());
            int left = wholeRow ? 3 : names + 3;
            g2.setColor(selected ? KitColors.railSelected() : hover ? KitColors.railHover() : KitColors.railTile());
            g2.fillRoundRect(left, 2, getWidth() - 3 - left, h - 4, 7, 7);
            if (isStashed()) {
                g2.setColor(UiPalette.accent());
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRoundRect(left, 2, getWidth() - 4 - left, h - 5, 7, 7);
            }
            if (names > 0) {
                java.awt.FontMetrics fm = getFontMetrics(nameFont());
                java.awt.Rectangle text = new java.awt.Rectangle();
                String shown = SwingUtilities.layoutCompoundLabel(this, fm, label, null, CENTER, RIGHT, CENTER, RIGHT,
                        new java.awt.Rectangle(8, 0, names - 12, h), new java.awt.Rectangle(), text, 0);
                g2.setFont(nameFont());
                g2.setColor(selected ? UiPalette.onAccent() : hover ? UiPalette.text() : KitColors.railName());
                javax.swing.plaf.basic.BasicGraphicsUtils.drawString(this, g2, shown, text.x, text.y + fm.getAscent());
                g2.translate(names, 0); // icon and badges draw in their own box
            }
            g2.setColor(selected ? UiPalette.onAccent() : KitColors.railGlyph());
            int box = 18, ox = (w - box) / 2, oy = (h - box) / 2;
            java.awt.geom.AffineTransform base = g2.getTransform();
            g2.translate(ox, oy);
            g2.scale(box / 16.0, box / 16.0); // glyphs are drawn in a 16x16 box
            g2.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); // ~1.9 px once scaled
            switch (icon) {
                case COMPARE -> { // two opposite arrows
                    g2.drawLine(2, 5, 14, 5); g2.drawLine(10, 1, 14, 5); g2.drawLine(10, 9, 14, 5);
                    g2.drawLine(2, 11, 14, 11); g2.drawLine(6, 7, 2, 11); g2.drawLine(6, 15, 2, 11);
                }
                case BRANCH -> { // if/then fork
                    g2.drawLine(4, 2, 4, 14); g2.drawOval(2, 0, 4, 4); g2.drawOval(2, 12, 4, 4);
                    g2.drawOval(10, 2, 4, 4); g2.draw(new java.awt.geom.QuadCurve2D.Float(4, 12, 12, 12, 12, 6));
                }
                case EYE -> {
                    g2.drawArc(0, 3, 16, 12, 20, 140); g2.drawArc(0, 1, 16, 12, 200, 140);
                    g2.fillOval(5, 5, 6, 6);
                }
                case PULSE -> g2.drawPolyline(new int[] {0, 4, 6, 9, 11, 16}, new int[] {9, 9, 3, 14, 8, 8}, 6);
                case LOG -> { // lines of text
                    g2.drawLine(1, 3, 15, 3); g2.drawLine(1, 8, 11, 8); g2.drawLine(1, 13, 14, 13);
                }
                case RETRY -> { // circular arrow
                    g2.drawArc(2, 2, 12, 12, 60, 280);
                    g2.drawLine(11, 1, 12, 4); g2.drawLine(12, 4, 9, 5);
                }
                case TARGET -> { // crosshair
                    g2.drawOval(2, 2, 12, 12); g2.fillOval(7, 7, 2, 2);
                    g2.drawLine(8, 0, 8, 4); g2.drawLine(8, 12, 8, 16); g2.drawLine(0, 8, 4, 8); g2.drawLine(12, 8, 16, 8);
                }
                case TRIGGER -> // lightning bolt
                    g2.drawPolygon(new int[] {9, 3, 8, 6, 13, 8}, new int[] {1, 9, 9, 15, 6, 6}, 6);
                case SESSION -> { // a key
                    g2.drawOval(1, 1, 7, 7);
                    g2.drawLine(7, 7, 14, 14); g2.drawLine(11, 11, 13, 9); g2.drawLine(13, 13, 15, 11);
                }
                case SEARCH -> { // magnifier
                    g2.drawOval(1, 1, 10, 10); g2.drawLine(10, 10, 15, 15);
                }
                case SHADOW -> { // a person with an offset outline behind it (a replay as someone else)
                    g2.drawOval(1, 1, 6, 6); g2.drawArc(-1, 8, 10, 12, 0, 180);
                    g2.fillOval(8, 3, 6, 6); g2.fillArc(6, 10, 10, 12, 0, 180);
                }
                case CHECKLIST -> { // ticked lines
                    g2.drawPolyline(new int[] {1, 3, 6}, new int[] {3, 5, 1}, 3); g2.drawLine(9, 3, 15, 3);
                    g2.drawPolyline(new int[] {1, 3, 6}, new int[] {9, 11, 7}, 3); g2.drawLine(9, 9, 15, 9);
                    g2.drawLine(9, 15, 15, 15); g2.drawOval(2, 13, 3, 3);
                }
                case LABELS -> { // a sidebar with names, like Burp's own sidebar button
                    g2.drawRoundRect(1, 2, 14, 12, 3, 3); g2.drawLine(11, 2, 11, 14);
                    g2.drawLine(4, 6, 8, 6); g2.drawLine(4, 10, 8, 10);
                }
                case DRAWER -> { // a side panel with a "bring back" chevron
                    g2.drawRoundRect(1, 2, 14, 12, 3, 3); g2.drawLine(10, 2, 10, 14);
                    g2.drawLine(6, 5, 3, 8); g2.drawLine(3, 8, 6, 11);
                }
            }
            g2.setTransform(base);
            if (alert != null) { // a lasting state: disc with "!", ringed in the rail colour
                g2.setColor(KitColors.rail());
                g2.fillOval(w - 14, h - 14, 14, 14);
                g2.setColor(UiPalette.Tone.WARN.foreground());
                g2.fillOval(w - 13, h - 13, 12, 12);
                g2.setColor(KitColors.rail());
                g2.fillRect(w - 8, h - 11, 2, 5);
                g2.fillRect(w - 8, h - 5, 2, 2);
            } else if (news) { // bottom-right dot
                g2.setColor(KitColors.rail());
                g2.fillOval(w - 11, h - 11, 10, 10);
                g2.setColor(UiPalette.Tone.WARN.foreground());
                g2.fillOval(w - 10, h - 10, 8, 8);
            }
            String badge = countLabel(count);
            if (badge != null) { // top-right pill, ringed in the rail colour
                g2.setFont(g2.getFont().deriveFont(java.awt.Font.BOLD, 9f));
                java.awt.FontMetrics fm = g2.getFontMetrics();
                int ph = 13, pw = Math.max(ph, fm.stringWidth(badge) + 6), px = w - pw, py = 0;
                g2.setColor(KitColors.rail());
                g2.fillRoundRect(px - 1, py, pw + 1, ph + 1, ph + 1, ph + 1);
                g2.setColor(KitColors.railCount());
                g2.fillRoundRect(px, py, pw, ph, ph, ph);
                g2.setColor(KitColors.railCountText());
                g2.drawString(badge, px + (pw - fm.stringWidth(badge)) / 2, py + (ph - fm.getHeight()) / 2 + fm.getAscent());
            }
            g2.dispose();
        }
    }
}
