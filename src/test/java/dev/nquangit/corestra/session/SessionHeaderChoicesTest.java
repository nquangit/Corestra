package dev.nquangit.corestra.session;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionHeaderChoicesTest {

    @Test
    void literalUnescapesSimpleAnchoredRegexes() {
        assertEquals(Optional.of("Alice"), SessionHeaderChoices.literal("^Alice$"));
        assertEquals(Optional.of("Alice"), SessionHeaderChoices.literal("Alice"));
        assertEquals(Optional.of("a.b (x)"), SessionHeaderChoices.literal("^a\\.b \\(x\\)$"));
        assertEquals(Optional.of("a.b+c"), SessionHeaderChoices.literal("^" + Pattern.quote("a.b+c") + "$"));
        assertEquals(Optional.of("cost$"), SessionHeaderChoices.literal("^cost\\$$"));
        assertEquals(Optional.of(""), SessionHeaderChoices.literal(""));
    }

    @Test
    void literalRejectsRealRegexes() {
        for (String regex : List.of("^Al.ce$", "^(Alice|Bob)$", "^\\d+$", "Alice*", "^[ab]$", "^a$b", "^\\QAlice")) {
            assertEquals(Optional.empty(), SessionHeaderChoices.literal(regex), regex);
        }
    }

    @Test
    void literalRejectsControlCharacters() {
        assertEquals(Optional.empty(), SessionHeaderChoices.literal("^a\\\nb$"));
    }

    @Test
    void derivesChoicesFromEnabledSelectionAndCustomProfiles() {
        SessionSelectionConfig selection = new SessionSelectionConfig(true, null, List.of("REPEATER"), 300, "X-User-Selection");
        SessionProfile alice = profile("p1", "Alice", true, SessionScope.custom(List.of(
                new SessionScopeCriterion(SessionCriterionType.HOST, "", "example"),
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Alice$"))));
        SessionProfile regexy = profile("p2", "Regex", true, SessionScope.custom(List.of(
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^(a|b)$"))));
        SessionProfile disabled = profile("p3", "Off", false, SessionScope.custom(List.of(
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Off$"))));
        SessionProfile withRules = profile("p4", "Bob", true, new SessionScope(SessionScopeMode.CUSTOM, List.of(),
                List.of(new SessionScopeRule("api", List.of(
                        new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Role", "^\\Qadmin\\E$"))))));

        List<SessionHeaderChoice> choices = SessionHeaderChoices.from(selection,
                List.of(SessionProfile.general(), alice, regexy, disabled, withRules));

        assertEquals(List.of(
                new SessionHeaderChoice("Ask for session when sent", "X-User-Selection", "1"),
                new SessionHeaderChoice("Alice", "X-Corestra-User", "Alice"),
                new SessionHeaderChoice("Bob / api", "X-Role", "admin")), choices);
    }

    @Test
    void disabledSelectionContributesNothingAndDuplicatesCollapse() {
        SessionScope scope = SessionScope.custom(List.of(
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Alice$")));
        List<SessionHeaderChoice> choices = SessionHeaderChoices.from(SessionSelectionConfig.disabled(),
                List.of(profile("a", "Alice", true, scope), profile("b", "Alice copy", true, scope)));
        assertEquals(List.of(new SessionHeaderChoice("Alice", "X-Corestra-User", "Alice")), choices);
        assertTrue(SessionHeaderChoices.from(null, null).isEmpty());
    }

    private static SessionProfile profile(String id, String name, boolean enabled, SessionScope scope) {
        return new SessionProfile(id, name, enabled, false, scope, null, null, null, List.of(), List.of());
    }
}
