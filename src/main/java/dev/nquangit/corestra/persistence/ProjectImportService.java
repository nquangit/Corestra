package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Imports a project file section by section (Keep / Merge / Replace), without Swing.
 *
 * <p>Both sides are compared as canonical project-file trees: items of a collection match by id (map key, or
 * {@code name} for transform groups, {@code resultId} for evidence). Merge adds new items and updates matching ones;
 * Replace makes the file's collection the whole collection. Values are written as the file has them; {@code <redacted>}
 * placeholders are only counted, so the preview can warn. A Flowise/Manual flow whose id exists locally with
 * other content is added as a copy under a new id; one id map then rewrites every reference to it in the file (trigger
 * actions, flow groups, Auth Providers, access flow targets, Session Handler login flows).</p>
 */
public final class ProjectImportService {
    /** What import does with one section. */
    public enum Mode { KEEP, MERGE, REPLACE }

    private static final String REDACTED = "<redacted>";
    private static final List<String> KEY_FIELDS = List.of("id", "name", "resultId");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ProjectSerializer serializer;
    private final LongSupplier clock;
    private final Supplier<String> ids;

    /** Creates a service using the wall clock and random UUIDs for flow copies. */
    public ProjectImportService(ProjectSerializer serializer) {
        this(serializer, System::currentTimeMillis, () -> UUID.randomUUID().toString());
    }

