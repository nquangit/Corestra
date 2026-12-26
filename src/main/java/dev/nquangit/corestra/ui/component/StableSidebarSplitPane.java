package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;

/** Keeps a user-sized sidebar independent of changing editor contents and temporary zero-sized tab layouts. */
public final class StableSidebarSplitPane extends JSplitPane {
    private int minSidebarWidth = 160;
    static final int COLLAPSED_WIDTH = 28;
    private int sidebarWidth, expandedWidth;
    private Component collapsedSidebar; // the real sidebar while a narrow strip replaces it
    private LookAndFeel collapsedLaf;
    private double maxSidebarRatio = 1;
    private boolean initialized, layingOut;
    private IconButton toggle; // the one hide/show button, see collapseButton()
    private java.awt.Container toggleHome; // its parent while it sits inside the sidebar (moved to the strip when collapsed)
    private Object toggleConstraints;
    private int toggleIndex;
    private String widthKey; // see rememberWidth
    private javax.swing.Timer widthSave;

    /** Creates a draggable sidebar whose width stays fixed while extra window space goes to the editor. */
    public StableSidebarSplitPane(Component sidebar, Component editor, int initialWidth) {
        super(JSplitPane.HORIZONTAL_SPLIT, sidebar, editor);
        sidebarWidth = Math.max(minSidebarWidth, initialWidth); initialized = true;
        sidebar.setMinimumSize(new Dimension(minSidebarWidth, 0));
        sidebar.setPreferredSize(new Dimension(sidebarWidth, 300)); editor.setMinimumSize(new Dimension(0, 0));
        setResizeWeight(0); setContinuousLayout(true); setDividerSize(5); setBorder(BorderFactory.createEmptyBorder());
        super.setDividerLocation(sidebarWidth);
    }

    /**
     * Opens at the width the user last dragged to and remembers later drags, in the {@link FormDialogs} size store
     * (pref {@code corestra.dialog.size.<key>}); an unreadable value keeps the initial width.
     */
    public StableSidebarSplitPane rememberWidth(String key) {
        widthKey = key;
        String saved = FormDialogs.read(key);
        if (saved != null) {
            try {
                sidebarWidth = Math.max(minSidebarWidth, Integer.parseInt(saved.strip()));
                getLeftComponent().setPreferredSize(new Dimension(sidebarWidth, 300));
                super.setDividerLocation(sidebarWidth);
            } catch (NumberFormatException ignored) {
                // A hand-edited or old value: keep the initial width.
            }
        }
        widthSave = new javax.swing.Timer(500, event -> saveWidth()); // one write per drag, not per pixel
        widthSave.setRepeats(false);
        return this;
    }

    void saveWidth() {
        if (widthKey != null && !isSidebarCollapsed() && sidebarWidth >= minSidebarWidth)
            FormDialogs.write(widthKey, Integer.toString(sidebarWidth));
    }

    /** The narrowest the user can drag the sidebar (default 160); {@link #setMaxSidebarRatio} wins in a small window. */
    public void setMinSidebarWidth(int width) {
        minSidebarWidth = width;
        if (!isSidebarCollapsed()) sidebarWidth = Math.max(width, sidebarWidth);
        revalidate();
    }

    /** Caps the sidebar at this fraction of the available width, on resize and on drag (default 1 = no cap). */
    public void setMaxSidebarRatio(double ratio) {
        maxSidebarRatio = Math.max(0, Math.min(1, ratio)); revalidate();
    }

    /**
     * The one 24x24 hide/show button: « hides the list, » shows it again (icon and tooltip follow the state). Place it
     * anywhere: a button outside the sidebar (e.g. a toolbar) stays put and the strip only takes clicks; a button inside
     * the sidebar moves onto the strip while the list is hidden and back afterwards.
     */
    public IconButton collapseButton() {
        if (toggle == null) {
            toggle = new IconButton(IconButton.Glyph.CHEVRONS_LEFT, "Hide the list", null,
                    () -> setSidebarCollapsed(!isSidebarCollapsed()));
            toggle.setName("sidebarToggle");
        }
        return toggle;
    }

