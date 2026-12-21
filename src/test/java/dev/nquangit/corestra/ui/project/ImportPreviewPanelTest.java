package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.ProjectDocument;
import dev.nquangit.corestra.persistence.ProjectImportService;
import dev.nquangit.corestra.persistence.ProjectImportService.Mode;
import dev.nquangit.corestra.persistence.ProjectMetadata;
import dev.nquangit.corestra.persistence.ProjectSection;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ImportPreviewPanelTest {
    @Test
    void sectionsInTheFileMergeByDefaultAndTheOthersAreKept() {
        ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
        var parsed = serializer.readProject(serializer.serializeFlows(
                List.of(new FlowDefinition("f1", "Login", "", true, List.of(), null, null, null)), ExportMode.FULL_EXPORT));
        ProjectDocument local = new ProjectDocument(1, ProjectMetadata.createNew(), List.of());
        ProjectImportService service = new ProjectImportService(serializer);

        ImportPreviewPanel panel = new ImportPreviewPanel("flows.json", parsed, modes -> service.plan(parsed, local, modes));

        assertEquals(Mode.MERGE, panel.modes().get(ProjectSection.FLOWS));
        assertEquals(Mode.KEEP, panel.modes().get(ProjectSection.ACCESS));
        assertNotNull(panel.plan());
        assertEquals(1, panel.plan().merged().flows().size());
    }
}
