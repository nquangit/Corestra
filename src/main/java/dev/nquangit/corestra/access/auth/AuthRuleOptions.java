package dev.nquangit.corestra.access.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.flow.control.StepConditionOperator;

import java.util.Objects;

/**
 * How an auth success/failure rule compares. Absent in projects saved before these options existed, which keep
 * their original meaning ({@link #LEGACY}).
 *
 * @param operator   comparison; null = the rule type's original fixed comparison
 * @param group      0 = the rule matches on its own; 1-20 = every enabled rule with that number must match (AND),
 *                   and any matching group or lone rule counts (OR)
 * @param negate     invert the result
 * @param ignoreCase compare text and regex case-insensitively
 * @param appliesTo  failure rules only: which responses the rule judges
 */
public record AuthRuleOptions(
        @JsonProperty("operator") StepConditionOperator operator,
        @JsonProperty("group") int group,
        @JsonProperty("negate") boolean negate,
        @JsonProperty("ignoreCase") boolean ignoreCase,
        @JsonProperty("appliesTo") AuthRuleScope appliesTo) {

    /** Highest AND-group number. */
    public static final int MAX_GROUP = 20;

    /** Options of rules saved before they existed. */
    public static final AuthRuleOptions LEGACY = new AuthRuleOptions(null, 0, false, false, AuthRuleScope.ANY);

    /** Validates the group and defaults the scope. */
    public AuthRuleOptions {
        if (group < 0 || group > MAX_GROUP) throw new IllegalArgumentException("Rule group must be 0-" + MAX_GROUP);
        appliesTo = Objects.requireNonNullElse(appliesTo, AuthRuleScope.ANY);
    }

    /** Returns options with an explicit operator and defaults otherwise. */
    public static AuthRuleOptions of(StepConditionOperator operator) {
        return new AuthRuleOptions(operator, 0, false, false, AuthRuleScope.ANY);
    }
}
