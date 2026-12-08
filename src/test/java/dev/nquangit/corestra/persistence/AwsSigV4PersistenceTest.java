package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AwsSigV4PersistenceTest {
    private static final String TEMPLATE_CONFIG = """
            accessKey={{credentials.awsAccessKey}}
            secretKey={{credentials.awsSecretKey}}
            region=us-east-1
            service=execute-api
            signedHeaders=all
            payload=signed
            contentSha256=false""";
    private final FlowSerializer serializer = new FlowSerializer();

    @Test
    void sigV4TargetAndConfigSurviveFlowPersistence() {
        FlowDefinition flow = flow(TEMPLATE_CONFIG);
        String json = serializer.serialize(List.of(flow));
        assertTrue(json.contains("REQUEST_AWS_SIGV4"));
        FlowDefinition restored = serializer.deserialize(json).getFirst();
        assertEquals(flow, restored);
        InjectRule rule = restored.steps().getFirst().injectRules().getFirst();
        assertEquals(InjectRule.Target.REQUEST_AWS_SIGV4, rule.target());
        assertEquals(TEMPLATE_CONFIG, rule.staticValue());
        assertEquals(List.of("credentials.awsAccessKey", "credentials.awsSecretKey"), rule.referencedVariableKeys());
    }

    @Test
    void exportRedactsOnlyLiteralSigV4CredentialsAndKeepsTheRest() {
        FlowExportSanitizer sanitizer = new FlowExportSanitizer(new RedactionService());
        String literal = "accessKey=AKIAEXAMPLE\nsecretKey=wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY\n"
                + "sessionToken=FwoGZXIvYXdzEXAMPLETOKEN\nregion=eu-west-1\nservice=s3\npayload=unsigned";
        for (boolean exclude : List.of(false, true)) {
            FlowDefinition sanitized = sanitizer.sanitizeFlow(flow(literal), exclude);
            String value = sanitized.steps().getFirst().injectRules().getFirst().staticValue();
            assertFalse(value.contains("wJalrXUtnFEMI"), value);
            assertFalse(value.contains("EXAMPLETOKEN"), value);
            assertTrue(value.contains("region=eu-west-1\nservice=s3\npayload=unsigned"), value);
            assertEquals(sanitized, serializer.deserialize(serializer.serialize(List.of(sanitized))).getFirst());
            assertEquals(TEMPLATE_CONFIG, sanitizer.sanitizeFlow(flow(TEMPLATE_CONFIG), exclude)
                    .steps().getFirst().injectRules().getFirst().staticValue(), "placeholders are kept");
        }
    }

    private static FlowDefinition flow(String config) {
        InjectRule rule = new InjectRule("sig", "Sign", true, InjectRule.Target.REQUEST_AWS_SIGV4, "",
                InjectRule.ValueSourceType.TEMPLATE, "", config, InjectRule.WriteStrategy.OVERWRITE);
        return new FlowDefinition("flow", "Flow", "", true, List.of(new FlowStep("step", "Step", true, "",
                new StoredRequestTemplate("GET", "https", "api.example.test", 443, "/items", List.of(), ""),
                List.of(), List.of(rule), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)), null, null, null);
    }
}
