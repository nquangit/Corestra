package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes secrets from persisted Flowise snapshots used by safe project exports.
 */
public final class FlowExportSanitizer {
    private static final Pattern SAFE_TEMPLATE_VALUE = Pattern.compile(
            "(?i)^\\s*(?:(?:Bearer|Basic|Token)\\s+)?\\{\\{[^{}]+}}\\s*$");

    private final RedactionService redactionService;

    /**
     * Creates a flow export sanitizer.
     *
     * @param redactionService configured redaction service
     */
    public FlowExportSanitizer(RedactionService redactionService) {
        this.redactionService = Objects.requireNonNull(redactionService, "redactionService");
    }

    /**
     * Sanitizes a complete flow while preserving its executable structure.
     *
     * @param flow flow to sanitize
     * @param excludeSecrets whether secret values should be removed instead of replaced
     * @return sanitized flow
     */
    public FlowDefinition sanitizeFlow(FlowDefinition flow, boolean excludeSecrets) {
        java.util.LinkedHashMap<String, String> defaults = new java.util.LinkedHashMap<>();
        // Default variables are literal values like credentials: always treated as sensitive.
        flow.rules().defaultVariables().forEach((key, value) ->
                defaults.put(key, sanitizeConfiguredValue(key, value, excludeSecrets, true)));
        FlowRuleSet rules = new FlowRuleSet(
                flow.rules().sharedExtractRules(),
                flow.rules().sharedInjectRules().stream()
                        .map(rule -> sanitizeInjectRule(rule, excludeSecrets))
                        .toList(),
                flow.rules().excludedSteps(),
                defaults,
                flow.rules().targetRules(),
                flow.rules().organizerLog(),
                flow.rules().sharedConditionActionRules());
        return new FlowDefinition(
                flow.id(),
                flow.name(),
                redactionService.redactInlineSecrets(flow.description()),
                flow.enabled(),
                flow.steps().stream().map(step -> sanitizeStep(step, excludeSecrets)).toList(),
                rules,
                flow.aggregation(),
                flow.triggerConfig());
    }

    /**
     * Sanitizes a stored HTTP request.
     *
     * @param request request template
     * @param excludeSecrets whether detected secrets should be removed
     * @return sanitized request template
     */
    public StoredRequestTemplate sanitizeRequest(StoredRequestTemplate request, boolean excludeSecrets) {
        String path = redactionService.redactInlineSecrets(request.pathAndQuery());
        String body = redactionService.redactInlineSecrets(request.body());
        if (excludeSecrets) {
            path = removeReplacement(path);
            body = removeReplacement(body);
        }
        return new StoredRequestTemplate(
                request.method(),
                request.scheme(),
                request.host(),
                request.port(),
                path,
                excludeSecrets
                        ? redactionService.redactHeaders(request.headerLines()).stream()
                                .map(this::removeReplacement).toList()
                        : redactionService.redactHeaders(request.headerLines()),
                body);
    }

    /**
     * Sanitizes a configured value whose owning field may carry a secret.
     * Scoped placeholder-only templates remain intact because they contain no resolved value.
     *
     * @param key semantic key or target name
     * @param value configured value
     * @param excludeSecrets whether secret values should be removed
     * @param forceSensitive whether an opaque literal must be treated as secret
     * @return safe configured value
     */
    public String sanitizeConfiguredValue(
            String key, String value, boolean excludeSecrets, boolean forceSensitive) {
        String source = Objects.requireNonNullElse(value, "");
        if (source.isEmpty()) {
            return "";
        }
        if (SAFE_TEMPLATE_VALUE.matcher(source).matches()) {
            return source;
        }
        String inlineRedacted = redactionService.redactInlineSecrets(source);
        boolean sensitive = forceSensitive || redactionService.isSensitiveKey(key);
        if (sensitive && inlineRedacted.equals(source)) {
            return excludeSecrets ? "" : "<redacted>";
        }
        return excludeSecrets ? removeReplacement(inlineRedacted) : inlineRedacted;
    }

