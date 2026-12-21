package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.rule.*;
import dev.nquangit.corestra.http.inject.InjectionService;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualFlowImporterSendTimeTest {
    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String OTHER_SECRET = "GEZDGNBVGY3TQOJQ";

    private static StoredRequestTemplate template() {
        return new StoredRequestTemplate("GET", "https", "app.test", 443, "/login",
                List.of("Host: app.test", "X-Code: old", "X-Signature: old"), "");
    }

    private static FlowStep step(List<InjectRule> rules) {
        return new FlowStep("b", "Login", true, "", template(), List.of(), rules, List.of(),
                FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static FlowDefinition flow(FlowStep step) {
        return new FlowDefinition("f", "F", "", true, List.of(step), FlowRuleSet.empty(),
                AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private static InjectRule totpRule(String id, String name, String header, String secret) {
        return new InjectRule(id, name, true, InjectRule.Target.REQUEST_HEADER, header,
                InjectRule.ValueSourceType.STATIC, "", secret, InjectRule.WriteStrategy.OVERWRITE, List.of("totp"));
    }

    @Test void staticTotpRuleBecomesDefaultVariablePlaceholderInsteadOfFrozenCode() {
        var source = flow(step(List.of(totpRule("r", "TOTP", "X-Code", SECRET))));

        var result = new ManualFlowImporter().copy(source, List.of());
        var copy = result.flows().getFirst();
        var converted = copy.steps().getFirst();

        assertTrue(converted.injectRules().isEmpty(), "totp rule moved into the template");
        assertEquals(List.of("Host: app.test", "X-Code: {{static.totp|totp}}", "X-Signature: old"),
                converted.requestTemplate().headerLines());
        assertEquals(SECRET, copy.rules().defaultVariables().get("static.totp"));
        String rendered = ManualRequestTemplate.render(converted.requestTemplate(), copy.rules().defaultVariables())
                .headerLines().stream().filter(h -> h.startsWith("X-Code:")).findFirst().orElseThrow();
        assertTrue(rendered.matches("X-Code: \\d{6}"), rendered);
    }

    @Test void staticHmacWithRuntimeArgumentStaysAtSendTimeInsteadOfFrozenSignature() {
        var rule = new InjectRule("r", "Sign", true, InjectRule.Target.REQUEST_HEADER, "X-Signature",
                InjectRule.ValueSourceType.STATIC, "", "payload", InjectRule.WriteStrategy.OVERWRITE,
                List.of("hmac:sha256:{{runtime.uuid}}"));
        var result = new ManualFlowImporter().copy(flow(step(List.of(rule))), List.of());
        var converted = result.flows().getFirst().steps().getFirst();

        assertEquals(List.of(rule), converted.injectRules(), "runtime-argument chain stays in Rules and runs at send time");
        assertTrue(converted.requestTemplate().headerLines().contains("X-Signature: old"));
        assertTrue(result.notices().stream().anyMatch(n -> n.contains("Sign")), result.notices().toString());
        String first = signed(converted.injectRules());
        String second = signed(converted.injectRules());
        assertNotEquals(first, second, "the signature is computed again on each send");
        assertTrue(first.matches("X-Signature: [0-9a-f]{64}"), first);
    }

    @Test void generatedStaticKeysSuffixOnCollision() {
        var rules = FlowRuleSet.empty().withDefaultVariables(new LinkedHashMap<>(Map.of("static.totp", "existing")));
        var source = new FlowDefinition("f", "F", "", true,
                List.of(step(List.of(totpRule("r1", "TOTP", "X-Code", SECRET),
                        totpRule("r2", "TOTP", "X-Signature", OTHER_SECRET)))),
                rules, AggregationPlan.disabled(), FlowTriggerConfig.none());

        var copy = new ManualFlowImporter().copy(source, List.of()).flows().getFirst();

        assertEquals("existing", copy.rules().defaultVariables().get("static.totp"));
        assertEquals(SECRET, copy.rules().defaultVariables().get("static.totp_2"));
        assertEquals(OTHER_SECRET, copy.rules().defaultVariables().get("static.totp_3"));
        assertEquals(List.of("Host: app.test", "X-Code: {{static.totp_2|totp}}", "X-Signature: {{static.totp_3|totp}}"),
                copy.steps().getFirst().requestTemplate().headerLines());
    }

    @Test void inlineChangedInjectRulesAddsGeneratedDefaultVariable() {
        var before = flow(step(List.of()));
        var after = flow(step(List.of(totpRule("r", "TOTP", "X-Code", SECRET))));

        var updated = new ManualFlowImporter().inlineChangedInjectRules(before, after);

        assertEquals(SECRET, updated.rules().defaultVariables().get("static.totp"));
        assertEquals(List.of("Host: app.test", "X-Code: {{static.totp|totp}}", "X-Signature: old"),
                updated.steps().getFirst().requestTemplate().headerLines());
    }

    @Test void theNoticeListsInlinedStaticRulesAndGeneratedDefaults() {
        var plain = new InjectRule("p", "Tenant", true, InjectRule.Target.REQUEST_HEADER, "X-Signature",
                InjectRule.ValueSourceType.STATIC, "", "acme", InjectRule.WriteStrategy.OVERWRITE, List.of());
        var result = new ManualFlowImporter().copy(flow(step(List.of(plain, totpRule("r", "TOTP", "X-Code", SECRET)))), List.of());
        assertTrue(result.notices().isEmpty(), "nothing retained: " + result.notices());
        assertEquals(2, result.inlined().size(), result.inlined().toString());
        assertTrue(result.inlined().get(0).contains("'Tenant'"), result.inlined().toString());
        assertTrue(result.inlined().get(1).contains("'TOTP'") && result.inlined().get(1).contains("static.totp"), result.inlined().toString());
    }

    @Test void aTransformGroupWithRuntimeArgumentsStaysAtSendTime() {
        try {
            dev.nquangit.corestra.http.transform.TransformGroups.install(
                    () -> List.of(new dev.nquangit.corestra.http.transform.TransformGroup("sign", List.of("hmac:sha256:{{runtime.uuid}}"))), g -> { });
            var rule = new InjectRule("r", "Sign", true, InjectRule.Target.REQUEST_HEADER, "X-Signature",
                    InjectRule.ValueSourceType.STATIC, "", "payload", InjectRule.WriteStrategy.OVERWRITE, List.of("group:sign"));
            var converted = new ManualFlowImporter().copy(flow(step(List.of(rule))), List.of()).flows().getFirst().steps().getFirst();
            assertEquals(List.of(rule), converted.injectRules(), "the group's runtime argument is resolved per send, never frozen");
        } finally {
            dev.nquangit.corestra.http.transform.TransformGroups.reset();
        }
    }

    private static String signed(List<InjectRule> rules) {
        var request = new InjectionService.MutableHttpRequest("GET /login HTTP/1.1",
                List.of("Host: app.test", "X-Code: old", "X-Signature: old"), "");
        var out = new InjectionService().applyRequired(rules, Map.of(), request);
        return out.headers().stream().filter(h -> h.startsWith("X-Signature:")).findFirst().orElseThrow();
    }
}
