package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import org.junit.jupiter.api.Test;

import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthOutcomeRulesTableTest {
    @Test
    void clearAllRemovesEveryRowAndNotifiesListeners() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(
                    new AuthFailureRule("a", "A", true, AuthRuleType.STATUS_CODE, "401", ""),
                    new AuthFailureRule("b", "B", true, AuthRuleType.BODY_CONTAINS, "expired", "")), false);
            int[] changes = {0};
            rules.addChangeListener(() -> changes[0]++);
            rules.clearAllRows();
            assertEquals(List.of(), rules.failureRules());
            assertTrue(changes[0] > 0, "single-row removes notify listeners; clear all must too");
        });
    }

    @Test
    void headerExistsGreysExpectedValueAndChangingTheKindOfRuleClearsStaleValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(new AuthFailureRule("f", "F", true,
                    AuthRuleType.BODY_CONTAINS, "expired", "session expired")), false);
            JTable table = (JTable) ((JScrollPane) rules.getComponent(0)).getViewport().getView();
            assertTrue(table.isCellEditable(0, 3));

            table.setValueAt(AuthRuleType.BODY_NOT_CONTAINS, 0, 1);
            assertEquals("expired", table.getValueAt(0, 2), "same kind keeps the text");

            table.setValueAt(AuthRuleType.HEADER_EXISTS, 0, 1);
            assertFalse(table.isCellEditable(0, 3));
            assertEquals("", table.getValueAt(0, 2));
            assertEquals("", table.getValueAt(0, 3));
            table.setValueAt("WWW-Authenticate", 0, 2);
            assertEquals("WWW-Authenticate", rules.failureRules().getFirst().expression());

            table.setValueAt(AuthRuleType.STATUS_CODE, 0, 1);
            assertEquals("401", table.getValueAt(0, 2));
            assertEquals(AuthRuleType.STATUS_CODE, rules.failureRules().getFirst().type());
        });
    }
}
