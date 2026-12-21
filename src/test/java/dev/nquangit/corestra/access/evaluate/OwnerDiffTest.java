package dev.nquangit.corestra.access.evaluate;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnerDiffTest {
    private static AccessTestCase row(String id, String templateId, String dataId, ExpectedResult expected) {
        return new AccessTestCase(id, id, templateId, "", "", SetupConfig.none(),
                new TargetBinding("auth-" + id, dataId, "", ""), expected, "", List.of(), List.of(), true,
                RunStatus.PENDING, 0L);
    }

    private static String json(String headers, String body) {
        return "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" + headers + "\r\n" + body;
    }

    @Test
    void ownerIsTheAllowRowOfTheSameTargetAndData() {
        AccessTestCase owner = row("owner", "t1", "d1", ExpectedResult.ALLOW);
        AccessTestCase otherData = row("other-data", "t1", "d2", ExpectedResult.ALLOW);
        AccessTestCase attacker = row("attacker", "t1", "d1", ExpectedResult.DENY);
        List<AccessTestCase> rows = List.of(otherData, attacker, owner);

        assertEquals("owner", OwnerDiff.ownerRow(attacker, rows).orElseThrow().id());
        assertTrue(OwnerDiff.ownerRow(owner, rows).isEmpty(), "the owner has no owner");
        assertTrue(OwnerDiff.ownerRow(row("x", "t9", "d1", ExpectedResult.DENY), rows).isEmpty());
    }

    @Test
    void automaticOnlyForDenyRowsThatGotSuccess() {
        assertTrue(OwnerDiff.automatic(row("a", "t", "d", ExpectedResult.DENY), json("", "{}")));
        assertFalse(OwnerDiff.automatic(row("a", "t", "d", ExpectedResult.DENY), "HTTP/1.1 403 Forbidden\r\n\r\n"));
        assertFalse(OwnerDiff.automatic(row("a", "t", "d", ExpectedResult.ALLOW), json("", "{}")));
    }

    @Test
    void summaryCountsDifferencesThatAreNotIgnored() {
        DiffIgnoreRules rules = DiffIgnoreRules.builtIn();
        ResponseDiff.Result same = OwnerDiff.diff(json("", "{\"id\":1,\"updatedAt\":\"a\"}"), json("", "{\"id\":1,\"updatedAt\":\"b\"}"), rules);
        assertEquals("same as owner", OwnerDiff.summary(same));

        ResponseDiff.Result differs = OwnerDiff.diff(json("X-Role: owner\r\n", "{\"id\":1,\"email\":\"a\"}"),
                "HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nX-Role: user\r\n\r\n{\"id\":2}", rules);
        assertEquals(4, OwnerDiff.differences(differs), "id changed, email removed, X-Role header, status");
        assertEquals("differs in 4 fields", OwnerDiff.summary(differs));

        ResponseDiff.Result text = OwnerDiff.diff("HTTP/1.1 200 OK\r\n\r\nhello", "HTTP/1.1 200 OK\r\n\r\nbye", rules);
        assertEquals("differs in 1 field", OwnerDiff.summary(text), "a non-JSON body counts as one field");
    }

    @Test
    void noisyRulesNameFieldsThatChangeBetweenIdenticalRequests() {
        List<String> samples = List.of(
                json("X-Node: a1\r\n", "{\"id\":1,\"items\":[{\"v\":1,\"seq\":7}],\"meta\":{\"took\":3}}"),
                json("X-Node: b2\r\n", "{\"id\":1,\"items\":[{\"v\":1,\"seq\":8}],\"meta\":{\"took\":5}}"),
                json("X-Node: a1\r\n", "{\"id\":1,\"items\":[{\"v\":1,\"seq\":9}],\"meta\":{\"took\":3}}"));

        OwnerDiff.Learned learned = OwnerDiff.noisyRules(samples, DiffIgnoreRules.builtIn());

        assertEquals(List.of(
                new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.JSON_PATH, "$.items[*].seq", false),
                new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.JSON_PATH, "$.meta.took", false),
                new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.HEADER, "X-Node", false)), learned.rules());
        assertFalse(learned.statusVaries());
        assertTrue(OwnerDiff.noisyRules(samples, new DiffIgnoreRules(learned.rules())).rules().isEmpty(),
                "fields already ignored are not learned twice");
    }
}
