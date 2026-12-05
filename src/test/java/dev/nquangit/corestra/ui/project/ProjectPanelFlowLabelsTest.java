package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.flow.FlowDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectPanelFlowLabelsTest {
    @Test
    void equalFlowNamesAreDisambiguatedWithoutIds() {
        List<FlowDefinition> flows = List.of(flow("id-1", "Login"), flow("id-2", "Other"), flow("id-3", "Login"));
        assertEquals(List.of("Login (0 steps) #1", "Other", "Login (0 steps) #2"), ProjectPanel.flowLabels(flows));
    }

    private static FlowDefinition flow(String id, String name) {
        return new FlowDefinition(id, name, "", true, List.of(), null, null, null);
    }
}
