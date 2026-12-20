package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which rule fields each type really reads; tables grey the others. */
class RuleFieldUsageTest {
    @Test
    void conditionSourcesUsingASelectorAreTheNamedLookups() {
        Set<StepConditionSource> expected = EnumSet.of(
                StepConditionSource.RESPONSE_HEADER, StepConditionSource.RESPONSE_JSON_PATH,
                StepConditionSource.RESPONSE_FORM_FIELD, StepConditionSource.REQUEST_HEADER,
                StepConditionSource.REQUEST_JSON_PATH, StepConditionSource.REQUEST_FORM_FIELD,
                StepConditionSource.VARIABLE);
        for (StepConditionSource source : StepConditionSource.values()) {
            assertEquals(expected.contains(source), source.usesSelector(), source.name());
        }
    }

    @Test
    void existenceOperatorsNeedNoValueAndNumericOperatorsAreFlagged() {
        for (StepConditionOperator operator : StepConditionOperator.values()) {
            boolean existence = operator == StepConditionOperator.EXISTS || operator == StepConditionOperator.NOT_EXISTS;
            assertEquals(!existence, operator.needsValue(), operator.name());
            assertEquals(operator.name().startsWith("NUMERIC_"), operator.isNumeric(), operator.name());
        }
    }

    @Test
    void extractorsUsingASelectorMatchTheRuleValidation() {
        Set<ExtractRule.ExtractorType> expected = EnumSet.of(ExtractRule.ExtractorType.HEADER,
                ExtractRule.ExtractorType.COOKIE, ExtractRule.ExtractorType.JSON_PATH, ExtractRule.ExtractorType.REGEX);
        for (ExtractRule.ExtractorType type : ExtractRule.ExtractorType.values()) {
            assertEquals(expected.contains(type), type.usesSourceSelector(), type.name());
        }
    }

    @Test
    void rawBodyTargetsIgnoreSelectorAndOnlyNamedTargetsUseWriteStrategy() {
        Set<InjectRule.Target> named = EnumSet.of(InjectRule.Target.REQUEST_HEADER, InjectRule.Target.REQUEST_COOKIE,
                InjectRule.Target.REQUEST_QUERY_PARAMETER, InjectRule.Target.REQUEST_FORM_FIELD,
                InjectRule.Target.REQUEST_JSON_PATH);
        for (InjectRule.Target target : InjectRule.Target.values()) {
            boolean rawBody = target == InjectRule.Target.REQUEST_RAW_BODY_APPEND
                    || target == InjectRule.Target.REQUEST_RAW_BODY_REPLACE
                    || target == InjectRule.Target.REQUEST_AWS_SIGV4
                    || target == InjectRule.Target.REQUEST_STRIP_IDENTITY;
            assertEquals(!rawBody, target.usesTargetSelector(), target.name());
            assertEquals(named.contains(target), target.usesWriteStrategy(), target.name());
        }
    }
}
