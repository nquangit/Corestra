package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.AWTEvent;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import javax.swing.BorderFactory;
import javax.swing.border.Border;
import java.beans.PropertyChangeListener;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Hosts {@link Drawer}s over a content component (Corestra's root tabs) in a {@link JLayeredPane}: the content
 * fills the pane at {@link #DEFAULT_LAYER}; an open drawer and its dimming scrim sit at {@link #PALETTE_LAYER}.
 * Combo popups, menus and tooltips still appear above (they use {@link #POPUP_LAYER} or their own windows).
 *
 * <p>Rules: one drawer per host (opening another replaces it once the open one agrees to close). With
 * {@link #setTabs(JTabbedPane)} a drawer belongs to the root tab that opened it: it covers only that tab's
 * content area (the tab strip stays clickable), stays open while another tab is shown, and is visible only while
 * its tab is selected; a {@link Drawer.Spec#global global} drawer belongs to no tab and stays over whichever tab is
 * selected. Esc anywhere in the host asks the drawer to close (or hides it, {@link Drawer.Spec#escapeStashes}); an
 * unpinned drawer hides when the content underneath is pressed. A hidden (stashed) drawer is brought back with
 * {@link #restoreStashed()}: listeners added with {@link #addDrawerListener} hear every change.</p>
 *
 * <pre>{@code
 * OverlayHost host = new OverlayHost(tabs);
 * host.setTabs(tabs);
 * host.setThemeApplier(c -> { ThemeCoordinator.applyTheme(c, api); UiPolish.apply(c); });
 * }</pre>
 */
public final class OverlayHost extends JLayeredPane {
    private static final int SHADOW = 12;

    private final JComponent content;
    private final Scrim scrim = new Scrim();
    private final DrawerState<Drawer.Live> state = new DrawerState<>();
    private final PropertyChangeListener lafListener = event -> {
        if ("lookAndFeel".equals(event.getPropertyName())) SwingUtilities.invokeLater(this::applyThemeToDrawer);
    };
    private JTabbedPane tabs;
    /** Stashed drawers set aside while another one is open: at most one per {@link Drawer.Spec#key key}. */
    private final java.util.LinkedHashMap<String, Drawer.Live> parked = new java.util.LinkedHashMap<>();
    private Consumer<Component> themeApplier = UiPolish::apply;
    private final Object lookAndFeelAtStart = UIManager.getLookAndFeel();
    private Component previousFocus;
    /** Client property: a press inside a component carrying it never auto-hides the drawer (e.g. a view rail). */
    public static final String KEEP_OPEN = "corestra.drawer.keepOpen";
    private static final int PINNED_CONTENT_MIN = 320;
    private final java.util.List<Runnable> drawerListeners = new java.util.ArrayList<>();
    private final AWTEventListener outsideClick = this::outsideClick;
    private JComponent dockedTab;
    private Border dockedOriginal;
    private int dockedInset;
    private int lastWidth;

    /** Wraps {@code content}, which fills the host. */
    public OverlayHost(JComponent content) {
        this.content = Objects.requireNonNull(content, "content");
        setLayout(null);
        add(content, DEFAULT_LAYER);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "corestra.overlay.close");
        // Also when focus left the host (e.g. a clicked link was rebuilt away): only while the drawer is on screen.
        getInputMap(WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "corestra.overlay.closeShown");
        getActionMap().put("corestra.overlay.close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                escape();
            }

            /** Disabled when nothing is shown, so Esc keeps working for whatever else wants it. */
            @Override
            public boolean isEnabled() {
                return escapeCloses();
            }
        });
        getActionMap().put("corestra.overlay.closeShown", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                escape();
            }

            /** Window-wide: only while the drawer is really on screen (never steals Esc from other Burp tabs). */
            @Override
            public boolean isEnabled() {
                return escapeCloses() && isShowing();
            }
        });
        getActionMap().put("corestra.overlay.stash", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                Drawer.Live live = state.current();
                if (live != null && !live.stashed && ownerSelected(live)) stash(live);
                else restoreStashed();
            }

            /** While a drawer of the tab on screen is shown, or one waits on the rail. */
            @Override
            public boolean isEnabled() {
                Drawer.Live live = state.current();
                return isShowing() && (live != null && ownerSelected(live) || !stashes().isEmpty());
            }
        });
        HotkeyBinder.bind(this, WHEN_IN_FOCUSED_WINDOW, dev.nquangit.corestra.actions.HotkeyAction.DRAWER_STASH, "corestra.overlay.stash");
    }

    // ── Stash / pin / resize (called by Drawer) ─────────────────────────────

    void stash(Drawer.Live live) {
        if (state.current() != live || live.stashed) return;
        boolean focusInside = Drawer.insideDrawer(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner());
        live.stashed = true;
        updateVisibility();
        relayout();
        if (focusInside) {
            Component target = previousFocus;
            if (target != null && target.isShowing() && target.isFocusable()) target.requestFocusInWindow();
            else content.requestFocusInWindow();
        }
    }

    void restore(Drawer.Live live) {
        if (state.current() != live || !live.stashed) return;
        live.stashed = false;
        updateVisibility();
        layoutOverlay();
        relayout();
        if (live.panel.isVisible()) live.panel.focusFirst();
    }

    void setPinned(Drawer.Live live, boolean pinned) {
        if (state.current() != live) return;
        live.pinned = pinned;
        updateVisibility();
        relayout();
    }

    void relayout() {
        revalidate();
        repaint();
        SwingUtilities.invokeLater(this::syncDock);
    }

    /** Unpinned and shown: a mouse press on the content (outside the drawer) hides it; the press still goes through. */
    void outsideClick(AWTEvent event) {
        if (event.getID() != MouseEvent.MOUSE_PRESSED || !(event.getSource() instanceof Component source)) return;
        Drawer.Live live = state.current();
        if (live == null || live.pinned || live.stashed || !live.panel.isVisible()) return;
        if (!SwingUtilities.isDescendingFrom(source, content)) return;
        if (live.spec.isGlobal() && source == tabs) return; // switching root tabs keeps a global view on screen
        for (Component c = source; c != null; c = c.getParent()) {
            if (c instanceof JComponent j && j.getClientProperty(KEEP_OPEN) != null) return;
        }
        dismiss(live);
    }

    /** Click outside, Esc on a rail view, or its rail icon: unsaved edits → stash; otherwise close. */
    void dismiss(Drawer.Live live) {
        if (state.current() != live) return;
        live.beforeHide();
        if (live.dirty()) stash(live);
        else requestClose(live);
    }

    private boolean ownerSelected() {
        Drawer.Live live = state.current();
        return live != null && ownerSelected(live);
    }

    private boolean ownerSelected(Drawer.Live live) {
        return DrawerState.shownFor(live.owner, tabs == null ? null : tabs.getSelectedComponent());
    }

    private Component ownerTab() {
        Drawer.Live live = state.current();
        return live == null ? null : live.owner;
    }

    /**
     * Pinned and shown: the owner tab gets a right inset as wide as the drawer, so its content shrinks instead of
     * being covered. Done with a border (not bounds) so the tabbed pane's own layout never fights it.
     */
    private void syncDock() {
        Drawer.Live live = state.current();
        boolean docked = live != null && live.pinned && !live.stashed && live.panel.isVisible() && lastWidth > 0;
        JComponent target = docked && dockTab() instanceof JComponent j ? j : null;
        int inset = target == null ? 0 : lastWidth;
        if (target == dockedTab && inset == dockedInset) return;
        if (dockedTab != null) dockedTab.setBorder(dockedOriginal);
        dockedTab = target;
        dockedInset = inset;
        if (target != null) {
            dockedOriginal = target.getBorder();
            target.setBorder(BorderFactory.createCompoundBorder(dockedOriginal, BorderFactory.createEmptyBorder(0, 0, 0, inset)));
        }
    }

    /** Ties drawers to the root tab that opened them (see class doc). */
    public void setTabs(JTabbedPane tabs) {
        this.tabs = tabs;
        if (tabs != null) tabs.addChangeListener(e -> {
            Drawer.Live live = state.current();
            if (live != null && !live.stashed && !ownerSelected(live)) live.beforeHide();
            updateVisibility();
            relayout();
        });
    }

    /**
     * How drawer content is themed when it opens and when the look and feel changes. Corestra's root installs
     * the same path as tab content ({@code ThemeCoordinator.applyTheme} then {@code UiPolish.apply}); the
     * default is {@code UiPolish.apply} only.
     */
    public void setThemeApplier(Consumer<Component> themeApplier) {
        this.themeApplier = Objects.requireNonNull(themeApplier, "themeApplier");
    }

    /** {@code true} while a drawer is open (also while hidden behind another root tab). */
    public boolean isDrawerOpen() {
        return state.current() != null;
    }

    /** {@code true} while any drawer is held, shown or stashed. */
    public boolean holdsDrawers() {
        return state.current() != null || !parked.isEmpty();
    }

    /** Esc: hides a drawer whose spec says so, otherwise asks it to close. */
    private void escape() {
        Drawer.Live live = state.current();
        if (live != null && live.spec.escapeStashes()) dismiss(live);
        else if (live != null && live.dirty() && live.spec.key() != null && !live.stashed) {
            live.beforeHide();
            if (live.dirty()) stash(live);
            else closeDrawer();
        } else closeDrawer();
    }

    /** Runs {@code listener} (on the EDT) whenever the drawer opens, closes, hides, comes back or changes tab. */
    public void addDrawerListener(Runnable listener) {
        drawerListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Titles of the stashed drawers of the selected tab (and global ones), oldest first. */
    public java.util.List<String> stashedTitles() {
        return stashes().stream().map(live -> live.spec.title()).toList();
    }

    /** Stashed drawers shown on the rail now: those of the selected tab and global ones, oldest first. */
    java.util.List<Drawer.Live> stashes() {
        java.util.List<Drawer.Live> out = new java.util.ArrayList<>();
        for (Drawer.Live live : parked.values()) if (ownerSelected(live)) out.add(live);
        Drawer.Live current = state.current();
        if (current != null && current.stashed && ownerSelected(current)) out.add(current);
        return out;
    }

    /** The open drawer when it is not stashed (it may still be hidden behind another root tab), or null. */
    Drawer.Live shownDrawer() {
        Drawer.Live live = state.current();
        return live == null || live.stashed ? null : live;
    }

    /** Height of the shown drawer's footer, or 0: toasts stay above its Close button. */
    int footerHeight() {
        Drawer.Live live = shownDrawer();
        return live != null && live.panel.isVisible() ? live.panel.footerHeight() : 0;
    }

    /** The drawer held with {@code key} (shown or stashed), or null. */
    Drawer.Live byKey(String key) {
        if (key == null) return null;
        Drawer.Live current = state.current();
        if (current != null && key.equals(current.spec.key())) return current;
        return parked.get(key);
    }

    /** {@code held} has unsaved edits and {@code next} is another record of its kind: close it, or go back to it? */
    boolean confirmReplace(Drawer.Live held, Drawer.Spec next) {
        String back = "Back to \"" + ChooserPopup.clip(held.spec.title(), 40) + "\"";
        String close = "Close it and open \"" + ChooserPopup.clip(next.title(), 40) + "\"";
        if (ChooserPopup.clip(held.spec.title(), 40).equals(ChooserPopup.clip(next.title(), 40))) { // told apart only by the clipped end
            back = "Back to it";
            close = "Close it and open the new one";
        }
        Object[] options = {close, back};
        String loses = held.spec.draftQuestion() == null ? "\" has unsaved changes." : "\" is still open. " + held.spec.draftQuestion();
        int answer = MessageDialogs.showOptionDialog(this, "\"" + held.spec.title() + loses,
                held.spec.draftQuestion() == null ? "Unsaved changes" : "Still open", javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE, null,
                options, back);
        return answer == 0;
    }

    /** Brings {@code live} back when stashed (setting the open drawer aside), otherwise focuses it. */
    void reveal(Drawer.Live live) {
        if (state.current() == live) {
            if (live.stashed) restore(live);
            else if (live.panel.isVisible()) live.panel.focusFirst();
            return;
        }
        if (parked.get(live.spec.key()) != live) return;
        Drawer.Live current = state.current();
        if (current != null && !setAside(current)) return;
        parked.remove(live.spec.key());
        state.open(live, l -> true, this::detach);
        live.stashed = false;
        refreshIfStale(live.panel); // off screen while it waited: the frame missed a theme switch as its contents did
        for (Component c : live.spec.contents()) refreshIfStale(c);
        themeApplier.accept(live.panel);
        add(scrim, PALETTE_LAYER, -1);
        add(live.panel, PALETTE_LAYER, 0);
        updateVisibility();
        layoutOverlay();
        relayout();
        if (live.panel.isVisible()) live.panel.focusFirst();
    }

    /** Brings back the newest stashed drawer of the selected tab (no-op when there is none). */
    public void restoreStashed() {
        java.util.List<Drawer.Live> stashes = stashes();
        if (!stashes.isEmpty()) reveal(stashes.getLast());
    }

    /**
     * Makes room for another drawer: one with a key and unsaved edits (or already stashed) is stashed aside;
     * any other is asked to close. @return {@code false} when it refused
     */
    private boolean setAside(Drawer.Live current) {
        String key = current.spec.key();
        if (!current.stashed) current.beforeHide();
        if (key != null && (current.stashed || current.dirty())) {
            current.stashed = true;
            remove(current.panel);
            remove(scrim);
            state.forceClose(l -> { });
            parked.put(key, current);
            syncDock();
            revalidate();
            repaint();
            fireDrawerChanged();
            return true;
        }
        return state.requestClose(Drawer.Live::mayClose, this::detach);
    }

    /** {@code width} limited to what the last layout could show (a drag past the edge is saved as what fit). */
    int clampedWidth(int width) {
        return lastWidth > 0 ? Math.min(width, lastWidth) : width;
    }

    private void fireDrawerChanged() {
        for (Runnable listener : java.util.List.copyOf(drawerListeners)) listener.run();
    }

    /** Asks the open drawer to close. @return {@code true} when none is open afterwards */
    public boolean closeDrawer() {
        Drawer.Live live = state.current();
        return live == null || requestClose(live);
    }

    /**
     * Closes every drawer, shown or stashed, without asking (extension unload: no dialogs, nothing left running).
     * Their {@link Drawer.Spec#onClosed} callbacks run, so timers they own stop.
     */
    public void disposeAll() {
        for (Drawer.Live live : java.util.List.copyOf(parked.values())) dropParked(live);
        Drawer.Live current = state.current();
        if (current != null) forceClose(current);
    }

    // ── Drawer lifecycle (called by Drawer) ─────────────────────────────────

    boolean show(Drawer.Live live, Component anchor) {
        Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        Component owner = ownerOf(anchor);
        Drawer.Live current = state.current();
        if (current != null && !setAside(current)) return false;
        state.open(live, l -> true, this::detach);
        if (!Drawer.insideDrawer(focus) || previousFocus == null) previousFocus = focus;
        live.owner = live.spec.isGlobal() ? null : owner;
        // Themed and laid out at full width before it is added: the first frame is the finished drawer (no slide-in,
        // which used to show only its shadow strip next to the rail until the EDT got round to the next timer tick).
        for (Component c : live.spec.contents()) refreshIfStale(c);
        themeApplier.accept(live.panel);
        add(scrim, PALETTE_LAYER, -1);
        add(live.panel, PALETTE_LAYER, 0);
        live.open = true;
        updateVisibility();
        layoutOverlay();
        relayout();
        if (live.panel.isVisible()) live.panel.focusFirst();
        return true;
    }

    boolean requestClose(Drawer.Live live) {
        if (live.spec.key() != null && parked.get(live.spec.key()) == live) {
            if (!live.mayClose()) return false;
            dropParked(live);
            return true;
        }
        if (state.current() != live) return !live.open;
        if (!state.requestClose(Drawer.Live::mayClose, this::detach)) return false;
        restoreFocus();
        return true;
    }

    void forceClose(Drawer.Live live) {
        if (live.spec.key() != null && parked.get(live.spec.key()) == live) {
            dropParked(live);
            return;
        }
        if (state.current() != live) return;
        state.forceClose(this::detach);
        restoreFocus();
    }

    private void dropParked(Drawer.Live live) {
        parked.remove(live.spec.key());
        live.closed();
        fireDrawerChanged();
    }

    private void detach(Drawer.Live live) {
        remove(live.panel);
        remove(scrim);
        syncDock();
        revalidate();
        repaint();
        live.closed();
        fireDrawerChanged();
    }

    private void restoreFocus() {
        Component target = previousFocus;
        previousFocus = null;
        if (target != null && target.isShowing() && target.isFocusable()) target.requestFocusInWindow();
        else content.requestFocusInWindow();
    }

    /** The root tab that contains {@code anchor}; the current owner for anchors inside the drawer. */
    private Component ownerOf(Component anchor) {
        if (tabs == null) return null;
        if (Drawer.insideDrawer(anchor) && ownerTab() != null) return ownerTab();
        for (Component c = anchor; c != null; c = c.getParent()) {
            if (c.getParent() == tabs && tabs.indexOfComponent(c) >= 0) return c;
        }
        return tabs.getSelectedComponent();
    }

    /** A pinned drawer is a side panel: Esc typed in the content beside it is not meant for it. */
    private boolean escapeCloses() {
        return drawerShown() && (!state.current().pinned
                || Drawer.insideDrawer(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()));
    }

    private boolean drawerShown() {
        Drawer.Live live = state.current();
        return live != null && live.panel.isVisible();
    }

    private void updateVisibility() {
        Drawer.Live live = state.current();
        if (live == null) return;
        boolean shown = ownerSelected(live);
        live.panel.setVisible(shown && !live.stashed);
        scrim.setVisible(shown && !live.stashed && !live.pinned);
        live.spec.stateChanged();
        fireDrawerChanged();
    }

    private static final String LOOK_AND_FEEL = "corestra.drawer.lookAndFeel";

    /**
     * A rail view or drawer page that was off screen when Burp switched theme still has the old look-and-feel
     * delegates (white tables, dark labels on a dark drawer): rebuild them once before it is shown again.
     */
    void refreshIfStale(Component component) {
        Object laf = UIManager.getLookAndFeel();
        if (!(component instanceof JComponent c)) return;
        Object seen = c.getClientProperty(LOOK_AND_FEEL);
        if (seen == laf) return;
        c.putClientProperty(LOOK_AND_FEEL, laf);
        // Never shown yet and no theme change since this host was built: it was made with the current delegates.
        if (seen == null && laf == lookAndFeelAtStart) return;
        SwingUtilities.updateComponentTreeUI(component);
        // Heights that follow the width (wrapping chips, wrapped text) settle only after one layout at the new metrics.
        // Cached sizes of the panels in between hide them otherwise, so drop the whole subtree's.
        SwingUtilities.invokeLater(() -> {
            invalidateTree(c);
            c.revalidate();
            c.repaint();
        });
    }

    private static void invalidateTree(Component component) {
        component.invalidate();
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) invalidateTree(child);
        }
    }

    private void applyThemeToDrawer() {
        Drawer.Live live = state.current();
        if (live != null) themeApplier.accept(live.panel);
    }

    // ── Layout ──────────────────────────────────────────────────────────────

    @Override
    public void doLayout() {
        content.setBounds(0, 0, getWidth(), getHeight());
        content.doLayout(); // the owner tab's bounds must be current before the drawer is placed over it
        layoutOverlay();
    }

    /** Again once the tab content is laid out: a drawer {@code region} inside it has its final bounds only now. */
    @Override
    protected void validateTree() {
        super.validateTree();
        if (state.current() != null && state.current().spec.region() != null) layoutOverlay();
    }

    private void layoutOverlay() {
        Drawer.Live live = state.current();
        if (live == null) return;
        Rectangle tab = area();
        Rectangle region = regionArea(live.spec.region(), tab);
        Drawer.Spec spec = live.spec;
        int width = live.userWidth > 0 ? live.userWidth : (int) Math.round(region.width * spec.widthRatio());
        if (live.userWidth <= 0) width = Math.min(Math.max(width, spec.minWidth()), Math.max(spec.minWidth(), spec.maxWidth()));
        // Unpinned it floats over the region; pinned it docks at the tab's right edge and the tab keeps some room.
        Rectangle area = live.pinned ? tab : new Rectangle(region.x, tab.y, tab.x + tab.width - region.x, tab.height);
        width = Math.max(0, Math.min(width, live.pinned ? tab.width - PINNED_CONTENT_MIN : area.width));
        lastWidth = width;
        if (live.pinned && live.userWidth <= 0 && width > 0) live.userWidth = width; // docking shrinks the region: freeze
        scrim.setBounds(area);
        live.panel.setBounds(DrawerState.bounds(area, 0, width, width));
        live.panel.validate();
        SwingUtilities.invokeLater(Toast::relayout); // above this drawer's footer, once it is shown
        if (live.pinned && !live.stashed && width != dockedInset) SwingUtilities.invokeLater(this::syncDock);
    }

    /** The region's bounds in host coordinates (its left edge bounds an unpinned drawer); the tab area without one. */
    private Rectangle regionArea(Component region, Rectangle tab) {
        if (region == null || !region.isShowing() || !SwingUtilities.isDescendingFrom(region, this)) return tab;
        Rectangle r = SwingUtilities.convertRectangle(region.getParent(), region.getBounds(), this);
        return r.width <= 0 ? tab : r;
    }

    /** The tab a drawer covers: its owner, or the selected tab for a global drawer. */
    private Component dockTab() {
        Component owner = ownerTab();
        return owner != null ? owner : tabs == null ? null : tabs.getSelectedComponent();
    }

    private Rectangle area() {
        Component tab = dockTab();
        if (tab != null && tab.getParent() != null && SwingUtilities.isDescendingFrom(tab, this)) {
            return SwingUtilities.convertRectangle(tab.getParent(), tab.getBounds(), this);
        }
        return new Rectangle(0, 0, getWidth(), getHeight());
    }

    @Override
    public Dimension getPreferredSize() {
        return isPreferredSizeSet() ? super.getPreferredSize() : content.getPreferredSize();
    }

    @Override
    public Dimension getMinimumSize() {
        return isMinimumSizeSet() ? super.getMinimumSize() : content.getMinimumSize();
    }

    @Override
    public boolean isOptimizedDrawingEnabled() {
        return state.current() == null; // children overlap while a drawer is open
    }

    @Override
    public void addNotify() {
        super.addNotify();
        UIManager.addPropertyChangeListener(lafListener);
        if (!GraphicsEnvironment.isHeadless()) Toolkit.getDefaultToolkit().addAWTEventListener(outsideClick, AWTEvent.MOUSE_EVENT_MASK);
    }

    @Override
    public void removeNotify() {
        UIManager.removePropertyChangeListener(lafListener);
        if (!GraphicsEnvironment.isHeadless()) Toolkit.getDefaultToolkit().removeAWTEventListener(outsideClick);
        super.removeNotify();
    }

    /**
     * Only the drawer's shadow: no dimming and no mouse listeners, so the content underneath stays usable (a press
     * there hides an unpinned drawer, see {@link #outsideClick}).
     */
    private final class Scrim extends JComponent {
        Scrim() {
            setOpaque(false);
        }

        @Override
        public boolean contains(int x, int y) {
            return false; // never the target of mouse events or tooltips
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Drawer.Live live = state.current();
            if (live != null) {
                int edge = live.panel.getX() - getX();
                g2.setPaint(new GradientPaint(edge - SHADOW, 0, new Color(0, 0, 0, 0), edge, 0, new Color(0, 0, 0, 60)));
                g2.fillRect(edge - SHADOW, 0, SHADOW, getHeight());
            }
            g2.dispose();
        }
    }
}
