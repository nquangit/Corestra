package dev.nquangit.corestra.ui.palette;

import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;

import javax.swing.AbstractButton;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.ListModel;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The command palette (Ctrl+Alt+K by default; Ctrl+Shift+P is Burp's "switch to Proxy"): a {@link ChooserPopup} over {@link CommandRegistry#options()}; every
 * word typed must match the group, label or detail. Also holds the small navigation helpers commands use to reach
 * panels they do not own (tab by title, row by value, button by label).
 */
public final class CommandPalette {
    private CommandPalette() {
    }

    /** Opens the palette at {@code anchor}. Call on the EDT. */
    public static void show(Component anchor, CommandRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        if (!ChooserPopup.show(anchor, "Command palette", "Go to a tab, flow, profile or settings page, or run an action.",
                registry::options, 0)) {
            Toast.show(anchor, "Nothing to show in the command palette");
        }
    }

    /** Selects the first tab titled {@code title} in any tabbed pane under {@code root} (breadth-first). */
    public static Component selectTab(Component root, String title) {
        for (Component component : breadthFirst(root)) {
            if (component instanceof JTabbedPane tabs) {
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (title.equals(tabs.getTitleAt(i))) {
                        tabs.setSelectedIndex(i);
                        return tabs.getComponentAt(i);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Selects (and scrolls to) the first list element, or table row whose first-column value, that {@code matches},
     * as if the user clicked it. Returns false when none matches.
     */
    public static boolean selectRow(Component root, Predicate<Object> matches) {
        for (Component component : breadthFirst(root)) {
            if (component instanceof JList<?> list) {
                ListModel<?> model = list.getModel();
                for (int i = 0; i < model.getSize(); i++) {
                    if (matches.test(model.getElementAt(i))) {
                        list.setSelectedIndex(i);
                        list.ensureIndexIsVisible(i);
                        return true;
                    }
                }
            } else if (component instanceof JTable table && table.getColumnCount() > 0) {
                for (int row = 0; row < table.getRowCount(); row++) {
                    if (matches.test(table.getValueAt(row, 0))) {
                        table.setRowSelectionInterval(row, row);
                        table.scrollRectToVisible(table.getCellRect(row, 0, true));
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Clicks the first enabled button under {@code root} whose text contains {@code text}; false when there is none. */
    public static boolean click(Component root, String text) {
        for (Component component : breadthFirst(root)) {
            if (component instanceof AbstractButton button && button.isShowing() && button.isEnabled() && button.getText() != null
                    && button.getText().contains(text)) {
                button.doClick();
                return true;
            }
        }
        return false;
    }

    /** Clicks the showing, enabled button named {@code name} under {@code root}; false when there is none. */
    public static boolean clickNamed(Component root, String name) {
        for (Component component : breadthFirst(root)) {
            if (component instanceof AbstractButton button && name.equals(button.getName()) && button.isShowing() && button.isEnabled()) {
                button.doClick();
                return true;
            }
        }
        return false;
    }

    /** The first showing component of {@code type} under {@code root}, or null. */
    public static <T> T find(Component root, Class<T> type) {
        for (Component component : breadthFirst(root)) {
            if (type.isInstance(component) && component.isShowing()) return type.cast(component);
        }
        return null;
    }

    private static Iterable<Component> breadthFirst(Component root) {
        Deque<Component> queue = new ArrayDeque<>();
        java.util.List<Component> order = new java.util.ArrayList<>();
        if (root != null) queue.add(root);
        while (!queue.isEmpty()) {
            Component next = queue.poll();
            order.add(next);
            if (next instanceof Container container) {
                for (Component child : container.getComponents()) queue.add(child);
            }
        }
        return order;
    }
}
