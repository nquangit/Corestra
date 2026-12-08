package dev.nquangit.corestra.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTargetingTest {
    private static final SessionTrafficContext REQUEST = new SessionTrafficContext("REPEATER", false, "GET",
            "app.example.com", "/api/me", List.of("Host: app.example.com", "x-corestra-user: Bob"), "", "https", 443);

    @Test
    void addsLiteralHeadersAndListsDisabledProfiles() {
        SessionProfile alice = profile("Alice", false, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HOST, "", "^app\\.example\\.com$"),
                criterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Alice$"),
                criterion(SessionCriterionType.HEADER, "X-Debug", ""))));

        List<SessionTargeting.Candidate> plan = SessionTargeting.plan(List.of(SessionProfile.general(), alice), REQUEST);

        assertEquals(1, plan.size());
        SessionTargeting.Candidate candidate = plan.getFirst();
        assertTrue(candidate.selectable());
        assertEquals(List.of(new SessionHeaderChoice("Alice", "X-Corestra-User", "Alice"),
                new SessionHeaderChoice("Alice", "X-Debug", "1")), candidate.headers());
        assertTrue(alice.scope().matches(SessionTargeting.withHeaders(REQUEST, candidate.headers())));
    }

    @Test
    void hostAndOtherNonHeaderConditionsAreNeverRewritten() {
        SessionProfile otherHost = profile("Other host", true, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HOST, "", "^admin\\.example\\.com$"),
                criterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Ann$"))));
        SessionProfile hostHeader = profile("Host header", true, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HEADER, "Host", "^admin\\.example\\.com$"))));
        SessionProfile regex = profile("Regex", true, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HEADER, "X-Role", "^(a|b)$"))));
        SessionProfile burp = profile("Burp scope", true, SessionScope.burpTargetScope());

        List<SessionTargeting.Candidate> plan = SessionTargeting.plan(List.of(otherHost, hostHeader, regex, burp), REQUEST);

        assertEquals(List.of("host mismatch: needs ^admin\\.example\\.com$", "host mismatch: needs ^admin\\.example\\.com$",
                "header X-Role: needs ^(a|b)$", "outside Burp target scope"),
                plan.stream().map(SessionTargeting.Candidate::reason).toList());
        assertTrue(plan.stream().noneMatch(SessionTargeting.Candidate::selectable));
    }

    @Test
    void picksTheSatisfiableRuleNeedingFewestHeadersAndWarnsWhenAnotherProfileWins() {
        SessionProfile bob = profile("Bob", true, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Bob$"))));
        SessionProfile multi = profile("Multi", true, new SessionScope(SessionScopeMode.CUSTOM, List.of(), List.of(
                new SessionScopeRule("admin host", List.of(criterion(SessionCriterionType.HOST, "", "^admin$"))),
                new SessionScopeRule("two", List.of(criterion(SessionCriterionType.HEADER, "A", "^1$"),
                        criterion(SessionCriterionType.HEADER, "B", "^2$"))),
                new SessionScopeRule("one", List.of(criterion(SessionCriterionType.HEADER, "C", "^3$"))))));

        List<SessionTargeting.Candidate> plan = SessionTargeting.plan(List.of(bob, multi), REQUEST);

        assertEquals(List.of(), plan.getFirst().headers());
        assertEquals("", plan.getFirst().warning());
        assertEquals(List.of(new SessionHeaderChoice("Multi / one", "C", "3")), plan.get(1).headers());
        assertEquals("Bob matches first", plan.get(1).warning());
    }

    @Test
    void conflictingHeaderConditionsAreNotSelectable() {
        SessionProfile conflict = profile("Conflict", true, SessionScope.custom(List.of(
                criterion(SessionCriterionType.HEADER, "X-User", "^a$"),
                criterion(SessionCriterionType.HEADER, "X-User", "^b$"))));

        SessionTargeting.Candidate candidate = SessionTargeting.plan(List.of(conflict), REQUEST).getFirst();

        assertFalse(candidate.selectable());
        assertEquals("X-User conditions conflict", candidate.reason());
    }

    private static SessionScopeCriterion criterion(SessionCriterionType type, String selector, String pattern) {
        return new SessionScopeCriterion(type, selector, pattern);
    }

    private static SessionProfile profile(String name, boolean enabled, SessionScope scope) {
        return new SessionProfile(name.toLowerCase(), name, enabled, false, scope, null, null, null, List.of(), List.of());
    }
}