    /**
     * Sanitizes an inject rule's configured value. An AWS SigV4 config keeps its region, service and
     * policy lines and redacts only its credential values; other targets redact the whole literal value.
     */
    public String sanitizeInjectValue(InjectRule.Target target, String selector, String value, boolean excludeSecrets) {
        if (target != InjectRule.Target.REQUEST_AWS_SIGV4) {
            return sanitizeConfiguredValue(selector, value, excludeSecrets, true);
        }
        StringBuilder sanitized = new StringBuilder();
        for (String line : Objects.requireNonNullElse(value, "").split("\\R", -1)) {
            int equals = line.indexOf('=');
            String key = equals < 0 ? "" : line.substring(0, equals).strip();
            boolean plain = line.isBlank() || line.strip().startsWith("#")
                    || Set.of("region", "service", "signedHeaders", "payload", "contentSha256").contains(key);
            if (!sanitized.isEmpty()) sanitized.append('\n');
            sanitized.append(plain ? line : equals < 0
                    ? sanitizeConfiguredValue("secret", line, excludeSecrets, true)
                    : key + "=" + sanitizeConfiguredValue(key, line.substring(equals + 1).strip(), excludeSecrets, true));
        }
        return sanitized.toString();
    }

    private FlowStep sanitizeStep(FlowStep step, boolean excludeSecrets) {
        return new FlowStep(
                step.id(),
                step.name(),
                step.enabled(),
                redactionService.redactInlineSecrets(step.notes()),
                sanitizeRequest(step.requestTemplate(), excludeSecrets),
                step.extractRules(),
                step.injectRules().stream().map(rule -> sanitizeInjectRule(rule, excludeSecrets)).toList(),
                step.preconditions(),
                step.errorStrategy(),
                null,
                step.triggerRule(),
                step.includeInAggregation(),
                step.conditionActionRules(), step.sendModeOverride(), step.manualInjectRulesEnabled(), step.targetRule(), step.organizerLog());
    }

    private InjectRule sanitizeInjectRule(InjectRule rule, boolean excludeSecrets) {
        String staticValue = rule.staticValue();
        if (rule.valueSourceType() != InjectRule.ValueSourceType.VARIABLE) {
            staticValue = sanitizeInjectValue(rule.target(), rule.targetSelector(), staticValue, excludeSecrets);
        }
        return new InjectRule(
                rule.id(), rule.name(), rule.enabled(), rule.target(), rule.targetSelector(),
                rule.valueSourceType(), rule.valueSourceKey(), staticValue, rule.writeStrategy(),
                rule.transformChain(), rule.ruleType(), rule.interactiveInput());
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(.*?)}}", Pattern.DOTALL);
    private static final Pattern PIPE = Pattern.compile("(?<!\\\\)\\|");
    private static final Set<String> TRANSFORM_LISTS = Set.of("transformChain", "transforms");

    /**
     * Redacts hmac/hmacBase64 keys in an exported tree, in place: in every {@code transformChain}/{@code transforms} list
     * (rules of flows, Session Handler, Auth Providers, transform groups) and in every {@code {{key | hmac:ALG:KEY}}} pipe
     * of any text. Other transforms stay as they are.
     */
    public static void redactTransformKeys(JsonNode node, boolean excludeSecrets) {
        if (node instanceof ObjectNode object) {
            for (String name : ProjectImportService.fieldNames(object)) {
                JsonNode value = object.get(name);
                if (TRANSFORM_LISTS.contains(name) && value instanceof ArrayNode list) {
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).isTextual()) {
                            list.set(i, TextNode.valueOf(keyless(ValueTransformService.safeSpecification(list.get(i).textValue()), excludeSecrets)));
                        }
                    }
                } else if (value.isTextual()) {
                    object.set(name, TextNode.valueOf(redactPipes(value.textValue(), excludeSecrets)));
                } else {
                    redactTransformKeys(value, excludeSecrets);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                if (array.get(i).isTextual()) array.set(i, TextNode.valueOf(redactPipes(array.get(i).textValue(), excludeSecrets)));
                else redactTransformKeys(array.get(i), excludeSecrets);
            }
        }
    }

    private static String redactPipes(String text, boolean excludeSecrets) {
        if (!text.contains("{{") || !text.toLowerCase(java.util.Locale.ROOT).contains("hmac")) return text;
        Matcher placeholder = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (placeholder.find()) {
            String[] segments = PIPE.split(placeholder.group(1), -1);
            for (int i = 1; i < segments.length; i++) {
                String segment = segments[i];
                String spec = segment.strip();
                int start = segment.indexOf(spec);
                segments[i] = segment.substring(0, start)
                        + keyless(ValueTransformService.safeSpecification(spec), excludeSecrets)
                        + segment.substring(start + spec.length());
            }
            placeholder.appendReplacement(out, Matcher.quoteReplacement("{{" + String.join("|", segments) + "}}"));
        }
        placeholder.appendTail(out);
        return out.toString();
    }

    private static String keyless(String specification, boolean excludeSecrets) {
        return excludeSecrets ? specification.replace("<redacted>", "") : specification;
    }

    private String removeReplacement(String value) {
        return Objects.requireNonNullElse(value, "").replace("<redacted>", "");
    }
}
