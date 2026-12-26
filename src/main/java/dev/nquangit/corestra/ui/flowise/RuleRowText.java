package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.ui.component.EnumLabels;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plain-text summaries of extract/inject rules for the one-line rule rows and their tooltips (no Swing). */
final class RuleRowText {
    /** One label/value line of the detail strip. */
    record Field(String label, String value) {
    }

    private RuleRowText() {
    }

    /** One-line sentence for a rule row, e.g. {@code token ← json $.token · trim}. */
    static String line(ExtractRule rule) {
        String variable = rule.targetVariableName().isBlank() ? "(no variable)" : rule.targetVariableName();
        String side = rule.sourceSide() == ExtractRule.SourceSide.REQUEST ? "request " : "";
        String source = switch (rule.extractorType()) {
            case HEADER -> side + "header " + rule.sourceSelector();
            case COOKIE -> side + "cookie " + rule.sourceSelector();
            case JSON_PATH -> side + "json " + rule.sourceSelector();
            case REGEX -> side + "/" + rule.sourceSelector() + "/" + switch (rule.regexSource()) {
                case BODY -> "";
                case HEADERS -> " in headers";
                case FULL_MESSAGE -> " in message";
            };
            case BODY_TEXT -> side + "body text";
            case BODY_RAW -> side + "body (raw)";
            case BODY_BASE64 -> side + "body (Base64)";
            case STATUS_CODE -> "status";
        };
        return oneLine(variable + " ← " + source + chain(rule.transformChain()));
    }

    /** One-line sentence for a rule row, e.g. {@code Header Authorization = Bearer {{token}}}. */
    static String line(InjectRule rule) {
        String text = switch (rule.target()) {
            case REQUEST_AWS_SIGV4 -> "AWS SigV4" + sigV4Scope(rule.staticValue());
            case REQUEST_REMOVE_HEADER -> "Remove header " + rule.targetSelector();
            case REQUEST_STRIP_IDENTITY -> "Remove auth material (Anonymous)";
            default -> title(rule);
        };
        String strategy = rule.target().usesWriteStrategy() && rule.writeStrategy() != InjectRule.WriteStrategy.OVERWRITE
                ? " · " + EnumLabels.label(rule.writeStrategy()) : "";
        return oneLine(text + chain(rule.transformChain()) + strategy);
    }

    /** Multi-line row tooltip: the rule name, then every field (replaces the old detail strip). */
    static String tooltip(ExtractRule rule) {
        return tooltipText(details(rule));
    }

    /** Multi-line row tooltip: the rule name, then every field (replaces the old detail strip). */
    static String tooltip(InjectRule rule) {
        return tooltipText(details(rule));
    }

    private static String tooltipText(List<Field> fields) {
        return String.join("\n", fields.stream().map(field -> field.label() + ": " + field.value()).toList());
    }

    private static String chain(List<String> transforms) {
        return transforms.isEmpty() ? "" : " · " + String.join(" → ", transforms);
    }

    /** " · service region" from a SigV4 block; never the keys. */
    private static String sigV4Scope(String config) {
        String service = "", region = "";
        for (String line : (config == null ? "" : config).split("\\R")) {
            String stripped = line.strip();
            if (stripped.startsWith("service=")) service = stripped.substring(8).strip();
            else if (stripped.startsWith("region=")) region = stripped.substring(7).strip();
        }
        String scope = (service + " " + region).strip();
        return scope.isEmpty() ? "" : " · " + scope;
    }

    /** A last-run value for a pill: one line, at most 24 characters. */
    static String clipValue(String value) {
        String flat = value.replaceAll("\\s*\\R\\s*", " ").strip();
        if (flat.isEmpty()) return "\"\"";
        return flat.length() > 24 ? flat.substring(0, 23) + "…" : flat;
    }

