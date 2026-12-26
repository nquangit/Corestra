package dev.nquangit.corestra.intel.flow;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.intel.SuggestionConfidence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs value correlation over several steps of a flow at once and applies the result.
 *
 * <p>{@link #analyze} walks the target steps in flow order; each step is analysed against the flow
 * with the earlier steps' clean suggestions already applied, so one value gets one extractor that
 * later steps reuse. Low-confidence matches are left out. Suggestions that would replace an
 * existing inject rule, duplicate an existing extractor or shadow an existing variable name are
 * reported as conflicts and only applied when the caller asks for it.</p>
 */
public final class FlowRuleAutoApplier {
    private static final Pattern NUMBERED = Pattern.compile("(.+?)(\\d+)");

    private final ValueCorrelationService correlation = new ValueCorrelationService();
    private final CorrelationApplier applier = new CorrelationApplier();

    /**
     * Analyses the given steps.
     *
     * @param flow flow to analyse
     * @param targetStepIds steps that should receive inject rules; null or empty means every step
     * @return plan of suggestions in flow order
     */
    public Plan analyze(FlowDefinition flow, Collection<String> targetStepIds) {
        Objects.requireNonNull(flow, "flow");
        Set<String> wanted = targetStepIds == null || targetStepIds.isEmpty() ? null : new HashSet<>(targetStepIds);
        FlowDefinition working = flow;
        List<Item> items = new ArrayList<>();
        int lowConfidence = 0;
        for (FlowStep original : flow.steps()) {
            if (wanted != null && !wanted.contains(original.id())) {
                continue;
            }
            FlowStep step = find(working, original.id());
            // Analyse as if the step had no inject rules, so occupied slots surface as conflicts.
            FlowStep bare = step.withInjectRules(List.of());
            Set<String> variables = variables(working);
            List<CorrelationSuggestion> clean = new ArrayList<>();
            for (CorrelationSuggestion suggestion : correlation.suggest(replace(working, bare), bare)) {
                if (suggestion.confidence() == SuggestionConfidence.LOW) {
                    lowConfidence++;
                    continue;
                }
                InjectRule occupant = occupant(step, suggestion.injectRule());
                if (occupant != null && sameValue(occupant, suggestion.injectRule())) {
                    continue; // already wired exactly like this
                }
                String conflict = conflict(working, occupant, suggestion, variables);
                items.add(new Item(step.id(), suggestion, conflict));
                if (conflict == null) {
                    clean.add(suggestion);
                }
            }
            working = applier.apply(working, step.id(), clean);
        }
        return new Plan(List.copyOf(items), lowConfidence);
    }

    /**
     * Applies a plan to the flow it was computed from.
     *
     * @param flow flow to update (normally the analysed flow)
     * @param plan analysis result
     * @param includeConflicts true to also apply conflicting items, replacing inject rules in their slot
     * @return updated flow and counts
     */
    public Result apply(FlowDefinition flow, Plan plan, boolean includeConflicts) {
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(plan, "plan");
        Map<String, List<Item>> byTarget = new LinkedHashMap<>();
        plan.items().forEach(item -> byTarget.computeIfAbsent(item.targetStepId(), ignored -> new ArrayList<>()).add(item));
        FlowDefinition current = flow;
        int extractors = 0;
        int injects = 0;
        int skipped = 0;
        for (Map.Entry<String, List<Item>> group : byTarget.entrySet()) {
            FlowStep target = find(current, group.getKey());
            if (target == null) {
                skipped += group.getValue().size();
                continue;
            }
            List<InjectRule> keptInjects = new ArrayList<>(target.injectRules());
            List<CorrelationSuggestion> chosen = new ArrayList<>();
            Set<String> chosenVariables = new HashSet<>();
            for (Item item : group.getValue()) {
                CorrelationSuggestion suggestion = item.suggestion();
                if ((item.conflicting() && !includeConflicts) || find(current, suggestion.producerStepId()) == null) {
                    skipped++;
                    continue;
                }
                ExtractRule extractor = suggestion.newExtractRule();
                if (extractor == null && producer(current, suggestion.variableName()) == null) {
                    skipped++; // reused variable whose extractor was skipped or removed since analysis
                    continue;
                }
                if (extractor != null && !chosenVariables.contains(key(extractor))) {
                    ExtractRule producing = producer(current, extractor.targetVariableName());
                    if (producing != null && sameExtractor(producing, extractor)) {
                        suggestion = reuse(suggestion); // an earlier group already added this extractor
                    } else if (producing != null) {
                        skipped++;
                        continue;
                    }
                }
                String slot = slot(suggestion.injectRule());
                boolean occupied = keptInjects.stream().anyMatch(rule -> slot(rule).equals(slot));
                if (occupied && !includeConflicts) {
                    skipped++;
                    continue;
                }
                keptInjects.removeIf(rule -> slot(rule).equals(slot));
                if (suggestion.newExtractRule() != null) {
                    chosenVariables.add(key(suggestion.newExtractRule()));
                }
                chosen.add(suggestion);
            }
            if (chosen.isEmpty()) {
                continue;
            }
            int before = extractorCount(current);
            current = applier.apply(replace(current, target.withInjectRules(keptInjects)), target.id(), chosen);
            extractors += extractorCount(current) - before;
            injects += chosen.size();
        }
        return new Result(current, extractors, injects, skipped);
    }

    // ------------------------------------------------------------------ conflicts

    private static String conflict(FlowDefinition flow, InjectRule occupant, CorrelationSuggestion suggestion,
                                   Set<String> variables) {
        if (occupant != null) {
            return "replaces inject rule '" + occupant.name() + "'";
        }
        ExtractRule extractor = suggestion.newExtractRule();
        if (extractor == null) {
            return null;
        }
        FlowStep producer = find(flow, suggestion.producerStepId());
        if (producer != null) {
            for (ExtractRule existing : producer.extractRules()) {
                if (sameExtractor(existing, extractor)) {
                    return "duplicates extractor '" + existing.name() + "' ({{" + existing.targetVariableName() + "}})";
                }
            }
        }
        // shortcut: a renamed variable is recognised by its numeric suffix; a field really called
        // "token2" next to an existing {{token}} is also listed, which only costs one review line.
        Matcher numbered = NUMBERED.matcher(extractor.targetVariableName());
        if (numbered.matches() && variables.contains(numbered.group(1).toLowerCase(Locale.ROOT))
                && !rereadsField(flow, suggestion, numbered.group(1))) {
            return "{{" + numbered.group(1) + "}} is already extracted; the new extractor would use {{"
                    + extractor.targetVariableName() + "}}";
        }
        return null;
    }

    /**
     * The next page's copy of a form field ({@code __VIEWSTATE2} after {@code __VIEWSTATE}), or the same cookie issued
     * again: each response has its own value. Both follow the capture, so a fresh token never goes with a stale cookie.
     */
    private static boolean rereadsField(FlowDefinition flow, CorrelationSuggestion suggestion, String variable) {
        ExtractRule next = suggestion.newExtractRule();
        return next.sourceSide() == ExtractRule.SourceSide.RESPONSE && flow.steps().stream()
                .filter(step -> !step.id().equals(suggestion.producerStepId()))
                .flatMap(step -> step.extractRules().stream())
                .anyMatch(rule -> key(rule).equals(variable.toLowerCase(Locale.ROOT)) && (readsPage(next) && readsPage(rule)
                        || next.extractorType() == ExtractRule.ExtractorType.COOKIE && rule.extractorType() == next.extractorType()
                        && rule.sourceSelector().equals(next.sourceSelector())));
    }

    private static boolean readsPage(ExtractRule rule) {
        return rule.extractorType() == ExtractRule.ExtractorType.REGEX
                && rule.sourceSide() == ExtractRule.SourceSide.RESPONSE;
    }

    private static InjectRule occupant(FlowStep step, InjectRule rule) {
        String slot = slot(rule);
        return step.injectRules().stream().filter(existing -> slot(existing).equals(slot)).findFirst().orElse(null);
    }

    private static boolean sameValue(InjectRule left, InjectRule right) {
        return left.valueSourceType() == right.valueSourceType()
                && Objects.equals(left.valueSourceKey(), right.valueSourceKey())
                && Objects.equals(left.staticValue(), right.staticValue());
    }

    private static boolean sameExtractor(ExtractRule left, ExtractRule right) {
        return left.sourceSide() == right.sourceSide()
                && left.extractorType() == right.extractorType()
                && Objects.equals(left.sourceSelector(), right.sourceSelector())
                // A cookie read raw and read URL-decoded are two values.
                && (right.transformChain().isEmpty()
                ? left.extractorType() != ExtractRule.ExtractorType.COOKIE || !left.transformChain().equals(List.of("urldecode"))
                : left.transformChain().equals(right.transformChain()))
                && (left.extractorType() != ExtractRule.ExtractorType.REGEX
                || (left.regexSource() == right.regexSource()
                && Objects.equals(left.regexGroupIndex(), right.regexGroupIndex())));
    }

    // ------------------------------------------------------------------ helpers

    private static CorrelationSuggestion reuse(CorrelationSuggestion suggestion) {
        return new CorrelationSuggestion(suggestion.producerStepId(), suggestion.producerStepName(),
                suggestion.variableName(), null, suggestion.injectRule(), suggestion.location(),
                suggestion.valuePreview(), suggestion.confidence(), suggestion.reason());
    }

    private static ExtractRule producer(FlowDefinition flow, String variable) {
        String wanted = variable.toLowerCase(Locale.ROOT);
        for (FlowStep step : flow.steps()) {
            for (ExtractRule rule : step.extractRules()) {
                if (key(rule).equals(wanted)) {
                    return rule;
                }
            }
        }
        return null;
    }

    private static String key(ExtractRule rule) {
        return rule.targetVariableName().toLowerCase(Locale.ROOT);
    }

    private static Set<String> variables(FlowDefinition flow) {
        Set<String> names = new HashSet<>();
        flow.steps().forEach(step -> step.extractRules().forEach(rule -> names.add(key(rule))));
        return names;
    }

    private static int extractorCount(FlowDefinition flow) {
        return flow.steps().stream().mapToInt(step -> step.extractRules().size()).sum();
    }

    static String slot(InjectRule rule) {
        String selector = rule.target() == InjectRule.Target.REQUEST_HEADER
                ? rule.targetSelector().toLowerCase(Locale.ROOT)
                : rule.targetSelector();
        return rule.target() + "\u0000" + selector;
    }

    private static FlowStep find(FlowDefinition flow, String stepId) {
        return flow.steps().stream().filter(step -> step.id().equals(stepId)).findFirst().orElse(null);
    }

    private static FlowDefinition replace(FlowDefinition flow, FlowStep updated) {
        List<FlowStep> steps = new ArrayList<>(flow.steps());
        steps.replaceAll(step -> step.id().equals(updated.id()) ? updated : step);
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), steps,
                flow.rules(), flow.aggregation(), flow.triggerConfig());
    }

    // ------------------------------------------------------------------ records

    /**
     * One suggestion for one target step.
     *
     * @param targetStepId step receiving the inject rule
     * @param suggestion the correlation
     * @param conflict human-readable conflict with existing rules (no ids), or null when clean
     */
    public record Item(String targetStepId, CorrelationSuggestion suggestion, String conflict) {
        /** @return true when applying this item touches or shadows an existing rule */
        public boolean conflicting() {
            return conflict != null;
        }
    }

    /**
     * Analysis result.
     *
     * @param items suggestions in flow order
     * @param lowConfidence low-confidence matches left out
     */
    public record Plan(List<Item> items, int lowConfidence) {
        /** @return items that conflict with existing rules */
        public List<Item> conflicts() {
            return items.stream().filter(Item::conflicting).toList();
        }

        /** @return true when nothing can be applied */
        public boolean isEmpty() {
            return items.isEmpty();
        }
    }

    /**
     * Apply result.
     *
     * @param flow updated flow
     * @param extractRules extractors added
     * @param injectRules inject rules added
     * @param skipped items not applied (conflicts left out, or the flow changed under them)
     */
    public record Result(FlowDefinition flow, int extractRules, int injectRules, int skipped) {
    }
}
