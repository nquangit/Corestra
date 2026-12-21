package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.control.*;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.http.json.JsonPathSelector;
import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import java.util.*;

/** Copies a flow and its explicit child-flow dependencies into independent, editable manual drafts. */
public final class ManualFlowImporter {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final InjectionService injections = new InjectionService();
    /** A completely prepared import; callers persist its drafts together after successful conversion. */
    public record Result(List<FlowDefinition> flows, List<String> notices, List<String> inlined) {
        /** Without the list of inlined STATIC rules. */
        public Result(List<FlowDefinition> flows, List<String> notices) { this(flows, notices, List.of()); }
        /** Freezes a prepared batch. */
        public Result { flows = List.copyOf(flows); notices = List.copyOf(notices); }
    }

    /** Clones dependencies, remaps identity/references, and converts safe injections into inline placeholders. */
    public Result copy(FlowDefinition root, List<FlowDefinition> catalog) {
        return copyAll(List.of(root), catalog);
    }

    /**
     * Copies several roots with ONE id map, so a child flow triggered by several roots is copied once and every
     * trigger points at that copy (the 64-flow cap counts the whole batch). Result order: the roots in the given
     * order, then dependency-only flows.
     */
    public Result copyAll(List<FlowDefinition> roots, List<FlowDefinition> catalog) {
        Map<String, FlowDefinition> source = new LinkedHashMap<>(); catalog.forEach(f -> source.put(f.id(), f)); roots.forEach(r -> source.put(r.id(), r));
        Map<String, String> ids = new LinkedHashMap<>(); roots.forEach(root -> collect(root, source, ids));
        List<String> order = new ArrayList<>(roots.stream().map(FlowDefinition::id).distinct().toList());
        ids.keySet().stream().filter(id -> !order.contains(id)).forEach(order::add);
        List<String> notices = new ArrayList<>(), inlined = new ArrayList<>(); List<FlowDefinition> drafts = new ArrayList<>();
        for (String oldId : order) {
            FlowDefinition flow = source.get(oldId);
            Map<String, String> defaults = new LinkedHashMap<>(flow.rules() == null ? Map.of() : flow.rules().defaultVariables());
            Map<String, String> stepIds = new HashMap<>(); flow.steps().forEach(s -> stepIds.put(s.id(), UUID.randomUUID().toString()));
            List<FlowStep> steps = new ArrayList<>();
            for (FlowStep step : flow.steps()) {
                var converted = convert(step, notices, inlined, defaults);
                var actions = step.conditionActionRules().stream().map(rule -> new StepConditionActionRule(rule.id(), rule.name(), rule.enabled(),
                        rule.matchPolicy(), rule.conditions(), rule.actions().stream().map(a -> {
                            Map<String, String> params = new LinkedHashMap<>(a.parameters());
                            if (a.type() == StepActionType.TRIGGER_FLOW && ids.containsKey(params.get("flowId"))) params.put("flowId", ids.get(params.get("flowId")));
                            return new StepAction(a.id(), a.name(), a.enabled(), a.type(), params);
                        }).toList())).toList();
                var preconditions = step.preconditions().stream().map(p -> new FlowStep.StepPrecondition(p.preconditionType(),
                        p.preconditionType() == FlowStep.PreconditionType.STEP_COMPLETED ? stepIds.get(p.subjectKey()) : p.subjectKey(), p.description())).toList();
                steps.add(new FlowStep(stepIds.get(step.id()), step.name(), step.enabled(), step.notes(), converted.requestTemplate(),
                        step.extractRules(), converted.injectRules(), preconditions, step.errorStrategy(), null, StepTriggerRule.disabled(),
                        step.includeInAggregation(), actions, step.sendModeOverride()).withOrganizerLog(step.organizerLog()));
            }
            drafts.add(new FlowDefinition(ids.get(oldId), flow.name() + " (manual)", flow.description(), true, steps,
                    (flow.rules() == null ? FlowRuleSet.empty() : flow.rules()).withTargetRules(List.of()).withDefaultVariables(defaults),
                    AggregationPlan.disabled(), FlowTriggerConfig.none()));
        }
        return new Result(drafts, notices, inlined);
    }

