package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepTriggerRuleTest {

    // ── factory helpers ────────────────────────────────────────────────────────

    @Test
    void disabledFactoryCreatesDisabledRuleWithNoCriteria() {
        StepTriggerRule rule = StepTriggerRule.disabled();
        assertFalse(rule.enabled());
        assertTrue(rule.criteria().isEmpty());
        assertTrue(rule.allowedToolTypes().isEmpty());
    }

    @Test
    void jsonPathCriterionMatchesSelectedBodyValues() throws Exception {
        String body = "{\"user\":{\"role\":\"admin\"},\"items\":[{\"type\":\"a\",\"id\":7}]}";
        MatchCriterion role = new MatchCriterion(MatchType.JSON_PATH, "$.user.role", "^admin$");
        MatchCriterion filtered = new MatchCriterion(MatchType.JSON_PATH, "$.items[?(@.type=='a')].id", "");
        MatchCriterion legacy = new MatchCriterion(MatchType.JSON_PATH, "items.0.id", "^7$");
        MatchCriterion absent = new MatchCriterion(MatchType.JSON_PATH, "$..missing", "", true, false);
        for (MatchCriterion c : List.of(role, filtered, legacy, absent)) {
            assertTrue(c.matchesRequest("POST", "h", "/", "", List.of(), body), c.toString());
        }
        assertFalse(role.matchesRequest("POST", "h", "/", "", List.of(), "not json"));
        assertFalse(new MatchCriterion(MatchType.JSON_PATH, "$..id", "^8$").matchesRequest("POST", "h", "/", "", List.of(), body));
        assertTrue(MatchType.JSON_PATH.needsSelector());
        assertEquals("JSON $.user.role ~ ^admin$", role.describe());

        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of(role, filtered));
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(rule, mapper.readValue(mapper.writeValueAsString(rule), StepTriggerRule.class));
        assertEquals(MatchType.JSON_PATH, MatchType.values()[MatchType.values().length - 2], "appended");
    }

    @Test
    void graphQlOperationCriterionMatchesOperationLabels() throws Exception {
        String body = "[{\"query\":\"query Me { me { id } }\"},{\"query\":\"mutation UpdateUser { updateUser(id: 1) { id } }\"}]";
        List<String> json = List.of("Content-Type: application/json");
        MatchCriterion update = new MatchCriterion(MatchType.GRAPHQL_OPERATION, "", "^mutation UpdateUser$");
        MatchCriterion any = new MatchCriterion(MatchType.GRAPHQL_OPERATION, "", "");
        assertTrue(update.matchesRequest("POST", "h", "/graphql", "", json, body));
        assertTrue(any.matchesRequest("POST", "h", "/graphql", "", json, body));
        assertFalse(any.matchesRequest("POST", "h", "/api", "", json, "{\"a\":1}"));
        assertFalse(new MatchCriterion(MatchType.GRAPHQL_OPERATION, "", "^query UpdateUser$")
                .matchesRequest("POST", "h", "/graphql", "", json, body));
        // GET with the document in the query string.
        assertTrue(new MatchCriterion(MatchType.GRAPHQL_OPERATION, "", "query Me").matchesRequest("GET", "h", "/graphql",
                "query=query%20Me%20%7B%20me%20%7D", List.of(), ""));
        assertFalse(MatchType.GRAPHQL_OPERATION.needsSelector());
        assertEquals("GraphQL ~ ^mutation UpdateUser$", update.describe());
        assertEquals(MatchType.GRAPHQL_OPERATION, MatchType.values()[MatchType.values().length - 1], "appended last");
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of(update));
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(rule, mapper.readValue(mapper.writeValueAsString(rule), StepTriggerRule.class));
    }

    @Test
    void fromTemplatePrePopulatesMethodHostAndPathCriteria() {
        StoredRequestTemplate template = new StoredRequestTemplate(
                "GET", "https", "api.example.com", 443, "/v1/login?t=1", List.of(), "");
        StepTriggerRule rule = StepTriggerRule.fromTemplate(template);

        assertFalse(rule.enabled(), "should start disabled");
        assertEquals(3, rule.criteria().size());
        assertEquals(MatchType.METHOD, rule.criteria().get(0).type());
        assertEquals("Method is GET", rule.criteria().get(0).describe());
        assertEquals(MatchType.HOST, rule.criteria().get(1).type());
        assertEquals(MatchType.PATH, rule.criteria().get(2).type());
        // Path criterion must NOT include query string
        assertFalse(rule.criteria().get(2).pattern().contains("?"));
        assertTrue(rule.matchesRequest("PROXY", "GET", "api.example.com", "/v1/login", "t=2", List.of(), ""));
        assertFalse(rule.matchesRequest("PROXY", "POST", "api.example.com", "/v1/login", "t=2", List.of(), ""));
        assertEquals(List.of(), StepTriggerRule.criteriaFromTemplate(null));
    }

    @Test
    void aggregationRoundTripsAndAbsentMeansDisabled() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        TriggerAggregation agg = new TriggerAggregation(true, AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS,
                List.of("s1", "s2"), List.of("token"));
        StepTriggerRule rule = new StepTriggerRule(true, List.of("PROXY"), List.of()).withAggregation(agg);
        String json = mapper.writeValueAsString(rule);
        assertEquals(rule, mapper.readValue(json, StepTriggerRule.class));
        assertNotEquals(rule, rule.withAggregation(TriggerAggregation.disabled()));
        assertEquals(TriggerAggregation.disabled(), mapper.readValue("{\"enabled\":true}", StepTriggerRule.class).aggregation());
        assertEquals(agg, rule.withCriteria(List.of()).aggregation(), "copies keep the aggregation");
        assertEquals(AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS, AggregationPlan.Mode.values()[2], "mode values appended only");
    }

    // ── MatchCriterion.matches ─────────────────────────────────────────────────

    @Test
    void hostCriterionMatchesOnHost() {
        MatchCriterion c = new MatchCriterion(MatchType.HOST, "", "example\\.com");
        assertTrue(c.matches("example.com", "/", List.of(), ""));
        assertFalse(c.matches("other.com", "/", List.of(), ""));
    }

    @Test
    void pathCriterionMatchesOnPath() {
        MatchCriterion c = new MatchCriterion(MatchType.PATH, "", "/api/.*");
        assertTrue(c.matches("h", "/api/v1/login", List.of(), ""));
        assertFalse(c.matches("h", "/other", List.of(), ""));
    }

    @Test
    void methodCriterionSeparatesPostTargetsFromMethodFlipRequests() throws Exception {
        MatchCriterion c = new MatchCriterion(MatchType.METHOD, "", "^POST$");
        assertTrue(c.matchesRequest("POST", "h", "/", List.of(), ""));
        assertFalse(c.matchesRequest("GET", "h", "/", List.of(), ""));

        StepTriggerRule rule = new StepTriggerRule(true, List.of("EXTENSIONS"), List.of(c));
        assertTrue(rule.matchesRequest("EXTENSIONS", "POST", "h", "/", List.of(), ""));
        assertFalse(rule.matchesRequest("EXTENSIONS", "GET", "h", "/", List.of(), ""));
        assertFalse(new MatchCriterion(MatchType.METHOD, "", ".*").matches("h", "/", List.of(), ""));
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(rule, mapper.readValue(mapper.writeValueAsString(rule), StepTriggerRule.class));
    }

    @Test
    void headerCriterionMatchesNamedHeaderValue() {
        MatchCriterion c = new MatchCriterion(MatchType.HEADER, "Authorization", "Bearer .*");
        assertTrue(c.matches("h", "/", List.of("Authorization: Bearer abc123"), ""));
        assertFalse(c.matches("h", "/", List.of("Authorization: Basic abc"), ""));
        assertFalse(c.matches("h", "/", List.of(), ""));
    }

    @Test
    void bodyCriterionMatchesBodyText() {
        MatchCriterion c = new MatchCriterion(MatchType.BODY, "", "csrf_token=\\w+");
        assertTrue(c.matches("h", "/", List.of(), "csrf_token=abc123"));
        assertFalse(c.matches("h", "/", List.of(), "no_token=here"));
    }

    @Test
    void emptyCriterionPatternMatchesAnything() {
        MatchCriterion c = new MatchCriterion(MatchType.HOST, "", "");
        assertTrue(c.matches("anything.com", "/", List.of(), ""));
    }

    @Test
    void invalidPatternNeverMatches() {
        MatchCriterion c = new MatchCriterion(MatchType.HOST, "", "[invalid");
        assertFalse(c.matches("example.com", "/", List.of(), ""));
    }

    // ── StepTriggerRule.matches ────────────────────────────────────────────────

    @Test
    void emptyToolListAllowsAllTools() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of());
        assertTrue(rule.matches("PROXY", "h", "/", List.of(), ""));
        assertTrue(rule.matches("SCANNER", "h", "/", List.of(), ""));
    }

    @Test
    void toolListFiltersTools() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of("PROXY"), List.of());
        assertTrue(rule.matches("PROXY", "h", "/", List.of(), ""));
        assertFalse(rule.matches("SCANNER", "h", "/", List.of(), ""));
    }

    @Test
    void allCriteriaMustMatch() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of(
                new MatchCriterion(MatchType.HOST, "", "example\\.com"),
                new MatchCriterion(MatchType.PATH, "", "/api/.*")
        ));
        assertTrue(rule.matches("PROXY", "example.com", "/api/login", List.of(), ""));
        assertFalse(rule.matches("PROXY", "example.com", "/other", List.of(), ""));
        assertFalse(rule.matches("PROXY", "other.com", "/api/login", List.of(), ""));
    }

    // ── Jackson round-trip ─────────────────────────────────────────────────────

    @Test
    void jacksonRoundTripPreservesAllFields() throws Exception {
        StepTriggerRule original = new StepTriggerRule(
                true,
                List.of("PROXY", "REPEATER"),
                List.of(new MatchCriterion(MatchType.HOST, "", "example\\.com"),
                        new MatchCriterion(MatchType.HEADER, "Authorization", "Bearer .*")));
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(original);
        StepTriggerRule deserialized = mapper.readValue(json, StepTriggerRule.class);
        assertEquals(original, deserialized);
    }

    @Test
    void jacksonDeserializesLegacyJsonWithoutCriteriaField() throws Exception {
        String legacyJson = "{\"enabled\":false,\"allowedToolTypes\":[],\"hostPattern\":\"old\",\"pathPattern\":\"old\"}";
        ObjectMapper mapper = new ObjectMapper();
        StepTriggerRule rule = mapper.readValue(legacyJson, StepTriggerRule.class);
        // criteria absent in JSON → empty list; old flat fields are ignored
        assertFalse(rule.enabled());
        assertTrue(rule.criteria().isEmpty());
    }

    // ── ExecutionScope ─────────────────────────────────────────────────────────

    @Test
    void disabledFactoryDefaultsToMatchedStepScope() {
        assertEquals(StepTriggerRule.ExecutionScope.MATCHED_STEP, StepTriggerRule.disabled().scope());
        assertTrue(StepTriggerRule.disabled().stopAtStepId().isEmpty());
    }

    @Test
    void fromTemplateDefaultsToMatchedStepScope() {
        StoredRequestTemplate template = new StoredRequestTemplate(
                "GET", "https", "api.example.com", 443, "/v1/login", List.of(), "");
        StepTriggerRule rule = StepTriggerRule.fromTemplate(template);
        assertEquals(StepTriggerRule.ExecutionScope.MATCHED_STEP, rule.scope());
        assertTrue(rule.stopAtStepId().isEmpty());
    }

    @Test
    void fiveArgConstructorPreservesScope() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of(),
                StepTriggerRule.ExecutionScope.FULL_FLOW, "");
        assertEquals(StepTriggerRule.ExecutionScope.FULL_FLOW, rule.scope());
    }

    @Test
    void fiveArgConstructorPreservesStopAtStepId() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of(),
                StepTriggerRule.ExecutionScope.STOP_AT_STEP, "step-123");
        assertEquals("step-123", rule.stopAtStepId());
    }

    @Test
    void threeArgCompatConstructorDefaultsScopeToMatchedStep() {
        StepTriggerRule rule = new StepTriggerRule(true, List.of(), List.of());
        assertEquals(StepTriggerRule.ExecutionScope.MATCHED_STEP, rule.scope());
        assertTrue(rule.stopAtStepId().isEmpty());
    }

    @Test
    void jacksonRoundTripPreservesScope() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        StepTriggerRule original = new StepTriggerRule(true, List.of("PROXY"), List.of(),
                StepTriggerRule.ExecutionScope.STOP_AT_STEP, "step-abc");
        String json = mapper.writeValueAsString(original);
        StepTriggerRule deserialized = mapper.readValue(json, StepTriggerRule.class);
        assertEquals(original.scope(), deserialized.scope());
        assertEquals(original.stopAtStepId(), deserialized.stopAtStepId());
    }

    @Test
    void jacksonDeserializesLegacyJsonWithoutScopeDefaultsToMatchedStep() throws Exception {
        // Old JSON has no scope/stopAtStepId — must default gracefully.
        String legacyJson = "{\"enabled\":false,\"allowedToolTypes\":[],\"criteria\":[]}";
        ObjectMapper mapper = new ObjectMapper();
        StepTriggerRule rule = mapper.readValue(legacyJson, StepTriggerRule.class);
        assertEquals(StepTriggerRule.ExecutionScope.MATCHED_STEP, rule.scope());
        assertTrue(rule.stopAtStepId().isEmpty());
    }

    // ── extended criteria ─────────────────────────────────────────────────────

    private static boolean live(MatchCriterion c, String method, String path, String query, List<String> headers, String body) {
        return c.matchesRequest(method, "h", path, query, headers, body);
    }

    @Test
    void queryAndUrlCriteriaReadTheQueryString() {
        MatchCriterion query = new MatchCriterion(MatchType.QUERY, "", "debug=1");
        assertTrue(live(query, "GET", "/a", "x=2&debug=1", List.of(), ""));
        assertFalse(live(query, "GET", "/a", "x=2", List.of(), ""));
        MatchCriterion url = new MatchCriterion(MatchType.URL, "", "^/api/users\\?id=\\d+$");
        assertTrue(live(url, "GET", "/api/users", "id=7", List.of(), ""));
        assertFalse(live(url, "GET", "/api/users", "", List.of(), ""));
        assertTrue(live(new MatchCriterion(MatchType.URL, "", "^/plain$"), "GET", "/plain", "", List.of(), ""));
    }

    @Test
    void unknownQueryLeavesQueryBasedCriteriaSatisfiedButMethodStillFailsClosed() {
        assertTrue(new MatchCriterion(MatchType.QUERY, "", "nope").matchesRequest("GET", "h", "/", List.of(), ""));
        assertTrue(new MatchCriterion(MatchType.PARAMETER, "id", "nope").matches("h", "/", List.of(), ""));
        assertFalse(new MatchCriterion(MatchType.METHOD, "", ".*", true, false).matches("h", "/", List.of(), ""));
    }

    @Test
    void cookieCriterionReadsNamedCookieAndAbsentCookieNeverMatches() {
        MatchCriterion c = new MatchCriterion(MatchType.COOKIE, "role", "^admin$");
        List<String> headers = List.of("Cookie: session=abc; role=admin");
        assertTrue(live(c, "GET", "/", "", headers, ""));
        assertFalse(live(c, "GET", "/", "", List.of("Cookie: session=abc; role=user"), ""));
        MatchCriterion present = new MatchCriterion(MatchType.COOKIE, "session", "");
        assertTrue(live(present, "GET", "/", "", headers, ""));
        assertFalse(live(present, "GET", "/", "", List.of("Cookie: other=1"), ""));
        assertFalse(live(present, "GET", "/", "", List.of(), ""));
    }

    @Test
    void parameterCriterionReadsQueryThenUrlencodedFormBody() {
        MatchCriterion c = new MatchCriterion(MatchType.PARAMETER, "user id", "^42$");
        assertTrue(live(c, "GET", "/", "a=1&user%20id=42", List.of(), ""));
        List<String> form = List.of("Content-Type: application/x-www-form-urlencoded; charset=UTF-8");
        assertTrue(live(c, "POST", "/", "", form, "x=1&user+id=42"));
        assertFalse(live(c, "POST", "/", "", List.of("Content-Type: application/json"), "user+id=42"),
                "non-form bodies are not parsed as parameters");
        assertFalse(live(c, "POST", "/", "", form, "x=1"));
    }

    @Test
    void contentTypeCriterionReadsContentTypeHeader() {
        MatchCriterion c = new MatchCriterion(MatchType.CONTENT_TYPE, "", "json");
        assertTrue(live(c, "POST", "/", "", List.of("content-type: application/json"), "{}"));
        assertFalse(live(c, "POST", "/", "", List.of("Content-Type: text/plain"), ""));
    }

    @Test
    void negateInvertsTheResultButInvalidRegexNeverMatches() {
        MatchCriterion notAdmin = new MatchCriterion(MatchType.PATH, "", "^/admin", true, false);
        assertFalse(live(notAdmin, "GET", "/admin/x", "", List.of(), ""));
        assertTrue(live(notAdmin, "GET", "/home", "", List.of(), ""));
        assertTrue(live(new MatchCriterion(MatchType.COOKIE, "debug", "", true, false), "GET", "/", "", List.of(), ""),
                "NOT cookie present matches when the cookie is absent");
        assertFalse(live(new MatchCriterion(MatchType.PATH, "", "[", true, false), "GET", "/", "", List.of(), ""));
    }

    @Test
    void ignoreCaseMakesThePatternCaseInsensitive() {
        assertFalse(live(new MatchCriterion(MatchType.PATH, "", "/ADMIN"), "GET", "/admin", "", List.of(), ""));
        assertTrue(live(new MatchCriterion(MatchType.PATH, "", "/ADMIN", false, true), "GET", "/admin", "", List.of(), ""));
    }

    @Test
    void anyModeMatchesWhenOneCriterionMatches() {
        List<MatchCriterion> criteria = List.of(new MatchCriterion(MatchType.PATH, "", "^/a$"),
                new MatchCriterion(MatchType.PATH, "", "^/b$"));
        StepTriggerRule all = new StepTriggerRule(true, List.of(), criteria, null, "", false, List.of(), null);
        StepTriggerRule any = new StepTriggerRule(true, List.of(), criteria, null, "", false, List.of(), null,
                StepTriggerRule.MatchMode.ANY);
        assertEquals(StepTriggerRule.MatchMode.ALL, all.matchMode());
        assertFalse(all.matchesRequest("PROXY", "GET", "h", "/b", "", List.of(), ""));
        assertTrue(any.matchesRequest("PROXY", "GET", "h", "/b", "", List.of(), ""));
        assertFalse(any.matchesRequest("PROXY", "GET", "h", "/c", "", List.of(), ""));
        assertTrue(new StepTriggerRule(true, List.of(), List.of(), null, "", false, List.of(), null,
                StepTriggerRule.MatchMode.ANY).matchesRequest("PROXY", "GET", "h", "/", "", List.of(), ""),
                "an empty ANY rule still matches every request");
    }

    @Test
    void oldDocumentsLoadWithDefaultsAndNewFieldsRoundTrip() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String legacy = "{\"enabled\":true,\"allowedToolTypes\":[],\"criteria\":[{\"type\":\"PATH\",\"selector\":\"\",\"pattern\":\"^/a\"}]}";
        StepTriggerRule old = mapper.readValue(legacy, StepTriggerRule.class);
        assertEquals(StepTriggerRule.MatchMode.ALL, old.matchMode());
        assertEquals(new MatchCriterion(MatchType.PATH, "", "^/a"), old.criteria().getFirst());
        assertFalse(old.criteria().getFirst().negate());
        assertFalse(old.criteria().getFirst().ignoreCase());

        StepTriggerRule rich = new StepTriggerRule(true, List.of("PROXY"), List.of(
                new MatchCriterion(MatchType.COOKIE, "role", "admin", true, true),
                new MatchCriterion(MatchType.CONTENT_TYPE, "", "json")),
                StepTriggerRule.ExecutionScope.FULL_FLOW, "", false, List.of(), null, StepTriggerRule.MatchMode.ANY);
        assertEquals(rich, mapper.readValue(mapper.writeValueAsString(rich), StepTriggerRule.class));
        assertNotEquals(rich.criteria().getFirst(), new MatchCriterion(MatchType.COOKIE, "role", "admin"));
    }

    @Test
    void methodPatternBuildsAndParsesBack() {
        assertEquals("^(?:GET|POST)$", StepTriggerRule.methodPattern(List.of("GET", "post", "GET", "")));
        assertEquals("", StepTriggerRule.methodPattern(List.of()));
        assertEquals(List.of("GET", "POST"), StepTriggerRule.methodsFromPattern("^(?:GET|POST)$"));
        assertEquals(List.of("POST"), StepTriggerRule.methodsFromPattern("^POST$"));
        assertEquals(List.of("DELETE"), StepTriggerRule.methodsFromPattern("^(?:DELETE)$"));
        assertTrue(StepTriggerRule.methodsFromPattern("P.*").isEmpty());
        assertTrue(StepTriggerRule.methodsFromPattern("").isEmpty());
        MatchCriterion c = new MatchCriterion(MatchType.METHOD, "", StepTriggerRule.methodPattern(List.of("GET", "POST")));
        assertTrue(live(c, "POST", "/", "", List.of(), ""));
        assertFalse(live(c, "PUT", "/", "", List.of(), ""));
        assertEquals("Method is GET|POST", c.describe());
        assertEquals("NOT Path ~ /admin", new MatchCriterion(MatchType.PATH, "", "/admin", true, false).describe());
        assertEquals("Cookie role present", new MatchCriterion(MatchType.COOKIE, "role", "").describe());
    }
}
