package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceConfiguration;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceSerializer;
import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfilesDocument;
import dev.nquangit.corestra.session.SessionState;

import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchProbe;
import dev.nquangit.corestra.watch.WatchRepository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Serializes and deserializes Corestra project import/export documents.
 */
public final class ProjectSerializer {
    private static final int CURRENT_SCHEMA_VERSION = 1;

    private final FlowSerializer flowSerializer;
    private final AccessWorkspaceSerializer accessWorkspaceSerializer;
    private final FlowExportSanitizer flowExportSanitizer;
    private final ObjectMapper objectMapper;

    /**
     * Creates a project serializer.
     *
     * @param flowSerializer flow serializer used for flow payloads
     */
    public ProjectSerializer(FlowSerializer flowSerializer) {
        this(flowSerializer, new AccessWorkspaceSerializer());
    }

    /**
     * Creates a project serializer.
     *
     * @param flowSerializer flow serializer used for flow payloads
     * @param accessWorkspaceSerializer access workspace serializer used for access payloads
     */
    public ProjectSerializer(
            FlowSerializer flowSerializer,
            AccessWorkspaceSerializer accessWorkspaceSerializer) {
        this.flowSerializer = Objects.requireNonNull(flowSerializer, "flowSerializer");
        this.accessWorkspaceSerializer = Objects.requireNonNull(accessWorkspaceSerializer, "accessWorkspaceSerializer");
        this.flowExportSanitizer = new FlowExportSanitizer(new RedactionService());
        this.objectMapper = StoredJson.mapper("Project file");
    }

    /**
     * Serializes a project using the default safe file export mode.
     *
     * @param doc project document
     * @return serialized project JSON
     */
    public String serializeProject(ProjectDocument doc) {
        return serializeProject(doc, ExportMode.SANITIZED_EXPORT);
    }

    /**
     * Serializes a project using the supplied access export mode.
     *
     * @param doc project document
     * @param exportMode access export mode
     * @return serialized project JSON
     */
    public String serializeProject(ProjectDocument doc, ExportMode exportMode) {
        return writeJson(toTree(doc, exportMode));
    }

