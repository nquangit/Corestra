package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.actions.HotkeyAction;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.GridBagConstraints;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.util.Locale;
import java.util.Objects;

/**
 * Editors above detail tabs, with collapse / maximize buttons at the right end of the tab strip instead of
 * one-touch arrows. Collapsed leaves only the tab strip (clicking a tab restores it); maximized hides the
 * editors (double-click a tab toggles it). The divider stays draggable (a drag returns to normal) and the
 * normal divider is restored on un-collapse / un-maximize.
 */
public final class CollapsibleTabs extends JSplitPane {
    /** How the detail tabs are shown. */
    public enum Mode { NORMAL, COLLAPSED, MAXIMIZED }

    /** Bound property fired (old and new {@link Mode}) whenever the mode changes, by button, key, drag or caller. */
    public static final String MODE_PROPERTY = "detailMode";

    private static final String TOGGLE_ACTION = "corestra.toggleDetails";
    private final JTabbedPane tabs;
    private final IconButton maximize, collapse;
    private final JPanel buttons;
    private State state = State.NORMAL;
    private boolean internal;
    private int unpaintedHeight; // the height the divider belongs to after a theme change; 0 once the new UI has painted
    private final AWTEventListener tabMouse = this::tabMouse;

    /** Splits {@code editors} over {@code tabs}; both may shrink to nothing (collapse / maximize). */
    public CollapsibleTabs(Component editors, JTabbedPane tabs) {
        super(VERTICAL_SPLIT, editors, null);
        this.tabs = Objects.requireNonNull(tabs, "tabs");
        maximize = new IconButton(IconButton.Glyph.MAXIMIZE, "Maximize details (double-click a tab)", null, this::toggleMaximized);
        collapse = new IconButton(IconButton.Glyph.CHEVRON_DOWN, "Collapse details", HotkeyAction.TOGGLE_DETAILS, this::toggleCollapsed);
        buttons = new JPanel(new GridBagLayout()); // centres the buttons vertically in the tab row
        buttons.setOpaque(false);
        GridBagConstraints gap = new GridBagConstraints();
        gap.insets = new Insets(0, 1, 0, 1);
        buttons.add(maximize, gap);
        buttons.add(collapse, gap);
        Component bottom = tabs;
        if (flatLaf()) {
            // FlatLaf stretches the trailing component over the free tab-row space: keep the buttons at its right
            // edge, and reserve their width so narrow windows never push them out.
            JPanel trailing = new JPanel(new BorderLayout());
            trailing.setOpaque(false);
            trailing.add(buttons, BorderLayout.EAST);
            trailing.setMinimumSize(buttons.getPreferredSize());
            tabs.putClientProperty("JTabbedPane.trailingComponent", trailing);
        } else { // other look and feels: a strip beside the tabs, never over tab titles or scroll arrows
            JPanel east = new JPanel(new BorderLayout());
            east.add(buttons, BorderLayout.NORTH);
            JPanel wrapper = new JPanel(new BorderLayout());
            wrapper.add(tabs, BorderLayout.CENTER);
            wrapper.add(east, BorderLayout.EAST);
            bottom = wrapper;
        }
        setBottomComponent(bottom);
        editors.setMinimumSize(new Dimension(0, 0));
        bottom.setMinimumSize(new Dimension(0, 0));
    }

    /** Puts {@code button} first in the tab-strip button group (before maximize / collapse). */
    public void addStripButton(JComponent button) {
        GridBagConstraints gap = new GridBagConstraints();
        gap.insets = new Insets(0, 1, 0, 1);
        buttons.add(button, gap, 0);
        if (buttons.getParent() != null) buttons.getParent().setMinimumSize(buttons.getPreferredSize()); // never pushed out
        buttons.revalidate();
    }

    /** Hides maximize / collapse while the tabs are shown outside this split (pop-out window). */
    public void setSplitButtonsVisible(boolean visible) {
        maximize.setVisible(visible);
        collapse.setVisible(visible);
    }

