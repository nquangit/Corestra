package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;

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
        dialog.setVisible(true);
        dialog.dispose();
        Object value = pane.getValue();
        commitEdits(content);
        return value instanceof Integer option && option == JOptionPane.OK_OPTION;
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
