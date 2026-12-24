package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionWritesTest {
    private static InjectRule rule(InjectRule.Target target, String name) {
        return new InjectRule(name, name, true, target, name, InjectRule.ValueSourceType.STATIC, "", "v",
                InjectRule.WriteStrategy.OVERWRITE, List.of());
    }

    @Test void aFreshCsrfTokenIsNotAnotherUser() {
        var session = SessionWrites.of("bob", List.of(rule(InjectRule.Target.REQUEST_HEADER, "Authorization"),
                rule(InjectRule.Target.REQUEST_HEADER, "X-CSRF-Token"), rule(InjectRule.Target.REQUEST_FORM_FIELD, "authenticity_token")));
        assertEquals(List.of(), session.replacedBy(List.of(rule(InjectRule.Target.REQUEST_HEADER, "x-csrf-token"),
                rule(InjectRule.Target.REQUEST_FORM_FIELD, "authenticity_token"))));
        assertEquals(List.of("Header authorization"), session.replacedBy(List.of(rule(InjectRule.Target.REQUEST_HEADER, "authorization"))));
    }

    @Test void aCookieInsideTheCookieHeaderTheSessionWroteCounts() {
        var session = SessionWrites.of("bob", List.of(rule(InjectRule.Target.REQUEST_HEADER, "Cookie")));
        assertEquals(List.of("Cookie sid"), session.replacedBy(List.of(rule(InjectRule.Target.REQUEST_COOKIE, "sid"))));
    }
}