    /** Binds the customizable collapse key ({@link HotkeyAction#TOGGLE_DETAILS}) while focus is inside {@code scope}. */
    public void bindToggleKey(JComponent scope) {
        scope.getActionMap().put(TOGGLE_ACTION, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                toggleCollapsed();
            }
        });
        HotkeyBinder.bind(scope, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.TOGGLE_DETAILS, TOGGLE_ACTION);
    }

    /** Returns how the details are shown now. */
    public Mode mode() {
        return state.mode();
    }

    /** The divider of the normal layout (the one restored), whatever the current mode. */
    public int normalDividerLocation() {
        return state.mode() == Mode.NORMAL ? getDividerLocation() : state.restoreDivider();
    }

    /** Switches to {@code mode}; NORMAL restores the divider the details had before. */
    public void setMode(Mode mode) {
        apply(state.enter(mode == null ? Mode.NORMAL : mode, getDividerLocation()));
    }

    /** Collapses the details, or restores them. */
    public void toggleCollapsed() {
        apply(state.toggle(Mode.COLLAPSED, getDividerLocation()));
    }

    /** Maximizes the details, or restores them. */
    public void toggleMaximized() {
        apply(state.toggle(Mode.MAXIMIZED, getDividerLocation()));
    }

    /** A divider moved by anyone but this class (drag, caller) leaves collapse / maximize without moving it back. */
    @Override public void setDividerLocation(int location) {
        if (state != null && !internal && state.mode() != Mode.NORMAL) {
            Mode old = state.mode();
            state = new State(Mode.NORMAL, state.restoreDivider());
            updateButtons();
            firePropertyChange(MODE_PROPERTY, old, Mode.NORMAL);
        }
        if (!internal && unpaintedHeight > 0) unpaintedHeight = getHeight();
        super.setDividerLocation(location);
    }

    /** A new UI ignores the resize weight until it has painted: a hidden split themed while small would stay squeezed. */
    @Override public void updateUI() {
        super.updateUI();
        unpaintedHeight = state != null && state.mode() == Mode.NORMAL ? getHeight() : 0;
    }

    @Override protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        unpaintedHeight = 0;
    }

    /** Keeps the collapsed strip / maximized details in place when the split is resized. */
    @Override public void doLayout() {
        boolean previous = internal;
        internal = true;
        try {
            if (state != null && state.mode() != Mode.NORMAL && getHeight() > 0) {
                int target = state.divider(collapsedLocation(), maximizedLocation());
                if (getDividerLocation() != target) super.setDividerLocation(target);
            } else if (unpaintedHeight > 0 && getHeight() > 0 && getHeight() != unpaintedHeight) {
                int share = (int) Math.round((getHeight() - unpaintedHeight) * getResizeWeight());
                super.setDividerLocation(Math.max(0, getDividerLocation() + share));
                unpaintedHeight = getHeight();
            }
            super.doLayout();
        } finally {
            internal = previous;
        }
    }

    @Override public void addNotify() {
        super.addNotify();
        Toolkit.getDefaultToolkit().addAWTEventListener(tabMouse, AWTEvent.MOUSE_EVENT_MASK);
    }

    @Override public void removeNotify() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(tabMouse);
        super.removeNotify();
    }

    private void apply(State next) {
        if (next.mode() == state.mode()) return;
        Mode old = state.mode();
        state = next;
        int target = next.divider(collapsedLocation(), maximizedLocation());
        if (target >= 0) {
            internal = true;
            try {
                super.setDividerLocation(target);
            } finally {
                internal = false;
            }
        }
        updateButtons();
        revalidate();
        repaint();
        firePropertyChange(MODE_PROPERTY, old, next.mode());
    }

    private void updateButtons() {
        boolean collapsed = state.mode() == Mode.COLLAPSED, maximized = state.mode() == Mode.MAXIMIZED;
        collapse.setGlyph(collapsed ? IconButton.Glyph.CHEVRON_UP : IconButton.Glyph.CHEVRON_DOWN,
                collapsed ? "Restore details" : "Collapse details");
        maximize.setGlyph(maximized ? IconButton.Glyph.RESTORE : IconButton.Glyph.MAXIMIZE,
                maximized ? "Restore details (double-click a tab)" : "Maximize details (double-click a tab)");
    }

    // Tab presses arrive at the LAF's inner tab components (scroll layout), so listen AWT-wide while shown.
    private void tabMouse(AWTEvent event) {
        if (!(event instanceof MouseEvent mouse) || !(mouse.getSource() instanceof Component source)
                || (mouse.getID() != MouseEvent.MOUSE_PRESSED && mouse.getID() != MouseEvent.MOUSE_CLICKED)
                || !SwingUtilities.isLeftMouseButton(mouse) || !SwingUtilities.isDescendingFrom(source, tabs)) {
            return;
        }
        Point point = SwingUtilities.convertPoint(source, mouse.getPoint(), tabs);
        if (tabs.indexAtLocation(point.x, point.y) < 0) return;
        if (mouse.getID() == MouseEvent.MOUSE_PRESSED && state.mode() == Mode.COLLAPSED) {
            SwingUtilities.invokeLater(() -> setMode(Mode.NORMAL)); // the LAF selects the pressed tab itself
        } else if (mouse.getID() == MouseEvent.MOUSE_CLICKED && mouse.getClickCount() == 2) {
            toggleMaximized();
        }
    }

    int collapsedLocation() {
        int strip;
        Rectangle first = tabs.getTabCount() == 0 ? null : tabs.getBoundsAt(0);
        if (first != null && first.height > 0) {
            strip = first.y + first.height + 2; // + the content separator line under the tabs
        } else {
            strip = tabs.getFontMetrics(tabs.getFont()).getHeight() + 16;
        }
        return Math.max(0, getHeight() - getInsets().bottom - getDividerSize() - strip);
    }

    int maximizedLocation() {
        return getInsets().top;
    }

    private static boolean flatLaf() {
        for (Class<?> type = UIManager.getLookAndFeel() == null ? null : UIManager.getLookAndFeel().getClass();
             type != null; type = type.getSuperclass()) {
            if (type.getName().toLowerCase(Locale.ROOT).contains("flatlaf")) return true;
        }
        return false;
    }

    /** Pure mode transitions: the mode and the normal divider to return to. */
    record State(Mode mode, int restoreDivider) {
        static final State NORMAL = new State(Mode.NORMAL, -1);

        /** Enters {@code target}; leaving NORMAL remembers {@code currentDivider}, switching between the others keeps it. */
        State enter(Mode target, int currentDivider) {
            if (target == mode) return this;
            if (target == Mode.NORMAL) return new State(Mode.NORMAL, restoreDivider);
            return new State(target, mode == Mode.NORMAL ? currentDivider : restoreDivider);
        }

        /** Enters {@code target}, or returns to NORMAL when already there. */
        State toggle(Mode target, int currentDivider) {
            return enter(mode == target ? Mode.NORMAL : target, currentDivider);
        }

        /** The divider for this state: the given locations, or the remembered one (-1 = leave it) for NORMAL. */
        int divider(int collapsedAt, int maximizedAt) {
            return switch (mode) {
                case COLLAPSED -> collapsedAt;
                case MAXIMIZED -> maximizedAt;
                case NORMAL -> restoreDivider;
            };
        }
    }
}