    /** Returns whether a narrow strip replaces the sidebar. */
    public boolean isSidebarCollapsed() {
        return collapsedSidebar != null;
    }

    /** Collapses the sidebar to a narrow strip, or restores it at its previous width. */
    public void setSidebarCollapsed(boolean collapse) {
        if (collapse == isSidebarCollapsed()) return;
        if (toggle != null) toggle.setGlyph(collapse ? IconButton.Glyph.CHEVRONS_RIGHT : IconButton.Glyph.CHEVRONS_LEFT,
                collapse ? "Show the list" : "Hide the list");
        if (collapse) {
            collapsedSidebar = getLeftComponent();
            collapsedLaf = UIManager.getLookAndFeel();
            expandedWidth = sidebarWidth;
            sidebarWidth = COLLAPSED_WIDTH;
            super.setLeftComponent(strip());
        } else {
            Component sidebar = collapsedSidebar;
            collapsedSidebar = null;
            restoreToggle();
            sidebarWidth = expandedWidth;
            // Burp re-themes only what is showing: catch up on a theme switch made while the sidebar was out.
            if (UIManager.getLookAndFeel() != collapsedLaf) SwingUtilities.updateComponentTreeUI(sidebar);
            super.setLeftComponent(sidebar);
        }
        super.setDividerLocation(getInsets().left + sidebarWidth);
        revalidate();
        repaint();
    }

    private JPanel strip() {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 2));
        if (toggle != null && collapsedSidebar != null && SwingUtilities.isDescendingFrom(toggle, collapsedSidebar)) {
            toggleHome = toggle.getParent();
            toggleIndex = java.util.Arrays.asList(toggleHome.getComponents()).indexOf(toggle);
            toggleConstraints = toggleHome.getLayout() instanceof BorderLayout border ? border.getConstraints(toggle) : null;
            top.add(toggle); // the same button, now showing »
        }
        JPanel strip = new JPanel(new BorderLayout());
        strip.setName("sidebarStrip");
        strip.setToolTipText("Show the list");
        strip.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) setSidebarCollapsed(false);
            }
        });
        strip.add(top, BorderLayout.NORTH);
        strip.setMinimumSize(new Dimension(COLLAPSED_WIDTH, 0));
        strip.setPreferredSize(new Dimension(COLLAPSED_WIDTH, 300));
        return strip;
    }

    private void restoreToggle() {
        if (toggleHome == null) return;
        java.awt.Container home = toggleHome;
        toggleHome = null;
        if (toggleConstraints != null) home.add(toggle, toggleConstraints);
        else home.add(toggle, Math.min(Math.max(0, toggleIndex), home.getComponentCount()));
        home.revalidate();
    }

    /** Remembers explicit divider changes, without recording layout-driven clamping. */
    @Override public void setDividerLocation(int location) {
        if (initialized && !layingOut && location >= 0 && isSidebarCollapsed()) {
            // Dragging the strip's divider out restores the sidebar at the dragged width.
            if (location <= COLLAPSED_WIDTH + 8) { super.setDividerLocation(getInsets().left + COLLAPSED_WIDTH); return; }
            setSidebarCollapsed(false);
        }
        if (initialized && !layingOut && location >= 0) {
            sidebarWidth = location == 0 ? 0 : Math.max(minSidebarWidth, location);
            if (maxSidebarRatio < 1 && getWidth() > 0) sidebarWidth = Math.min(sidebarWidth, maxWidth());
            location = sidebarWidth;
            if (widthSave != null && !isSidebarCollapsed()) widthSave.restart();
        }
        super.setDividerLocation(location);
    }

    /** Restores the requested width after reparenting or constrained window sizes, without polling/timers. */
    @Override public void doLayout() {
        boolean previous = layingOut; layingOut = true;
        try {
            if (initialized && getWidth() > 0) {
                int target = getInsets().left + Math.min(sidebarWidth, maxWidth());
                if (getDividerLocation() != target) super.setDividerLocation(target);
            }
            super.doLayout();
        } finally { layingOut = previous; }
    }

    private int maxWidth() {
        var insets = getInsets(); int available = Math.max(0, getWidth() - insets.left - insets.right - getDividerSize());
        return (int) (available * maxSidebarRatio);
    }
}
