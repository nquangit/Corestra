package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.config.CorestraSettingsKeys;

import java.util.Objects;

/**
 * Stores project-scoped Corestra settings in Burp extension data.
 */
public final class ProjectSettingsRepository {
    private final PersistedObject extensionData;
    private final ObjectMapper objectMapper;
    private volatile ProjectSettings inMemorySettings;

    /**
     * Creates a test-friendly in-memory repository.
     */
    public ProjectSettingsRepository() {
        this.extensionData = null;
        this.objectMapper = StoredJson.mapper("Project settings");
        this.inMemorySettings = ProjectSettings.defaults();
    }

    /**
     * Creates a repository backed by Burp project persistence.
     *
     * @param persistence Montoya persistence facade
     */
    public ProjectSettingsRepository(Persistence persistence) {
        this.extensionData = Objects.requireNonNull(persistence, "persistence").extensionData();
        this.objectMapper = StoredJson.mapper("Project settings");
        this.inMemorySettings = ProjectSettings.defaults();
    }

    /**
     * Loads settings from project storage.
     *
     * @return persisted settings, or defaults when absent or invalid
     */
    public ProjectSettings load() {
        if (extensionData == null) {
            return inMemorySettings;
        }
        String json = extensionData.getString(CorestraSettingsKeys.PROJECT_SETTINGS);
        if (json == null || json.isBlank()) {
            return ProjectSettings.defaults();
        }
        // Live HTTP handlers read settings on every request; reparse only when the stored JSON changes.
        ParsedSettings cached = parsed;
        if (cached != null && cached.json.equals(json)) {
            return cached.settings;
        }
        ProjectSettings settings;
        try {
            settings = objectMapper.readValue(json, ProjectSettings.class);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            // Moved aside: the next save writes defaults to the primary key, the user's settings stay recoverable.
            Quarantine.move(extensionData, "Project settings", null, CorestraSettingsKeys.PROJECT_SETTINGS_QUARANTINE,
                    json, exception);
            settings = ProjectSettings.defaults();
        }
        parsed = new ParsedSettings(json, settings);
        return settings;
    }

    private volatile ParsedSettings parsed;

    private record ParsedSettings(String json, ProjectSettings settings) { }

    /**
     * Persists settings to project storage.
     *
     * @param settings settings to save
     */
    public void save(ProjectSettings settings) {
        Objects.requireNonNull(settings, "settings");
        if (extensionData == null) {
            inMemorySettings = settings;
            return;
        }
        try {
            extensionData.setString(CorestraSettingsKeys.PROJECT_SETTINGS,
                    objectMapper.writeValueAsString(settings));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize project settings", e);
        }
    }

    /** Removes persisted settings and restores in-memory defaults. */
    public void clear() {
        inMemorySettings = ProjectSettings.defaults();
        if (extensionData != null) {
            extensionData.deleteString(CorestraSettingsKeys.PROJECT_SETTINGS);
        }
    }
}