    /**
     * Variables {@code rule} reads that nothing before {@code step} produces: no default variable of the flow and no
     * enabled extractor of an earlier enabled step. Profile/run-scoped keys ({@code credentials.}, {@code auth.},
     * {@code data.}, …) come from the Run Context and are never reported; an earlier "Run flow" action may supply anything,
     * so nothing is reported after one.
     */
    static List<String> missingVariables(FlowDefinition flow, FlowStep step, InjectRule rule) {
        Set<String> keys = ValueGraph.reads(rule);
        if (keys.isEmpty()) return List.of();
        Set<String> available = new HashSet<>(flow.rules().defaultVariables().keySet());
        for (FlowStep earlier : FlowStepEffective.materialize(flow).steps()) {
            if (earlier.id().equals(step.id())) break;
            if (!earlier.enabled()) continue;
            earlier.extractRules().stream().filter(ExtractRule::enabled).forEach(extract -> available.add(extract.targetVariableName()));
            boolean triggers = earlier.conditionActionRules().stream().filter(StepConditionActionRule::enabled)
                    .flatMap(control -> control.actions().stream())
                    .anyMatch(action -> action.enabled() && action.type() == StepActionType.TRIGGER_FLOW);
            if (triggers) return List.of();
        }
        return keys.stream().filter(key -> !available.contains(key) && !external(key)).distinct().toList();
    }

    static boolean external(String key) {
        if (computed(key)) return true;
        for (String scope : List.of("credentials.", "auth.", "data.", "env.", "scenario.", "session.", "legacy."))
            if (key.startsWith(scope)) return true;
        return false;
    }

    /** Filled in at send time ({@code {{totp:…}}}, {@code {{runtime.uuid}}}): no step can set it. */
    static boolean computed(String key) {
        return key.contains(":") || key.startsWith("runtime.") || key.startsWith("pkce.") || key.startsWith("profile.");
    }

    /** Line 1: what the rule does, e.g. {@code token ← JSON $.token}. */
    static String title(ExtractRule rule) {
        String variable = rule.targetVariableName().isBlank() ? "(no variable)" : rule.targetVariableName();
        String selector = rule.extractorType().usesSourceSelector() ? " " + rule.sourceSelector() : "";
        return oneLine(variable + " ← " + shortType(rule.extractorType()) + selector);
    }

    /** Line 2: name · side · regex input · transforms. */
    static String subtitle(ExtractRule rule) {
        List<String> parts = new ArrayList<>();
        parts.add(rule.name());
        parts.add(EnumLabels.label(rule.sourceSide()));
        if (rule.extractorType() == ExtractRule.ExtractorType.REGEX) parts.add(regexInput(rule));
        if (!rule.transformChain().isEmpty()) parts.add(String.join(" → ", rule.transformChain()));
        return oneLine(join(parts));
    }

    /** Line 1: where the value goes, e.g. {@code Header Host = example.com}. */
    static String title(InjectRule rule) {
        InjectRule.Target target = rule.target();
        if (target == InjectRule.Target.REQUEST_AWS_SIGV4) return "AWS SigV4";
        if (target == InjectRule.Target.REQUEST_REMOVE_HEADER) return oneLine("Remove header " + rule.targetSelector());
        String selector = target.usesTargetSelector() ? " " + rule.targetSelector() : "";
        String arrow = target == InjectRule.Target.REQUEST_REGEX_REPLACEMENT
                || target == InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT ? " → " : " = ";
        return oneLine(shortTarget(target) + selector + arrow + shortValue(rule));
    }

    /** Line 2: name · value source · transforms · strategy (when not the default overwrite). */
    static String subtitle(InjectRule rule) {
        List<String> parts = new ArrayList<>();
        parts.add(rule.name());
        if (rule.target() != InjectRule.Target.REQUEST_AWS_SIGV4 && rule.target() != InjectRule.Target.REQUEST_REMOVE_HEADER)
            parts.add(EnumLabels.label(rule.valueSourceType()));
        if (!rule.transformChain().isEmpty()) parts.add(String.join(" → ", rule.transformChain()));
        if (rule.target().usesWriteStrategy() && rule.writeStrategy() != InjectRule.WriteStrategy.OVERWRITE)
            parts.add(EnumLabels.label(rule.writeStrategy()));
        return oneLine(join(parts));
    }