    private void collect(FlowDefinition flow, Map<String, FlowDefinition> source, Map<String, String> ids) {
        if (ids.containsKey(flow.id())) return;
        if (ids.size() >= 64) throw new IllegalArgumentException("Manual copy exceeds 64 dependent flows");
        ids.put(flow.id(), UUID.randomUUID().toString());
        flow.steps().stream().flatMap(s -> s.conditionActionRules().stream()).filter(StepConditionActionRule::enabled)
                .flatMap(r -> r.actions().stream()).filter(a -> a.enabled() && a.type() == StepActionType.TRIGGER_FLOW).forEach(a -> {
                    String target = a.parameters().getOrDefault("flowId", "");
                    FlowDefinition dependency = source.get(target);
                    if (dependency == null) throw new IllegalArgumentException("Cannot copy missing child flow: " + target);
                    collect(dependency, source, ids);
                });
    }

    /** Turns inject rules changed between {@code before} and {@code after} into visible {{placeholders}}, like copy does. */
    public FlowDefinition inlineChangedInjectRules(FlowDefinition before, FlowDefinition after) {
        Map<String, FlowStep> old = new HashMap<>(); before.steps().forEach(s -> old.put(s.id(), s));
        List<String> ignored = new ArrayList<>();
        FlowRuleSet baseRules = after.rules() == null ? FlowRuleSet.empty() : after.rules();
        Map<String, String> defaults = new LinkedHashMap<>(baseRules.defaultVariables());
        List<FlowStep> steps = after.steps().stream().map(s -> old.containsKey(s.id()) && old.get(s.id()).injectRules().equals(s.injectRules())
                ? s : convert(s, ignored, new ArrayList<>(), defaults)).toList();
        FlowRuleSet rules = after.rules();
        if (!defaults.equals(baseRules.defaultVariables())) rules = baseRules.withDefaultVariables(defaults);
        return new FlowDefinition(after.id(), after.name(), after.description(), after.enabled(), steps, rules, after.aggregation(), after.triggerConfig());
    }

    private FlowStep convert(FlowStep step, List<String> notices, List<String> inlined, Map<String, String> defaultVariables) {
        StoredRequestTemplate t = step.requestTemplate();
        var mutable = new InjectionService.MutableHttpRequest(t.method() + " " + t.pathAndQuery() + " HTTP/1.1", t.headerLines(), t.body());
        Map<String, String> markers = new LinkedHashMap<>(); List<InjectRule> remaining = new ArrayList<>(); boolean keepRest = false;
        for (InjectRule rule : step.injectRules()) {
            if (!rule.enabled()) { remaining.add(rule); continue; }
            try {
                if (keepRest || rule.valueSourceType() == InjectRule.ValueSourceType.INTERACTIVE
                        || rule.target() == InjectRule.Target.REQUEST_REGEX_REPLACEMENT
                        || rule.target() == InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT
                        || rule.target() == InjectRule.Target.REQUEST_AWS_SIGV4) throw new IllegalArgumentException();
                String expression;
                List<String> encoding = switch (rule.target()) {
                    case REQUEST_QUERY_PARAMETER, REQUEST_FORM_FIELD -> List.of("urlEncode");
                    case REQUEST_JSON_PATH -> JsonCast.of(rule.transformChain()).isPresent() ? List.of()
                            : List.of(jsonEncoding(mutable.body(), rule.targetSelector()));
                    default -> List.of();
                };
                boolean sendTimeStatic = rule.valueSourceType() == InjectRule.ValueSourceType.STATIC
                        && ValueTransformService.sendTimeOnlyError(rule.transformChain()).isPresent();
                if (rule.valueSourceType() == InjectRule.ValueSourceType.STATIC && !sendTimeStatic
                        && hasPlaceholders(rule.transformChain(), new HashSet<>()))
                    throw new IllegalArgumentException(); // transform arguments resolve per send: keep the rule in Rules
                if (rule.valueSourceType() == InjectRule.ValueSourceType.VARIABLE || sendTimeStatic) {
                    String key = rule.valueSourceKey();
                    if (sendTimeStatic) {
                        if (rule.transformChain().stream().anyMatch(s -> s != null && (s.contains("|") || s.contains("{") || s.contains("}"))))
                            throw new IllegalArgumentException();
                        key = staticVariableKey(rule, defaultVariables);
                    }
                    if (key.chars().anyMatch(c -> Character.isWhitespace(c) || c == '|' || c == '{' || c == '}')) throw new IllegalArgumentException();
                    var chain = new ArrayList<>(rule.transformChain()); chain.addAll(encoding);
                    if (chain.stream().anyMatch(s -> s.contains("|") || s.contains("{{") || s.contains("}}"))) throw new IllegalArgumentException();
                    if (sendTimeStatic) {
                        defaultVariables.put(key, Objects.requireNonNullElse(rule.staticValue(), ""));
                        inlined.add(step.name() + ": static injection '" + rule.name() + "' now reads Flow settings default variable '"
                                + key + "' (its transforms run at each send)");
                    }
                    expression = "{{" + key + (chain.isEmpty() ? "" : "|" + String.join("|", chain)) + "}}";
                } else if (rule.valueSourceType() == InjectRule.ValueSourceType.TEMPLATE && rule.transformChain().isEmpty() && encoding.isEmpty()) {
                    if (dev.nquangit.corestra.flow.rule.InjectValueTemplate.variableKeys(rule.staticValue()).stream().anyMatch(k -> k.contains("|"))) throw new IllegalArgumentException();
                    expression = rule.staticValue();
                } else if (rule.valueSourceType() == InjectRule.ValueSourceType.STATIC) {
                    var result = injections.applyRequired(List.of(rule), Map.of(), mutable);
                    mutable = new InjectionService.MutableHttpRequest(result.requestLine(), result.headers(), result.body());
                    inlined.add(step.name() + ": static injection '" + rule.name() + "' was written into the request");
                    continue;
                } else throw new IllegalArgumentException();
                String marker = "CORESTRAMANUAL" + UUID.randomUUID().toString().replace("-", "");
                InjectRule placeholder = new InjectRule(rule.id(), rule.name(), true, rule.target(), rule.targetSelector(),
                        InjectRule.ValueSourceType.STATIC, "", marker, rule.writeStrategy(), List.of());
                RequestMutationResult result = injections.applyRequired(List.of(placeholder), Map.of(), mutable);
                markers.put(marker, expression);
                mutable = new InjectionService.MutableHttpRequest(result.requestLine(), result.headers(), result.body());
            } catch (IllegalArgumentException e) {
                keepRest = true; remaining.add(rule); notices.add(step.name() + ": retained injection '" + rule.name() + "' in Rules (applied after inline templates).");
            }
        }
        String line = replaceMarkers(mutable.requestLine(), markers);
        String path = line.substring(line.indexOf(' ') + 1, line.lastIndexOf(' '));
        var request = new StoredRequestTemplate(t.method(), t.scheme(), t.host(), t.port(), path,
                mutable.headers().stream().filter(h -> !h.regionMatches(true, 0, "Content-Length:", 0, 15)).map(h -> replaceMarkers(h, markers)).toList(),
                replaceMarkers(mutable.body(), markers));
        return step.withRequestTemplate(request).withInjectRules(remaining);
    }


