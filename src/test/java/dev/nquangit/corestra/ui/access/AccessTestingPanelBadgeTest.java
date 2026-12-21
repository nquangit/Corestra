package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessTestingPanelBadgeTest {
    @Test
    void resultsBadgeFollowsResultsStoredOutsideAPlanAtOnce() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveResult(result(Verdict.SUSPICIOUS));
        AccessTestingPanel[] panel = new AccessTestingPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new AccessTestingPanel(new AccessUiController(repository), null));
        assertTrue(panel[0].meta(AccessSteps.Step.RESULTS).text().contains("1 suspicious"));

        repository.saveResult(result(Verdict.REVIEW)); // as a retest's baseline reconciliation does
        SwingUtilities.invokeAndWait(() -> panel[0].resultsChanged());

        assertFalse(panel[0].meta(AccessSteps.Step.RESULTS).text().contains("suspicious"),
                panel[0].meta(AccessSteps.Step.RESULTS).text());
        assertEquals(1, repository.results().size());
    }

    private static AccessTestResult result(Verdict verdict) {
        return new AccessTestResult("result-1", "case-1", RunStatus.COMPLETED, verdict, "", 1L, 2L, "", "", List.of());
    }
}