    /** Every field of an extract rule, untruncated. */
    static List<Field> details(ExtractRule rule) {
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Rule", rule.name() + (rule.enabled() ? "" : " (disabled)")));
        String from = EnumLabels.label(rule.sourceSide()) + " · " + EnumLabels.label(rule.extractorType());
        if (rule.extractorType() == ExtractRule.ExtractorType.REGEX) from += " · " + regexInput(rule);
        fields.add(new Field("From", from));
        if (rule.extractorType().usesSourceSelector()) fields.add(new Field("Selector", rule.sourceSelector()));
        fields.add(new Field("Transforms", transforms(rule.transformChain())));
        fields.add(new Field("Saves to", "{{" + rule.targetVariableName() + "}}"));
        return fields;
    }

    /** Every field of an inject rule, untruncated. */
    static List<Field> details(InjectRule rule) {
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Rule", rule.name() + (rule.enabled() ? "" : " (disabled)")));
        fields.add(new Field("Target", EnumLabels.label(rule.target())
                + (rule.target().usesTargetSelector() ? " " + rule.targetSelector() : "")));
        if (rule.target() == InjectRule.Target.REQUEST_AWS_SIGV4) {
            fields.add(new Field("Signing", AwsSigV4Form.displaySummary(rule.staticValue())));
        } else if (rule.target() != InjectRule.Target.REQUEST_REMOVE_HEADER) {
            fields.add(new Field("Value", EnumLabels.label(rule.valueSourceType()) + ": " + fullValue(rule)));
        }
        fields.add(new Field("Transforms", transforms(rule.transformChain())));
        if (rule.target().usesWriteStrategy()) fields.add(new Field("Strategy", EnumLabels.label(rule.writeStrategy())));
        return fields;
    }

    /** "Header Host" style label for an inject target with its selector (Flow settings note). */
    static String targetText(InjectRule rule) {
        return rule.target() == InjectRule.Target.REQUEST_AWS_SIGV4 ? "AWS SigV4"
                : shortTarget(rule.target()) + (rule.target().usesTargetSelector() ? " " + rule.targetSelector() : "");
    }

    private static String shortType(ExtractRule.ExtractorType type) {
        return switch (type) {
            case HEADER -> "Header";
            case COOKIE -> "Cookie";
            case JSON_PATH -> "JSON";
            case REGEX -> "Regex";
            case BODY_TEXT -> "Body text";
            case BODY_RAW -> "Body (raw)";
            case BODY_BASE64 -> "Body (Base64)";
            case STATUS_CODE -> "Status code";
        };
    }

    private static String shortTarget(InjectRule.Target target) {
        return switch (target) {
            case REQUEST_HEADER -> "Header";
            case REQUEST_COOKIE -> "Cookie";
            case REQUEST_QUERY_PARAMETER -> "Query";
            case REQUEST_FORM_FIELD -> "Form";
            case REQUEST_JSON_PATH -> "JSON";
            case REQUEST_REGEX_REPLACEMENT -> "Regex";
            case REQUEST_FULL_REGEX_REPLACEMENT -> "Full regex";
            case REQUEST_RAW_BODY_APPEND -> "Append body";
            case REQUEST_RAW_BODY_REPLACE -> "Body";
            case REQUEST_AWS_SIGV4 -> "AWS SigV4";
            case REQUEST_REMOVE_HEADER -> "Remove header";
            case REQUEST_STRIP_IDENTITY -> "Remove auth";
        };
    }

    private static String shortValue(InjectRule rule) {
        return switch (rule.valueSourceType()) {
            case VARIABLE -> "{{" + rule.valueSourceKey() + "}}";
            case INTERACTIVE -> "(ask when sending)";
            default -> rule.staticValue().isEmpty() ? "\"\"" : rule.staticValue();
        };
    }

    private static String fullValue(InjectRule rule) {
        return rule.valueSourceType() == InjectRule.ValueSourceType.INTERACTIVE ? "asked when the request is sent" : shortValue(rule);
    }

    private static String regexInput(ExtractRule rule) {
        return EnumLabels.label(rule.regexSource()) + " / group "
                + (rule.regexGroupIndex() == null ? "auto" : rule.regexGroupIndex());
    }

    private static String transforms(List<String> chain) {
        return chain.isEmpty() ? "none" : String.join(" → ", chain);
    }

    private static String join(List<String> parts) {
        return String.join(" · ", parts.stream().filter(part -> part != null && !part.isBlank()).toList());
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\R", " ⏎ ");
    }
}
