package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static org.junit.jupiter.api.Assertions.*;

class ManualCompareModelTest {
    private static FlowStep step(String id, String name) {
        return new FlowStep(id, name, true, "", new StoredRequestTemplate("GET", "https", "x.test", 443, "/", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static byte[] response(String statusLine, String headers, String body) {
        return ("HTTP/1.1 " + statusLine + "\r\n" + headers + "\r\n" + body).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static ManualLaneMatrix.Exchange exchange(byte[] response) {
        return new ManualLaneMatrix.Exchange("GET / HTTP/1.1\r\nHost: x.test\r\n\r\n", new String(response, StandardCharsets.ISO_8859_1), 10, 1000 + response.length);
    }

    private static ManualLaneMatrix.Lane lane(String id, Map<String, byte[]> responses, Map<String, String> vars) {
        Map<String, ManualLaneMatrix.Exchange> ex = new HashMap<>();
        responses.forEach((k, v) -> ex.put(k, exchange(v)));
        return new ManualLaneMatrix.Lane(id, id, ex, vars);
    }

    @Test void aStepWithoutAnswerSaysWhyAndEqualOnlyAfterRulesIsMarked() {
        String json = "Content-Type: application/json\r\n";
        var alice = lane("alice", Map.of("s1", response("200 OK", json, "{\"id\":7,\"requestId\":\"r-1\"}")), Map.of());
        var bob = lane("bob", Map.of("s1", response("200 OK", json, "{\"id\":7,\"requestId\":\"r-2\"}")), Map.of());
        var same = lane("same", Map.of("s1", response("200 OK", json, "{\"id\":7,\"requestId\":\"r-1\"}")), Map.of());
        var anon = new ManualLaneMatrix.Lane("anon", "anon", Map.of("s1", new ManualLaneMatrix.Exchange("", "", 0, 5, "Missing manual variable: csrf")), Map.of());
        var cells = ManualLaneMatrix.build(List.of(step("s1", "Order")), List.of(alice, bob, same, anon), "alice",
                ManualIgnoreRules.builtIn(), new ManualLaneMatrix.Cache()).rows().getFirst().cells();
        assertEquals("A", cells.get("alice").groupLabel());
        assertEquals("A*", cells.get("bob").groupLabel());
        assertEquals("A", cells.get("same").groupLabel());
        assertTrue(cells.get("anon").missing());
        assertEquals("answer too large to keep", new ManualLaneMatrix.Exchange("", "", 0, 0,
                " [Raw HTTP omitted from Flow Log: exceeds retained payload limit]").whyNone());
        assertEquals("not sent: orderId missing", new ManualLaneMatrix.Exchange("GET /", "", 0, 0,
                "Required injection failed: missing variables: orderId; orderId: no earlier enabled extractor").whyNone());
        assertEquals("not sent: csrf missing", ManualCompareSummary.cellText(cells.get("anon")));
    }

    @Test void swappedValuesCountForTheActorTheyCameFrom() {
        var swaps = List.of(new ManualSwapModel.SwapEvent("s1", "csrf", "bob", "alice", "b-token"));
        assertEquals(Map.of("id", "1"), ManualSeenValues.beforeSwaps(Map.of("id", "1", "csrf", "b-token"), "alice", swaps));
        assertEquals(Map.of("csrf", "b-token"), ManualSeenValues.beforeSwaps(Map.of(), "bob", swaps));
    }

    // ── matrix ──────────────────────────────────────────────────────────────

    @Test void matrixGroupsEqualBodiesAfterIgnoreRulesAndReferenceIsA() {
        String json = "Content-Type: application/json\r\n";
        var alice = lane("alice", Map.of("s1", response("200 OK", json, "{\"id\":7,\"requestId\":\"r-1\",\"createdAt\":\"t1\",\"meta\":{\"serverTime\":1}}"),
                "s2", response("302 Found", "Location: /login\r\n", "")), Map.of());
        var bob = lane("bob", Map.of("s1", response("200 OK", json, "{\"createdAt\":\"t2\",\"id\":7,\"requestId\":\"r-2\",\"meta\":{\"serverTime\":2}}")), Map.of());
        var carol = lane("carol", Map.of("s1", response("200 OK", json, "{\"id\":8,\"requestId\":\"r-3\",\"createdAt\":\"t3\",\"meta\":{\"serverTime\":3}}")), Map.of());
        var anon = lane("anon", Map.of("s1", response("401 Unauthorized", "", "")), Map.of());
        var steps = List.of(step("s1", "Order"), step("s2", "Redirect"));

        // Built-ins hide requestId/createdAt, but meta.serverTime still differs: bob is not equal to alice yet.
        var cache = new ManualLaneMatrix.Cache();
        var result = ManualLaneMatrix.build(steps, List.of(bob, alice, carol, anon), "alice", ManualIgnoreRules.builtIn(), cache);
        var row = result.rows().getFirst();
        assertEquals(List.of("bob", "alice", "carol", "anon"), List.copyOf(row.cells().keySet()), "columns keep lane order");
        assertEquals("A", row.cells().get("alice").group());
        assertNotEquals("A", row.cells().get("bob").group());

        var rules = new ManualIgnoreRules(List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.meta.serverTime", false)));
        result = ManualLaneMatrix.build(steps, List.of(bob, alice, carol, anon), "alice", rules, new ManualLaneMatrix.Cache());
        row = result.rows().getFirst();
        assertEquals("A", row.cells().get("bob").group(), "equal after ignore rules, key order does not matter");
        assertEquals("B", row.cells().get("carol").group());
        assertEquals("C", row.cells().get("anon").group());
        assertEquals(401, row.cells().get("anon").status());
        assertEquals(3, result.hits()[0], "createdAt hit once per JSON response");
        assertEquals(3, result.hits()[rules.rules().size() - 1], "user JSON path rule counted");
        var redirect = result.rows().get(1);
        assertEquals("/login", redirect.cells().get("alice").redirect());
        assertTrue(redirect.cells().get("bob").missing());
        assertFalse(redirect.allEqual());

        int computed = cache.computed();
        ManualLaneMatrix.build(steps, List.of(bob, alice, carol, anon), "alice", ManualIgnoreRules.builtIn(), cache);
        assertEquals(computed, cache.computed(), "unchanged exchanges come from the cache");
    }

    @Test void bodyRegexRuleGroupsHtmlWithVolatileToken() {
        var a = lane("a", Map.of("s", response("200 OK", "Content-Type: text/html\r\n", "<input name=\"csrf\" value=\"abc\">hi")), Map.of());
        var b = lane("b", Map.of("s", response("200 OK", "Content-Type: text/html\r\n", "<input name=\"csrf\" value=\"xyz\">hi")), Map.of());
        var steps = List.of(step("s", "Page"));
        assertEquals("B", ManualLaneMatrix.build(steps, List.of(a, b), "a", ManualIgnoreRules.builtIn(), new ManualLaneMatrix.Cache())
                .rows().getFirst().cells().get("b").group());
        var rules = new ManualIgnoreRules(List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.BODY_REGEX, "value=\"[^\"]*\"", false)));
        var result = ManualLaneMatrix.build(steps, List.of(a, b), "a", rules, new ManualLaneMatrix.Cache());
        assertEquals("A", result.rows().getFirst().cells().get("b").group());
        assertTrue(result.rows().getFirst().allEqual());
        assertEquals(2, result.hits()[rules.rules().size() - 1]);
    }

    @Test void matrixCountsReferenceValuesSeenInOtherResponses() {
        var alice = lane("alice", Map.of("s", response("200 OK", "", "{\"orderId\":\"ORD-77881\",\"email\":\"alice@corp.example\"}")),
                Map.of("credentials.username", "alice@corp.example"));
        var bob = lane("bob", Map.of("s", response("200 OK", "", "{\"customer\":{\"email\":\"alice@corp.example\"},\"ref\":\"ORD-77881\"}")), Map.of());
        var result = ManualLaneMatrix.build(List.of(step("s", "Order")), List.of(alice, bob), "alice", ManualIgnoreRules.builtIn(), new ManualLaneMatrix.Cache());
        assertEquals(2, result.rows().getFirst().cells().get("bob").seen());
        assertEquals(0, result.rows().getFirst().cells().get("alice").seen());
    }

    // ── pair diff ───────────────────────────────────────────────────────────

    @Test void pairDiffReportsChangedAddedRemovedSameAndIgnoredFields() {
        var ref = RawHttpMessage.parse(response("200 OK", "X-Tenant: t1\r\nDate: x\r\nETag: \"1\"\r\n",
                "{\"id\":7,\"permissions\":{\"canEdit\":true},\"old\":1,\"fetchedAt\":\"a\",\"items\":[{\"id\":1,\"q\":1},{\"id\":2,\"q\":2}]}"));
        var other = RawHttpMessage.parse(response("200 OK", "X-Tenant: t2\r\nDate: y\r\nETag: \"2\"\r\n",
                "{\"id\":7,\"permissions\":{\"canEdit\":false},\"new\":true,\"fetchedAt\":\"b\",\"items\":[{\"id\":2,\"q\":2},{\"id\":1,\"q\":1}]}"));
        var diff = ResponseDiff.diff(ref, other, ManualIgnoreRules.builtIn());
        assertTrue(diff.json());
        Map<String, ResponseDiff.Field> byPath = new HashMap<>();
        diff.fields().forEach(f -> byPath.put(f.path(), f));
        assertEquals(ResponseDiff.Change.CHANGED, byPath.get("$.permissions.canEdit").change());
        assertEquals("true", byPath.get("$.permissions.canEdit").ref());
        assertEquals("false", byPath.get("$.permissions.canEdit").other());
        assertEquals(ResponseDiff.Change.ADDED, byPath.get("$.new").change());
        assertNull(byPath.get("$.new").ref());
        assertEquals(ResponseDiff.Change.REMOVED, byPath.get("$.old").change());
        assertTrue(byPath.get("$.fetchedAt").ignored(), "ignored fields stay visible");
        assertEquals(ResponseDiff.Change.SAME, byPath.get("$.items[id=1].q").change(), "arrays matched by id, not index");
        assertEquals(1, diff.count(ResponseDiff.Change.CHANGED));
        assertEquals(1, diff.ignoredCount());
        var headers = diff.headers().stream().map(ResponseDiff.HeaderRow::name).toList();
        assertEquals(List.of("X-Tenant", "ETag"), headers, "noise headers (Date) hidden");
        assertTrue(diff.headers().get(1).ignored());
        assertEquals(ResponseDiff.Change.CHANGED, diff.headers().getFirst().change());
    }

    @Test void fullJsonPathIgnoreRulesSelectNodesInEachBody() {
        var rules = new ManualIgnoreRules(List.of(
                new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$..etag", false),
                new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.items[?(@.kind=='ad')]", false),
                new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$['x.y']", false)));
        var ref = RawHttpMessage.parse(response("200 OK", "",
                "{\"a\":{\"etag\":1},\"x.y\":1,\"items\":[{\"id\":1,\"v\":1},{\"id\":2,\"kind\":\"ad\",\"v\":5}]}"));
        var other = RawHttpMessage.parse(response("200 OK", "",
                "{\"a\":{\"etag\":2},\"x.y\":2,\"items\":[{\"id\":2,\"kind\":\"ad\",\"v\":6},{\"id\":1,\"v\":1}]}"));
        var diff = ResponseDiff.diff(ref, other, rules);
        assertEquals(0, diff.count(ResponseDiff.Change.CHANGED), diff.fields().toString());
        assertTrue(diff.ignoredCount() >= 3);

        var lanes = List.of(lane("a", Map.of("s", response("200 OK", "", new String(ref.body(), StandardCharsets.ISO_8859_1))), Map.of()),
                lane("b", Map.of("s", response("200 OK", "", "{\"a\":{\"etag\":9},\"x.y\":3,\"items\":[{\"id\":1,\"v\":1}]}")), Map.of()));
        var result = ManualLaneMatrix.build(List.of(step("s", "S")), lanes, "a", rules, new ManualLaneMatrix.Cache());
        assertTrue(result.rows().getFirst().allEqual(), "selected fields and array elements are removed before grouping");
        assertThrows(IllegalArgumentException.class,
                () -> new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.items[?(@.kind==", false).validated());
    }

    @Test void pairDiffComparesArraysWithoutIdByIndexAndNonJsonByHash() {
        var diff = ResponseDiff.diff(RawHttpMessage.parse(response("200 OK", "", "[1,2]")),
                RawHttpMessage.parse(response("200 OK", "", "[1,3,4]")), ManualIgnoreRules.builtIn());
        assertEquals(List.of("$[0]", "$[1]", "$[2]"), diff.fields().stream().map(ResponseDiff.Field::path).toList());
        assertEquals(ResponseDiff.Change.ADDED, diff.fields().get(2).change());

        var html = ResponseDiff.diff(RawHttpMessage.parse(response("200 OK", "", "<p>a</p>")),
                RawHttpMessage.parse(response("200 OK", "", "<p>a</p>")), ManualIgnoreRules.builtIn());
        assertFalse(html.json());
        assertTrue(html.fields().isEmpty());
        assertTrue(html.bodiesIdentical());
        assertEquals(8, html.otherSize());
    }

    @Test void pairDiffCapsFields() {
        StringBuilder big = new StringBuilder("{");
        for (int i = 0; i < ResponseDiff.MAX_FIELDS + 50; i++) big.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":").append(i);
        big.append('}');
        var diff = ResponseDiff.diff(RawHttpMessage.parse(response("200 OK", "", big.toString())),
                RawHttpMessage.parse(response("200 OK", "", "{}")), ManualIgnoreRules.builtIn());
        assertTrue(diff.truncated());
        assertEquals(ResponseDiff.MAX_FIELDS, diff.fields().size());
    }

    // ── seen values ─────────────────────────────────────────────────────────

    @Test void seenValuesFlagEchoSkipCommonAndOwnValues() {
        var refExchanges = Map.of("s1", exchange(response("200 OK", "", "{\"user\":{\"addressId\":\"3f2c9e0a-1b2c-4d5e-8f90-a1b2c3d4e5f6\"}}")));
        var candidates = ManualSeenValues.candidates(Map.of("credentials.username", "alice@corp.example", "data.orderId", "1009",
                "data.flag", "true", "data.short", "ab", "data.tenant", "tenant-shared"), List.of(step("s1", "Me")), refExchanges);
        assertEquals(2, candidates.skipped(), "common and short values are skipped");
        assertTrue(candidates.values().stream().anyMatch(c -> c.source().equals("step 1 $.user.addressId")));

        var other = RawHttpMessage.parse(response("200 OK", "X-Owner: alice@corp.example\r\n",
                "{\"id\":1009,\"other\":10091,\"tenant\":\"tenant-shared\",\"shipping\":{\"addressId\":\"3f2c9e0a-1b2c-4d5e-8f90-a1b2c3d4e5f6\"}}"));
        var result = ManualSeenValues.find(candidates, other, "GET /orders/1009 HTTP/1.1\r\n\r\n", Map.of("data.tenant", "tenant-shared"));
        Map<String, ManualSeenValues.Seen> byValue = new HashMap<>();
        result.seen().forEach(s -> byValue.put(s.value(), s));
        assertEquals(List.of("$.id"), byValue.get("1009").where(), "numeric values match whole numbers only");
        assertTrue(byValue.get("1009").echo(), "also in the other actor's request");
        assertFalse(byValue.get("alice@corp.example").echo());
        assertEquals(List.of("header X-Owner"), byValue.get("alice@corp.example").where());
        assertEquals("credentials.username", byValue.get("alice@corp.example").source());
        assertEquals(List.of("$.shipping.addressId"), byValue.get("3f2c9e0a-1b2c-4d5e-8f90-a1b2c3d4e5f6").where());
        assertFalse(byValue.containsKey("tenant-shared"), "values the other actor also has are left out");
        assertEquals(3, result.skipped());
    }

    // ── identity row ────────────────────────────────────────────────────────

    @Test void identityRowShowsWhetherCredentialsDiffer() {
        var facts = ManualRequestIdentity.compare(
                "GET /a?access_token=t1&x=1 HTTP/1.1\r\nAuthorization: Bearer A\r\nCookie: sid=1; lang=en; csrftoken=z\r\n\r\n",
                "GET /a?access_token=t1 HTTP/1.1\r\nAuthorization: Bearer B\r\nCookie: sid=1\r\nX-Api-Key: k\r\n\r\n");
        assertEquals(List.of("Authorization differs", "Cookie sid identical", "Query access_token identical", "X-Api-Key only in other"),
                facts.stream().map(Object::toString).toList());
        assertTrue(ManualRequestIdentity.compare("GET / HTTP/1.1\r\n\r\n", "GET / HTTP/1.1\r\n\r\n").isEmpty());
    }

    @Test void graphQlOperationNamesTheRequestAndIsCompared() {
        String update = "POST /graphql HTTP/1.1\r\nContent-Type: application/json\r\n\r\n{\"query\":\"mutation UpdateUser { updateUser { id } }\"}";
        String me = "POST /graphql HTTP/1.1\r\nContent-Type: application/json\r\n\r\n{\"query\":\"query Me { me { id } }\"}";
        assertEquals("POST /graphql · mutation UpdateUser", ManualRequestIdentity.describe(update));
        assertEquals("GET /a?x=1", ManualRequestIdentity.describe("GET /a?x=1 HTTP/1.1\r\n\r\n"));
        assertEquals(List.of("GraphQL operation differs"), ManualRequestIdentity.compare(update, me).stream().map(Object::toString).toList());
        assertEquals(List.of("GraphQL operation identical"), ManualRequestIdentity.compare(update, update).stream().map(Object::toString).toList());

        var graphQlStep = new FlowStep("g", "POST /graphql", true, "", new StoredRequestTemplate("POST", "https", "x.test", 443, "/graphql",
                List.of("Content-Type: application/json"), "{\"query\":\"mutation UpdateUser { updateUser { id } }\"}"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var rows = ManualLaneMatrix.build(List.of(graphQlStep, step("s", "Plain")), List.of(), null, ManualIgnoreRules.builtIn(),
                new ManualLaneMatrix.Cache()).rows();
        assertEquals("POST /graphql · mutation UpdateUser", rows.get(0).stepName());
        assertEquals("Plain", rows.get(1).stepName());
    }

    // ── persistence ─────────────────────────────────────────────────────────

    private final Map<String, String> data = new HashMap<>();
    private final PersistedObject stored = proxy(PersistedObject.class, (p, m, a) -> switch (m.getName()) {
        case "getString" -> data.get(a[0]);
        case "setString" -> { data.put((String) a[0], (String) a[1]); yield null; }
        case "deleteString" -> { data.remove(a[0]); yield null; }
        default -> null;
    });

    @Test void marksRoundTripRetainAndQuarantine() {
        var store = new ManualMarkStore(stored);
        var mark = new ManualMark(ManualMark.Kind.VULNERABLE, "bob reads alice's order");
        store.put("flow", "s1", mark);
        store.marks("flow").put("s2", new ManualMark(ManualMark.Kind.NOTE, "check"));
        store.save();
        var reloaded = new ManualMarkStore(stored);
        assertEquals(mark, reloaded.marks("flow").get("s1"));
        assertEquals(2, reloaded.marks("flow").size());
        reloaded.put("flow", "s1", ManualMark.NONE);
        assertEquals(1, new ManualMarkStore(stored).marks("flow").size());
        reloaded.retainFlows(List.of("other"));
        assertNull(data.get(ManualMarkStore.STORAGE_KEY));

        data.put(ManualMarkStore.STORAGE_KEY, "{not json");
        assertTrue(new ManualMarkStore(stored).marks("flow").isEmpty());
        assertEquals("{not json", data.get(ManualMarkStore.STORAGE_KEY + ".quarantine"));
        assertNull(data.get(ManualMarkStore.STORAGE_KEY));
    }

    @Test void ignoreRulesRoundTripValidateAndQuarantine() {
        var rule = new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.HEADER, "X-Trace", false);
        ManualIgnoreRules.save(stored, List.of(ManualIgnoreRules.BUILT_IN.getFirst(), rule));
        assertEquals(List.of(rule), ManualIgnoreRules.load(stored), "built-ins are never stored");
        assertThrows(java.util.regex.PatternSyntaxException.class, () -> ManualIgnoreRules.save(stored,
                List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.BODY_REGEX, "(", false))));
        assertEquals(List.of(rule), ManualIgnoreRules.load(stored), "a rejected save keeps the stored rules");
        assertTrue(new ManualIgnoreRules(ManualIgnoreRules.load(stored)).headerRule("x-trace") >= 0);
        ManualIgnoreRules.save(stored, List.of());
        assertNull(data.get(ManualIgnoreRules.STORAGE_KEY));

        data.put(ManualIgnoreRules.STORAGE_KEY, "[{\"where\":\"NOPE\"}]");
        assertEquals(List.of(), ManualIgnoreRules.load(stored));
        assertNotNull(data.get(ManualIgnoreRules.STORAGE_KEY + ".quarantine"));
    }

    // ── export ──────────────────────────────────────────────────────────────

    @Test void exportListsMatrixMarksAndSeenValuesAndWarnsAboutRawValues() {
        var alice = lane("alice", Map.of("s1", response("200 OK", "", "{\"a\":1}"), "s2", response("200 OK", "", "x")), Map.of());
        var bob = lane("bob", Map.of("s1", response("403 Forbidden", "", "no|pe")), Map.of());
        var steps = List.of(step("s1", "Order detail"), step("s2", "Other"));
        var matrix = ManualLaneMatrix.build(steps, List.of(alice, bob), "alice", ManualIgnoreRules.builtIn(), new ManualLaneMatrix.Cache());
        var seen = Map.of("s1", Map.of("bob", List.of(new ManualSeenValues.Seen("alice@corp.example", "credentials.username", List.of("$.email"), false))));
        String md = ManualCompareSummary.markdown("Order IDOR", List.of(alice, bob), matrix,
                Map.of("s1", new ManualMark(ManualMark.Kind.VULNERABLE, "bob | reads")), seen, true);
        assertTrue(md.contains("raw request/response values (no redaction)"));
        assertTrue(md.contains("| 1 | Order detail | 200 7 B [A] | 403 5 B [B] | Vulnerable | bob \\| reads |"), md);
        assertFalse(md.contains("| 2 | Other"), "only marked steps");
        assertTrue(md.contains("`alice@corp.example` (credentials.username) at $.email"));
        assertTrue(md.contains("reference alice"));
    }
}
