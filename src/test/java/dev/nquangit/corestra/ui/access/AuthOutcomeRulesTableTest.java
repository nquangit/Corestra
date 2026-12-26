package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleOptions;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.ui.access.AuthOutcomeRows.Cells;
import dev.nquangit.corestra.ui.access.AuthOutcomeRows.Row;
import org.junit.jupiter.api.Test;

import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthOutcomeRulesTableTest {
    @Test
    void untouchedLegacyRulesRoundTripAsStored() throws Exception {
        AuthFailureRule legacyStatus = new AuthFailureRule("a", "Custom name", true, AuthRuleType.STATUS_CODE, "401", "");
        AuthFailureRule legacyBody = new AuthFailureRule("b", "B", false, AuthRuleType.BODY_CONTAINS, "expired", "");
        AuthFailureRule legacyHeader = new AuthFailureRule("c", "C", true, AuthRuleType.HEADER_EXISTS, "WWW-Authenticate", "");
        AuthSuccessRule success = new AuthSuccessRule("s", "S", true, AuthRuleType.STATUS_CODE, "200", "");
        List<AuthFailureRule> stored = List.of(legacyStatus, legacyBody, legacyHeader);
        SwingUtilities.invokeAndWait(() -> {
            var failures = new AuthOutcomeRulesTable("Failure Rules", stored, false, true);
            List<AuthFailureRule> back = failures.failureRules();
            assertEquals(stored, back);
            for (int i = 0; i < stored.size(); i++) assertSame(stored.get(i), back.get(i), "same stored object");
            var successes = new AuthOutcomeRulesTable("Success Rules", List.of(success), true);
            assertSame(success, successes.successRules().getFirst());
            assertEquals(3, failures.ruleCount());
        });
    }

    @Test
    void legacyRowsShowInTheCurrentFormAndEditsRebuildThem() {
        AuthFailureRule legacy = new AuthFailureRule("f", "F", true, AuthRuleType.BODY_CONTAINS, "expired", "");
        Row row = AuthOutcomeRows.of(legacy);
        assertEquals(AuthRuleType.BODY, row.cells().type());
        assertEquals(StepConditionOperator.CONTAINS, row.cells().operator());
        assertEquals("expired", row.cells().value());
        assertSame(legacy, AuthOutcomeRows.toFailure(row, false));

        Cells c = row.cells();
        Row edited = row.withCells(new Cells(c.enabled(), c.group(), c.type(), c.selector(), c.operator(), "expired!",
                c.negate(), c.ignoreCase(), c.appliesTo()));
        AuthFailureRule saved = AuthOutcomeRows.toFailure(edited, false);
        assertEquals("f", saved.id());
        assertEquals(AuthRuleType.BODY, saved.type());
        assertEquals("expired!", saved.expectedValue());
        assertEquals(StepConditionOperator.CONTAINS, saved.options().operator());
        assertFalse(saved.options().ignoreCase(), "legacy rules stay case-sensitive");

        Cells header = AuthOutcomeRows.withType(edited.cells(), AuthRuleType.HEADER, false);
        assertEquals(StepConditionOperator.EXISTS, header.operator());
        assertEquals("", header.value());
        Row headerRow = edited.withCells(new Cells(true, 3, AuthRuleType.HEADER, "WWW-Authenticate",
                StepConditionOperator.EXISTS, "", true, false, AuthRuleScope.TARGET));
        saved = AuthOutcomeRows.toFailure(headerRow, false);
        assertEquals("WWW-Authenticate", saved.expression());
        assertEquals(3, saved.options().group());
        assertTrue(saved.options().negate());
        assertEquals(AuthRuleScope.TARGET, saved.options().appliesTo());
        assertEquals("NOT (header[WWW-Authenticate] exists)", saved.name());

        Cells status = AuthOutcomeRows.withType(headerRow.cells(), AuthRuleType.STATUS_CODE, false);
        assertEquals("401", status.value(), "403 is opt-in");
        assertEquals("", AuthOutcomeRows.toFailure(headerRow.withCells(status), false).expression());
    }

    @Test
    void andGroupsSurviveAndSuccessRulesNeverNarrowScope() throws Exception {
        AuthRuleOptions and = new AuthRuleOptions(StepConditionOperator.IN, 4, false, false, AuthRuleScope.TARGET);
        AuthFailureRule first = new AuthFailureRule("1", "1", true, AuthRuleType.STATUS_CODE, "", "401,403", and);
        AuthFailureRule second = new AuthFailureRule("2", "2", true, AuthRuleType.HEADER, "WWW-Authenticate", "",
                new AuthRuleOptions(StepConditionOperator.EXISTS, 4, false, false, AuthRuleScope.ANY));
        SwingUtilities.invokeAndWait(() -> {
            var table = new AuthOutcomeRulesTable("Failure Rules", List.of(first, second), false, true);
            List<AuthFailureRule> back = table.failureRules();
            assertEquals(2, back.size());
            assertEquals(back.get(0).options().group(), back.get(1).options().group(), "still one AND card");
            assertTrue(back.get(0).options().group() > 0);
        });
        Row success = AuthOutcomeRows.blank(true).withCells(new Cells(true, 0, AuthRuleType.STATUS_CODE, "",
                StepConditionOperator.EQUALS, "200", false, false, AuthRuleScope.TARGET));
        assertEquals(AuthRuleScope.ANY, AuthOutcomeRows.toSuccess(success).options().appliesTo());
    }

    @Test
    void typedValuesAreReadLiveAndNotifyListenersAndClearAllEmpties() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(
                    new AuthFailureRule("f1", "Failure 401", true, AuthRuleType.BODY_CONTAINS, "expired", "")), false);
            List<List<AuthFailureRule>> seen = new ArrayList<>();
            rules.addChangeListener(() -> seen.add(rules.failureRules()));
            JTextField value = fields(rules).stream().filter(f -> "expired".equals(f.getText())).findFirst().orElseThrow();
            value.setText("gone");
            assertEquals("gone", rules.failureRules().getFirst().expectedValue());
            assertEquals("f1", rules.failureRules().getFirst().id());
            assertFalse(seen.isEmpty());
            assertEquals("gone", seen.getLast().getFirst().expectedValue());
            rules.clearAllRows();
            assertEquals(List.of(), rules.failureRules());
            assertEquals(List.of(), seen.getLast());
        });
    }

    @Test
    void aaIsNotOfferedForANumber() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(
                    new AuthFailureRule("a", "A", true, AuthRuleType.STATUS_CODE, "", "400",
                            new AuthRuleOptions(StepConditionOperator.NUMERIC_GTE, 0, false, false, AuthRuleScope.ANY)),
                    new AuthFailureRule("b", "B", true, AuthRuleType.BODY_CONTAINS, "expired", "")), false);
            assertEquals(List.of(false, true), all(rules, JToggleButton.class).stream()
                    .filter(b -> "Aa".equals(b.getText())).map(java.awt.Component::isVisible).toList());
        });
    }

    @Test
    void aaMeansMatchCaseAsInTheOtherEditorsAndTheStoredFlagKeepsItsMeaning() throws Exception {
        AuthFailureRule legacy = new AuthFailureRule("a", "A", true, AuthRuleType.BODY_CONTAINS, "expired", "");
        AuthFailureRule ignoring = new AuthFailureRule("b", "B", true, AuthRuleType.BODY, "", "expired",
                new AuthRuleOptions(StepConditionOperator.CONTAINS, 0, false, true, AuthRuleScope.ANY));
        SwingUtilities.invokeAndWait(() -> {
            var rules = new AuthOutcomeRulesTable("Failure Rules", List.of(legacy, ignoring), false);
            List<JToggleButton> aa = all(rules, JToggleButton.class).stream().filter(b -> "Aa".equals(b.getText())).toList();
            assertTrue(aa.get(0).isSelected(), "a rule from before the option matches case");
            assertFalse(aa.get(1).isSelected(), "ignoreCase = Aa off");
            assertSame(legacy, rules.failureRules().get(0));
            assertSame(ignoring, rules.failureRules().get(1));

            aa.get(0).doClick();
            aa.get(1).doClick();
            assertTrue(rules.failureRules().get(0).options().ignoreCase(), "Aa off is stored as ignoreCase");
            assertFalse(rules.failureRules().get(1).options().ignoreCase(), "Aa on is stored as case-sensitive");
            aa.get(0).doClick();
            aa.get(1).doClick();
            assertSame(legacy, rules.failureRules().get(0), "back to what was stored");
            assertSame(ignoring, rules.failureRules().get(1));
        });
    }

    private static List<JTextField> fields(Container root) {
        return all(root, JTextField.class);
    }

    private static <T> List<T> all(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) out.add(type.cast(child));
            if (child instanceof Container container) out.addAll(all(container, type));
        }
        return out;
    }
}
