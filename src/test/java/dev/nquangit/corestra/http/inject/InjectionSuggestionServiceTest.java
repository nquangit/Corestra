package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InjectionSuggestionServiceTest {
    @Test
    void suggestsNamedTargetsUsingOnlyEarlierExtractors() {
        FlowStep login = step("login", request("/login"), List.of(extract("token"), extract("csrf")), List.of());
        FlowStep target = step("target", new StoredRequestTemplate(
                "POST", "https", "example.test", 443, "/pay?csrf=old",
                List.of("Authorization: old", "Cookie: token=old", "Content-Type: application/json"),
                "{\"data\":{\"token\":\"old\"},\"amount\":10}"), List.of(), List.of());

        List<InjectionSuggestionService.Suggestion> result =
                new InjectionSuggestionService().suggest(flow(login, target), target);

        assertEquals(List.of(InjectRule.Target.REQUEST_COOKIE, InjectRule.Target.REQUEST_QUERY_PARAMETER,
                        InjectRule.Target.REQUEST_JSON_PATH),
                result.stream().map(suggestion -> suggestion.rule().target()).toList());
        assertEquals(List.of("token", "csrf", "token"),
                result.stream().map(suggestion -> suggestion.rule().valueSourceKey()).toList());
        assertEquals("data.token", result.get(2).rule().targetSelector());
    }

    @Test
    void excludesEquivalentExistingRuleAndLaterExtractor() {
        FlowStep first = step("first", request("/first"), List.of(extract("token")), List.of());
        InjectRule existing = new InjectRule("rule", "existing", true,
                InjectRule.Target.REQUEST_QUERY_PARAMETER, "token", InjectRule.ValueSourceType.VARIABLE,
                "token", "", InjectRule.WriteStrategy.OVERWRITE);
        FlowStep current = step("current", request("/target?token=old&future=old"), List.of(), List.of(existing));
        FlowStep later = step("later", request("/later"), List.of(extract("future")), List.of());
        assertEquals(List.of(), new InjectionSuggestionService().suggest(flow(first, current, later), current));
    }

    @Test
    void suggestsStoredVariablesByKeyNameAndByValue() {
        FlowStep first = step("first", request("/first"), List.of(extract("token")), List.of());
        FlowStep login = step("login", new StoredRequestTemplate("POST", "https", "example.test", 443, "/login",
                List.of("Content-Type: application/json"),
                "{\"Username\":\"alice\",\"pass\":\"S3cret!\",\"token\":\"old\",\"remember\":true}"),
                List.of(), List.of());
        java.util.Map<String, String> stored = new java.util.LinkedHashMap<>();
        stored.put("credentials.username", "someone-else");
        stored.put("credentials.password", "S3cret!");
        stored.put("data.token", "ignored");

        List<InjectionSuggestionService.Suggestion> result =
                new InjectionSuggestionService().suggest(flow(first, login), login, stored);

        assertEquals(List.of("Username", "pass", "token"),
                result.stream().map(suggestion -> suggestion.rule().targetSelector()).toList());
        assertEquals(List.of("credentials.username", "credentials.password", "token"),
                result.stream().map(suggestion -> suggestion.rule().valueSourceKey()).toList(),
                "name match, value match, and the earlier extractor wins over data.token");
    }

    @Test
    void storedVariablesWorkWithoutEarlierSteps() {
        FlowStep login = step("login", request("/login?user=bob"), List.of(), List.of());
        List<InjectionSuggestionService.Suggestion> result = new InjectionSuggestionService()
                .suggest(flow(login), login, java.util.Map.of("credentials.user", "x"));
        assertEquals(1, result.size());
        assertEquals(InjectRule.Target.REQUEST_QUERY_PARAMETER, result.getFirst().rule().target());
    }

    @Test
    void jsonSuggestionsShowCurrentAndNewValuesAndKeepTheFieldType() {
        FlowStep login = step("login", new StoredRequestTemplate("POST", "https", "example.test", 443, "/login",
                List.of("Content-Type: application/json"), "{\"tenantId\":7,\"user\":\"bob\",\"otp\":123}"),
                List.of(), List.of());
        List<InjectionSuggestionService.Suggestion> result = new InjectionSuggestionService().suggest(flow(login), login,
                java.util.Map.of("data.tenantId", "42", "credentials.user", "alice", "credentials.otp", "abc"));

        var tenant = result.stream().filter(s -> s.rule().targetSelector().equals("tenantId")).findFirst().orElseThrow();
        assertEquals(List.of("number"), tenant.rule().transformChain());
        assertEquals("7", tenant.currentValue());
        assertEquals("42", tenant.injectedValue());
        org.junit.jupiter.api.Assertions.assertTrue(tenant.displayLabel().contains("tenantId  7  →  {{data.tenantId|number}} = 42"), tenant.displayLabel());

        var user = result.stream().filter(s -> s.rule().targetSelector().equals("user")).findFirst().orElseThrow();
        assertEquals(List.of(), user.rule().transformChain());
        assertEquals("\"bob\"", user.currentValue());

        var otp = result.stream().filter(s -> s.rule().targetSelector().equals("otp")).findFirst().orElseThrow();
        assertEquals(List.of(), otp.rule().transformChain(), "a non-numeric value cannot be cast to the field's number");
    }

    private static ExtractRule extract(String variable) {
        return new ExtractRule(variable, "Extract " + variable, true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-" + variable, variable, List.of());
    }

    private static FlowStep step(String id, StoredRequestTemplate request,
                                 List<ExtractRule> extract, List<InjectRule> inject) {
        return new FlowStep(id, id, true, "", request, extract, inject, List.of(), null);
    }

    private static StoredRequestTemplate request(String path) {
        return new StoredRequestTemplate("GET", "https", "example.test", 443, path, List.of(), "");
    }

    private static FlowDefinition flow(FlowStep... steps) {
        return new FlowDefinition("flow", "Flow", "", true, List.of(steps), FlowRuleSet.empty(),
                AggregationPlan.disabled(), FlowTriggerConfig.none());
    }
}