    /** The project file of {@code doc} as a JSON tree; {@code exportMode} is recorded so import knows a sanitized file. */
    public ObjectNode toTree(ProjectDocument doc, ExportMode exportMode) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(exportMode, "exportMode");
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
        root.put("exportMode", exportMode.name());
        root.set("metadata", objectMapper.valueToTree(doc.metadata()));
        root.set("settings", objectMapper.valueToTree(doc.settings()));
        root.set("flows", flowSerializer.objectMapper().valueToTree(flowsForMode(doc.flows(), exportMode)));
        root.set("manualFlows", flowSerializer.objectMapper().valueToTree(flowsForMode(doc.manualFlows(), exportMode)));
        root.set("access", accessWorkspaceSerializer.serialize(
                AccessWorkspaceConfiguration.projectState(doc.accessDocument()), exportMode));
        root.set("sessions", objectMapper.valueToTree(
                new SessionProfilesDocument(sessionProfilesForMode(doc.sessionProfiles(), exportMode))));
        root.set("watches", objectMapper.valueToTree(watchesForMode(doc.watches(), exportMode)));
        if (exportMode != ExportMode.FULL_EXPORT) {
            FlowExportSanitizer.redactTransformKeys(root, exportMode == ExportMode.EXCLUDE_SECRETS);
        }
        return root;
    }

    /**
     * A project (or flow-only) file read section by section. A section the file holds but that cannot be read is empty
     * in {@code document} and named in {@code errors}, so import can skip it instead of falling back to defaults.
     *
     * @param sanitized whether the file was exported with secrets redacted or removed
     */
    public record ParsedProject(ProjectDocument document, java.util.Set<ProjectSection> present,
                                Map<ProjectSection, String> errors, boolean sanitized) {
        /** Sections that can be imported: in the file and readable. */
        public java.util.Set<ProjectSection> importable() {
            java.util.EnumSet<ProjectSection> usable = java.util.EnumSet.noneOf(ProjectSection.class);
            usable.addAll(present);
            usable.removeAll(errors.keySet());
            return usable;
        }
    }

    /** Reads a project or flow-only file section by section (see {@link ParsedProject}). */
    public ParsedProject readProject(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("The file is empty");
        return readProject(readJson(json));
    }

    /** Reads a project file tree section by section; only a missing/unsupported schema version is fatal. */
    public ParsedProject readProject(JsonNode root) {
        if (root == null || !root.isObject()) throw new IllegalArgumentException("The file is not a Corestra project");
        validateSchemaVersion(root);
        ProjectMetadata metadata = ProjectMetadata.createNew();
        JsonNode metaNode = root.get("metadata");
        if (metaNode != null && metaNode.isObject()) {
            try {
                metadata = objectMapper.treeToValue(metaNode, ProjectMetadata.class);
            } catch (JsonProcessingException | IllegalArgumentException ignored) {
                // Only names the file in the preview; the import never writes metadata.
            }
        }
        java.util.EnumSet<ProjectSection> present = java.util.EnumSet.noneOf(ProjectSection.class);
        Map<ProjectSection, String> errors = new java.util.EnumMap<>(ProjectSection.class);
        ProjectSettings settings = ProjectSettings.defaults();
        List<FlowDefinition> flows = List.of();
        List<FlowDefinition> manualFlows = List.of();
        AccessWorkspaceDocument access = AccessWorkspaceDocument.empty();
        List<SessionProfile> sessions = List.of();
        List<WatchDefinition> watches = List.of();
        for (ProjectSection section : ProjectSection.values()) {
            JsonNode node = root.get(section.field());
            if (node == null || node.isNull()) continue;
            present.add(section);
            try {
                switch (section) {
                    case SETTINGS -> settings = readSettings(node);
                    case FLOWS -> flows = readFlowArray(node, "flows");
                    case MANUAL_FLOWS -> manualFlows = readFlowArray(node, "manualFlows");
                    case ACCESS -> access = AccessWorkspaceConfiguration.projectState(accessWorkspaceSerializer.deserialize(node));
                    case SESSIONS -> sessions = readSessions(node);
                    case WATCHES -> watches = deserializeWatches(node);
                }
            } catch (IllegalArgumentException | JsonProcessingException exception) {
                errors.put(section, firstLine(exception.getMessage()));
            }
        }
        JsonNode mode = root.get("exportMode");
        boolean sanitized = mode != null && mode.isTextual()
                ? !ExportMode.FULL_EXPORT.name().equals(mode.textValue())
                : root.toString().contains("<redacted>");
        ProjectDocument document = new ProjectDocument(CURRENT_SCHEMA_VERSION, metadata, settings, flows,
                access.workspace(), access.evidence(), access.latestSummary().orElse(null), access.reportDrafts(), sessions)
                .withManualFlows(manualFlows).withWatches(watches);
        return new ParsedProject(document, java.util.Set.copyOf(present), Map.copyOf(errors), sanitized);
    }

    /**
     * Reads a document as Corestra stores it under {@code section}'s project key (e.g. a quarantined copy), as a
     * project file holding only that section, so it can go through the import preview.
     */
    public ParsedProject readStoredSection(ProjectSection section, String stored) {
        JsonNode node;
        try {
            node = section == ProjectSection.FLOWS || section == ProjectSection.MANUAL_FLOWS
                    ? readJson(new PersistenceMigrationService().migrateToCurrent(stored, flowSerializer)).path("flows")
                    : readJson(stored);
            if (section == ProjectSection.WATCHES) node = node.path("watches");
        } catch (RuntimeException unreadable) {
            return new ParsedProject(new ProjectDocument(CURRENT_SCHEMA_VERSION, ProjectMetadata.createNew(), List.of()),
                    java.util.Set.of(section), Map.of(section, firstLine(unreadable.getMessage())), false);
        }
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
        root.put("exportMode", ExportMode.FULL_EXPORT.name());
        root.set(section.field(), node.isMissingNode() ? objectMapper.nullNode() : node);
        ParsedProject parsed = readProject(root);
        if (!parsed.present().contains(section)) {
            return new ParsedProject(parsed.document(), java.util.Set.of(section),
                    Map.of(section, "The saved copy holds no " + section.label()), false);
        }
        return parsed;
    }

    private List<FlowDefinition> readFlowArray(JsonNode node, String field) {
        if (!node.isArray()) throw new IllegalArgumentException(field + " must be an array");
        List<FlowDefinition> flows = deserializeFlowsNode(node);
        if (flows.stream().map(FlowDefinition::id).distinct().count() != flows.size()) {
            throw new IllegalArgumentException("Two flows share one id");
        }
        return flows;
    }

    private ProjectSettings readSettings(JsonNode node) throws JsonProcessingException {
        if (!node.isObject()) throw new IllegalArgumentException("settings must be an object");
        return objectMapper.treeToValue(node, ProjectSettings.class);
    }

    private List<SessionProfile> readSessions(JsonNode node) throws JsonProcessingException {
        if (!node.isObject()) throw new IllegalArgumentException("sessions must be an object");
        return objectMapper.treeToValue(node, SessionProfilesDocument.class).profiles();
    }

    private static String firstLine(String message) {
        String text = message == null || message.isBlank() ? "Unreadable" : message.strip();
        int newline = text.indexOf('\n');
        if (newline > 0) text = text.substring(0, newline);
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }

    /**
     * Deserializes a project import/export document.
     *
     * @param json serialized project JSON
     * @return deserialized project document
     */
    public ProjectDocument deserializeProject(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Project document must not be blank");
        }
        JsonNode root = readJson(json);
        validateSchemaVersion(root);

        JsonNode metaNode = root.get("metadata");
        if (metaNode == null || metaNode.isNull()) {
            throw new IllegalArgumentException("Project document is missing metadata");
        }
        JsonNode flowsNode = root.path("flows");
        if (!(flowsNode instanceof ArrayNode)) {
            throw new IllegalArgumentException("Project document is missing flows array");
        }

        try {
            ProjectMetadata metadata = objectMapper.treeToValue(metaNode, ProjectMetadata.class);
            ProjectSettings settings = deserializeSettings(root.get("settings"));
            List<FlowDefinition> flows = deserializeFlowsNode(flowsNode);
            AccessWorkspaceDocument accessDocument = accessWorkspaceSerializer.deserialize(root.get("access"));
            AccessWorkspaceDocument accessProjectState = AccessWorkspaceConfiguration.projectState(accessDocument);
            List<SessionProfile> sessionProfiles = deserializeSessionProfiles(root.get("sessions"));
            if (root.has("manualFlows") && !root.get("manualFlows").isArray()) throw new IllegalArgumentException("manualFlows must be an array");
            List<FlowDefinition> manualFlows = root.has("manualFlows") ? deserializeFlowsNode(root.get("manualFlows")) : List.of();
            if (manualFlows.stream().map(FlowDefinition::id).distinct().count() != manualFlows.size()) throw new IllegalArgumentException("Duplicate manual draft IDs");
            return new ProjectDocument(CURRENT_SCHEMA_VERSION, metadata, settings, flows,
                    accessProjectState.workspace(),
                    accessProjectState.evidence(),
                    accessProjectState.latestSummary().orElse(null),
                    accessProjectState.reportDrafts(),
                    sessionProfiles).withManualFlows(manualFlows).withWatches(deserializeWatches(root.get("watches")));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse project document: " + e.getMessage(), e);
        }
    }

    /**
     * Serializes selected flows as a flow-only document with every value (no sanitizing).
     *
     * @param flows flow definitions
     * @return serialized flow JSON
     */
    public String serializeFlows(List<FlowDefinition> flows) {
        return serializeFlows(flows, ExportMode.FULL_EXPORT);
    }

    /** Serializes flows as a flow-only document, sanitized like a project export of the same mode. */
    public String serializeFlows(List<FlowDefinition> flows, ExportMode exportMode) {
        Objects.requireNonNull(flows, "flows");
        if (exportMode == ExportMode.FULL_EXPORT) return flowSerializer.serialize(flows);
        ObjectNode root = flowSerializer.wrapWithCurrentVersion(
                flowSerializer.objectMapper().valueToTree(flowsForMode(flows, exportMode)));
        FlowExportSanitizer.redactTransformKeys(root, exportMode == ExportMode.EXCLUDE_SECRETS);
        return flowSerializer.writeJson(root);
    }

    /**
     * Deserializes flows from a flow-only or project document.
     *
     * @param json serialized flow or project JSON
     * @return flow definitions
     */
    public List<FlowDefinition> deserializeFlows(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Flows document must not be blank");
        }
        JsonNode root = readJson(json);
        JsonNode flowsNode = root.path("flows");
        if (!(flowsNode instanceof ArrayNode)) {
            throw new IllegalArgumentException("Document is missing flows array");
        }
        return deserializeFlowsNode(flowsNode);
    }

    private List<FlowDefinition> deserializeFlowsNode(JsonNode flowsNode) {
        ObjectNode wrapped = flowSerializer.wrapWithCurrentVersion(flowsNode);
        return flowSerializer.deserialize(flowSerializer.writeJson(wrapped));
    }

    private ProjectSettings deserializeSettings(JsonNode settingsNode) {
        if (settingsNode == null || settingsNode.isMissingNode() || settingsNode.isNull()) {
            return ProjectSettings.defaults();
        }
        if (!settingsNode.isObject()) {
            return ProjectSettings.defaults();
        }
        try {
            return objectMapper.treeToValue(settingsNode, ProjectSettings.class);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            return ProjectSettings.defaults();
        }
    }

    private List<SessionProfile> deserializeSessionProfiles(JsonNode sessionsNode) {
        if (sessionsNode == null || sessionsNode.isMissingNode() || sessionsNode.isNull()) {
            return SessionProfilesDocument.defaults().profiles();
        }
        if (!sessionsNode.isObject()) {
            return SessionProfilesDocument.defaults().profiles();
        }
        try {
            return objectMapper.treeToValue(sessionsNode, SessionProfilesDocument.class).profiles();
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            return SessionProfilesDocument.defaults().profiles();
        }
    }

    private List<SessionProfile> sessionProfilesForMode(List<SessionProfile> profiles, ExportMode exportMode) {
        return switch (exportMode) {
            case FULL_EXPORT -> SessionProfilesDocument.ensureGeneral(profiles);
            case SANITIZED_EXPORT -> transformSessionProfiles(profiles, false);
            case EXCLUDE_SECRETS -> transformSessionProfiles(profiles, true);
            case ENCRYPTED_EXPORT -> throw new IllegalArgumentException("Encrypted access export is not implemented");
        };
    }

    private List<SessionProfile> transformSessionProfiles(List<SessionProfile> profiles, boolean excludeSecrets) {
        return SessionProfilesDocument.ensureGeneral(profiles).stream()
                .map(profile -> profile.withConfig(
                        profile.name(), profile.scope(), profile.authConfig(), profile.scheduler(),
                        profile.injectionRules().stream()
                                .map(rule -> transformSessionInjectionRule(rule, excludeSecrets)).toList(),
                        profile.extractionRules())
                        .withState(transformSessionState(profile.state(), excludeSecrets)))
                .toList();
    }

    private List<WatchDefinition> deserializeWatches(JsonNode watchesNode) {
        if (watchesNode == null || watchesNode.isMissingNode() || watchesNode.isNull()) {
            return List.of();
        }
        if (!watchesNode.isArray()) {
            throw new IllegalArgumentException("watches must be an array");
        }
        List<String> problems = new ArrayList<>();
        List<WatchDefinition> watches = WatchRepository.readWatches(watchesNode, problems);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Invalid watches: " + String.join(" ", problems));
        }
        return watches;
    }

    private List<WatchDefinition> watchesForMode(List<WatchDefinition> watches, ExportMode exportMode) {
        return switch (exportMode) {
            case FULL_EXPORT -> List.copyOf(watches);
            case SANITIZED_EXPORT -> watches.stream().map(watch -> sanitizeWatch(watch, false)).toList();
            case EXCLUDE_SECRETS -> watches.stream().map(watch -> sanitizeWatch(watch, true)).toList();
            case ENCRYPTED_EXPORT -> throw new IllegalArgumentException("Encrypted access export is not implemented");
        };
    }

    private WatchDefinition sanitizeWatch(WatchDefinition watch, boolean excludeSecrets) {
        WatchProbe probe = watch.probe();
        if (!probe.configured()) {
            return watch;
        }
        return watch.withProbe(new WatchProbe(
                flowExportSanitizer.sanitizeRequest(probe.request(), excludeSecrets), probe.inheritHeaders()));
    }

    private List<FlowDefinition> flowsForMode(List<FlowDefinition> flows, ExportMode exportMode) {
        return switch (exportMode) {
            case FULL_EXPORT -> List.copyOf(flows);
            case SANITIZED_EXPORT -> flows.stream()
                    .map(flow -> flowExportSanitizer.sanitizeFlow(flow, false)).toList();
            case EXCLUDE_SECRETS -> flows.stream()
                    .map(flow -> flowExportSanitizer.sanitizeFlow(flow, true)).toList();
            case ENCRYPTED_EXPORT -> throw new IllegalArgumentException("Encrypted access export is not implemented");
        };
    }

    private SessionInjectionRule transformSessionInjectionRule(
            SessionInjectionRule rule, boolean excludeSecrets) {
        return new SessionInjectionRule(
                rule.id(), rule.enabled(), rule.target(), rule.targetSelector(),
                flowExportSanitizer.sanitizeInjectValue(
                        rule.target(), rule.targetSelector(), rule.valueTemplate(), excludeSecrets),
                rule.writeStrategy(), rule.allowedToolTypes(),
                rule.transformChain());
    }

    private SessionState transformSessionState(SessionState state, boolean excludeSecrets) {
        Map<String, String> transformed = excludeSecrets ? Map.of() : redactAllSessionValues(state.values());
        return new SessionState(
                transformed,
                state.lastAuthenticatedAtEpochMillis(),
                state.expiresAtEpochMillis(),
                state.lastUpdatedAtEpochMillis());
    }

    private Map<String, String> redactAllSessionValues(Map<String, String> values) {
        if (values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> redacted = new LinkedHashMap<>();
        values.forEach((key, value) -> redacted.put(key, "<redacted>"));
        return Map.copyOf(redacted);
    }

    private void validateSchemaVersion(JsonNode root) {
        JsonNode versionNode = root.get("schemaVersion");
        if (versionNode == null || !versionNode.canConvertToInt()) {
            throw new IllegalArgumentException("Document is missing a valid schemaVersion");
        }
        if (versionNode.intValue() != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported schema version: " + versionNode.intValue());
        }
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize document", e);
        }
    }

    private JsonNode readJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse document: " + e.getMessage(), e);
        }
    }
}
