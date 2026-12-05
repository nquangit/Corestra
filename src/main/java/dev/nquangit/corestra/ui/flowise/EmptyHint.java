package dev.nquangit.corestra.ui.flowise;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.UIManager;
import java.awt.BorderLayout;

/** Wraps a table in a scroll pane with a one-line hint that is shown only while the table is empty. */
final class EmptyHint {
    private EmptyHint() {
    }

    static JComponent wrap(JTable table, String hint) {
        JLabel label = new JLabel(hint);
        label.setName("emptyHint");
        label.setForeground(UIManager.getColor("Label.disabledForeground"));
        label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        Runnable update = () -> label.setVisible(table.getRowCount() == 0);
        table.getModel().addTableModelListener(event -> update.run());
        update.run();
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }
}
