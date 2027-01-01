package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JViewport;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Card layout of the Auth Profile list: per group a heading strip (any height) over its own HORIZONTAL_WRAP JList of
 * cards. One JList for everything forced every cell, headings included, to the card height (BasicListUI gives wrap
 * layouts one cell size), which left a card-high gap above each group.
 * One card is selected across all groups; ↑/↓ at a group's edge move to the next or previous group.
 */
final class ProfileCardGroups extends JPanel implements Scrollable {
    private final Consumer<String> toggleGroup;
    private final Consumer<JList<Object>> install;
    private final Function<ProfileRows.Header, javax.swing.JPopupMenu> menu;
    private final List<CardList> lists = new ArrayList<>();
    private CardList active;

    /**
     * @param toggleGroup folds/unfolds the group of a heading key
     * @param install     installs menus, the switch and key bindings on each new card list
     * @param menu        the menu of a heading
     */
    ProfileCardGroups(Consumer<String> toggleGroup, Consumer<JList<Object>> install, Function<ProfileRows.Header, javax.swing.JPopupMenu> menu) {
        super(null);
        this.menu = menu;
        this.toggleGroup = toggleGroup;
        this.install = install;
        setOpaque(true);
    }

    /** Rebuilds headings and card lists from {@link ProfileRows} rows, keeping the selected profile if still shown. */
    void rebuild(List<Object> rows, java.util.Map<String, String> archivedNotes) {
        String selected = selected().map(AuthProfile::id).orElse("");
        String focused = java.util.Arrays.stream(getComponents()).filter(Component::isFocusOwner).filter(HeaderStrip.class::isInstance)
                .map(strip -> ((HeaderStrip) strip).header.key()).findFirst().orElse(null);
        removeAll();
        lists.clear();
        active = null;
        CardList current = null;
        for (Object row : rows) {
            if (row instanceof ProfileRows.Header header) {
                // No gap above the first heading or under a folded group's heading.
                add(new HeaderStrip(header, getComponentCount() == 0
                        || getComponent(getComponentCount() - 1) instanceof HeaderStrip));
                current = null;
            } else if (row instanceof AuthProfile profile) {
                if (current == null) {
                    current = new CardList();
                    current.putClientProperty(ProfileRowRenderer.ARCHIVED, archivedNotes);
                    current.putClientProperty(ProfileRowRenderer.PROVIDERS, getClientProperty(ProfileRowRenderer.PROVIDERS));
                    lists.add(current);
                    add(current);
                }
                current.model.addElement(profile);
            }
        }
        lists.forEach(install);
        revalidate();
        repaint();
        if (!selected.isEmpty()) select(selected);
        for (Component child : getComponents()) {
            if (child instanceof HeaderStrip strip && strip.header.key().equals(focused)) strip.requestFocusInWindow();
        }
    }

    /** The selected profile, if any. */
    Optional<AuthProfile> selected() {
        return active != null && active.getSelectedValue() instanceof AuthProfile profile
                ? Optional.of(profile) : Optional.empty();
    }

    /** The list holding the selection, or null. */
    JList<Object> activeList() {
        return active;
    }

    /** Selects and shows the card of {@code id}; false when it is not shown (no such profile or folded group). */
    boolean select(String id) {
        for (CardList list : lists) {
            for (int i = 0; i < list.model.size(); i++) {
                if (list.model.get(i) instanceof AuthProfile profile && profile.id().equals(id)) {
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                    return true;
                }
            }
        }
        return false;
    }

    void setListsEnabled(boolean enabled) {
        lists.forEach(list -> list.setEnabled(enabled));
    }

    // Headings and the gaps between cards use the list colour, like the row layout.
    @Override public java.awt.Color getBackground() {
        java.awt.Color list = javax.swing.UIManager.getColor("List.background");
        return list != null ? list : super.getBackground();
    }

    // --- vertical stack layout, as wide as the viewport -------------------------------------------------------

    private int layoutWidth() {
        return getParent() instanceof JViewport viewport ? viewport.getWidth() : getWidth();
    }

    private static int heightFor(Component component, int width) {
        return component instanceof CardList list ? list.heightFor(width) : component.getPreferredSize().height;
    }

    @Override
    public void doLayout() {
        int y = 0;
        int width = getWidth();
        for (Component component : getComponents()) {
            int height = heightFor(component, width);
            component.setBounds(0, y, width, height);
            y += height;
        }
    }

    @Override
    public Dimension getPreferredSize() {
        int width = Math.max(1, layoutWidth());
        int height = 0;
        for (Component component : getComponents()) height += heightFor(component, width);
        return new Dimension(width, height);
    }

