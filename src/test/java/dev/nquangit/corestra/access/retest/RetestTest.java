package dev.nquangit.corestra.access.retest;

import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetestTest {
    private static RetestEntry entry(String row, Verdict verdict, int status, String owner) {
        return new RetestEntry(row, "Row " + row, "result-" + row, verdict, status, owner);
    }

    @Test
    void listsOnlyRowsWhoseVerdictStatusClassOrOwnerDiffChanged() {
        List<RetestEntry> before = List.of(
                entry("fixed", Verdict.SUSPICIOUS, 200, "same as owner"),
                entry("regressed", Verdict.OK, 403, ""),
                entry("status", Verdict.REVIEW, 200, ""),
                entry("owner", Verdict.REVIEW, 200, "differs in 2 fields"),
                entry("same", Verdict.OK, 403, ""),
                entry("minor-status", Verdict.OK, 403, ""),
                entry("deleted", Verdict.OK, 403, ""));
        List<RetestEntry> after = List.of(
                entry("fixed", Verdict.OK, 403, ""),
                entry("regressed", Verdict.SUSPICIOUS, 200, "same as owner"),
                entry("status", Verdict.REVIEW, 500, ""),
                entry("owner", Verdict.REVIEW, 200, "differs in 5 fields"),
                entry("same", Verdict.OK, 403, ""),
                entry("minor-status", Verdict.OK, 401, ""));

        List<RetestComparison.Change> changes = RetestComparison.compare(before, after);

        assertEquals(List.of("fixed:FIXED", "regressed:REGRESSED", "status:CHANGED", "owner:CHANGED"),
                changes.stream().map(c -> c.after().testCaseId() + ":" + c.kind()).toList());
        assertEquals("4xx", RetestComparison.statusClass(401));
        assertEquals("no response", RetestComparison.statusClass(-1));
    }

    @Test
    void outcomeMarkdownNamesBeforeAndAfter() {
        String markdown = RetestComparison.outcomeMarkdown(entry("a", Verdict.SUSPICIOUS, 200, "same as owner"),
                entry("a", Verdict.OK, 403, ""), "2026-12-21 10:00:00");
        assertTrue(markdown.contains("## Retest 2026-12-21 10:00:00"), markdown);
        assertTrue(markdown.contains("Fixed"), markdown);
        assertTrue(markdown.contains("Suspicious → OK"), markdown);
        assertTrue(markdown.contains("200 → 403"), markdown);
        assertTrue(RetestComparison.outcomeMarkdown(entry("a", Verdict.OK, 403, ""), entry("a", Verdict.OK, 403, ""), "t")
                .contains("Unchanged"));
    }

    @Test
    void baselinesAreAppendedAndRoundTrip() {
        PersistedObject data = data(new HashMap<>());
        RetestBaseline first = new RetestBaseline("b1", "Before fix", 1L, List.of(entry("a", Verdict.SUSPICIOUS, 200, "same as owner")));
        RetestBaseline second = new RetestBaseline("b2", "Sprint 2", 2L, List.of(entry("b", Verdict.OK, 403, "")));

        RetestBaselineStore.append(data, first);
        RetestBaselineStore.append(data, second);

        assertEquals(List.of(first, second), RetestBaselineStore.load(data));
    }

    @Test
    void unreadableBaselinesAreQuarantinedNotOverwritten() {
        Map<String, String> strings = new HashMap<>();
        strings.put(RetestBaselineStore.STORAGE_KEY, "{not json");
        PersistedObject data = data(strings);

        assertEquals(List.of(), RetestBaselineStore.load(data));
        assertEquals("{not json", strings.get(RetestBaselineStore.STORAGE_KEY + ".quarantine"));
    }

    private static PersistedObject data(Map<String, String> strings) {
        return (PersistedObject) Proxy.newProxyInstance(RetestTest.class.getClassLoader(), new Class<?>[]{PersistedObject.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> strings.get((String) args[0]);
                    case "setString" -> { strings.put((String) args[0], (String) args[1]); yield null; }
                    case "deleteString" -> { strings.remove((String) args[0]); yield null; }
                    case "stringKeys" -> new java.util.LinkedHashSet<>(strings.keySet());
                    default -> null;
                });
    }
}
