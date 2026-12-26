package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.variable.VariableScope;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Access Testing stepper: step order, and the badge/meta line each step shows. Pure; no Swing. */
final class AccessSteps {
    private AccessSteps() {
    }

    enum Step {
        DATA("Data Profiles", true), TEMPLATES("Templates", true), FLOW_TARGETS("Flow Targets", true),
        EVALUATION("Evaluation", true), MATRIX("Matrix", false), RESULTS("Results", false), GUIDE("Guide", false);

        final String title;
        /** Configuration steps are locked while a plan runs. */
        final boolean config;

        Step(String title, boolean config) {
            this.title = title;
            this.config = config;
        }
    }

    /** Workspace numbers the meta lines are built from. */
    record Counts(int dataProfiles, int templates, int disabledTemplates, int unresolvedTemplates, int flowTargets,
                  int evaluationProfiles, int matrixRows, int enabledRows, int results, int suspicious, int errors) {
    }

    /** {@code badge} is "✓" (has content, not "passed"), "!" (look at it), the step number or "?"; {@code bad} = amber. */
    record Meta(String badge, String text, boolean bad) {
    }

    static Meta meta(Step step, Counts counts) {
        int number = step.ordinal() + 1;
        return switch (step) {
            case DATA -> counted(number, counts.dataProfiles(), plural(counts.dataProfiles(), "profile"), "none yet");
            case TEMPLATES -> counts.templates() == 0 ? new Meta(String.valueOf(number), "none yet", false)
                    : counts.unresolvedTemplates() > 0
                    ? new Meta("!", counts.templates() + " · " + counts.unresolvedTemplates() + " unresolved", true)
                    : new Meta("✓", counts.templates() + (counts.disabledTemplates() > 0
                    ? " · " + counts.disabledTemplates() + " disabled" : ""), false);
            case FLOW_TARGETS -> counted(number, counts.flowTargets(), String.valueOf(counts.flowTargets()), "optional");
            case EVALUATION -> counted(number, counts.evaluationProfiles(),
                    plural(counts.evaluationProfiles(), "profile"), "optional");
            case MATRIX -> counted(number, counts.matrixRows(), plural(counts.matrixRows(), "row")
                    + (counts.enabledRows() < counts.matrixRows() ? " · " + counts.enabledRows() + " enabled" : ""), "no rows yet");
            case RESULTS -> counts.results() == 0 ? new Meta(String.valueOf(number), "no runs yet", false)
                    : counts.suspicious() > 0 ? new Meta("!", counts.results() + " · " + counts.suspicious() + " suspicious", true)
                    : new Meta("✓", counts.results() + (counts.errors() > 0 ? " · " + counts.errors() + " error" : ""), false);
            case GUIDE -> new Meta("?", "setup checklist", false);
        };
    }

    private static Meta counted(int number, int count, String text, String empty) {
        return count == 0 ? new Meta(String.valueOf(number), empty, false) : new Meta("✓", text, false);
    }

    private static String plural(int count, String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    /** Counts from the workspace; templates are "unresolved" when a {{data.*}} key is in no Data Profile. */
    static Counts counts(List<DataProfile> dataProfiles, List<AccessRequestTemplate> templates, int flowTargets,
                         int evaluationProfiles, List<AccessTestCase> rows, List<AccessTestResult> results) {
        Set<String> dataKeys = new HashSet<>();
        for (DataProfile profile : dataProfiles) {
            for (String key : profile.values().keySet()) dataKeys.add(bare(key));
        }
        int unresolved = 0;
        int disabled = 0;
        for (AccessRequestTemplate template : templates) {
            if (!template.enabled()) disabled++;
            for (ScopedVariableRef ref : template.placeholders()) {
                if (ref.scope() == VariableScope.DATA && !dataKeys.contains(bare(ref.key()))) {
                    unresolved++;
                    break;
                }
            }
        }
        int enabledRows = (int) rows.stream().filter(AccessTestCase::enabled).count();
        int suspicious = (int) results.stream().filter(result -> result.verdict() == Verdict.SUSPICIOUS).count();
        int errors = (int) results.stream().filter(result -> result.verdict() == Verdict.ERROR).count();
        return new Counts(dataProfiles.size(), templates.size(), disabled, unresolved, flowTargets, evaluationProfiles,
                rows.size(), enabledRows, results.size(), suspicious, errors);
    }

    private static String bare(String key) {
        String value = key == null ? "" : key.strip();
        return value.startsWith("data.") ? value.substring(5) : value;
    }
}
