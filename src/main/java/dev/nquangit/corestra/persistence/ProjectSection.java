package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.config.CorestraSettingsKeys;

/** The parts of a project file that import can keep, merge or replace one by one. */
public enum ProjectSection {
    FLOWS("Flowise flows", "flows", CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT),
    MANUAL_FLOWS("Manual Testing flows", "manualFlows", CorestraSettingsKeys.MANUAL_FLOWS_DOCUMENT),
    ACCESS("Authentication and Access Testing", "access", CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT),
    SESSIONS("Session Handler profiles", "sessions", CorestraSettingsKeys.SESSION_PROFILES_DOCUMENT),
    WATCHES("Watches", "watches", CorestraSettingsKeys.WATCH_DOCUMENT),
    SETTINGS("Project settings", "settings", CorestraSettingsKeys.PROJECT_SETTINGS);

    private final String label;
    private final String field;
    private final String storageKey;

    ProjectSection(String label, String field, String storageKey) {
        this.label = label;
        this.field = field;
        this.storageKey = storageKey;
    }

    /** Name shown in the import preview. */
    public String label() { return label; }

    /** Field of the project file holding this section. */
    public String field() { return field; }

    /** Project extension-data key the section is stored under. */
    public String storageKey() { return storageKey; }

    @Override public String toString() { return label; }
}
