package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Actor lanes of each manual flow, in their own project key. Flows without stored lanes get one
 * default lane from the legacy {@link ManualProfileSelections} document, which is left untouched.
 */
public final class ManualLaneStore {
    /** Project extension-data key; a malformed document is moved to {@code STORAGE_KEY + ".quarantine"}. */
    public static final String STORAGE_KEY = "corestra.manual.lanes";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final PersistedObject data;
    private final Map<String, List<ManualLane>> lanes = new LinkedHashMap<>();

    public ManualLaneStore(PersistedObject data) {
        this.data = Objects.requireNonNull(data, "data");
        String raw = data.getString(STORAGE_KEY);
        if (raw == null || raw.isBlank()) return;
        try {
            Map<String, List<ManualLane>> loaded = MAPPER.readValue(raw, new TypeReference<LinkedHashMap<String, List<ManualLane>>>() { });
            if (loaded != null) loaded.forEach((flow, list) -> {
                if (flow != null && list != null && !list.isEmpty()) lanes.put(flow, list.stream().filter(Objects::nonNull).toList());
            });
            lanes.values().removeIf(List::isEmpty);
        } catch (Exception malformed) {
            dev.nquangit.corestra.diagnostics.CorestraLog.reportQuarantine("Manual Testing lanes", STORAGE_KEY + ".quarantine");
            data.setString(STORAGE_KEY + ".quarantine", raw);
            data.deleteString(STORAGE_KEY);
        }
    }

    /** Stored lanes of the flow, or one default lane migrated from the legacy selection. Never empty; never writes. */
    public synchronized List<ManualLane> lanes(String flowId) {
        List<ManualLane> stored = lanes.get(flowId);
        if (stored != null) return stored;
        var legacy = new ManualProfileSelections(data).get(flowId);
        // Stable id so repeated reads of an unsaved flow refer to the same lane.
        String id = UUID.nameUUIDFromBytes(String.valueOf(flowId).getBytes(StandardCharsets.UTF_8)).toString();
        return List.of(new ManualLane(id, "A1", legacy.authProfileId(), legacy.dataProfileId(), ManualRunOptions.Mode.SCOPED, ""));
    }

    /** True when the flow still has only its default placeholder actor (nothing stored, no legacy profiles). */
    public synchronized boolean untouched(String flowId) {
        if (lanes.containsKey(flowId)) return false;
        var legacy = new ManualProfileSelections(data).get(flowId);
        return legacy.authProfileId().isEmpty() && legacy.dataProfileId().isEmpty();
    }

    /** Validates then saves; an empty list removes the flow's entry. */
    public synchronized void put(String flowId, List<ManualLane> next) {
        List<ManualLane> copy = List.copyOf(next == null ? List.of() : next);
        ManualLane.validate(copy);
        if (copy.isEmpty()) lanes.remove(flowId); else lanes.put(flowId, copy);
        save();
    }

    /** Drops lanes of flows that no longer exist. */
    public synchronized void retainFlows(Collection<String> flowIds) {
        if (lanes.keySet().retainAll(new HashSet<>(flowIds))) save();
    }

    private void save() {
        if (lanes.isEmpty()) { data.deleteString(STORAGE_KEY); return; }
        try { data.setString(STORAGE_KEY, MAPPER.writeValueAsString(lanes)); }
        catch (Exception e) { throw new IllegalStateException("Could not save manual actors", e); }
    }
}
