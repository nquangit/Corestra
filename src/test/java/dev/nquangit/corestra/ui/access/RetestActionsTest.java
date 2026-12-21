package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.retest.RetestBaseline;
import dev.nquangit.corestra.access.retest.RetestComparison;
import dev.nquangit.corestra.access.retest.RetestEntry;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RetestActionsTest {
    @Test
    void baselineEntriesCarryVerdictStatusAndOwnerSummary() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveTestCase(row("owner", ExpectedResult.ALLOW));
        repository.saveTestCase(row("attacker", ExpectedResult.DENY));
        repository.saveTestCase(row("never-run", ExpectedResult.DENY));
        save(repository, "owner", Verdict.OK, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"id\":1,\"email\":\"a\"}");
        save(repository, "attacker", Verdict.SUSPICIOUS, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"id\":1}");

        List<RetestEntry> entries = new AccessUiController(repository).retestEntries(DiffIgnoreRules.builtIn());

        assertEquals(List.of(
                new RetestEntry("owner", "owner", "result-owner", Verdict.OK, 200, ""),
                new RetestEntry("attacker", "attacker", "result-attacker", Verdict.SUSPICIOUS, 200, "differs in 1 field")), entries);
    }

    @Test
    void rowsRunOneByOneAreReconciledAgainstTheirOwnerBaseline() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveTestCase(row("owner", ExpectedResult.ALLOW));
        repository.saveTestCase(row("attacker", ExpectedResult.DENY));
        save(repository, "owner", Verdict.SUSPICIOUS, "HTTP/1.1 404 Not Found\r\n\r\n");
        save(repository, "attacker", Verdict.OK, "HTTP/1.1 403 Forbidden\r\n\r\n");
        AccessUiController controller = new AccessUiController(repository);
        java.util.Map<String, AccessTestResult> batch = new java.util.LinkedHashMap<>();
        batch.put("owner", repository.results().stream().filter(r -> r.testCaseId().equals("owner")).findFirst().orElseThrow());
        batch.put("attacker", repository.results().stream().filter(r -> r.testCaseId().equals("attacker")).findFirst().orElseThrow());

        java.util.Map<String, AccessTestResult> adjusted = controller.reconcileBaselines(batch);

        assertEquals(java.util.Set.of("attacker"), adjusted.keySet());
        AccessTestResult saved = controller.resultHistory("attacker").getFirst();
        assertEquals(Verdict.REVIEW, saved.verdict(), "a denial does not count while the owner baseline failed");
        assertEquals("HTTP/1.1 403 Forbidden\r\n\r\n", controller.evidenceByResultId(saved.id()).orElseThrow().responseRaw());
    }

    @Test
    void summaryCountsOutcomesAndSkippedRows() {
        RetestEntry before = new RetestEntry("a", "a", "r1", Verdict.SUSPICIOUS, 200, "");
        RetestBaseline baseline = new RetestBaseline("b", "Before", 1L,
                List.of(before, new RetestEntry("b", "b", "r2", Verdict.OK, 403, ""), new RetestEntry("gone", "gone", "r3", Verdict.OK, 403, "")));
        List<RetestComparison.Change> changes = List.of(new RetestComparison.Change(before,
                new RetestEntry("a", "a", "r4", Verdict.OK, 403, ""), RetestComparison.Kind.FIXED));

        assertEquals("2 rows rerun · 1 fixed · 0 regressed · 0 changed · 1 unchanged · 1 deleted rows skipped",
                RetestActions.summary(baseline, 2, changes));
    }

    private static AccessTestCase row(String id, ExpectedResult expected) {
        return new AccessTestCase(id, id, "template-1", "", "", SetupConfig.none(),
                new TargetBinding("auth-" + id, "data-1", "", ""), expected, "", List.of(), List.of(), true,
                RunStatus.COMPLETED, 2L);
    }

    private static void save(InMemoryAccessRepository repository, String rowId, Verdict verdict, String response) {
        repository.saveResult(new AccessTestResult("result-" + rowId, rowId, RunStatus.COMPLETED, verdict, "",
                1L, 2L, "", "", List.of()));
        repository.saveEvidence(new AccessEvidence(rowId, "result-" + rowId, "GET /a HTTP/1.1", "", response, "", 2L));
    }
}