    @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
    @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return Math.max(16, getFontMetrics(getFont()).getHeight() * 2);
    }
    @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return Math.max(16, visible.height - 32);
    }
    @Override public boolean getScrollableTracksViewportWidth() { return true; }
    @Override public boolean getScrollableTracksViewportHeight() {
        return getParent() instanceof JViewport viewport && viewport.getHeight() > getPreferredSize().height;
    }

    // --- parts -------------------------------------------------------------------------------------------------

    /** Group heading, painted by the row renderer; a click, Space or Enter folds or unfolds the group, ← folds, → unfolds. */
    private final class HeaderStrip extends JComponent {
        private final ProfileRows.Header header;
        private final boolean first;
        private final ProfileRowRenderer painter = new ProfileRowRenderer();

        HeaderStrip(ProfileRows.Header header, boolean first) {
            this.header = header;
            this.first = first;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFocusable(true);
            for (String stroke : List.of("SPACE", "ENTER", "LEFT", "RIGHT")) {
                getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(stroke), stroke);
                getActionMap().put(stroke, new AbstractAction() {
                    @Override public void actionPerformed(ActionEvent event) {
                        if (!stroke.equals(header.collapsed() ? "LEFT" : "RIGHT")) toggleGroup.accept(header.key());
                    }
                });
            }
            for (String stroke : List.of("shift F10", "CONTEXT_MENU")) {
                getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(stroke), "menu");
            }
            getActionMap().put("menu", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) { menu.apply(header).show(HeaderStrip.this, 16, getHeight()); }
            });
            addFocusListener(new java.awt.event.FocusListener() {
                @Override public void focusGained(java.awt.event.FocusEvent event) { scrollRectToVisible(new Rectangle(getSize())); repaint(); }
                @Override public void focusLost(java.awt.event.FocusEvent event) { repaint(); }
            });
            addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent event) {
                    if (event.isPopupTrigger()) showMenu(event);
                    else if (SwingUtilities.isLeftMouseButton(event)) toggleGroup.accept(header.key());
                }

                @Override public void mouseReleased(MouseEvent event) {
                    if (event.isPopupTrigger()) showMenu(event);
                }

                private void showMenu(MouseEvent event) {
                    menu.apply(header).show(HeaderStrip.this, event.getX(), event.getY());
                }
            });
        }

        @Override public Dimension getPreferredSize() {
            return painter.header(header, first, ProfileCardGroups.this).getPreferredSize();
        }

        @Override protected void paintComponent(Graphics g) {
            SwingUtilities.paintComponent(g, painter.header(header, first, ProfileCardGroups.this), this,
                    0, 0, getWidth(), getHeight());
            if (isFocusOwner()) dev.nquangit.corestra.ui.component.FocusRing.paint((java.awt.Graphics2D) g, 0, 0, getWidth(), getHeight(), 6);
        }
    }

    /** One group's cards. */
    private final class CardList extends JList<Object> {
        final DefaultListModel<Object> model;

        CardList() {
            this(new DefaultListModel<>());
        }

        private CardList(DefaultListModel<Object> model) {
            super(model);
            this.model = model;
            putClientProperty(ProfileRowRenderer.CARDS, Boolean.TRUE);
            setCellRenderer(new ProfileRowRenderer());
            setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            setLayoutOrientation(HORIZONTAL_WRAP);
            setVisibleRowCount(-1);
            setFixedCellWidth(0); // the overrides pick the card size
            setFixedCellHeight(0);
            setToolTipText("");
            addPropertyChangeListener("font", event -> {
                setFixedCellWidth(0);
                setFixedCellHeight(0);
                ProfileCardGroups.this.revalidate();
            });
            addListSelectionListener(event -> {
                if (event.getValueIsAdjusting() || getSelectedIndex() < 0) return;
                active = this;
                for (CardList other : lists) if (other != this) other.clearSelection();
            });
            hopAtEdge("selectNextRow", +1);
            hopAtEdge("selectPreviousRow", -1);
        }

        private Dimension card() {
            return ProfileRowRenderer.cardSize(getFontMetrics(getFont()).getHeight());
        }

        // Burp's theme code resets cell sizes: always use the card size.
        @Override public void setFixedCellHeight(int height) {
            super.setFixedCellHeight(getFont() == null ? -1 : card().height);
        }

        @Override public void setFixedCellWidth(int width) {
            super.setFixedCellWidth(getFont() == null ? -1 : card().width);
        }

        // Same column count BasicListUI uses for HORIZONTAL_WRAP with no visible row count.
        int columns(int width) {
            Insets insets = getInsets();
            return Math.max(1, (width - insets.left - insets.right) / Math.max(1, card().width));
        }

        int heightFor(int width) {
            int columns = columns(width);
            Insets insets = getInsets();
            return ((model.size() + columns - 1) / columns) * card().height + insets.top + insets.bottom;
        }

        @Override public String getToolTipText(MouseEvent event) {
            return dev.nquangit.corestra.ui.component.PaintedHints.inList(this, event.getPoint());
        }

        /** ↓ on the last card row moves to the next group's list (same column), ↑ on the first row to the previous. */
        private void hopAtEdge(String actionName, int direction) {
            Action original = getActionMap().get(actionName);
            getActionMap().put(actionName, new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    int lead = Math.max(0, getLeadSelectionIndex());
                    int columns = columns(getWidth());
                    int row = lead / columns;
                    int lastRow = (model.size() - 1) / columns;
                    int at = lists.indexOf(CardList.this);
                    boolean edge = direction > 0 ? row == lastRow : row == 0;
                    int next = at + direction;
                    if (edge && next >= 0 && next < lists.size()) {
                        CardList target = lists.get(next);
                        int column = lead % columns;
                        int targetRow = direction > 0 ? 0 : (target.model.size() - 1) / target.columns(target.getWidth());
                        int index = Math.min(target.model.size() - 1, targetRow * target.columns(target.getWidth()) + column);
                        target.setSelectedIndex(index);
                        target.ensureIndexIsVisible(index);
                        target.requestFocusInWindow();
                    } else if (original != null) {
                        original.actionPerformed(event);
                    }
                }
            });
        }
    }
}
