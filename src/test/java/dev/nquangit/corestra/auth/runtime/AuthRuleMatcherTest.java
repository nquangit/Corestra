package dev.nquangit.corestra.auth.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleOptions;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector;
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

    /** Montoya hands a response over as one char per byte. */
    @Test
    void accentedTextMatchesAResponseReadAsBytes() {
        String raw = "HTTP/1.1 200 OK\r\nX-Note: " + wire("Thất bại") + "\r\n\r\n" + wire("{\"msg\":\"Sai mật khẩu\",\"code\":7}");
        assertTrue(match(List.of(rule("body", AuthRuleType.BODY, "", "sai mật KHẨU", CONTAINS, 0, false, true)), raw, Map.of()).isPresent());
        assertTrue(match(List.of(rule("json", AuthRuleType.JSON_PATH, "msg", "Sai mật khẩu", EQUALS, 0, false, false)), raw, Map.of()).isPresent());
        assertTrue(match(List.of(rule("filter", AuthRuleType.JSON_PATH, "$[?(@.msg=='Sai mật khẩu')].code", "7", EQUALS, 0, false, false)),
                raw.replace("{", "[{").replace("}", "}]"), Map.of()).isPresent());
        assertTrue(match(List.of(rule("header", AuthRuleType.HEADER, "X-Note", "Thất bại", EQUALS, 0, false, false)), raw, Map.of()).isPresent());
        assertTrue(match(List.of(rule("full", AuthRuleType.FULL_RESPONSE, "", "Thất bại[\\s\\S]*mật khẩu", MATCHES_REGEX, 0, false, false)), raw, Map.of()).isPresent());
        assertTrue(match(List.of(rule("variable", AuthRuleType.VARIABLE, "msg", "Sai mật khẩu", EQUALS, 0, false, false)), raw,
                Map.of("auth.msg", wire("Sai mật khẩu"))).isPresent());
    }

    /** Many bodies, so that some of them hold a CR LF among their compressed bytes. */
    @Test
    void aCompressedBodyIsReadAlsoWhenItsBytesHoldALineBreak() throws Exception {
        int lineBreaks = 0;
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 2000; i++) {
            StringBuilder noise = new StringBuilder();
            for (int n = 0; n < 200; n++) noise.append((char) ('a' + random.nextInt(26)));
            String body = gzip("{\"noise\":\"" + noise + "\",\"msg\":\"Sai mật khẩu\"}");
            if (body.contains("\r\n")) lineBreaks++;
            assertTrue(match(List.of(rule("json", AuthRuleType.JSON_PATH, "msg", "Sai mật khẩu", EQUALS, 0, false, false)),
                    "HTTP/1.1 200 OK\r\ncontent-encoding: gzip\r\n\r\n" + body, Map.of()).isPresent());
        }
        assertTrue(lineBreaks > 0);
    }

    private static String wire(String text) {
        return new String(text.getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private static String gzip(String text) throws java.io.IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.GZIPOutputStream(out)) { zip.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        return out.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
    }
}
