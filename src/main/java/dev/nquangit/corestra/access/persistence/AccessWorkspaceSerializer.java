package dev.nquangit.corestra.access.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.report.SavedFindingDraft;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.runner.AccessPlanSummary;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Serializes and deserializes access-testing workspace data for project files.
 */
public final class AccessWorkspaceSerializer {
    private static final int CURRENT_SCHEMA_VERSION = 1;

    private final ObjectMapper objectMapper;
    private final JavaType authProviderMapType;
    private final JavaType authProfileMapType;
    private final JavaType dataProfileMapType;
    private final JavaType templateMapType;
    private final JavaType flowTargetMapType;
    private final JavaType testCaseMapType;
    private final JavaType resultMapType;
    private final JavaType scenarioMapType;
    private final JavaType evaluationProfileMapType;
    private final JavaType evidenceListType;
    private final JavaType reportDraftMapType;

    /**
     * Creates a serializer.
     */
    public AccessWorkspaceSerializer() {
        this.objectMapper = dev.nquangit.corestra.persistence.StoredJson.mapper("Access Testing workspace");
        this.authProviderMapType = mapType(AuthProvider.class);
        this.authProfileMapType = mapType(AuthProfile.class);
        this.dataProfileMapType = mapType(DataProfile.class);
        this.templateMapType = mapType(AccessRequestTemplate.class);
        this.flowTargetMapType = mapType(AccessFlowTarget.class);
        this.testCaseMapType = mapType(AccessTestCase.class);
        this.resultMapType = mapType(AccessTestResult.class);
        this.scenarioMapType = mapType(ScenarioInstance.class);
        this.evaluationProfileMapType = mapType(EvaluationProfile.class);
        this.evidenceListType = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, AccessEvidence.class);
        this.reportDraftMapType = mapType(SavedFindingDraft.class);
    }

    /**
     * Serializes access workspace data into a project-file access section.
     *
     * @param workspace access workspace snapshot
     * @param evidence optional evidence entries
     * @return JSON object containing access workspace data
     */
    public ObjectNode serialize(AccessWorkspace workspace, List<AccessEvidence> evidence) {
        return serialize(new AccessWorkspaceDocument(workspace, evidence));
    }

    /**
     * Serializes access project data into a project-file access section.
     *
     * @param document access project document
     * @return JSON object containing access project data
     */
    public ObjectNode serialize(AccessWorkspaceDocument document) {
        Objects.requireNonNull(document, "document");
        AccessWorkspace workspace = document.workspace();

        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
        root.set("authProviders", objectMapper.valueToTree(workspace.authProviders()));
        root.set("authProfiles", objectMapper.valueToTree(workspace.authProfiles()));
        root.set("dataProfiles", objectMapper.valueToTree(workspace.dataProfiles()));
        root.set("templates", objectMapper.valueToTree(workspace.templates()));
        root.set("flowTargets", objectMapper.valueToTree(workspace.flowTargets()));
        root.set("testCases", objectMapper.valueToTree(workspace.testCases()));
        root.set("results", objectMapper.valueToTree(workspace.results()));
        root.set("scenarios", objectMapper.valueToTree(workspace.scenarios()));
        root.set("evaluationProfiles", objectMapper.valueToTree(workspace.evaluationProfiles()));
        root.set("evidence", objectMapper.valueToTree(document.evidence()));
        root.set("latestSummary", objectMapper.valueToTree(document.latestSummary().orElse(null)));
        root.set("reportDrafts", objectMapper.valueToTree(document.reportDrafts()));
        return root;
    }

    /**
     * Deserializes a project-file access section.
     *
     * @param accessNode access section node, or missing/null for an empty workspace
     * @return deserialized access workspace document
     */
    public AccessWorkspaceDocument deserialize(JsonNode accessNode) {
        if (accessNode == null || accessNode.isMissingNode() || accessNode.isNull()) {
            return AccessWorkspaceDocument.empty();
        }
        if (!accessNode.isObject()) {
            throw new IllegalArgumentException("Project access section must be a JSON object");
        }

        try {
            AccessWorkspace workspace = new AccessWorkspace(
                    readMap(accessNode.get("authProviders"), authProviderMapType),
                    readMap(accessNode.get("authProfiles"), authProfileMapType),
                    readMap(accessNode.get("dataProfiles"), dataProfileMapType),
                    readMap(accessNode.get("templates"), templateMapType),
                    readMap(accessNode.get("flowTargets"), flowTargetMapType),
                    readMap(accessNode.get("testCases"), testCaseMapType),
                    readMap(accessNode.get("results"), resultMapType),
                    readMap(accessNode.get("scenarios"), scenarioMapType),
                    readMap(accessNode.get("evaluationProfiles"), evaluationProfileMapType));
            List<AccessEvidence> evidence = readEvidence(accessNode.get("evidence"));
            AccessPlanSummary latestSummary = readLatestSummary(accessNode.get("latestSummary"));
            Map<String, SavedFindingDraft> reportDrafts = readMap(accessNode.get("reportDrafts"), reportDraftMapType);
            return new AccessWorkspaceDocument(workspace, evidence, latestSummary, reportDrafts);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Failed to parse access workspace: " + exception.getMessage(), exception);
        }
    }

    private JavaType mapType(Class<?> valueType) {
        return objectMapper.getTypeFactory()
                .constructMapType(LinkedHashMap.class, String.class, valueType);
    }

    @SuppressWarnings("unchecked")
    private <T> Map<String, T> readMap(JsonNode node, JavaType mapType) throws IllegalArgumentException {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("access workspace map fields must be JSON objects");
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, T>) objectMapper.convertValue(node, mapType)));
    }

    private List<AccessEvidence> readEvidence(JsonNode node) throws IllegalArgumentException {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("access evidence must be a JSON array");
        }
        return List.copyOf(objectMapper.convertValue(node, evidenceListType));
    }

    private AccessPlanSummary readLatestSummary(JsonNode node) throws IllegalArgumentException {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("access latestSummary must be a JSON object");
        }
        return objectMapper.convertValue(node, AccessPlanSummary.class);
    }

    String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Failed to serialize access workspace", exception);
        }
    }
}
