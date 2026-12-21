package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.http.diff.RawHttpMessage;
import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The tester's own marks and notes per manual flow and step, stored in the project. Corestra never sets a mark.
 * Maps returned by {@link #marks} are live: edit them, then call {@link #save()}.
 */
public final class ManualMarkStore {
    /** Project extension-data key; a malformed document is moved to {@code STORAGE_KEY + ".quarantine"}. */
    public static final String STORAGE_KEY = "corestra.manual.marks";
    private static final com.fasterxml.jackson.databind.ObjectMapper READER = dev.nquangit.corestra.persistence.StoredJson.mapper("Manual Testing marks");

    private final PersistedObject data;
    private final Map<String, Map<String, ManualMark>> marks = new LinkedHashMap<>();

    public ManualMarkStore(PersistedObject data) {
        this.data = Objects.requireNonNull(data, "data");
        String raw = data.getString(STORAGE_KEY);
        if (raw == null || raw.isBlank()) return;
        try {
            Map<String, LinkedHashMap<String, ManualMark>> loaded = READER.readValue(raw,
                    new TypeReference<LinkedHashMap<String, LinkedHashMap<String, ManualMark>>>() { });
            if (loaded != null) loaded.forEach((flow, steps) -> {
                if (flow == null || steps == null) return;
                Map<String, ManualMark> kept = new LinkedHashMap<>();
                steps.forEach((step, mark) -> { if (step != null && mark != null && !mark.isEmpty()) kept.put(step, mark); });
                if (!kept.isEmpty()) marks.put(flow, kept);
            });
        } catch (Exception malformed) {
            dev.nquangit.corestra.persistence.Quarantine.move(data, "Manual Testing marks", STORAGE_KEY, STORAGE_KEY + ".quarantine", raw, malformed);
        }
    }

    /** Live marks of a flow (step id → mark); created on first use. */
    public synchronized Map<String, ManualMark> marks(String flowId) {
        return marks.computeIfAbsent(flowId, ignored -> new LinkedHashMap<>());
    }

    /** Sets or (when empty) removes one mark and saves. */
    public synchronized void put(String flowId, String stepId, ManualMark mark) {
        if (mark == null || mark.isEmpty()) marks(flowId).remove(stepId); else marks(flowId).put(stepId, mark);
        save();
    }

    /** Drops marks of flows that no longer exist. */
    public synchronized void retainFlows(Collection<String> flowIds) {
        if (marks.keySet().retainAll(new HashSet<>(flowIds))) save();
    }

    /** Removes every mark (explicit project cleanup). */
    public synchronized void clear() {
        marks.values().forEach(Map::clear);
        marks.clear();
        save();
    }

    /** Writes the current marks; empty flows are dropped. */
    public synchronized void save() {
        // Live maps stay in place (views hold them); only the written copy drops empty entries.
        Map<String, Map<String, ManualMark>> stored = new LinkedHashMap<>();
        marks.forEach((flow, steps) -> {
            Map<String, ManualMark> kept = new LinkedHashMap<>();
            steps.forEach((step, mark) -> { if (mark != null && !mark.isEmpty()) kept.put(step, mark); });
            if (!kept.isEmpty()) stored.put(flow, kept);
        });
        if (stored.isEmpty()) { data.deleteString(STORAGE_KEY); return; }
        try { data.setString(STORAGE_KEY, RawHttpMessage.JSON.writeValueAsString(stored)); }
        catch (Exception e) { throw new IllegalStateException("Could not save marks", e); }
    }
}
