package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JCheckBox;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.Component;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwitchCellsTest {
    @Test
    void onColumnsPaintSwitchesAndPickColumnsKeepCheckBoxes() {
        DefaultTableModel model = new DefaultTableModel(new Object[]{"On", "Add", "Name"}, 0) {
            @Override public Class<?> getColumnClass(int column) { return column < 2 ? Boolean.class : String.class; }
        };
        model.addRow(new Object[]{true, false, "x"});
        JTable table = new JTable(model);
        SwitchCells.install(table);
        SwitchCells.install(table); // twice = once

        Component on = table.prepareRenderer(table.getCellRenderer(0, 0), 0, 0);
        Component add = table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1);

        assertInstanceOf(SwitchBox.class, on);
        assertTrue(((SwitchBox) on).isSelected());
        assertInstanceOf(JCheckBox.class, add);
        assertFalse(add instanceof SwitchBox);
    }
}
