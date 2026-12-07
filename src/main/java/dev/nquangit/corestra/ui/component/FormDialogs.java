package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/**
 * OK/Cancel form dialogs that fit small screens: resizable, bounded to the owner's monitor,
 * scrolled when the form is taller than the screen, polished like the main tabs, and with any
 * in-progress table cell edit committed before the caller reads the form.
 */
public final class FormDialogs {
    private FormDialogs() {
    }

    /**
     * Shows {@code content} in a modal OK/Cancel dialog.
     *
     * @return {@code true} when the user pressed OK
     */
    public static boolean showForm(Component parent, JComponent content, String title) {
        UiPolish.apply(content);
        JComponent body = content;
        Rectangle screen = usableScreen(parent);
        Dimension preferred = content.getPreferredSize();
        if (screen != null && (preferred.height > screen.height - 140 || preferred.width > screen.width - 60)) {
            JScrollPane scroll = new JScrollPane(content);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            scroll.setPreferredSize(new Dimension(Math.min(preferred.width + 20, screen.width - 60),
                    Math.min(preferred.height + 4, screen.height - 140)));
            body = scroll;
        }
        JOptionPane pane = new JOptionPane(body, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
        JDialog dialog = pane.createDialog(parent, title);
        dialog.setResizable(true);
        if (screen != null) {
            dialog.setSize(Math.min(dialog.getWidth(), screen.width), Math.min(dialog.getHeight(), screen.height));
            dialog.setLocationRelativeTo(parent);
        }
        autoFit(dialog);
        dialog.setVisible(true);
        dialog.dispose();
        Object value = pane.getValue();
        commitEdits(content);
        return value instanceof Integer option && option == JOptionPane.OK_OPTION;
    }

    /**
     * Refits {@code window} whenever a component inside it is shown or hidden (for example rule
     * fields that appear for one extractor type): the height follows the content, the width only
     * grows so a user's wider layout is kept, and the window never exceeds or leaves its screen.
     * The listener is removed when the window closes.
     */
    public static void autoFit(Window window) {
        if (window == null || GraphicsEnvironment.isHeadless()) return;
        boolean[] pending = {false};
        AWTEventListener listener = event -> {
            int id = event.getID();
            if ((id != ComponentEvent.COMPONENT_SHOWN && id != ComponentEvent.COMPONENT_HIDDEN)
                    || !(event.getSource() instanceof Component source) || source == window
                    || !window.isShowing() || !SwingUtilities.isDescendingFrom(source, window)
                    || SwingUtilities.getAncestorOfClass(JPopupMenu.class, source) != null || pending[0]) {
                return;
            }
            pending[0] = true; // one refit per burst of visibility changes
            SwingUtilities.invokeLater(() -> {
                pending[0] = false;
                fitToContent(window);
            });
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.COMPONENT_EVENT_MASK);
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                Toolkit.getDefaultToolkit().removeAWTEventListener(listener);
            }
        });
    }

    static void fitToContent(Window window) {
        if (!window.isShowing()) return;
        Rectangle screen = usableScreen(window);
        Dimension preferred = window.getPreferredSize();
        int width = Math.max(window.getWidth(), preferred.width);
        int height = preferred.height;
        if (screen != null) {
            width = Math.min(width, screen.width);
            height = Math.min(height, screen.height);
        }
        if (width == window.getWidth() && height == window.getHeight()) return;
        Rectangle bounds = new Rectangle(window.getX(), window.getY(), width, height);
        if (screen != null) {
            bounds.x = Math.max(screen.x, Math.min(bounds.x, screen.x + screen.width - width));
            bounds.y = Math.max(screen.y, Math.min(bounds.y, screen.y + screen.height - height));
        }
        window.setBounds(bounds);
        window.validate();
    }

    /** Commits every in-progress table cell edit below {@code root} so models hold the typed values. */
    public static void commitEdits(Component root) {
        if (root instanceof JTable table && table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                commitEdits(child);
            }
        }
    }

    private static Rectangle usableScreen(Component parent) {
        if (GraphicsEnvironment.isHeadless()) return null;
        GraphicsConfiguration configuration = parent == null ? null : parent.getGraphicsConfiguration();
        if (configuration == null) {
            configuration = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
        }
        Rectangle bounds = configuration.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
        return new Rectangle(bounds.x + insets.left, bounds.y + insets.top,
                bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
    }
}
