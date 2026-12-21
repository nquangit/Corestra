package dev.nquangit.corestra.access.retest;

import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.persistence.Quarantine;
import dev.nquangit.corestra.persistence.StoredJson;

import java.util.ArrayList;
import java.util.List;

/**
 * Retest baselines in the project's extension data, append-only: a save adds a baseline and never rewrites one.
 * An unreadable document is quarantined (never overwritten by an append).
 */
public final class RetestBaselineStore {
    private RetestBaselineStore() { }

    public static final String STORAGE_KEY = "corestra.access.retest.baselines";
    private static final String WHAT = "Access retest baselines";
    private static final ObjectMapper JSON = StoredJson.mapper(WHAT);

    /** Saved baselines, oldest first; empty when none or unreadable (then moved to {@code STORAGE_KEY.quarantine}). */
    public static List<RetestBaseline> load(PersistedObject data) {
        String raw = data.getString(STORAGE_KEY);
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<RetestBaseline> loaded = JSON.readValue(raw, new TypeReference<List<RetestBaseline>>() { });
            return loaded == null ? List.of() : List.copyOf(loaded);
        } catch (Exception unreadable) {
            if (!Quarantine.move(data, WHAT, STORAGE_KEY, STORAGE_KEY + ".quarantine", raw, unreadable)) {
                throw new IllegalStateException("Saved retest baselines could not be read or moved aside", unreadable);
            }
            return List.of();
        }
    }

    /** Appends one baseline after the saved ones. */
    public static void append(PersistedObject data, RetestBaseline baseline) {
        List<RetestBaseline> all = new ArrayList<>(load(data));
        all.add(baseline);
        try {
            data.setString(STORAGE_KEY, JSON.writeValueAsString(all));
        } catch (Exception failed) {
            throw new IllegalStateException("Could not save the retest baseline", failed);
        }
    }
}
