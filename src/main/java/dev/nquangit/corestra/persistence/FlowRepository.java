package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.config.CorestraSettingsKeys;
import dev.nquangit.corestra.flow.FlowDefinition;

import java.util.List;
import java.util.Objects;

/**
 * Provides project-scoped storage for persisted flow definitions.
 */
public final class FlowRepository {
    private final PersistedObject extensionData;
    private final FlowSerializer serializer;
    private final PersistenceMigrationService migrationService;
    private List<FlowDefinition> cachedFlows;
    private final String storageKey;
    private final String quarantineKey;
    private BackgroundSave<List<FlowDefinition>> background;

    /**
     * Creates a flow repository backed by Burp project extension data.
     *
     * @param persistence the Montoya persistence facade
     * @param serializer the flow serializer
     * @param migrationService the migration service for legacy payloads
     */
    public FlowRepository(
            Persistence persistence,
            FlowSerializer serializer,
            PersistenceMigrationService migrationService) {
        this(persistence, serializer, migrationService, CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT);
    }

    /** Creates an isolated project workspace using the same versioned flow persistence and recovery. */
    public FlowRepository(Persistence persistence, FlowSerializer serializer, PersistenceMigrationService migrationService, String storageKey) {
        this.storageKey = Objects.requireNonNull(storageKey, "storageKey");
        this.quarantineKey = storageKey + ".quarantine";
        this.extensionData = Objects.requireNonNull(persistence, "persistence").extensionData();
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.migrationService = Objects.requireNonNull(migrationService, "migrationService");
    }

    /**
     * From now on saves change memory at once and the stored document within {@code delayMillis}, on another thread.
     * The caller closes the returned saver on unload and flushes it before anything reads the stored document directly.
     */
    public synchronized BackgroundSave<List<FlowDefinition>> saveInBackground(long delayMillis) {
        return background = new BackgroundSave<>(what(), this::write, delayMillis);
    }

    /**
     * Loads all persisted flow definitions.
     *
     * @return the stored flow definitions, or an empty list when none are present
     */
    public synchronized List<FlowDefinition> loadAll() {
        if (cachedFlows != null) return cachedFlows;
        String serializedDocument = extensionData.getString(storageKey);
        if (serializedDocument == null || serializedDocument.isBlank()) {
            return cachedFlows = List.of();
        }

        try {
            String migratedDocument = migrationService.migrateToCurrent(serializedDocument, serializer);
            List<FlowDefinition> flowDefinitions = serializer.deserialize(migratedDocument);
            if (!serializedDocument.equals(migratedDocument)) {
                extensionData.setString(storageKey, migratedDocument);
            }
            return cachedFlows = List.copyOf(flowDefinitions);
        } catch (IllegalArgumentException exception) {
            quarantineInvalidDocument(serializedDocument, exception);
            return cachedFlows = List.of();
        }
    }

    /**
     * Persists the supplied flow definitions.
     *
     * @param flowDefinitions the flow definitions to persist
     */
    public synchronized void saveAll(List<FlowDefinition> flowDefinitions) {
        Objects.requireNonNull(flowDefinitions, "flowDefinitions");
        List<FlowDefinition> snapshot = List.copyOf(flowDefinitions);
        if (cachedFlows != null && same(snapshot, cachedFlows)) return;
        store(snapshot);
    }

    private void store(List<FlowDefinition> snapshot) {
        if (background == null) write(snapshot); else background.accept(snapshot);
        cachedFlows = snapshot;
    }

    /** Not synchronized: a background write must not hold the lock runs and the UI read flows under. */
    private void write(List<FlowDefinition> flows) {
        if (flows.isEmpty()) extensionData.deleteString(storageKey);
        else extensionData.setString(storageKey, serializer.serialize(flows));
    }

    /** Equal including the saved responses, which FlowStep.equals leaves out. */
    static boolean same(List<FlowDefinition> left, List<FlowDefinition> right) {
        return left == right || left.equals(right) && responses(left).equals(responses(right));
    }

    private static List<String> responses(List<FlowDefinition> flows) {
        return flows.stream().flatMap(flow -> flow.steps().stream()).map(step -> String.valueOf(step.lastResponseRaw())).toList();
    }

    /**
     * Removes all persisted flow definitions.
     */
    public synchronized void clear() {
        store(List.of());
    }

    private String what() {
        return CorestraSettingsKeys.MANUAL_FLOWS_DOCUMENT.equals(storageKey) ? "Manual Testing flows" : "Flowise flows";
    }

    private void quarantineInvalidDocument(String serializedDocument, Exception cause) {
        Quarantine.move(extensionData, what(), storageKey, quarantineKey, serializedDocument, cause);
    }
}
