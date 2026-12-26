package dev.nquangit.corestra.ui.manual;

import org.junit.jupiter.api.Test;

import java.awt.Canvas;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class ManualVariablesViewTest {
    @Test void sourceComesFromThePrefixAndRowsAreOrderedBySourceThenKey() {
        assertEquals(ManualVariablesView.Source.CREDENTIALS, ManualVariablesView.Source.of("credentials.username"));
        assertEquals(ManualVariablesView.Source.AUTH, ManualVariablesView.Source.of("auth.AccessToken"));
        assertEquals(ManualVariablesView.Source.DATA, ManualVariablesView.Source.of("data.id"));
        assertEquals(ManualVariablesView.Source.VARIABLE, ManualVariablesView.Source.of("csrf"));
        Map<String, String> values = new TreeMap<>(Map.of("csrf", "1", "auth.token", "2", "credentials.user", "3", "data.id", "4"));
        List<String> keys = new ArrayList<>();
        values.entrySet().stream().sorted(ManualVariablesView.ORDER).forEach(e -> keys.add(e.getKey()));
        assertEquals(List.of("credentials.user", "auth.token", "data.id", "csrf"), keys);
    }

    @Test void detailStacksUnderTheTableInTheNarrowColumn() {
        org.junit.jupiter.api.Assertions.assertTrue(ManualVariablesView.stackedAt(450));
        org.junit.jupiter.api.Assertions.assertFalse(ManualVariablesView.stackedAt(900));
    }
    @Test void stackedDetailKeepsItsMinimumAndTheUsersHeight() {
        assertEquals(400 - 180, ManualVariablesView.stackedDivider(400, 0));
        assertEquals(250 - ManualVariablesView.MIN_DETAIL, ManualVariablesView.stackedDivider(250, 0));
        assertEquals(400 - 200, ManualVariablesView.stackedDivider(400, 200));
        assertEquals(400 - ManualVariablesView.MIN_DETAIL, ManualVariablesView.stackedDivider(400, 30));
    }

    @Test void longValueTooltipIsCapped() {
        var model = new javax.swing.table.DefaultTableModel(new Object[]{"Key", "Value"}, 0);
        var table = new javax.swing.JTable(model);
        new ManualVariablesView(table, model, new javax.swing.JPanel(), row -> { });
        String jwt = "eyJ" + "a".repeat(5000);
        model.addRow(new Object[]{"auth.token", jwt});
        table.getColumnModel().getColumn(1).setWidth(120);
        var cell = (javax.swing.JComponent) table.getCellRenderer(0, 1).getTableCellRendererComponent(table, jwt, false, false, 0, 1);
        String tip = cell.getToolTipText();
        assertNotNull(tip);
        assertTrue(tip.length() < dev.nquangit.corestra.ui.component.Tooltips.MAX_CHARS + 40, tip.length() + "");
        assertTrue(tip.lines().allMatch(l -> l.length() <= dev.nquangit.corestra.ui.component.Tooltips.LINE_CHARS + 20));
    }

    @Test void decodesJwtPayloadAndPrettyJsonOnly() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhbGljZSIsImV4cCI6MTc5NzQ3OTAwMH0.sig";
        assertTrue(ManualVariablesView.decode(jwt).contains("\"sub\" : \"alice\""));
        assertTrue(ManualVariablesView.decode("Bearer " + jwt).startsWith("JWT payload"));
        assertTrue(ManualVariablesView.decode("{\"a\":1}").startsWith("JSON:"));
        assertNull(ManualVariablesView.decode("plain value"));
        assertNull(ManualVariablesView.decode("{not json"));
        String text = ManualVariablesView.inspect("auth.token", "x", "old");
        assertTrue(text.startsWith("Auth state · changed by the last run (was: old)"));
    }

    @Test void keyColumnFitsTheLongestKeyWithinLimits() {
        var metrics = new Canvas().getFontMetrics(new Font(Font.DIALOG, Font.PLAIN, 12));
        int shortKeys = ManualVariablesView.keyColumnWidth(metrics, List.of("a"), 1000);
        assertEquals(140, shortKeys);
        int longKey = ManualVariablesView.keyColumnWidth(metrics, List.of("credentials.a.very.long.variable.name.for.testing"), 1000);
        assertTrue(longKey > 140 && longKey <= 450);
        assertEquals(270, ManualVariablesView.keyColumnWidth(metrics, List.of("x".repeat(400)), 600), "capped at 45%");
    }

    @Test void keyColumnIsFittedInARealTableAndAddedRowsKeepIt() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var model = new javax.swing.table.DefaultTableModel(new Object[]{"Variable", "Value"}, 0);
        var table = new javax.swing.JTable(model);
        var frame = new javax.swing.JFrame();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            table.setAutoResizeMode(javax.swing.JTable.AUTO_RESIZE_LAST_COLUMN);
            var view = new ManualVariablesView(table, model, new javax.swing.JPanel(), row -> { });
            frame.add(view.withDetail(new javax.swing.JScrollPane(table)));
            frame.setSize(1000, 300); frame.setVisible(true);
        });
        flush();
        javax.swing.SwingUtilities.invokeAndWait(() -> model.addRow(new Object[]{"", ""}));
        flush();
        int blank = table.getColumnModel().getColumn(0).getWidth();
        javax.swing.SwingUtilities.invokeAndWait(() -> model.setValueAt("credentials.username.for.the.admin.account", 0, 0));
        flush();
        int wide = table.getColumnModel().getColumn(0).getWidth();
        javax.swing.SwingUtilities.invokeAndWait(() -> { // Burp's header leaves the last column marked as resizing
            table.getTableHeader().setResizingColumn(table.getColumnModel().getColumn(1));
            model.addRow(new Object[]{"auth.x", "1"});
        });
        flush();
        int stale = table.getColumnModel().getColumn(0).getWidth();
        javax.swing.SwingUtilities.invokeAndWait(frame::dispose);
        assertTrue(blank >= 140, "blank row: " + blank);
        assertTrue(wide > blank, "long key widens: " + wide);
        assertEquals(wide, stale, "a stale resizing mark does not squeeze the key column");
    }

    @Test void aLongValueIsCutWithANoteAndOpensWhole() throws Exception {
        var model = new javax.swing.table.DefaultTableModel(new Object[]{"Variable", "Value"}, 0);
        var table = new javax.swing.JTable(model);
        var opened = new java.util.ArrayList<Integer>();
        javax.swing.JTextArea[] detail = new javax.swing.JTextArea[1];
        javax.swing.JComponent[] root = new javax.swing.JComponent[1];
        String big = "x".repeat(2 * ManualVariablesView.DECODED);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var view = new ManualVariablesView(table, model, new javax.swing.JPanel(), opened::add);
            root[0] = view.withDetail(new javax.swing.JScrollPane(table));
            model.addRow(new Object[]{"small", "1"}); model.addRow(new Object[]{"page", big});
            table.setRowSelectionInterval(1, 1);
            detail[0] = find(root[0], javax.swing.JTextArea.class, null);
            assertTrue(detail[0].getText().length() < ManualVariablesView.SHOWN + 200, "cut: " + detail[0].getText().length());
            assertFalse(detail[0].isEditable());
            var note = find(root[0], javax.swing.JComponent.class, "manualVariableCut");
            assertNotNull(note);
            find(note, javax.swing.JButton.class, null).doClick();
            assertEquals(List.of(1), opened);
            assertTrue(view.tooLong(1)); assertFalse(view.tooLong(0));
            assertEquals(big, model.getValueAt(1, 1), "the row keeps the whole value");
            table.setRowSelectionInterval(0, 0);
            assertNull(find(root[0], javax.swing.JComponent.class, "manualVariableCut"));
        });
    }

    @Test void theFilterAppearsWithManyRowsAndSaysWhatItHides() throws Exception {
        var model = new javax.swing.table.DefaultTableModel(new Object[]{"Variable", "Value"}, 0);
        var table = new javax.swing.JTable(model);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var view = new ManualVariablesView(table, model, new javax.swing.JPanel(), row -> { });
            var root = view.withDetail(new javax.swing.JScrollPane(table));
            model.addRow(new Object[]{"one", "1"});
            assertFalse(view.filterField().isVisible());
            for (int i = 0; i < 20; i++) model.addRow(new Object[]{"key" + i, "v"});
            view.filterField().setText("ONE");
            assertEquals(1, table.getRowCount());
            assertEquals("1 of 21", view.filterField().countText());
            var all = find(root, javax.swing.JButton.class, "manualVariableShowAll");
            assertEquals("20 hidden · Show all", all.getText());
            all.doClick();
            assertEquals(21, table.getRowCount());
        });
        flush();
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
    }

    private static <T extends java.awt.Component> T find(java.awt.Container root, Class<T> type, String name) {
        for (var c : root.getComponents()) {
            if (type.isInstance(c) && (name == null || name.equals(c.getName()))) return type.cast(c);
            if (c instanceof java.awt.Container k) { T hit = find(k, type, name); if (hit != null) return hit; }
        }
        return null;
    }

    @Test void clearingRowsWhileOneIsSelectedDoesNotThrow() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var model = new javax.swing.table.DefaultTableModel(new Object[]{"Variable", "Value"}, 0);
        var table = new javax.swing.JTable(model);
        var errors = new java.util.ArrayList<Throwable>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            new ManualVariablesView(table, model, new javax.swing.JPanel(), row -> { });
            model.addRow(new Object[]{"auth.a", "1"}); model.addRow(new Object[]{"auth.b", "2"});
            table.setRowSelectionInterval(1, 1);
            try { model.setRowCount(0); model.addRow(new Object[]{"data.x", "3"}); } catch (Throwable t) { errors.add(t); }
        });
        flush();
        assertTrue(errors.isEmpty(), () -> "switching actor threw " + errors);
    }

    private static String widthsOf(javax.swing.JTable t) {
        var m = t.getColumnModel();
        return "table=" + t.getWidth() + " key=" + m.getColumn(0).getWidth() + "/" + m.getColumn(0).getPreferredWidth()
                + " value=" + m.getColumn(1).getWidth() + "/" + m.getColumn(1).getPreferredWidth();
    }

    private static void flush() throws Exception {
        for (int i = 0; i < 5; i++) { Thread.sleep(60); javax.swing.SwingUtilities.invokeAndWait(() -> { }); }
    }
}
