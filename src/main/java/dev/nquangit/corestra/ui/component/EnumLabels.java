package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.Component;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Human labels for enum constants shown in combos and tables. Combos keep holding the enum values;
 * only the rendered text changes. An enum with its own {@code toString()} keeps it.
 */
public final class EnumLabels {
    private static final Set<String> ACRONYMS = Set.of("JSON", "URL", "HTTP", "HTTPS", "SNI", "TOTP", "ID", "AWS",
            "JWT", "API", "YAML", "OK", "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "UUID");
    private static final Map<String, String> WORDS = Map.of("OPENAPI", "OpenAPI", "SIGV4", "SigV4", "GRAPHQL", "GraphQL");
    private static final Map<Enum<?>, String> OVERRIDES = new HashMap<>();

    static {
        put(InjectRule.Target.REQUEST_HEADER, "Header");
        put(InjectRule.Target.REQUEST_COOKIE, "Cookie");
        put(InjectRule.Target.REQUEST_QUERY_PARAMETER, "Query parameter");
        put(InjectRule.Target.REQUEST_FORM_FIELD, "Form field");
        put(InjectRule.Target.REQUEST_JSON_PATH, "JSON path");
        put(InjectRule.Target.REQUEST_REGEX_REPLACEMENT, "Regex replace (body)");
        put(InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT, "Full regex replace (request line + headers + body)");
        put(InjectRule.Target.REQUEST_RAW_BODY_APPEND, "Append to raw body");
        put(InjectRule.Target.REQUEST_RAW_BODY_REPLACE, "Replace raw body");
        put(InjectRule.Target.REQUEST_AWS_SIGV4, "AWS SigV4 signature");
        put(InjectRule.Target.REQUEST_REMOVE_HEADER, "Remove header");
        put(InjectRule.Target.REQUEST_STRIP_IDENTITY, "Remove auth (Anonymous)");
        put(InjectRule.ValueSourceType.STATIC, "Static value");
        put(InjectRule.ValueSourceType.INTERACTIVE, "Ask when sending");
        put(InjectRule.WriteStrategy.SKIP_IF_PRESENT, "Skip if present");
        put(ExtractRule.ExtractorType.BODY_RAW, "Body (raw bytes)");
        put(ExtractRule.ExtractorType.BODY_BASE64, "Body (Base64, legacy)");
        put(ExtractRule.RegexSource.HEADERS, "Start line + headers");
        put(ExtractRule.RegexSource.FULL_MESSAGE, "Full message (start line + headers + body)");
        put(StepConditionSource.EXECUTION_FAILURE, "Execution failed");
        put(StepConditionSource.RESPONSE_FULL_MESSAGE, "Full response (status line + headers + body)");
        put(StepConditionSource.REQUEST_FULL_MESSAGE, "Full request (request line + headers + body)");
        put(StepConditionOperator.NOT_EXISTS, "Does not exist");
        put(StepConditionOperator.NOT_CONTAINS, "Does not contain");
        put(StepConditionOperator.IN, "In list");
        put(StepConditionOperator.NUMERIC_GT, "> (number)");
        put(StepConditionOperator.NUMERIC_GTE, ">= (number)");
        put(StepConditionOperator.NUMERIC_LT, "< (number)");
        put(StepConditionOperator.NUMERIC_LTE, "<= (number)");
        put(ConditionMatchPolicy.ALL, "All conditions (AND)");
        put(ConditionMatchPolicy.ANY, "Any condition (OR)");
        put(dev.nquangit.corestra.watch.WatchExpectation.AppliesTo.ALL, "All accounts");
        put(dev.nquangit.corestra.watch.WatchExpectation.AppliesTo.TRIGGERING, "Triggering account");
        put(dev.nquangit.corestra.watch.WatchExpectation.AppliesTo.OTHERS, "Other accounts");
    }

    private EnumLabels() {
    }

    private static void put(Enum<?> constant, String label) {
        OVERRIDES.put(constant, label);
    }

    /** Returns the label of an enum constant; other values use {@code toString()}, null is "". */
    public static String label(Object value) {
        if (value == null) return "";
        if (!(value instanceof Enum<?> constant)) return value.toString();
        String override = OVERRIDES.get(constant);
        if (override != null) return override;
        String own = constant.toString();
        return own.equals(constant.name()) ? humanize(constant.name()) : own;
    }

    /** "REQUEST_JSON_PATH" → "Request JSON path". */
    static String humanize(String name) {
        StringBuilder text = new StringBuilder();
        for (String word : name.split("_")) {
            if (word.isEmpty()) continue;
            String shown = WORDS.containsKey(word) ? WORDS.get(word)
                    : ACRONYMS.contains(word) ? word : word.toLowerCase(Locale.ROOT);
            if (text.isEmpty() && !ACRONYMS.contains(word) && !WORDS.containsKey(word)) {
                shown = Character.toUpperCase(shown.charAt(0)) + shown.substring(1);
            }
            if (!text.isEmpty()) text.append(' ');
            text.append(shown);
        }
        return text.toString();
    }

    /** A combo over {@code values} that renders their labels. */
    @SafeVarargs
    public static <E extends Enum<E>> JComboBox<E> combo(E... values) {
        JComboBox<E> combo = new JComboBox<>(values);
        install(combo);
        return combo;
    }

    /** Renders an existing combo's items with their labels. */
    public static void install(JComboBox<?> combo) {
        combo.setRenderer(new ListRenderer());
    }

    /** Renders enum cells of {@code table} with their labels (default Object renderer); returns the table. */
    public static <T extends JTable> T install(T table) {
        table.setDefaultRenderer(Object.class, new CellRenderer());
        return table;
    }

    /** Table cell renderer showing enum labels. */
    public static DefaultTableCellRenderer cellRenderer() {
        return new CellRenderer();
    }

    private static final class ListRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                                                      boolean focus) {
            return super.getListCellRendererComponent(list, label(value), index, selected, focus);
        }
    }

    private static final class CellRenderer extends DefaultTableCellRenderer {
        @Override
        protected void setValue(Object value) {
            super.setValue(value instanceof Enum<?> ? label(value) : value);
        }
    }
}
