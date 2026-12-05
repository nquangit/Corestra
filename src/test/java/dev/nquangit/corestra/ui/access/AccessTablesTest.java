package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessTablesTest {
    @Test
    void uniqueLabelsSuffixOnlyRepeatedNames() {
        assertEquals(List.of("Login", "Admin", "Login (2)", "Login (3)"),
                AccessTables.uniqueLabels(List.of("Login", "Admin", "Login", "Login")));
    }

    @Test
    void keyValueValuesIncludeTheCellBeingTyped() throws Exception {
        KeyValueTablePanel panel = new KeyValueTablePanel(Map.of("user", "alice"));
        JTable table = table(panel);
        AtomicReference<Map<String, String>> values = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(table.editCellAt(0, 1));
            ((JTextField) table.getEditorComponent()).setText("bob");
            values.set(panel.values());
            assertTrue(table.isEditing());
        });
        assertEquals(Map.of("user", "bob"), values.get());
        assertEquals(Boolean.TRUE, table.getClientProperty("terminateEditOnFocusLost"));
    }

    @Test
    void outcomeRulesIncludeTheCellBeingTypedAndChangeListenersMayReadRules() throws Exception {
        AuthOutcomeRulesTable rules = new AuthOutcomeRulesTable("Failure Rules", List.of(
                new AuthFailureRule("f1", "Failure 401", true, AuthRuleType.STATUS_CODE, "401", "")), false);
        AtomicReference<List<AuthFailureRule>> seenByListener = new AtomicReference<>();
        rules.addChangeListener(() -> seenByListener.set(rules.failureRules()));
        JTable table = table(rules);
        AtomicReference<List<AuthFailureRule>> whileEditing = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(table.editCellAt(0, 2));
            ((JTextField) table.getEditorComponent()).setText("403");
            whileEditing.set(rules.failureRules());
            rules.stopEditing();
            assertFalse(table.isEditing());
        });
        assertEquals("403", whileEditing.get().getFirst().expression());
        assertEquals("403", seenByListener.get().getFirst().expression());
        assertEquals("f1", seenByListener.get().getFirst().id());
    }

    private static JTable table(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTable table) return table;
            if (child instanceof Container container) {
                JTable found = table(container);
                if (found != null) return found;
            }
        }
        return null;
    }
}