    /** True when a chain, or a transform group it runs, has {{…}} arguments (resolved per send, so never inlined). */
    private static boolean hasPlaceholders(List<String> chain, Set<String> seenGroups) {
        for (String spec : chain) {
            if (spec == null) continue;
            if (spec.contains("{{") || spec.contains("}}")) return true;
            String stripped = spec.strip();
            if (!dev.nquangit.corestra.http.transform.TransformGroups.isReference(stripped)) continue;
            String name = dev.nquangit.corestra.http.transform.TransformGroups.referenceName(stripped);
            if (!seenGroups.add(name.toLowerCase(Locale.ROOT))) continue;
            var group = dev.nquangit.corestra.http.transform.TransformGroups.find(name);
            if (group.isPresent() && hasPlaceholders(group.get().transforms(), seenGroups)) return true;
        }
        return false;
    }

    /** A readable flow default-variable key for a static rule whose chain runs at send time; suffixed on collision. */
    private static String staticVariableKey(InjectRule rule, Map<String, String> defaults) {
        String name = Objects.requireNonNullElse(rule.name(), "").strip().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_.-]+", "_").replaceAll("^_+|_+$", "");
        String base = "static." + (name.isEmpty() ? "rule" : name);
        String key = base;
        for (int suffix = 2; defaults.containsKey(key); suffix++) key = base + "_" + suffix;
        return key;
    }

    /** The cast keeping the JSON type of the field the rule writes (number, bool, json); strings get jsonEscape. */
    static String jsonEncoding(String body, String path) {
        try {
            List<JsonNode> nodes = JsonPathSelector.select(JSON.readTree(body), path);
            JsonNode node = nodes.isEmpty() ? null : nodes.getFirst();
            if (node == null) return "jsonEscape";
            return node.isNumber() ? "number" : node.isBoolean() ? "bool" : node.isContainerNode() ? "json" : "jsonEscape";
        } catch (Exception notJson) {
            return "jsonEscape";
        }
    }

    private String replaceMarkers(String value, Map<String, String> markers) {
        String text = ManualRequestTemplate.literal(value);
        for (var entry : markers.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }
}
