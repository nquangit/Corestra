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

    @Test void mergeKeepsLocalItemsInsideEachDocument() {
        var local = doc(Map.of(RetestBaselineStore.STORAGE_KEY, "[{\"id\":\"b1\"},{\"id\":\"b2\"},{\"id\":\"b3\"}]",
                OwnerDiff.STORAGE_KEY, "[{\"where\":\"HEADER\",\"pattern\":\"Date\"}]"), ProjectSettings.defaults());
        var file = serializer.readProject(serializer.serializeProject(doc(Map.of(
                RetestBaselineStore.STORAGE_KEY, "[{\"id\":\"b3\"},{\"id\":\"b9\"}]",
                OwnerDiff.STORAGE_KEY, "[{\"where\":\"HEADER\",\"pattern\":\"Date\"},{\"where\":\"HEADER\",\"pattern\":\"X-Req\"}]"),
                ProjectSettings.defaults())));
        var plan = new ProjectImportService(serializer).plan(file, local, Map.of(ProjectSection.EXTRAS, ProjectImportService.Mode.MERGE));

        assertEquals("[{\"id\":\"b1\"},{\"id\":\"b2\"},{\"id\":\"b3\"},{\"id\":\"b9\"}]",
                plan.merged().extras().get(RetestBaselineStore.STORAGE_KEY));
        assertEquals("[{\"where\":\"HEADER\",\"pattern\":\"Date\"},{\"where\":\"HEADER\",\"pattern\":\"X-Req\"}]",
                plan.merged().extras().get(OwnerDiff.STORAGE_KEY));
        assertEquals("2 new · 2 unchanged", plan.results().get(ProjectSection.EXTRAS).summary());
    }

    @Test void undoRefusesAndKeepsTheSnapshotWhenASavedSectionCannotBeRead() {
        Map<String, String> holder = new java.util.HashMap<>();
        ProjectImportService.UndoStore undo = new ProjectImportService.UndoStore() {
            @Override public String load() { return holder.get("u"); }
            @Override public void save(String snapshot) { holder.put("u", snapshot); }
            @Override public void clear() { holder.remove("u"); }
        };
        holder.put("u", "{\"at\":1,\"sections\":[\"EXTRAS\",\"WATCHES\"],\"project\":{\"schemaVersion\":1,"
                + "\"extras\":{},\"watches\":\"not a list\"}}");
        java.util.List<java.util.Set<ProjectSection>> writes = new java.util.ArrayList<>();
        ProjectImportService.Workspace workspace = new ProjectImportService.Workspace() {
            @Override public ProjectDocument current() { return doc(Map.of(), ProjectSettings.defaults()); }
            @Override public void write(ProjectDocument document, java.util.Set<ProjectSection> sections) { writes.add(sections); }
        };
        var failure = assertThrows(IllegalStateException.class, () -> new ProjectImportService(serializer).undo(workspace, undo));
        assertTrue(failure.getMessage().contains(ProjectSection.WATCHES.label()), failure.getMessage());
        assertTrue(writes.isEmpty(), "nothing is written");
        assertNotNull(holder.get("u"), "the snapshot is kept");
    }
}
