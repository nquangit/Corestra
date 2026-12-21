package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.config.CorestraSettingsKeys;
import dev.nquangit.corestra.flow.FlowDefinition;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Quarantined documents are listed, restorable through the import preview, exportable and deletable. */
class RecoveredDataTest {
    private final Map<String, String> data = new LinkedHashMap<>();
    private final PersistedObject stored = (PersistedObject) Proxy.newProxyInstance(PersistedObject.class.getClassLoader(),
            new Class<?>[]{PersistedObject.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getString" -> data.get((String) args[0]);
                case "setString" -> { data.put((String) args[0], (String) args[1]); yield null; }
                case "deleteString" -> { data.remove((String) args[0]); yield null; }
                case "stringKeys" -> Set.copyOf(data.keySet());
                case "hashCode" -> 1;
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    private final ProjectDataMaintenanceService service = new ProjectDataMaintenanceService(stored);
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());

    @Test
    void listsEveryQuarantinedCopyNewestFirstAndDeletesOne() {
        String key = CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT_QUARANTINE;
        Quarantine.move(stored, "Flows", null, key, "{first", new IllegalArgumentException("x"));
        Quarantine.move(stored, "Flows", null, key, "{second", new IllegalArgumentException("x"));
        data.put("corestra.manual.lanes.quarantine", "lanes");
        data.put("corestra.flows.document", "{}");

        var recovered = service.recovered();

        assertEquals(3, recovered.size(), recovered.toString());
        var newest = recovered.stream().filter(d -> d.key().equals(key)).findFirst().orElseThrow();
        assertEquals(ProjectSection.FLOWS, newest.section());
        assertEquals("Flowise flows", newest.what());
        assertEquals("{second", service.recoveredText(newest));
        assertTrue(recovered.stream().anyMatch(d -> d.section() == null && d.what().equals("manual.lanes")));

        service.deleteRecovered(newest);
        assertNull(data.get(key));
        assertNull(data.get(key + Quarantine.AT_SUFFIX));
        assertEquals(2, service.recovered().size());
    }

    @Test
    void aQuarantinedFlowsDocumentRestoresThroughTheImportPreview() {
        FlowDefinition saved = new FlowDefinition("f9", "Recovered", "", true, List.of(), null, null, null);
        String stored = new FlowSerializer().serialize(List.of(saved));

        var parsed = serializer.readStoredSection(ProjectSection.FLOWS, stored);
        assertEquals(Set.of(ProjectSection.FLOWS), parsed.importable());
        var plan = new ProjectImportService(serializer).plan(parsed,
                new ProjectDocument(1, ProjectMetadata.createNew(), List.of()), Map.of());

        assertEquals(List.of("f9"), plan.merged().flows().stream().map(FlowDefinition::id).toList());
        assertEquals(Set.of(ProjectSection.FLOWS), plan.changed());
    }

    @Test
    void anUnreadableCopyIsReportedNotImported() {
        var parsed = serializer.readStoredSection(ProjectSection.SETTINGS, "not json {");
        assertTrue(parsed.importable().isEmpty());
        assertTrue(parsed.errors().containsKey(ProjectSection.SETTINGS));
    }

    @Test
    void undoSnapshotLivesInProjectData() {
        var undo = service.importUndo();
        undo.save("{\"at\":1}");
        assertEquals("{\"at\":1}", data.get(ProjectDataMaintenanceService.IMPORT_UNDO_KEY));
        undo.clear();
        assertNull(undo.load());
    }

    @Test
    void exportRecordsItsModeSoImportKnowsASanitizedFile() {
        ProjectDocument doc = new ProjectDocument(1, ProjectMetadata.createNew(), List.of());
        assertTrue(serializer.readProject(serializer.serializeProject(doc, ExportMode.SANITIZED_EXPORT)).sanitized());
        assertTrue(!serializer.readProject(serializer.serializeProject(doc, ExportMode.FULL_EXPORT)).sanitized());
    }
}
