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

    @Test
    void theEditorShownDuringAClickHasTheSameLookAndStillTogglesTheCell() {
        DefaultTableModel model = new DefaultTableModel(new Object[]{"On", "Add"}, 0) {
            @Override public Class<?> getColumnClass(int column) { return Boolean.class; }
        };
        model.addRow(new Object[]{true, false});
        JTable table = new JTable(model);
        SwitchCells.install(table);
        for (int column = 0; column < 2; column++) {
            boolean before = (Boolean) model.getValueAt(0, column);
            assertTrue(table.editCellAt(0, column));
            JCheckBox editor = assertInstanceOf(JCheckBox.class, table.getEditorComponent());
            assertTrue(column == 0 == editor instanceof SwitchBox);
            assertTrue(before == editor.isSelected());
            editor.doClick(0);
            assertFalse(table.isEditing());
            assertTrue(before != (Boolean) model.getValueAt(0, column));
        }
    }
}
