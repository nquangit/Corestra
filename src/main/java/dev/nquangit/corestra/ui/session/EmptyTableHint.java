package dev.nquangit.corestra.ui.session;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;

/** Scroll pane for a table plus a one-line hint shown only while the table has no visible rows. */
public final class EmptyTableHint {
    private EmptyTableHint() {
    }

    /** Wraps {@code table}; install any row sorter before calling so filtered views update the hint too. */
    public static JPanel wrap(JTable table, String hint) {
        JLabel label = new JLabel(hint);
        label.setForeground(UIManager.getColor("Label.disabledForeground"));
        label.setBorder(BorderFactory.createEmptyBorder(4, 4, 0, 4));
        Runnable update = () -> label.setVisible(table.getRowCount() == 0);
        // Later: the table's own model/sorter listeners must update the view row count first.
        table.getModel().addTableModelListener(event -> SwingUtilities.invokeLater(update));
        if (table.getRowSorter() != null) {
            table.getRowSorter().addRowSorterListener(event -> SwingUtilities.invokeLater(update));
        }
        update.run();
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        panel.add(label, BorderLayout.SOUTH);
        return panel;
    }
}
