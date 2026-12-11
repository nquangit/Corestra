package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleScope;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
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
    void legacyRulesShowInTheNewColumnsAndChangingTypeResetsStaleValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AuthFailureRule legacy = new AuthFailureRule("f", "F", true, AuthRuleType.BODY_CONTAINS, "expired", "");
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(legacy), false, true);
            JTable table = (JTable) ((JScrollPane) rules.getComponent(0)).getViewport().getView();
            assertEquals(AuthRuleType.BODY, table.getValueAt(0, AuthOutcomeRulesTable.TYPE));
            assertEquals(StepConditionOperator.CONTAINS, table.getValueAt(0, AuthOutcomeRulesTable.OPERATOR));
            assertEquals("expired", table.getValueAt(0, AuthOutcomeRulesTable.VALUE));
            assertFalse(table.isCellEditable(0, AuthOutcomeRulesTable.SELECTOR), "body reads no selector");
            assertEquals(legacy, rules.failureRules().getFirst(), "an untouched row saves the stored rule as is");
            table.setValueAt("expired!", 0, AuthOutcomeRulesTable.VALUE);
            AuthFailureRule saved = rules.failureRules().getFirst();
            assertEquals(AuthRuleType.BODY, saved.type());
            assertEquals("expired!", saved.expectedValue());
            assertEquals(StepConditionOperator.CONTAINS, saved.options().operator());
            assertFalse(saved.options().ignoreCase(), "legacy rules stay case-sensitive");

            table.setValueAt(AuthRuleType.HEADER, 0, AuthOutcomeRulesTable.TYPE);
            assertEquals(StepConditionOperator.EXISTS, table.getValueAt(0, AuthOutcomeRulesTable.OPERATOR));
            assertEquals("", table.getValueAt(0, AuthOutcomeRulesTable.VALUE));
            assertFalse(table.isCellEditable(0, AuthOutcomeRulesTable.VALUE), "EXISTS needs no value");
            table.setValueAt("WWW-Authenticate", 0, AuthOutcomeRulesTable.SELECTOR);
            table.setValueAt(3, 0, AuthOutcomeRulesTable.GROUP);
            table.setValueAt(true, 0, AuthOutcomeRulesTable.NOT);
            table.setValueAt(AuthRuleScope.TARGET, 0, AuthOutcomeRulesTable.APPLIES_TO);
            saved = rules.failureRules().getFirst();
            assertEquals("WWW-Authenticate", saved.expression());
            assertEquals(3, saved.options().group());
            assertTrue(saved.options().negate());
            assertEquals(AuthRuleScope.TARGET, saved.options().appliesTo());
            assertEquals("NOT (header[WWW-Authenticate] exists)", saved.name());

            table.setValueAt(AuthRuleType.STATUS_CODE, 0, AuthOutcomeRulesTable.TYPE);
            assertEquals("401,403", table.getValueAt(0, AuthOutcomeRulesTable.VALUE));
            assertEquals("", rules.failureRules().getFirst().expression());
        });
    }
}
