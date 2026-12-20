package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleOptions;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.runtime.AuthRuleMatcher;
import dev.nquangit.corestra.flow.control.StepConditionOperator;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Swing-free rows behind {@link AuthOutcomeRulesTable}: one stored Auth success/failure rule shown in the current
 * form (type, selector, operator, value, NOT, ignore case, applies to, group). A row whose cells are unchanged since
 * it was loaded gives back the stored rule as is, so opening and saving never rewrites legacy rules.
 */
final class AuthOutcomeRows {
    /** Types offered in the editor (legacy types are shown as their current equivalent). */
    static final AuthRuleType[] TYPES = {AuthRuleType.STATUS_CODE, AuthRuleType.HEADER, AuthRuleType.BODY,
            AuthRuleType.JSON_PATH, AuthRuleType.FULL_RESPONSE, AuthRuleType.BODY_LENGTH, AuthRuleType.VARIABLE};

    private AuthOutcomeRows() {
    }

    /** What the user sees and edits. */
    record Cells(boolean enabled, int group, AuthRuleType type, String selector, StepConditionOperator operator,
                 String value, boolean negate, boolean ignoreCase, AuthRuleScope appliesTo) {
        Cells {
            selector = Objects.requireNonNullElse(selector, "");
            value = Objects.requireNonNullElse(value, "");
            appliesTo = Objects.requireNonNullElse(appliesTo, AuthRuleScope.ANY);
        }
    }

    /** One row: current cells, stored id, and (for loaded rows) the stored rule with the cells it was shown as. */
    record Row(Cells cells, String id, Object original, Cells loaded) {
        int group() {
            return cells.group();
        }

        Row withGroup(int group) {
            Cells c = cells;
            return withCells(new Cells(c.enabled(), group, c.type(), c.selector(), c.operator(), c.value(), c.negate(),
                    c.ignoreCase(), c.appliesTo()));
        }

        Row withCells(Cells next) {
            return new Row(next, id, original, loaded);
        }

        /** The stored rule when nothing changed since loading, else null. */
        Object unchanged() {
            return original != null && normalized(cells).equals(normalized(loaded)) ? original : null;
        }
    }