    ProjectImportService(ProjectSerializer serializer, LongSupplier clock, Supplier<String> ids) {
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    /** Live project data the import reads and writes. */
    public interface Workspace {
        /** Current project data of every section. */
        ProjectDocument current();

        /** Writes {@code sections} of {@code document} over the live data. */
        void write(ProjectDocument document, Set<ProjectSection> sections);

        /** Runs {@code check} (throws to refuse) and {@code write} as one step no other change can come between. */
        default void inOneStep(Runnable check, Runnable write) {
            check.run();
            write.run();
        }
    }

    /** Where the snapshot taken before the last import is kept. */
    public interface UndoStore {
        String load();

        void save(String snapshot);

        void clear();
    }

    /** Counts of one section's import. */
    public record SectionResult(int added, int updated, int unchanged, int removed, int copied,
                                int redacted, List<String> notes) {
        public SectionResult {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }

        public SectionResult(int added, int updated, int unchanged, int removed, int copied, int redacted) {
            this(added, updated, unchanged, removed, copied, redacted, List.of());
        }

        /** One line for the preview, e.g. "3 new · 1 updated · 2 unchanged". */
        public String summary() {
            List<String> parts = new ArrayList<>();
            if (added > 0) parts.add(added + " new");
            if (updated > 0) parts.add(updated + " updated");
            if (copied > 0) parts.add(copied + " added as copies (same id, other content)");
            if (unchanged > 0) parts.add(unchanged + " unchanged");
            if (removed > 0) parts.add(removed + " removed");
            return parts.isEmpty() ? "Nothing to change" : String.join(" · ", parts);
        }

        /** Redaction and safety notes for the preview. */
        public List<String> warnings() {
            List<String> notes = new ArrayList<>();
            if (redacted > 0) notes.add("Warning: " + redacted + " value(s) in the file are <redacted> and are written as they are.");
            notes.addAll(this.notes);
            return notes;
        }
    }

    /** The merged project, the {@code local} data it was computed from and what each section does. */
    public record Plan(ProjectDocument local, ProjectDocument merged, Map<ProjectSection, Mode> modes, Map<ProjectSection, SectionResult> results) {
        /** Sections the import writes. */
        public Set<ProjectSection> changed() {
            EnumSet<ProjectSection> written = EnumSet.noneOf(ProjectSection.class);
            modes.forEach((section, mode) -> { if (mode != Mode.KEEP) written.add(section); });
            return written;
        }
    }

    /** When the last import was applied and which sections it wrote. */
    public record UndoPoint(long atMillis, Set<ProjectSection> sections) { }

    /**
     * Computes the result of importing {@code parsed} into {@code local}. Sections missing from the file or unreadable
     * are kept whatever {@code requested} says; a section not named in {@code requested} merges.
     */
    public Plan plan(ProjectSerializer.ParsedProject parsed, ProjectDocument local, Map<ProjectSection, Mode> requested) {
        Map<ProjectSection, Mode> modes = new EnumMap<>(ProjectSection.class);
        for (ProjectSection section : ProjectSection.values()) {
            modes.put(section, parsed.importable().contains(section) ? requested.getOrDefault(section, Mode.MERGE) : Mode.KEEP);
        }
        ObjectNode localTree = serializer.toTree(local);
        ObjectNode fileTree = serializer.toTree(parsed.document());
        Map<ProjectSection, Counter> counters = new EnumMap<>(ProjectSection.class);
        for (ProjectSection section : ProjectSection.values()) counters.put(section, new Counter());

        Map<String, String> flowIds = prepareFlowCopies(ProjectSection.FLOWS, localTree, fileTree, modes, counters);
        Map<String, String> manualIds = prepareFlowCopies(ProjectSection.MANUAL_FLOWS, localTree, fileTree, modes, counters);
        for (ProjectSection section : ProjectSection.values()) {
            JsonNode node = fileTree.get(section.field());
            if (section != ProjectSection.MANUAL_FLOWS) replaceIds(node, flowIds);
            if (section == ProjectSection.MANUAL_FLOWS || section == ProjectSection.SETTINGS || section == ProjectSection.ACCESS) {
                replaceIds(node, manualIds);
            }
        }

        ObjectNode mergedTree = localTree.deepCopy();
        for (ProjectSection section : ProjectSection.values()) {
            Mode mode = modes.get(section);
            if (mode == Mode.KEEP) continue;
            mergedTree.set(section.field(), mergeSection(section, localTree.get(section.field()),
                    fileTree.get(section.field()), mode, counters.get(section)));
        }
        ProjectSerializer.ParsedProject merged = serializer.readProject(mergedTree);
        if (!merged.errors().isEmpty()) {
            throw new IllegalStateException("The merged project could not be read: " + merged.errors());
        }
        Map<ProjectSection, SectionResult> results = new EnumMap<>(ProjectSection.class);
        counters.forEach((section, counter) -> results.put(section, counter.result()));
        return new Plan(local, merged.document(), Map.copyOf(modes), Map.copyOf(results));
    }

    /** The data the plan was computed from changed before it could be written; nothing was written. */
    public static final class ChangedMeanwhile extends IllegalStateException {
        private ChangedMeanwhile(Set<ProjectSection> sections) {
            super("Nothing was imported: " + labels(sections) + " kept changing while the import was prepared"
                    + " (a run or live traffic). Stop it, then import again.");
        }
    }

    private static final int TRIES = 3;

    /**
     * Applies {@code plan}; when the current data changed since it was computed, computes it again with the same choices
     * and tries again. Blocks: call it off the EDT.
     */
    public void apply(ProjectSerializer.ParsedProject parsed, Plan plan, Workspace workspace, UndoStore undo) {
        for (int tries = 1; ; tries++) {
            try {
                apply(plan, workspace, undo);
                return;
            } catch (ChangedMeanwhile changed) {
                if (tries == TRIES) throw changed;
                plan = plan(parsed, workspace.current(), plan.modes());
            }
        }
    }

    /**
     * Writes the plan's sections. The current data of those sections is saved to {@code undo} first; when writing fails
     * half-way it is written back and the error is rethrown.
     *
     * @throws ChangedMeanwhile when a section to write is not what the plan was computed from any more
     */
    void apply(Plan plan, Workspace workspace, UndoStore undo) {
        Set<ProjectSection> sections = plan.changed();
        if (sections.isEmpty()) return;
        String previousUndo = undo.load();
        undo.save(snapshot(plan.local(), sections));
        boolean[] writing = {false};
        try {
            workspace.inOneStep(() -> {
                Set<ProjectSection> changed = differing(plan.local(), workspace.current(), sections);
                if (!changed.isEmpty()) throw new ChangedMeanwhile(changed);
            }, () -> {
                writing[0] = true;
                writeOrPutBack(workspace, plan.merged(), sections, "Import failed");
            });
        } catch (NotPutBack failed) {
            throw failed; // the new snapshot is the way back
        } catch (RuntimeException | Error failed) {
            if (previousUndo == null) undo.clear(); else undo.save(previousUndo);
            if (!writing[0]) throw failed;
            CorestraLog.error(CorestraLog.Area.STORAGE, "Project import", "Import failed; the previous data was written back",
                    CorestraLog.details("Cause", CorestraLog.describe(failed)));
            throw new IllegalStateException("Import failed; your data was restored. " + failed.getMessage(), failed);
        }
        CorestraLog.info(CorestraLog.Area.STORAGE, "Project import", "Imported " + describe(plan), "");
    }

    private static final class NotPutBack extends IllegalStateException {
        private NotPutBack(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Writes {@code sections}; on failure writes back what they held, so the caller sees all or nothing. */
    private static void writeOrPutBack(Workspace workspace, ProjectDocument document, Set<ProjectSection> sections, String what) {
        ProjectDocument before = workspace.current();
        try {
            workspace.write(document, sections);
        } catch (RuntimeException | Error failed) {
            try {
                workspace.write(before, sections);
            } catch (RuntimeException | Error restoreFailed) {
                failed.addSuppressed(restoreFailed);
                CorestraLog.error(CorestraLog.Area.STORAGE, "Project import", what + " and the previous data could "
                        + "not be written back; use Undo last import", CorestraLog.details("Cause", CorestraLog.describe(failed)));
                throw new NotPutBack(what + " and the previous data could not be written back ("
                        + restoreFailed.getMessage() + "). Use Undo last import.", failed);
            }
            throw failed;
        }
    }

    /** The {@code sections} whose content differs between two documents, saved responses included. */
    private static Set<ProjectSection> differing(ProjectDocument left, ProjectDocument right, Set<ProjectSection> sections) {
        EnumSet<ProjectSection> differing = EnumSet.noneOf(ProjectSection.class);
        for (ProjectSection section : sections) {
            boolean same = switch (section) {
                case SETTINGS -> left.settings().equals(right.settings());
                case FLOWS -> FlowRepository.same(left.flows(), right.flows());
                case MANUAL_FLOWS -> FlowRepository.same(left.manualFlows(), right.manualFlows());
                case ACCESS -> left.accessWorkspace().equals(right.accessWorkspace())
                        && left.accessEvidence().equals(right.accessEvidence())
                        && left.accessDocument().latestSummary().equals(right.accessDocument().latestSummary())
                        && left.accessReportDrafts().equals(right.accessReportDrafts());
                case SESSIONS -> left.sessionProfiles().equals(right.sessionProfiles());
                case WATCHES -> left.watches().equals(right.watches());
                case EXTRAS -> left.extras().equals(right.extras());
            };
            if (!same) differing.add(section);
        }
        return differing;
    }

    /** The last import that can be undone, if any. */
    public Optional<UndoPoint> lastImport(UndoStore undo) {
        try {
            String stored = undo.load();
            if (stored == null || stored.isBlank()) return Optional.empty();
            JsonNode root = JSON.readTree(stored);
            return Optional.of(new UndoPoint(root.path("at").asLong(), sections(root.path("sections"))));
        } catch (Exception unreadable) {
            return Optional.empty();
        }
    }

    /** Writes back the sections saved before the last import, then forgets the snapshot. Blocks: call it off the EDT. */
    public void undo(Workspace workspace, UndoStore undo) {
        String stored = undo.load();
        if (stored == null || stored.isBlank()) throw new IllegalStateException("There is no import to undo");
        JsonNode root;
        try {
            root = JSON.readTree(stored);
        } catch (Exception unreadable) {
            throw new IllegalStateException("The saved snapshot cannot be read: " + unreadable.getMessage(), unreadable);
        }
        ProjectSerializer.ParsedProject saved = serializer.readProject(root.path("project"));
        Set<ProjectSection> sections = sections(root.path("sections"));
        EnumSet<ProjectSection> unreadable = EnumSet.noneOf(ProjectSection.class);
        for (ProjectSection section : sections) if (saved.errors().containsKey(section)) unreadable.add(section);
        if (!unreadable.isEmpty()) {
            // Restoring only part of the snapshot and then forgetting it would lose the rest for good: keep it.
            throw new IllegalStateException("Undo refused: the saved copy of " + labels(unreadable)
                    + " cannot be read, so nothing was changed and the snapshot is kept.");
        }
        boolean[] writing = {false};
        try {
            workspace.inOneStep(() -> { }, () -> {
                writing[0] = true;
                writeOrPutBack(workspace, saved.document(), sections, "Undo failed");
            });
        } catch (NotPutBack failed) {
            throw failed;
        } catch (RuntimeException | Error failed) {
            if (!writing[0]) throw failed;
            throw new IllegalStateException("Undo failed; nothing was changed. " + failed.getMessage(), failed);
        }
        undo.clear();
        CorestraLog.info(CorestraLog.Area.STORAGE, "Project import", "Undid the last import: " + labels(sections), "");
    }

    private String snapshot(ProjectDocument before, Set<ProjectSection> sections) {
        ObjectNode root = JSON.createObjectNode();
        root.put("at", clock.getAsLong());
        ArrayNode names = root.putArray("sections");
        sections.forEach(section -> names.add(section.name()));
        List<String> kept = new ArrayList<>(List.of("schemaVersion", "metadata"));
        sections.forEach(section -> kept.add(section.field()));
        root.set("project", serializer.toTree(before).retain(kept)); // the other sections are never put back
        return root.toString();
    }

    private static EnumSet<ProjectSection> sections(JsonNode names) {
        EnumSet<ProjectSection> sections = EnumSet.noneOf(ProjectSection.class);
        names.forEach(name -> {
            for (ProjectSection section : ProjectSection.values()) if (section.name().equals(name.asText())) sections.add(section);
        });
        return sections;
    }

    private static String describe(Plan plan) {
        List<String> parts = new ArrayList<>();
        plan.changed().forEach(section -> parts.add(section.label() + " (" + plan.modes().get(section).name().toLowerCase()
                + ": " + plan.results().get(section).summary() + ")"));
        return String.join("; ", parts);
    }

    private static String labels(Set<ProjectSection> sections) {
        return String.join(", ", sections.stream().map(ProjectSection::label).toList());
    }

    // ── Flow copies ──────────────────────────────────────────────────────────

    /**
     * For a merged flow section: drops file flows equal to the local flow of the same id and gives the others that
     * collide a new id. Returns old id → new id.
     */
    private Map<String, String> prepareFlowCopies(ProjectSection section, ObjectNode localTree, ObjectNode fileTree,
            Map<ProjectSection, Mode> modes, Map<ProjectSection, Counter> counters) {
        Map<String, String> renamed = new LinkedHashMap<>();
        if (modes.get(section) != Mode.MERGE || !(fileTree.get(section.field()) instanceof ArrayNode file)) return renamed;
        Map<String, JsonNode> local = entries(localTree.get(section.field()));
        Counter counter = counters.get(section);
        ArrayNode kept = JsonNodeFactory.instance.arrayNode();
        for (JsonNode flow : file) {
            String id = flow.path("id").asText();
            JsonNode existing = local.get(keyOf(flow));
            if (existing == null) {
                counter.added++;
                kept.add(counter.take(flow));
                continue;
            }
            if (flow.equals(existing)) {
                counter.unchanged++;
                continue;
            }
            renamed.put(id, ids.get());
            counter.copied++;
            kept.add(counter.take(flow));
        }
        fileTree.set(section.field(), kept);
        return renamed;
    }

    /** Replaces every text equal to an old id (flow ids are UUIDs, so an equal text is a reference). */
    private static void replaceIds(JsonNode node, Map<String, String> renamed) {
        if (renamed.isEmpty() || node == null) return;
        if (node instanceof ObjectNode object) {
            for (String name : fieldNames(object)) {
                JsonNode value = object.get(name);
                if (value.isTextual() && renamed.containsKey(value.textValue())) {
                    object.set(name, TextNode.valueOf(renamed.get(value.textValue())));
                } else {
                    replaceIds(value, renamed);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                JsonNode value = array.get(i);
                if (value.isTextual() && renamed.containsKey(value.textValue())) {
                    array.set(i, TextNode.valueOf(renamed.get(value.textValue())));
                } else {
                    replaceIds(value, renamed);
                }
            }
        }
    }

    static List<String> fieldNames(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    // ── Section merges ───────────────────────────────────────────────────────

    private JsonNode mergeSection(ProjectSection section, JsonNode local, JsonNode file, Mode mode, Counter counter) {
        return switch (section) {
            case FLOWS, MANUAL_FLOWS -> mode == Mode.MERGE ? append(local, file) : mergeKeyed(local, file, mode, counter);
            case WATCHES -> mergeKeyed(local, file, mode, counter);
            case SESSIONS -> withField(local, file, mode, "profiles", counter);
            case ACCESS -> mergeAccess(local, file, mode, counter);
            case SETTINGS -> mode == Mode.REPLACE ? proxyVariablesOff(shadowOff(counter.take(file), counter), counter) : mergeSettings(local, file, counter);
            case EXTRAS -> mode == Mode.MERGE ? mergeExtras(local, file, counter) : mergeKeyed(local, file, mode, counter);
        };
    }

    /** Local flows, then the file's (already new, or copies with new ids: counted by {@link #prepareFlowCopies}). */
    private static JsonNode append(JsonNode local, JsonNode file) {
        ArrayNode out = local instanceof ArrayNode array ? array.deepCopy() : JsonNodeFactory.instance.arrayNode();
        if (file != null) file.forEach(out::add);
        return out;
    }

    private JsonNode withField(JsonNode local, JsonNode file, Mode mode, String field, Counter counter) {
        ObjectNode out = file instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
        out.set(field, mergeKeyed(local == null ? null : local.get(field), file == null ? null : file.get(field), mode, counter));
        return out;
    }

    /** Each map/list of the access section merges by key; the latest plan summary follows the file only on Replace. */
    private JsonNode mergeAccess(JsonNode local, JsonNode file, Mode mode, Counter counter) {
        ObjectNode out = file instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        if (local != null) local.fieldNames().forEachRemaining(names::add);
        if (file != null) file.fieldNames().forEachRemaining(names::add);
        for (String name : names) {
            JsonNode localValue = local == null ? null : local.get(name);
            JsonNode fileValue = file == null ? null : file.get(name);
            if (name.equals("latestSummary")) {
                boolean keepLocal = mode == Mode.MERGE && localValue != null && !localValue.isNull();
                out.set(name, keepLocal ? localValue : fileValue);
            } else if (isCollection(localValue) || isCollection(fileValue)) {
                out.set(name, mergeKeyed(localValue, fileValue, mode, counter));
            }
        }
        return out;
    }

    /**
     * Shadow replay sends live traffic again as other users, so a file never switches it on (Merge keeps the local
     * settings anyway); the preview names methods and tools beyond the safe defaults.
     */
    private static JsonNode shadowOff(JsonNode settings, Counter counter) {
        if (settings == null || !(settings.get("shadow") instanceof ObjectNode shadow)) return settings;
        ObjectNode out = ((ObjectNode) settings).deepCopy();
        ObjectNode off = shadow.deepCopy().put("enabled", false);
        out.set("shadow", off);
        if (shadow.path("enabled").asBoolean()) {
            counter.notes.add("Shadow replay is on in the file; it is imported switched off. Check it before switching it on.");
        }
        List<String> methods = new ArrayList<>();
        shadow.path("methods").forEach(m -> {
            String method = m.asText().toUpperCase(java.util.Locale.ROOT);
            if (!dev.nquangit.corestra.shadow.ShadowConfig.SAFE_METHODS.contains(method)) methods.add(method);
        });
        if (!methods.isEmpty()) counter.notes.add("Warning: Shadow replay in the file replays " + String.join(", ", methods)
                + " requests, which can change data as each user.");
        List<String> tools = new ArrayList<>();
        shadow.path("tools").forEach(t -> {
            String tool = t.asText().toUpperCase(java.util.Locale.ROOT);
            if (!tool.equals("PROXY")) tools.add(tool.charAt(0) + tool.substring(1).toLowerCase(java.util.Locale.ROOT));
        });
        if (!tools.isEmpty()) counter.notes.add("Warning: Shadow replay in the file replays traffic from "
                + String.join(", ", tools) + ".");
        return out;
    }

    /** A file never lets Proxy traffic read stored values: the user switches that on. */
    private static JsonNode proxyVariablesOff(JsonNode settings, Counter counter) {
        if (settings == null || !settings.path("profileVariables").path("proxy").asBoolean()) return settings;
        ObjectNode out = ((ObjectNode) settings).deepCopy();
        ((ObjectNode) out.get("profileVariables")).put("proxy", false);
        counter.notes.add("Variables are on for Proxy traffic in the file; that is imported switched off.");
        return out;
    }

    /** Merge keeps the local scalar settings and merges the named lists (transform groups, flow groups, retry profiles). */
    private JsonNode mergeSettings(JsonNode local, JsonNode file, Counter counter) {
        ObjectNode out = local instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
        if (file == null) return out;
        for (String list : List.of("transformGroups", "flowGroups", "manualFlowGroups")) {
            out.set(list, mergeKeyed(out.get(list), file.get(list), Mode.MERGE, counter));
        }
        JsonNode fileRetry = file.get("retry");
        if (fileRetry != null && fileRetry.isObject()) {
            ObjectNode retry = out.get("retry") instanceof ObjectNode localRetry ? localRetry.deepCopy() : fileRetry.deepCopy();
            retry.set("profiles", mergeKeyed(retry.get("profiles"), fileRetry.get("profiles"), Mode.MERGE, counter));
            out.set("retry", retry);
        }
        return out;
    }

    /**
     * Merge of the extra documents: each document's list merges item by item (by id, else by equal content), so a
     * local retest baseline or ignore rule is never dropped because the file has the same document.
     */
    private JsonNode mergeExtras(JsonNode local, JsonNode file, Counter counter) {
        ObjectNode out = local instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
        if (file == null || !file.isObject()) return out;
        file.properties().forEach(entry -> {
            JsonNode mine = out.get(entry.getKey());
            JsonNode theirs = entry.getValue();
            if (mine != null && mine.isArray() && theirs.isArray()) {
                Map<String, JsonNode> items = new LinkedHashMap<>();
                mine.forEach(item -> items.put(itemKey(item), item));
                for (JsonNode item : theirs) {
                    JsonNode existing = items.get(itemKey(item));
                    if (item.equals(existing)) counter.unchanged++;
                    else { if (existing == null) counter.added++; else counter.updated++; counter.take(item); }
                    items.put(itemKey(item), item);
                }
                ArrayNode merged = JsonNodeFactory.instance.arrayNode();
                items.values().forEach(merged::add);
                out.set(entry.getKey(), merged);
            } else if (mine == null) {
                counter.added += theirs.isArray() ? theirs.size() : 1;
                out.set(entry.getKey(), counter.take(theirs));
            } else if (mine.equals(theirs)) {
                counter.unchanged++;
            } else {
                counter.updated++;
                out.set(entry.getKey(), counter.take(theirs));
            }
        });
        return out;
    }

    private static String itemKey(JsonNode item) {
        String key = keyOf(item);
        return key != null ? key : "=" + item;
    }

    /** Merges a list or id-keyed map by item key. */
    private JsonNode mergeKeyed(JsonNode local, JsonNode file, Mode mode, Counter counter) {
        if (file == null || file.isNull()) return mode == Mode.MERGE ? local : file;
        Map<String, JsonNode> localItems = entries(local);
        Map<String, JsonNode> fileItems = entries(file);
        Map<String, JsonNode> out = new LinkedHashMap<>(mode == Mode.MERGE ? localItems : Map.of());
        fileItems.forEach((key, item) -> {
            JsonNode existing = localItems.get(key);
            if (item.equals(existing)) {
                counter.unchanged++;
            } else {
                if (existing == null) counter.added++; else counter.updated++;
                counter.take(item);
            }
            out.put(key, item);
        });
        if (mode == Mode.REPLACE) {
            counter.removed += (int) localItems.keySet().stream().filter(key -> !fileItems.containsKey(key)).count();
        }
        if (file.isObject()) {
            ObjectNode map = JsonNodeFactory.instance.objectNode();
            out.forEach(map::set);
            return map;
        }
        ArrayNode list = JsonNodeFactory.instance.arrayNode();
        out.values().forEach(list::add);
        return list;
    }

    private static boolean isCollection(JsonNode node) {
        return node != null && (node.isObject() || node.isArray());
    }

    /** Items of a list (by key field, else position) or of an id-keyed map. */
    private static Map<String, JsonNode> entries(JsonNode node) {
        Map<String, JsonNode> items = new LinkedHashMap<>();
        if (node == null) return items;
        if (node.isObject()) {
            node.properties().forEach(entry -> items.put(entry.getKey(), entry.getValue()));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                String key = keyOf(node.get(i));
                items.put(key == null || items.containsKey(key) ? "#" + i : key, node.get(i));
            }
        }
        return items;
    }

    private static String keyOf(JsonNode item) {
        if (item == null || !item.isObject()) return null;
        for (String field : KEY_FIELDS) {
            JsonNode value = item.get(field);
            if (value != null && value.isTextual() && !value.textValue().isEmpty()) return field + ":" + value.textValue();
        }
        return null;
    }

    private static final class Counter {
        int added, updated, unchanged, removed, copied, redacted;
        final List<String> notes = new ArrayList<>();

        SectionResult result() {
            return new SectionResult(added, updated, unchanged, removed, copied, redacted, notes);
        }

        /** Notes the {@code <redacted>} placeholders an item brings; they are written as they are. */
        JsonNode take(JsonNode item) {
            redacted += countRedacted(item);
            return item;
        }

        private static int countRedacted(JsonNode node) {
            if (node == null) return 0;
            if (node.isTextual()) return node.textValue().contains(REDACTED) ? 1 : 0;
            int count = 0;
            for (JsonNode child : node) count += countRedacted(child);
            return count;
        }
    }

    /** For tests: a store in memory. */
    static UndoStore memoryStore() {
        Map<String, String> holder = new HashMap<>();
        return new UndoStore() {
            @Override public String load() { return holder.get("undo"); }
            @Override public void save(String snapshot) { holder.put("undo", snapshot); }
            @Override public void clear() { holder.remove("undo"); }
        };
    }
}
