package dev.nquangit.corestra.access.persistence;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.config.CorestraSettingsKeys;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Persists Access Testing project state in Burp project-scoped extension data.
 */
public final class AccessWorkspaceProjectRepository {
    /** Longest result/evidence text kept in the project file, in characters (like Watch's 256 KB probe bodies). */
    public static final int STORED_TEXT_CAP = 256 * 1024;
    private final PersistedObject extensionData;
    private final AccessWorkspaceSerializer serializer;
    private final ObjectMapper objectMapper;
    private AccessWorkspaceDocument lastSaved;
    private String revision;

    /**
     * Creates an access workspace repository backed by Burp persistence.
     *
     * @param persistence Montoya persistence facade
     */
    public AccessWorkspaceProjectRepository(Persistence persistence) {
        this(persistence, new AccessWorkspaceSerializer());
    }

    /**
     * Creates an access workspace repository backed by Burp persistence.
     *
     * @param persistence Montoya persistence facade
     * @param serializer access workspace serializer
     */
    public AccessWorkspaceProjectRepository(Persistence persistence, AccessWorkspaceSerializer serializer) {
        this.extensionData = Objects.requireNonNull(persistence, "persistence").extensionData();
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.objectMapper = dev.nquangit.corestra.persistence.StoredJson.mapper("Access Testing workspace");
    }

    /**
     * Loads persisted Access Testing project state.
     *
     * @return access project document, or empty when missing or invalid
     */
    public synchronized AccessWorkspaceDocument load() {
        String serializedDocument = extensionData.getString(CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT);
        if (serializedDocument == null || serializedDocument.isBlank()) {
            revision = null;
            return lastSaved = AccessWorkspaceDocument.empty();
        }

        try {
            JsonNode node = objectMapper.readTree(serializedDocument);
            AccessWorkspaceDocument document = serializer.deserialize(node);
            revision = node.path("persistenceRevision").asText(null);
            AccessWorkspaceDocument base = AccessWorkspaceConfiguration.projectState(document);
            return lastSaved = loadCheckpoint(base);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            quarantineInvalidDocument(serializedDocument, exception);
            revision = null;
            return lastSaved = AccessWorkspaceDocument.empty();
        }
    }

    private AccessWorkspaceDocument loadCheckpoint(AccessWorkspaceDocument base) {
        String stored = extensionData.getString(CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT);
        if (stored == null || stored.isBlank()) return base;
        try {
            JsonNode node = objectMapper.readTree(stored);
            if (revision == null || !revision.equals(node.path("persistenceRevision").asText())) return base;
            if (!node.path("authProfiles").isObject()) {
                throw new IllegalArgumentException("Checkpoint authProfiles must be an object");
            }
            var profiles = serializer.deserialize(node).workspace().authProfiles();
            AccessWorkspace updated = base.workspace().toBuilder().authProfiles(profiles).build();
            if (!sameProfileConfiguration(base.workspace(), updated)) {
                throw new IllegalArgumentException("Checkpoint must preserve auth profile configuration");
            }
            return new AccessWorkspaceDocument(updated,
                    base.evidence(), base.latestSummary().orElse(null), base.reportDrafts());
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            dev.nquangit.corestra.persistence.Quarantine.move(extensionData, "Auth Profile state checkpoint",
                    CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT,
                    CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT_QUARANTINE, stored, exception);
            return base;
        }
    }

    /**
     * Persists Access Testing project state and omits runtime scenarios.
     *
     * @param document source access project document
     */
    public synchronized void save(AccessWorkspaceDocument document) {
        AccessWorkspaceDocument projectState = AccessWorkspaceConfiguration.projectState(document);
        if (!AccessWorkspaceConfiguration.hasProjectState(projectState)) {
            clear();
            return;
        }

        if (lastSaved != null && sameNonProfileState(lastSaved, projectState)) {
            if (lastSaved.workspace().authProfiles().equals(projectState.workspace().authProfiles())) return;
            if (revision != null && sameProfileConfiguration(lastSaved.workspace(), projectState.workspace())) {
                AccessWorkspace profiles = AccessWorkspace.builder()
                        .authProfiles(projectState.workspace().authProfiles()).build();
                ObjectNode checkpoint = serializer.serialize(new AccessWorkspaceDocument(profiles, List.of()), ExportMode.FULL_EXPORT);
                checkpoint.put("persistenceRevision", revision);
                extensionData.setString(CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT, serializer.writeJson(checkpoint));
                lastSaved = projectState;
                return;
            }
        }
        // Revision fencing makes an old checkpoint harmless after a new base write,
        // including when cleanup fails or Burp exits between the two writes.
        String nextRevision = UUID.randomUUID().toString();
        ObjectNode base = serializer.serialize(projectState, ExportMode.FULL_EXPORT);
        capStoredText(base.get("results"));
        capStoredText(base.get("evidence"));
        base.put("persistenceRevision", nextRevision);
        extensionData.setString(CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT, serializer.writeJson(base));
        revision = nextRevision;
        lastSaved = projectState;
        deleteCheckpointIfPresent();
    }

