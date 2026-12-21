package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.evaluate.OwnerDiff;
import dev.nquangit.corestra.access.retest.RetestBaselineStore;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Keys stored outside the section documents (ignore rules, retest baselines) and the newer settings travel with a project file. */
class ProjectExtrasExportTest {
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());

    private static ProjectDocument doc(Map<String, String> extras, ProjectSettings settings) {
        ProjectDocument base = new ProjectDocument(1, ProjectMetadata.createNew(), List.of());
        return new ProjectDocument(1, base.metadata(), settings, List.of(), base.accessWorkspace(), List.of(), null,
                Map.of(), List.of()).withExtras(extras);
    }

    @Test void extrasRoundTripAndOnlyKnownKeysAreRead() throws Exception {
        Map<String, String> extras = Map.of(
                OwnerDiff.STORAGE_KEY, "[{\"where\":\"HEADER\",\"pattern\":\"Date\"}]",
                RetestBaselineStore.STORAGE_KEY, "[{\"name\":\"b1\"}]",
                ManualIgnoreRules.STORAGE_KEY, "[{\"where\":\"JSON_KEY\",\"pattern\":\"ts\"}]");
        String json = serializer.serializeProject(doc(extras, ProjectSettings.defaults()));
        var parsed = serializer.readProject(json);
        assertTrue(parsed.importable().contains(ProjectSection.EXTRAS));
        ObjectMapper m = new ObjectMapper();
        assertEquals(extras.keySet(), parsed.document().extras().keySet());
        extras.forEach((k, v) -> {
            try { assertEquals(m.readTree(v), m.readTree(parsed.document().extras().get(k))); }
            catch (Exception e) { throw new AssertionError(e); }
        });

        // A file must never write arbitrary project keys.
        var hostile = serializer.readProject("{\"schemaVersion\":1,\"extras\":{\"corestra.flows.document\":{}}}");
        assertTrue(hostile.document().extras().isEmpty());
    }

    @Test void mergeAddsAndReplaceRemovesExtras() {
        var local = doc(Map.of(OwnerDiff.STORAGE_KEY, "[1]"), ProjectSettings.defaults());
        var file = serializer.readProject(serializer.serializeProject(doc(Map.of(RetestBaselineStore.STORAGE_KEY, "[2]"),
                ProjectSettings.defaults())));
        var service = new ProjectImportService(serializer);

        var merged = service.plan(file, local, Map.of(ProjectSection.EXTRAS, ProjectImportService.Mode.MERGE)).merged();
        assertEquals(Map.of(OwnerDiff.STORAGE_KEY, "[1]", RetestBaselineStore.STORAGE_KEY, "[2]"), merged.extras());
        var replaced = service.plan(file, local, Map.of(ProjectSection.EXTRAS, ProjectImportService.Mode.REPLACE)).merged();
        assertEquals(Map.of(RetestBaselineStore.STORAGE_KEY, "[2]"), replaced.extras());
    }

    @Test void shadowAndThrottleSettingsRoundTrip() throws Exception {
        ObjectMapper m = new ObjectMapper();
        var tree = (com.fasterxml.jackson.databind.node.ObjectNode) m.valueToTree(ProjectSettings.defaults());
        tree.set("shadow", m.readTree("{\"enabled\":true}"));
        tree.set("throttle", m.readTree("{\"enabled\":true}"));
        var root = m.createObjectNode().put("schemaVersion", 1);
        root.set("settings", tree);
        ProjectSettings read = serializer.readProject(root).document().settings();
        var back = serializer.readProject(serializer.serializeProject(doc(Map.of(), read))).document().settings();
        assertEquals(read, back);
        assertEquals(m.valueToTree(read).get("shadow"), m.valueToTree(back).get("shadow"));
        assertNotNull(m.valueToTree(back).get("throttle"));
    }
}
