package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.RuleType;
import dev.nquangit.corestra.http.transform.TransformGroup;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** hmac keys live in transform chains, transform groups and placeholder pipes; safe exports must not carry them. */
class ExportTransformKeyRedactionTest {
    private static final String KEY = "TopSecretSigningKey";
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());

    @Test
    void safeProjectExportsRedactHmacKeysEverywhere() {
        for (ExportMode mode : List.of(ExportMode.SANITIZED_EXPORT, ExportMode.EXCLUDE_SECRETS)) {
            String json = serializer.serializeProject(project(), mode);
            assertFalse(json.contains(KEY), mode + ": " + json);
            assertTrue(json.contains("hmac:sha256:"), mode + " keeps the algorithm");
            assertTrue(json.contains("base64Url"), mode + " keeps other transforms");
        }
        assertTrue(serializer.serializeProject(project(), ExportMode.FULL_EXPORT).contains(KEY));
    }

    @Test
    void exportFlowsHonoursTheSecretsMode() {
        List<FlowDefinition> flows = List.of(flow());
        String safe = serializer.serializeFlows(flows, ExportMode.SANITIZED_EXPORT);
        assertFalse(safe.contains(KEY), safe);
        assertFalse(safe.contains("Bearer abc.def"), "headers are redacted like a project export");
        assertTrue(serializer.serializeFlows(flows, ExportMode.FULL_EXPORT).contains(KEY));
        assertTrue(new ProjectSerializer(new FlowSerializer()).deserializeFlows(safe).getFirst().steps().size() == 1);
    }

    private static ProjectDocument project() {
        SessionProfile session = new SessionProfile("s1", "User", true, false, SessionScope.custom(List.of()), null,
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(new SessionInjectionRule("si", true, InjectRule.Target.REQUEST_HEADER, "X-Sig", "{{session.token}}",
                        InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY"), List.of("hmac:sha256:" + KEY))),
                List.of());
        ProjectSettings settings = ProjectSettings.defaults().withTransformGroups(
                List.of(new TransformGroup("sign", List.of("hmacBase64:SHA256:" + KEY, "base64Url"))));
        return new ProjectDocument(1, ProjectMetadata.createNew(), settings, List.of(flow()),
                dev.nquangit.corestra.access.workspace.AccessWorkspace.empty(), List.of(), null, java.util.Map.of(),
                List.of(session)).withManualFlows(List.of(flow()));
    }

    private static FlowDefinition flow() {
        InjectRule inject = new InjectRule("i1", "sig", true, InjectRule.Target.REQUEST_HEADER, "X-Sig",
                InjectRule.ValueSourceType.VARIABLE, "body", null, InjectRule.WriteStrategy.OVERWRITE,
                List.of("hmac:sha256:" + KEY, "base64Url"), RuleType.INJECT);
        ExtractRule extract = new ExtractRule("e1", "tok", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-Token", "token", List.of("hmac:sha512:" + KEY), null, null, RuleType.EXTRACT);
        FlowStep step = new FlowStep("st1", "Pay", true, "",
                new StoredRequestTemplate("POST", "https", "example.com", 443, "/pay",
                        List.of("Authorization: Bearer abc.def", "X-Body-Sig: {{body | hmacBase64:SHA256:" + KEY + " | base64Url}}"),
                        "{\"sig\":\"{{body|hmac:sha256:" + KEY + "}}\"}"),
                List.of(extract), List.of(inject), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        return new FlowDefinition("f1", "Pay", "", true, List.of(step), FlowRuleSet.empty(),
                AggregationPlan.disabled(), FlowTriggerConfig.none());
    }
}
