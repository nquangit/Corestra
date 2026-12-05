package dev.nquangit.corestra.ui.component;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.ListModel;
import javax.swing.UIManager;
import javax.swing.table.TableModel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/** Tables and lists that paint one short hint (e.g. "Right-click to add a rule") while they are empty. */
public final class EmptyHint {
    private EmptyHint() {
    }

    /** Creates a table that shows {@code hint} while it has no rows. */
    public static JTable table(TableModel model, String hint) {
        return new JTable(model) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getRowCount() == 0) paintHint(this, graphics, hint);
            }
        };
    }

    /** Creates a list that shows {@code hint} while it has no items. */
    public static <T> JList<T> list(ListModel<T> model, String hint) {
        return new JList<>(model) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getModel().getSize() == 0) paintHint(this, graphics, hint);
            }
        };
    }

    private static void paintHint(JComponent component, Graphics graphics, String hint) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Color color = UIManager.getColor("Label.disabledForeground");
            g.setColor(color == null ? Color.GRAY : color);
            g.setFont(component.getFont());
            Rectangle visible = component.getVisibleRect();
            int x = visible.x + Math.max(8, (visible.width - g.getFontMetrics().stringWidth(hint)) / 2);
            g.drawString(hint, x, visible.y + 12 + g.getFontMetrics().getAscent());
        } finally {
            g.dispose();
        }
    }
}
