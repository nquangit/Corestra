package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionType;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FlowLabelsTest {
    @Test void namesAreShownAndCollisionsUsePositionNeverTheId() {
        var a = flow("f-uuid-1", "Login", step("s-uuid-1", "Get token"), step("s-uuid-2", "Get token"), step("s-uuid-3", "Me"));
        var b = flow("f-uuid-2", "Login");
        var c = flow("f-uuid-3", "Checkout");
        var flows = List.of(a, b, c);

        assertEquals(Map.of("f-uuid-1", "Login (#1)", "f-uuid-2", "Login (#2)", "f-uuid-3", "Checkout"), FlowLabels.flowLabels(flows));
        assertEquals("Get token (#2)", FlowLabels.stepLabel(a, "s-uuid-2"));
        assertEquals("Me", FlowLabels.stepLabel(flows, "f-uuid-1", "s-uuid-3"));
        assertEquals("(missing step)", FlowLabels.stepLabel(flows, "f-uuid-1", "gone"));
        assertEquals("(missing flow)", FlowLabels.flowLabel(flows, "gone"));
        for (String label : FlowLabels.flowLabels(flows).values()) assertFalse(label.contains("uuid"));
    }

    @Test void triggerFlowActionShowsTheFlowNameAndStillSavesItsId() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = flow("f-uuid-2", "Refresh");
            var action = new StepAction("a", "Trigger flow", true, StepActionType.TRIGGER_FLOW, Map.of("flowId", "f-uuid-2"));
            var editor = new ConditionActionPanel.ActionTable(List.of(action), List.of(flow("f-uuid-1", "Main"), target));
            JTable table = findTable(editor);
            assertEquals("Refresh", table.getValueAt(0, 2).toString());
            assertEquals("f-uuid-2", editor.actions().getFirst().parameters().get("flowId"));

            var orphan = new ConditionActionPanel.ActionTable(List.of(new StepAction("b", "Trigger flow", true,
                    StepActionType.TRIGGER_FLOW, Map.of("flowId", "deleted-uuid"))), List.of(target));
            assertEquals("(missing flow)", findTable(orphan).getValueAt(0, 2).toString());
            assertEquals("deleted-uuid", orphan.actions().getFirst().parameters().get("flowId"));
        });
    }

    private static FlowDefinition flow(String id, String name, FlowStep... steps) {
        return new FlowDefinition(id, name, "", true, List.of(steps), null, null, null);
    }

    private static FlowStep step(String id, String name) {
        return new FlowStep(id, name, true, "", new StoredRequestTemplate("GET", "https", "api.test", 443, "/", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static JTable findTable(Component component) {
        if (component instanceof JTable table) return table;
        if (component instanceof Container container) for (Component child : container.getComponents()) {
            JTable found = findTable(child); if (found != null) return found;
        }
        return null;
    }
}