    /**
     * Shortens every stored result/evidence text longer than {@link #STORED_TEXT_CAP} (raw requests, responses,
     * summaries) to its first {@code STORED_TEXT_CAP} characters plus a "truncated" marker. Configuration
     * (templates, profiles, rows) is never touched. Memory keeps the full text until the project is reopened.
     */
    private static void capStoredText(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (String name : iterable(object.fieldNames())) {
                JsonNode value = object.get(name);
                if (value.isTextual()) {
                    capped(value.asText()).ifPresent(text -> object.put(name, text));
                } else {
                    capStoredText(value);
                }
            }
        } else if (node instanceof com.fasterxml.jackson.databind.node.ArrayNode array) {
            for (int index = 0; index < array.size(); index++) {
                JsonNode value = array.get(index);
                if (value.isTextual()) {
                    int at = index;
                    capped(value.asText()).ifPresent(text -> array.set(at, array.textNode(text)));
                } else {
                    capStoredText(value);
                }
            }
        }
    }

    private static java.util.Optional<String> capped(String text) {
        // A capped text plus its marker stays under the threshold, so saving it again changes nothing.
        if (text.length() <= STORED_TEXT_CAP + 256) return java.util.Optional.empty();
        return java.util.Optional.of(text.substring(0, STORED_TEXT_CAP) + "\n\n[Corestra: truncated when saved to "
                + "the project; " + text.length() + " characters, first " + STORED_TEXT_CAP + " kept]");
    }

    private static List<String> iterable(java.util.Iterator<String> names) {
        java.util.ArrayList<String> copy = new java.util.ArrayList<>();
        names.forEachRemaining(copy::add);
        return copy;
    }

    private static boolean sameProfileConfiguration(AccessWorkspace first, AccessWorkspace second) {
        if (!first.authProfiles().keySet().equals(second.authProfiles().keySet())) return false;
        for (AuthProfile a : first.authProfiles().values()) {
            AuthProfile b = second.authProfiles().get(a.id());
            if (b == null || !a.name().equals(b.name()) || !a.role().equals(b.role())
                    || !a.providerId().equals(b.providerId()) || !a.credentials().equals(b.credentials())
                    || a.enabled() != b.enabled()) return false;
        }
        return true;
    }

    private static boolean sameNonProfileState(AccessWorkspaceDocument first, AccessWorkspaceDocument second) {
        AccessWorkspace a = first.workspace(), b = second.workspace();
        return a.authProviders().equals(b.authProviders()) && a.dataProfiles().equals(b.dataProfiles())
                && a.templates().equals(b.templates()) && a.flowTargets().equals(b.flowTargets())
                && a.testCases().equals(b.testCases()) && a.results().equals(b.results())
                && a.evaluationProfiles().equals(b.evaluationProfiles())
                && first.evidence().equals(second.evidence())
                && first.latestSummary().equals(second.latestSummary())
                && first.reportDrafts().equals(second.reportDrafts());
    }

    private void deleteCheckpointIfPresent() {
        try {
            if (extensionData.getString(CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT) != null) {
                extensionData.deleteString(CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT);
            }
        } catch (RuntimeException ignored) {
            // Old checkpoints cannot match the newly committed revision (or an absent base).
        }
    }

    /**
     * Removes persisted Access Testing configuration.
     */
    public synchronized void clear() {
        extensionData.deleteString(CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT);
        revision = null;
        lastSaved = null;
        deleteCheckpointIfPresent();
    }

    private void quarantineInvalidDocument(String serializedDocument, Exception cause) {
        dev.nquangit.corestra.persistence.Quarantine.move(extensionData, "Access Testing workspace",
                CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT, CorestraSettingsKeys.ACCESS_WORKSPACE_DOCUMENT_QUARANTINE,
                serializedDocument, cause);
    }
}
