package dev.nquangit.corestra.access.auth.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleOptions;
import dev.nquangit.corestra.access.auth.AuthRuleScope;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import dev.nquangit.corestra.access.auth.AuthSuccessRule;
import dev.nquangit.corestra.access.runner.TargetAuthFailureDetector;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static dev.nquangit.corestra.flow.control.StepConditionOperator.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRuleMatcherTest {
    private static final String LOGIN_OK = "HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nX-Session: abc\r\n\r\n"
            + "{\"status\":\"OK\",\"user\":{\"role\":\"admin\"},\"token\":\"eyJ\"}";
    private static final String LOGIN_BAD = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"error\":\"Invalid Password\"}";

    private static AuthSuccessRule rule(String name, AuthRuleType type, String expression, String value,
                                        StepConditionOperator op, int group, boolean negate, boolean ignoreCase) {
        return new AuthSuccessRule(name, name, true, type, expression, value,
                new AuthRuleOptions(op, group, negate, ignoreCase, AuthRuleScope.ANY));
    }

    private static Optional<String> match(List<?> rules, String raw, Map<String, String> variables) {
        AuthRuleMatcher.Subject subject = new AuthRuleMatcher.Subject(0, raw, variables);
        return AuthRuleMatcher.firstMatch(AuthRuleMatcher.Rule.of(rules), AuthRuleScope.ANY, subject, new ArrayList<>());
    }

    @Test
    void operatorsCoverStatusListsRangesRegexHeaderValuesAndCase() {
        assertTrue(match(List.of(rule("2xx", AuthRuleType.STATUS_CODE, "", "200,201,204", IN, 0, false, false)), LOGIN_OK, Map.of()).isPresent());
        assertTrue(match(List.of(rule("ok", AuthRuleType.STATUS_CODE, "", "300", NUMERIC_LT, 0, false, false)), LOGIN_OK, Map.of()).isPresent());
        assertTrue(match(List.of(rule("hdr", AuthRuleType.HEADER, "x-session", "^[a-z]+$", MATCHES_REGEX, 0, false, false)), LOGIN_OK, Map.of()).isPresent());
        assertFalse(match(List.of(rule("case", AuthRuleType.BODY, "", "invalid password", CONTAINS, 0, false, false)), LOGIN_BAD, Map.of()).isPresent());
        assertTrue(match(List.of(rule("nocase", AuthRuleType.BODY, "", "invalid password", CONTAINS, 0, false, true)), LOGIN_BAD, Map.of()).isPresent());
        assertTrue(match(List.of(rule("json", AuthRuleType.JSON_PATH, "user.role", "admin,owner", IN, 0, false, false)), LOGIN_OK, Map.of()).isPresent());
        assertTrue(match(List.of(rule("len", AuthRuleType.BODY_LENGTH, "", "20", NUMERIC_GT, 0, false, false)), LOGIN_OK, Map.of()).isPresent());
        assertTrue(match(List.of(rule("not", AuthRuleType.FULL_RESPONSE, "", "error", CONTAINS, 0, true, false)), LOGIN_OK, Map.of()).isPresent());
    }

    @Test
    void variablesAreReadWithOrWithoutTheAuthPrefix() {
        AuthSuccessRule token = rule("token", AuthRuleType.VARIABLE, "accessToken", "", EXISTS, 0, false, false);
        assertTrue(match(List.of(token), LOGIN_OK, Map.of("auth.accessToken", "eyJ")).isPresent());
        assertTrue(match(List.of(token), LOGIN_OK, Map.of("auth.accessToken", "")).isPresent()); // EXISTS = extracted, even empty
        assertFalse(match(List.of(token), LOGIN_OK, Map.of()).isPresent());
        AuthSuccessRule nonEmpty = rule("filled", AuthRuleType.VARIABLE, "auth.accessToken", "^.+$", MATCHES_REGEX, 0, false, false);
        assertFalse(match(List.of(nonEmpty), LOGIN_OK, Map.of("accessToken", "")).isPresent());
        assertTrue(match(List.of(nonEmpty), LOGIN_OK, Map.of("accessToken", "eyJ")).isPresent());
    }

    @Test
    void groupedRulesMustAllMatchWhileLoneRulesMatchAlone() {
        List<AuthSuccessRule> rules = List.of(
                rule("status", AuthRuleType.STATUS_CODE, "", "200", EQUALS, 1, false, false),
                rule("no error", AuthRuleType.BODY, "", "error", NOT_CONTAINS, 1, false, true));
        assertFalse(match(rules, LOGIN_BAD, Map.of()).isPresent()); // 200 but has an error: group fails
        assertEquals(Optional.of("status + no error"),
                match(rules, "HTTP/1.1 200 OK\r\n\r\n{\"ok\":true}", Map.of()));
    }

    @Test
    void legacyRulesKeepTheirOriginalMeaning() {
        AuthFailureRule body = new AuthFailureRule("f", "f", true, AuthRuleType.BODY_CONTAINS, "Invalid Password", "");
        AuthFailureRule caseDiff = new AuthFailureRule("c", "c", true, AuthRuleType.BODY_CONTAINS, "invalid password", "");
        AuthFailureRule status = new AuthFailureRule("s", "s", true, AuthRuleType.STATUS_CODE, "200", "");
        AuthFailureRule header = new AuthFailureRule("h", "h", true, AuthRuleType.HEADER_EXISTS, "x-session", "");
        AuthFailureRule json = new AuthFailureRule("j", "j", true, AuthRuleType.JSON_PATH, "$.status", "OK");
        assertTrue(match(List.of(body), LOGIN_BAD, Map.of()).isPresent());
        assertFalse(match(List.of(caseDiff), LOGIN_BAD, Map.of()).isPresent()); // legacy compares case-sensitively
        assertTrue(match(List.of(status), LOGIN_BAD, Map.of()).isPresent());
        assertTrue(match(List.of(header), LOGIN_OK, Map.of()).isPresent());
        assertTrue(match(List.of(json), LOGIN_OK, Map.of()).isPresent());
        // Lone legacy rules are ORed, never ANDed.
        assertTrue(match(List.of(caseDiff, status), LOGIN_BAD, Map.of()).isPresent());
    }

    @Test
    void failureRuleScopeSeparatesAuthFlowAndTargetResponses() {
        AuthFailureRule loginOnly = new AuthFailureRule("bad", "bad pw", true, AuthRuleType.BODY, "", "Invalid Password",
                new AuthRuleOptions(CONTAINS, 0, false, false, AuthRuleScope.AUTH_FLOW));
        AuthFailureRule targetOnly = new AuthFailureRule("401", "401", true, AuthRuleType.STATUS_CODE, "", "401",
                new AuthRuleOptions(EQUALS, 0, false, false, AuthRuleScope.TARGET));
        TargetAuthFailureDetector detector = new TargetAuthFailureDetector();
        assertFalse(detector.isAuthFailure(List.of(loginOnly), 200, LOGIN_BAD));
        assertTrue(detector.isAuthFailure(List.of(targetOnly), 401, "HTTP/1.1 401 Unauthorized\r\n\r\n"));
        List<String> warnings = new ArrayList<>();
        AuthRuleMatcher.Subject flow = new AuthRuleMatcher.Subject(401, "HTTP/1.1 401 Unauthorized\r\n\r\n", Map.of());
        assertTrue(AuthRuleMatcher.firstMatch(AuthRuleMatcher.Rule.of(List.of(targetOnly)), AuthRuleScope.AUTH_FLOW, flow, warnings).isEmpty());
    }

    @Test
    void invalidRulesNeverMatchAndWarn() {
        List<String> warnings = new ArrayList<>();
        AuthRuleMatcher.Subject subject = new AuthRuleMatcher.Subject(0, LOGIN_OK, Map.of());
        assertTrue(AuthRuleMatcher.firstMatch(AuthRuleMatcher.Rule.of(List.of(
                rule("bad regex", AuthRuleType.BODY, "", "(", MATCHES_REGEX, 0, false, false))), AuthRuleScope.ANY, subject, warnings).isEmpty());
        assertTrue(warnings.getFirst().contains("bad regex"));
    }

    @Test
    void optionsRoundTripAndOldJsonLoadsAsLegacy() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AuthFailureRule rule = new AuthFailureRule("id", "name", true, AuthRuleType.HEADER, "WWW-Authenticate", "expired",
                new AuthRuleOptions(CONTAINS, 3, true, true, AuthRuleScope.TARGET));
        assertEquals(rule, mapper.readValue(mapper.writeValueAsString(rule), AuthFailureRule.class));
        AuthFailureRule old = mapper.readValue("{\"id\":\"a\",\"name\":\"b\",\"enabled\":true,\"type\":\"STATUS_CODE\","
                + "\"expression\":\"401\",\"expectedValue\":\"\"}", AuthFailureRule.class);
        assertEquals(AuthRuleOptions.LEGACY, old.options());
    }
}