    /** A row showing a stored {@link AuthSuccessRule} or {@link AuthFailureRule}; other objects give null. */
    static Row of(Object rule) {
        if (rule instanceof AuthSuccessRule r) {
            return loaded(r, r.id(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options());
        }
        if (rule instanceof AuthFailureRule r) {
            return loaded(r, r.id(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options());
        }
        return null;
    }

    private static Row loaded(Object original, String id, boolean enabled, AuthRuleType type, String expression,
                              String expected, AuthRuleOptions options) {
        StepConditionOperator operator = AuthRuleMatcher.operator(type, expected, options);
        boolean legacy = options.operator() == null;
        AuthRuleType shown = switch (type) {
            case HEADER_EXISTS -> AuthRuleType.HEADER;
            case BODY_CONTAINS, BODY_NOT_CONTAINS -> AuthRuleType.BODY;
            default -> type;
        };
        boolean selector = AuthRuleMatcher.usesSelector(type);
        String exp = Objects.requireNonNullElse(expected, "");
        String value = selector ? exp : !exp.isBlank() ? exp : Objects.requireNonNullElse(expression, "");
        Cells cells = new Cells(enabled, options.group(), shown, selector ? expression : "", operator, value,
                options.negate(), !legacy && options.ignoreCase(), options.appliesTo());
        return new Row(cells, id, original, cells);
    }

    /** A new row (status 200 for success, status in 401,403 for failure) with a fresh id. */
    static Row blank(boolean success) {
        return new Row(new Cells(true, 0, AuthRuleType.STATUS_CODE, "", defaultOperator(AuthRuleType.STATUS_CODE, success),
                defaultValue(AuthRuleType.STATUS_CODE, success), false, false, AuthRuleScope.ANY),
                (success ? "success-" : "failure-") + UUID.randomUUID(), null, null);
    }

    /** A new row of {@code type} reading {@code selector}. */
    static Row preset(boolean success, AuthRuleType type, String selector, StepConditionOperator operator, String value) {
        return new Row(new Cells(true, 0, type, selector, operator, value, false, false, AuthRuleScope.ANY),
                (success ? "success-" : "failure-") + UUID.randomUUID(), null, null);
    }

    /** Cells after the user picked another type: what belonged to the old type is reset. */
    static Cells withType(Cells c, AuthRuleType type, boolean success) {
        if (type == c.type()) return c;
        return new Cells(c.enabled(), c.group(), type, "", defaultOperator(type, success), defaultValue(type, success),
                c.negate(), c.ignoreCase(), c.appliesTo());
    }

    /** {@code true} when the row has neither a selector nor a value (skipped when saving). */
    static boolean blank(Row row) {
        return selector(row.cells()).isBlank() && row.cells().value().strip().isBlank();
    }

    static AuthSuccessRule toSuccess(Row row) {
        if (row.unchanged() instanceof AuthSuccessRule original) return original;
        Cells c = row.cells();
        return new AuthSuccessRule(row.id(), name(c), c.enabled(), c.type(), selector(c), c.value().strip(), options(c, true));
    }

    static AuthFailureRule toFailure(Row row, boolean success) {
        if (row.unchanged() instanceof AuthFailureRule original) return original;
        Cells c = row.cells();
        return new AuthFailureRule(row.id(), name(c), c.enabled(), c.type(), selector(c), c.value().strip(), options(c, success));
    }

    /** Ignore case applies only to text comparisons. */
    static boolean textual(StepConditionOperator op) {
        return op.needsValue() && !op.isNumeric();
    }

    static String selector(Cells c) {
        return AuthRuleMatcher.usesSelector(c.type()) ? c.selector().strip() : "";
    }

    static AuthRuleOptions options(Cells c, boolean success) {
        int group = Math.max(0, Math.min(AuthRuleOptions.MAX_GROUP, c.group()));
        return new AuthRuleOptions(c.operator(), group, c.negate(), textual(c.operator()) && c.ignoreCase(),
                success ? AuthRuleScope.ANY : c.appliesTo());
    }

    /** A readable name used in run reasons, e.g. {@code header[WWW-Authenticate] contains "expired"}. */
    static String name(Cells c) {
        String sel = selector(c);
        String subject = switch (c.type()) {
            case STATUS_CODE -> "status";
            case HEADER -> "header[" + sel + "]";
            case BODY -> "body";
            case JSON_PATH -> "json[" + sel + "]";
            case FULL_RESPONSE -> "response";
            case BODY_LENGTH -> "body.length";
            case VARIABLE -> "var[" + sel + "]";
            default -> c.type().name().toLowerCase(Locale.ROOT);
        };
        String value = c.value().strip();
        String text = subject + " " + switch (c.operator()) {
            case EXISTS -> "exists";
            case NOT_EXISTS -> "missing";
            case EQUALS -> "= " + value;
            case NOT_EQUALS -> "!= " + value;
            case CONTAINS -> "contains \"" + value + "\"";
            case NOT_CONTAINS -> "not contains \"" + value + "\"";
            case MATCHES_REGEX -> "~ /" + value + "/";
            case IN -> "in [" + value + "]";
            case NUMERIC_GT -> "> " + value;
            case NUMERIC_GTE -> ">= " + value;
            case NUMERIC_LT -> "< " + value;
            case NUMERIC_LTE -> "<= " + value;
        };
        return c.negate() ? "NOT (" + text + ")" : text;
    }

    static StepConditionOperator defaultOperator(AuthRuleType type, boolean success) {
        return switch (type) {
            case STATUS_CODE -> success ? StepConditionOperator.EQUALS : StepConditionOperator.IN;
            case BODY, FULL_RESPONSE -> StepConditionOperator.CONTAINS;
            case BODY_LENGTH -> StepConditionOperator.NUMERIC_GT;
            default -> StepConditionOperator.EXISTS;
        };
    }

    static String defaultValue(AuthRuleType type, boolean success) {
        return switch (type) {
            case STATUS_CODE -> success ? "200" : "401,403";
            case BODY_LENGTH -> "0";
            default -> "";
        };
    }

    /** Cells as compared for "unchanged": trimmed text, and the selector only where the type reads one. */
    private static Cells normalized(Cells c) {
        return new Cells(c.enabled(), c.group(), c.type(), selector(c), c.operator(), c.value().strip(), c.negate(),
                c.ignoreCase(), c.appliesTo());
    }
}
