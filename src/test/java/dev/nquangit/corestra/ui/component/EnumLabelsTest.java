package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.access.flow.AccessTargetType;
import dev.nquangit.corestra.access.flow.FlowTargetRunMode;
import dev.nquangit.corestra.access.importer.ImportFormat;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.MatrixGenerationStrategy;
import dev.nquangit.corestra.access.matrix.ScenarioPolicy;
import dev.nquangit.corestra.access.matrix.SetupAuthBinding;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.postcheck.PostCheckAuthBinding;
import dev.nquangit.corestra.access.race.RaceAuthMode;
import dev.nquangit.corestra.access.race.RaceScenarioMode;
import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.access.teardown.TeardownAuthBinding;
import dev.nquangit.corestra.access.teardown.TeardownMode;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.ConditionValueSource;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.retry.RetryConditionSource;
import dev.nquangit.corestra.http.retry.RetryRule;
import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionScopeMode;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EnumLabelsTest {
    /** Constants whose label is the name by nature. */
    private static final Set<String> SAME = Set.of("OK");

    @Test
    void everyCoveredConstantHasAPlainLabel() {
        List<Class<? extends Enum<?>>> covered = List.of(InjectRule.Target.class, InjectRule.ValueSourceType.class,
                InjectRule.WriteStrategy.class, ExtractRule.ExtractorType.class, ExtractRule.SourceSide.class,
                ExtractRule.RegexSource.class, ConditionMatchPolicy.class, ConditionValueSource.class,
                StepConditionSource.class, StepConditionOperator.class, StepActionType.class,
                AuthFallbackPolicy.class, AuthRetryPolicy.class, AuthInjectionMode.class, AuthInjectionLocation.class,
                AuthRuleScope.class, AuthRuleType.class, SessionCriterionType.class, SessionScopeMode.class,
                RetryConditionSource.class, RetryRule.Action.class, RetryRule.Highlight.class,
                ExpectedResult.class, MatrixGenerationStrategy.class, SetupMode.class, SetupAuthBinding.class,
                ScenarioPolicy.class, TeardownMode.class, TeardownAuthBinding.class, PostCheckAuthBinding.class,
                RaceScenarioMode.class, RaceAuthMode.class, AccessTargetType.class, FlowTargetRunMode.class,
                OperationType.class, ImportFormat.class, ExportMode.class, AggregationPlan.Mode.class,
                WatchObservation.Source.class, WatchObservation.ValueType.class, WatchExpectation.Type.class,
                WatchResult.Status.class, WatchResult.Verdict.class);
        for (Class<? extends Enum<?>> type : covered) {
            for (Enum<?> constant : type.getEnumConstants()) {
                String label = EnumLabels.label(constant);
                assertFalse(label.isBlank(), constant.toString());
                if (!SAME.contains(constant.name())) {
                    assertNotEquals(constant.name(), label, type.getSimpleName() + "." + constant.name());
                }
            }
        }
    }

    @Test
    void labelsAreShortAndKeepAcronyms() {
        assertEquals("Full regex replace (request line + headers + body)",
                EnumLabels.label(InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT));
        assertEquals("JSON path", EnumLabels.label(ExtractRule.ExtractorType.JSON_PATH));
        assertEquals("Break flow", EnumLabels.label(StepActionType.BREAK_FLOW));
        assertEquals("Response JSON path", EnumLabels.label(StepConditionSource.RESPONSE_JSON_PATH));
        assertEquals("OpenAPI JSON", EnumLabels.label(ImportFormat.OPENAPI_JSON));
        assertEquals("", EnumLabels.label(null));
        assertEquals("text", EnumLabels.label("text"));
    }

    @Test
    void enumsWithTheirOwnTextKeepIt() {
        ExtractRule.JsonResultMode mode = ExtractRule.JsonResultMode.values()[0];
        assertEquals(mode.toString(), EnumLabels.label(mode));
    }

    @Test
    void comboStillHoldsTheEnumValues() {
        var combo = EnumLabels.combo(ExpectedResult.values());
        assertEquals(ExpectedResult.values().length, combo.getItemCount());
        assertSame(ExpectedResult.ALLOW, combo.getItemAt(0));
    }
}
