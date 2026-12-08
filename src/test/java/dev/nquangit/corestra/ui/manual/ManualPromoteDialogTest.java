package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.manual.ManualPromotionPlanner;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Mapping;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Request;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Swap;
import dev.nquangit.corestra.manual.ManualPromotionPlannerTest;
import dev.nquangit.corestra.ui.access.AccessUiController;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManualPromoteDialogTest {
    private final InMemoryAccessRepository repository = new InMemoryAccessRepository(AccessWorkspaceDocument.empty(), d -> { });
    private final AccessUiController controller = new AccessUiController(repository);

    ManualPromoteDialogTest() {
        repository.saveAuthProfile(AuthProfile.manual("auth-a", "Alice", ""));
        repository.saveAuthProfile(AuthProfile.manual("auth-b", "Bob", ""));
        repository.saveDataProfile(new DataProfile("data-a", "Alice data", "auth-a", Map.of("orderId", "1001"), true));
        repository.saveDataProfile(new DataProfile("data-b", "Bob data", "auth-b", Map.of("orderId", "2002"), true));
    }

    @Test
    void createSavesInlineFlowTargetWithOverridesAndOneDisabledRowPerLane() {
        var plan = ManualPromotionPlanner.plan(new Request(ManualPromotionPlannerTest.flow(), "order", ManualPromotionPlannerTest.lanes(),
                List.of(new Swap("order", "data.orderId", "a", "b", "1001")), Map.of(), Map.of("amount", Mapping.staticValue("5"))));

        var result = ManualPromoteDialog.apply(plan, controller);

        assertTrue(result.flowTarget().inlineTemplates());
        assertEquals(result.flowTarget(), controller.flowTargets().getFirst());
        assertEquals("order", result.flowTarget().targetStepId());
        assertEquals(2, result.flowTarget().injectionOverrides().size());
        assertEquals(List.of("auth-a", "auth-b"), controller.testCases().stream().map(c -> c.target().targetAuthProfileId()).toList());
        assertEquals(List.of(ExpectedResult.ALLOW, ExpectedResult.REVIEW), controller.testCases().stream().map(AccessTestCase::expected).toList());
        assertTrue(controller.testCases().stream().allMatch(c -> c.flowTargetId().equals(result.flowTarget().id()) && !c.enabled()));
        assertEquals("Manual: Checkout / Get order as Alice", controller.testCases().getFirst().name());
    }

    @Test
    void createIsRefusedWhileManualOnlyVariablesAreUnmapped() {
        var plan = ManualPromotionPlanner.plan(new Request(ManualPromotionPlannerTest.flow(), "order", ManualPromotionPlannerTest.lanes(),
                List.of(), Map.of(), Map.of()));

        var error = assertThrows(IllegalArgumentException.class, () -> ManualPromoteDialog.apply(plan, controller));
        assertTrue(error.getMessage().contains("amount"));
        assertFalse(controller.flowTargets().iterator().hasNext());
    }
}
