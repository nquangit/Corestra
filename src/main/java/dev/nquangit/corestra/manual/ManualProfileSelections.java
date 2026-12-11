package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Remembers the Auth/Data Profile chosen for each manual flow, in its own project key so the
 * manual flow document format stays unchanged. Profile ids only; values are resolved at load time.
 */
public final class ManualProfileSelections {
    /** Project extension-data key; a malformed document is moved to {@code STORAGE_KEY + ".quarantine"}. */
    public static final String STORAGE_KEY = "corestra.manual.profile.selections";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Selected profile ids for one manual flow; blank = none. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Selection(@JsonProperty("authProfileId") String authProfileId, @JsonProperty("dataProfileId") String dataProfileId) {
        public static final Selection NONE = new Selection("", "");
        public Selection {
            authProfileId = authProfileId == null ? "" : authProfileId.strip();
            dataProfileId = dataProfileId == null ? "" : dataProfileId.strip();
        }
        boolean isEmpty() { return authProfileId.isEmpty() && dataProfileId.isEmpty(); }
    }

    private final PersistedObject data;
    private final Map<String, Selection> selections = new LinkedHashMap<>();

    public ManualProfileSelections(PersistedObject data) {
        this.data = Objects.requireNonNull(data, "data");
        String raw = data.getString(STORAGE_KEY);
        if (raw == null || raw.isBlank()) return;
        try {
            Map<String, Selection> loaded = MAPPER.readValue(raw, new TypeReference<LinkedHashMap<String, Selection>>() { });
            if (loaded != null) loaded.forEach((flow, s) -> { if (flow != null && s != null && !s.isEmpty()) selections.put(flow, s); });
        } catch (Exception malformed) {
            dev.nquangit.corestra.diagnostics.CorestraLog.reportQuarantine("Manual Testing session selections", STORAGE_KEY + ".quarantine");
            data.setString(STORAGE_KEY + ".quarantine", raw);
            data.deleteString(STORAGE_KEY);
        }
    }

    public synchronized Selection get(String flowId) { return selections.getOrDefault(flowId, Selection.NONE); }

    public synchronized void put(String flowId, Selection selection) {
        Selection value = Objects.requireNonNullElse(selection, Selection.NONE);
        if (Objects.equals(selections.get(flowId), value) || (value.isEmpty() && !selections.containsKey(flowId))) return;
        if (value.isEmpty()) selections.remove(flowId); else selections.put(flowId, value);
        save();
    }

    /** Drops selections of manual flows that no longer exist. */
    public synchronized void retainFlows(Collection<String> flowIds) {
        if (selections.keySet().retainAll(new HashSet<>(flowIds))) save();
    }

    private void save() {
        if (selections.isEmpty()) { data.deleteString(STORAGE_KEY); return; }
        try { data.setString(STORAGE_KEY, MAPPER.writeValueAsString(selections)); }
        catch (Exception e) { throw new IllegalStateException("Could not save manual profile selection", e); }
    }

    /**
     * Removes the values a previous profile contributed and merges the next profile's values over
     * the remaining (user-edited) variables.
     */
    public static Map<String, String> replaceProfileValues(Map<String, String> current, Set<String> previousProfileKeys, Map<String, String> next) {
        Map<String, String> merged = new LinkedHashMap<>(current);
        merged.keySet().removeAll(previousProfileKeys);
        merged.putAll(next);
        return merged;
    }
}
