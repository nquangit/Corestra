package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.RuleType;
import dev.nquangit.corestra.manual.ManualRequestCodec;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchDisplayOptions;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchNumberFormat;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchProbe;
import dev.nquangit.corestra.watch.WatchScope;
import dev.nquangit.corestra.watch.WatchTiming;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Swing-free conversion between {@link WatchDefinition} and the values shown in the Watch editor.
 * The panel only copies widget values in and out of {@link EditorState}; every rebuild of the
 * immutable records happens here so it can be unit-tested.
 */
public final class WatchEditorModel {
    /** Extractor types offered for request variables. */
    public static final List<ExtractRule.ExtractorType> VARIABLE_TYPES = List.of(
            ExtractRule.ExtractorType.JSON_PATH, ExtractRule.ExtractorType.REGEX,
            ExtractRule.ExtractorType.HEADER, ExtractRule.ExtractorType.COOKIE, ExtractRule.ExtractorType.BODY_TEXT);

    /** Help text for expectation expressions (mirrors the {@link WatchExpectation} contract). */
    public static final String EXPRESSION_HELP = """
            Key pattern: glob over snapshot keys (* any run, ? one char), e.g. balance[*] or balance[0123].
            Expressions: exact decimals with + - * / ( ), unary minus, min(a,b), max(a,b), abs(a), round(a,scale).
            Variables: request variables as {{name}} or bare names, plus before and after of the checked key.
            DELTA_EQUALS: after - before = expression (± tolerance).  DELTA_BETWEEN: expression <= delta <= expression 2.
            AFTER_AT_LEAST: after >= expression.  CHANGED / UNCHANGED need no expression.
            Example (transfer with 1.1% fee, minimum 5000):  -{{amount}} - max({{amount}} * 0.011, 5000)""";

    private WatchEditorModel() {
    }

    /**
     * Splits a comma (or newline) separated list, trimming and dropping blanks.
     *
     * @param text text
     * @return values
     */
    public static List<String> parseList(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split("[,\\r\\n]+")).map(String::strip).filter(value -> !value.isEmpty()).toList();
    }

    /**
     * Joins a list for a single-line text field.
     *
     * @param values values
     * @return comma separated text
     */
    public static String joinList(List<String> values) {
        return String.join(", ", values);
    }

    /**
     * Everything the editor shows for one watch, as plain values.
     *
     * @param name           name
     * @param enabled        enabled
     * @param methods        comma separated methods
     * @param hostPattern    host regex
     * @param pathPattern    path regex
     * @param probeHost      probe target host ("" when no probe)
     * @param probePort      probe target port text
     * @param probeHttps     probe uses TLS
     * @param probeRaw       raw HTTP probe request ("" when no probe)
     * @param inheritHeaders comma separated inherited header names
     * @param variables      request variable rows
     * @param observations   observation rows
     * @param expectations   expectation rows
     * @param display        display options
     * @param timing         timing
     */
    public record EditorState(String name, boolean enabled, String methods, String hostPattern, String pathPattern,
                              String probeHost, String probePort, boolean probeHttps, String probeRaw,
                              String inheritHeaders, List<VariableDraft> variables,
                              List<WatchObservation> observations, List<WatchExpectation> expectations,
                              WatchDisplayOptions display, WatchTiming timing) {
        /**
         * Copies lists.
         */
        public EditorState {
            variables = List.copyOf(variables);
            observations = List.copyOf(observations);
            expectations = List.copyOf(expectations);
        }
    }

    /**
     * Converts a definition to editor values.
     *
     * @param watch definition
     * @return editor state
     */
    public static EditorState toState(WatchDefinition watch) {
        StoredRequestTemplate probe = watch.probe().request();
        return new EditorState(watch.name(), watch.enabled(), joinList(watch.scope().methods()),
                watch.scope().hostPattern(), watch.scope().pathPattern(),
                probe == null ? "" : probe.host(),
                probe == null ? "443" : Integer.toString(probe.port()),
                probe == null || "https".equalsIgnoreCase(probe.scheme()),
                probe == null ? "" : ManualRequestCodec.format(probe),
                joinList(watch.probe().inheritHeaders()),
                watch.requestVariables().stream().map(VariableDraft::fromRule).toList(),
                watch.observations(), watch.expectations(), watch.display(), watch.timing());
    }

    /**
     * Applies editor values on top of {@code base}, keeping its id and any field the editor does
     * not show (for example extract-rule transforms).
     *
     * @param base  definition being edited
     * @param state editor values
     * @return rebuilt definition
     * @throws IllegalArgumentException with a user-facing message when a value cannot be converted
     */
    public static WatchDefinition apply(WatchDefinition base, EditorState state) {
        List<ExtractRule> rules = new ArrayList<>();
        for (int i = 0; i < state.variables().size(); i++) {
            rules.add(state.variables().get(i).toRule(i + 1));
        }
        return base.withName(state.name())
                .withEnabled(state.enabled())
                .withScope(new WatchScope(parseList(state.methods()), state.hostPattern(), state.pathPattern()))
                .withProbe(new WatchProbe(probe(base.probe().request(), state), parseList(state.inheritHeaders())))
                .withRequestVariables(rules)
                .withObservations(state.observations())
                .withExpectations(state.expectations())
                .withDisplay(state.display())
                .withTiming(state.timing());
    }

    /**
     * Builds the probe template from host/port/TLS fields and raw HTTP text. Returns {@code previous}
     * unchanged when the editor still shows exactly what was loaded.
     *
     * @param previous loaded template or null
     * @param state    editor values
     * @return template, or null when the raw request is blank
     */
    static StoredRequestTemplate probe(StoredRequestTemplate previous, EditorState state) {
        String raw = state.probeRaw() == null ? "" : state.probeRaw();
        if (raw.isBlank()) {
            return null;
        }
        String host = state.probeHost() == null ? "" : state.probeHost().strip();
        if (host.isEmpty()) {
            throw new IllegalArgumentException("Probe: target host is required.");
        }
        int port;
        try {
            port = Integer.parseInt(state.probePort().strip());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Probe: port must be a number between 1 and 65535.");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Probe: port must be a number between 1 and 65535.");
        }
        String scheme = state.probeHttps() ? "https" : "http";
        if (previous != null && raw.equals(ManualRequestCodec.format(previous))
                && previous.host().equalsIgnoreCase(host) && previous.port() == port
                && previous.scheme().equalsIgnoreCase(scheme)) {
            return previous;
        }
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        try {
            return ManualRequestCodec.parse(scheme + "://" + hostPart + ":" + port, raw, previous);
        } catch (IllegalArgumentException exception) {
            String message = exception.getMessage() == null ? "invalid target or request" : exception.getMessage();
            throw new IllegalArgumentException("Probe: " + message, exception);
        }
    }

    /**
     * Returns a disabled copy of {@code watch} with a new id and a "(copy)" name.
     *
     * @param watch source
     * @param newId id for the copy
     * @return copy
     */
    public static WatchDefinition duplicate(WatchDefinition watch, String newId) {
        return new WatchDefinition(newId, watch.name() + " (copy)", false, watch.scope(), watch.probe(),
                watch.requestVariables(), watch.observations(), watch.expectations(), watch.display(), watch.timing(), watch.actors());
    }

    /**
     * Returns a new observation row.
     *
     * @param id id
     * @return observation
     */
    public static WatchObservation newObservation(String id) {
        return new WatchObservation(id, "value", WatchObservation.Source.JSON_SELECTOR, "$.value", "", "", "",
                WatchObservation.ValueType.NUMBER, WatchNumberFormat.automatic());
    }

    /**
     * Observation for "Watch this JSON path" in the console diff: a JSON_SELECTOR named after the path's last
     * field (made unique among {@code existingNames}), NUMBER when the sample value is a plain number.
     *
     * @param id            id
     * @param selector      JSON selector (see {@link WatchBodyDiff#selector})
     * @param sample        current value at the path, or null
     * @param existingNames names already used by observations
     * @return observation
     */
    public static WatchObservation jsonObservation(String id, String selector, String sample, List<String> existingNames) {
        java.util.regex.Matcher field = java.util.regex.Pattern.compile("([A-Za-z_$][A-Za-z0-9_$-]*)(?:'])?(?:\\[[^\\]]*])*$")
                .matcher(selector);
        String base = field.find() && !field.group(1).startsWith("$") ? field.group(1) : "value";
        String name = base;
        for (int n = 2; existingNames.contains(name); n++) name = base + "_" + n;
        boolean number = sample != null && sample.strip().matches("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?");
        return new WatchObservation(id, name, WatchObservation.Source.JSON_SELECTOR, selector, "", "", "",
                number ? WatchObservation.ValueType.NUMBER : WatchObservation.ValueType.TEXT, WatchNumberFormat.automatic());
    }

    /**
     * Returns a new expectation row.
     *
     * @param id id
     * @return expectation
     */
    public static WatchExpectation newExpectation(String id) {
        return new WatchExpectation(id, true, "*", WatchExpectation.Type.CHANGED, "", "", "");
    }

    /**
     * Returns a new request variable row.
     *
     * @param id id
     * @return variable draft
     */
    public static VariableDraft newVariable(String id) {
        return new VariableDraft(id, true, "amount", ExtractRule.ExtractorType.JSON_PATH, "$.amount",
                ExtractRule.RegexSource.BODY, null, null);
    }

    /**
     * Editable request-variable row; converted to a REQUEST-side {@link ExtractRule} on save.
     *
     * @param id          rule id
     * @param enabled     enabled
     * @param variable    variable (and rule) name
     * @param type        extractor type
     * @param selector    selector, header/cookie name or regex
     * @param regexSource regex input section (REGEX only)
     * @param group       regex capture group, null for default
     * @param original    loaded rule whose hidden fields (transforms, JSON result mode) are kept, or null
     */
    public record VariableDraft(String id, boolean enabled, String variable, ExtractRule.ExtractorType type,
                                String selector, ExtractRule.RegexSource regexSource, Integer group,
                                ExtractRule original) {
        /**
         * Creates a row from a stored rule.
         *
         * @param rule rule
         * @return row
         */
        public static VariableDraft fromRule(ExtractRule rule) {
            return new VariableDraft(rule.id(), rule.enabled(), rule.targetVariableName(), rule.extractorType(),
                    rule.sourceSelector(), rule.regexSource(), rule.regexGroupIndex(), rule);
        }

        /**
         * Converts the row to a rule.
         *
         * @param position 1-based row number for messages
         * @return REQUEST-side extract rule
         */
        public ExtractRule toRule(int position) {
            String name = variable == null ? "" : variable.strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Request variable #" + position + ": variable name is required.");
            }
            ExtractRule.ExtractorType checkedType = Objects.requireNonNullElse(type, ExtractRule.ExtractorType.JSON_PATH);
            String checkedSelector = selector == null ? "" : selector.strip();
            if (checkedSelector.isEmpty() && checkedType.usesSourceSelector()) {
                throw new IllegalArgumentException("Request variable #" + position + " (" + name
                        + "): selector is required for " + checkedType + ".");
            }
            if (group != null && group < 0) {
                throw new IllegalArgumentException("Request variable #" + position + " (" + name
                        + "): regex group must not be negative.");
            }
            List<String> transforms = original == null ? List.of() : original.transformChain();
            ExtractRule.JsonResultMode mode = original == null ? ExtractRule.JsonResultMode.SINGLE : original.jsonResultMode();
            // The table shows no rule name: keep the stored one while the variable is the same, or opening counts as an edit.
            String ruleName = original != null && name.equals(original.targetVariableName()) ? original.name() : name;
            return new ExtractRule(id, ruleName, enabled, ExtractRule.SourceSide.REQUEST, checkedType, checkedSelector,
                    name, transforms, regexSource, group, RuleType.EXTRACT, mode);
        }
    }

    /**
     * One table column over an immutable row type.
     *
     * @param name   header
     * @param type   cell class (Boolean, Integer, String or an enum)
     * @param getter reads the cell
     * @param setter returns a copy of the row with the cell changed
     * @param applies whether the cell means anything for the row (others are greyed and read-only)
     * @param <T>    row type
     */
    public record Column<T>(String name, Class<?> type, Function<T, Object> getter, BiFunction<T, Object, T> setter,
                            Predicate<T> applies) {
        /** Column used by every row. */
        public Column(String name, Class<?> type, Function<T, Object> getter, BiFunction<T, Object, T> setter) {
            this(name, type, getter, setter, row -> true);
        }
    }

    /** Request variable columns. */
    public static final List<Column<VariableDraft>> VARIABLE_COLUMNS = List.of(
            new Column<>("On", Boolean.class, VariableDraft::enabled,
                    (r, v) -> new VariableDraft(r.id(), bool(v), r.variable(), r.type(), r.selector(), r.regexSource(), r.group(), r.original())),
            new Column<>("Variable", String.class, VariableDraft::variable,
                    (r, v) -> new VariableDraft(r.id(), r.enabled(), text(v), r.type(), r.selector(), r.regexSource(), r.group(), r.original())),
            new Column<>("Type", ExtractRule.ExtractorType.class, VariableDraft::type,
                    (r, v) -> withType(r, (ExtractRule.ExtractorType) v)),
            new Column<>("Selector / name / regex", String.class, VariableDraft::selector,
                    (r, v) -> new VariableDraft(r.id(), r.enabled(), r.variable(), r.type(), text(v), r.regexSource(), r.group(), r.original()),
                    r -> r.type() == null || r.type().usesSourceSelector()),
            new Column<>("Regex source", ExtractRule.RegexSource.class, VariableDraft::regexSource,
                    (r, v) -> new VariableDraft(r.id(), r.enabled(), r.variable(), r.type(), r.selector(), (ExtractRule.RegexSource) v, r.group(), r.original()),
                    r -> r.type() == ExtractRule.ExtractorType.REGEX),
            new Column<>("Group", Integer.class, VariableDraft::group,
                    (r, v) -> new VariableDraft(r.id(), r.enabled(), r.variable(), r.type(), r.selector(), r.regexSource(), (Integer) v, r.original()),
                    r -> r.type() == ExtractRule.ExtractorType.REGEX));

    /** Observation columns (number format inline). */
    public static final List<Column<WatchObservation>> OBSERVATION_COLUMNS = List.of(
            new Column<>("Name", String.class, WatchObservation::name,
                    (o, v) -> new WatchObservation(o.id(), text(v), o.source(), o.selector(), o.itemsPath(), o.keyPath(), o.valuePath(), o.valueType(), o.numberFormat())),
            new Column<>("Source", WatchObservation.Source.class, WatchObservation::source,
                    (o, v) -> withSource(o, (WatchObservation.Source) v)),
            new Column<>("Selector / regex", String.class, WatchObservation::selector,
                    (o, v) -> new WatchObservation(o.id(), o.name(), o.source(), text(v), o.itemsPath(), o.keyPath(), o.valuePath(), o.valueType(), o.numberFormat()),
                    o -> !isCollection(o)),
            new Column<>("Items path", String.class, WatchObservation::itemsPath,
                    (o, v) -> new WatchObservation(o.id(), o.name(), o.source(), o.selector(), text(v), o.keyPath(), o.valuePath(), o.valueType(), o.numberFormat()),
                    WatchEditorModel::isCollection),
            new Column<>("Key path", String.class, WatchObservation::keyPath,
                    (o, v) -> new WatchObservation(o.id(), o.name(), o.source(), o.selector(), o.itemsPath(), text(v), o.valuePath(), o.valueType(), o.numberFormat()),
                    WatchEditorModel::isCollection),
            new Column<>("Value path", String.class, WatchObservation::valuePath,
                    (o, v) -> new WatchObservation(o.id(), o.name(), o.source(), o.selector(), o.itemsPath(), o.keyPath(), text(v), o.valueType(), o.numberFormat()),
                    WatchEditorModel::isCollection),
            new Column<>("Value type", WatchObservation.ValueType.class, WatchObservation::valueType,
                    (o, v) -> new WatchObservation(o.id(), o.name(), o.source(), o.selector(), o.itemsPath(), o.keyPath(), o.valuePath(), (WatchObservation.ValueType) v, o.numberFormat())),
            new Column<>("Auto number", Boolean.class, o -> o.numberFormat().auto(),
                    (o, v) -> withFormat(o, f -> new WatchNumberFormat(bool(v), f.decimalSeparator(), f.groupSeparator(), f.minorUnitScale(), f.stripPattern())),
                    WatchEditorModel::isNumber),
            new Column<>("Decimal sep", String.class, o -> o.numberFormat().decimalSeparator(),
                    (o, v) -> withFormat(o, f -> new WatchNumberFormat(f.auto(), rawText(v), f.groupSeparator(), f.minorUnitScale(), f.stripPattern())),
                    WatchEditorModel::manualSeparators),
            new Column<>("Group sep", String.class, o -> o.numberFormat().groupSeparator(),
                    (o, v) -> withFormat(o, f -> new WatchNumberFormat(f.auto(), f.decimalSeparator(), rawText(v), f.minorUnitScale(), f.stripPattern())),
                    WatchEditorModel::manualSeparators),
            new Column<>("Minor-unit scale", Integer.class, o -> o.numberFormat().minorUnitScale(),
                    (o, v) -> withFormat(o, f -> new WatchNumberFormat(f.auto(), f.decimalSeparator(), f.groupSeparator(), v == null ? 0 : (Integer) v, f.stripPattern())),
                    WatchEditorModel::isNumber),
            new Column<>("Strip regex", String.class, o -> o.numberFormat().stripPattern(),
                    (o, v) -> withFormat(o, f -> new WatchNumberFormat(f.auto(), f.decimalSeparator(), f.groupSeparator(), f.minorUnitScale(), rawText(v))),
                    WatchEditorModel::isNumber));

    /** Expectation columns. */
    public static final List<Column<WatchExpectation>> EXPECTATION_COLUMNS = List.of(
            new Column<>("On", Boolean.class, WatchExpectation::enabled,
                    (e, v) -> new WatchExpectation(e.id(), bool(v), e.keyPattern(), e.type(), e.expression(), e.expression2(), e.tolerance(), e.appliesTo())),
            new Column<>("Key glob", String.class, WatchExpectation::keyPattern,
                    (e, v) -> new WatchExpectation(e.id(), e.enabled(), text(v), e.type(), e.expression(), e.expression2(), e.tolerance(), e.appliesTo())),
            new Column<>("Type", WatchExpectation.Type.class, WatchExpectation::type,
                    (e, v) -> withType(e, (WatchExpectation.Type) v)),
            new Column<>("Expression", String.class, WatchExpectation::expression,
                    (e, v) -> new WatchExpectation(e.id(), e.enabled(), e.keyPattern(), e.type(), text(v), e.expression2(), e.tolerance(), e.appliesTo()),
                    e -> usesExpression(e.type())),
            new Column<>("Expression 2", String.class, WatchExpectation::expression2,
                    (e, v) -> new WatchExpectation(e.id(), e.enabled(), e.keyPattern(), e.type(), e.expression(), text(v), e.tolerance(), e.appliesTo()),
                    e -> e.type() == WatchExpectation.Type.DELTA_BETWEEN),
            new Column<>("Tolerance", String.class, WatchExpectation::tolerance,
                    (e, v) -> new WatchExpectation(e.id(), e.enabled(), e.keyPattern(), e.type(), e.expression(), e.expression2(), text(v), e.appliesTo()),
                    e -> e.type() == WatchExpectation.Type.DELTA_EQUALS),
            new Column<>("Applies to", WatchExpectation.AppliesTo.class, WatchExpectation::appliesTo,
                    (e, v) -> e.withAppliesTo((WatchExpectation.AppliesTo) v)));

    // Type setters clear the fields the new type does not read; re-selecting the same type changes nothing.
    private static VariableDraft withType(VariableDraft r, ExtractRule.ExtractorType type) {
        if (type == r.type()) return r;
        boolean regex = type == ExtractRule.ExtractorType.REGEX;
        return new VariableDraft(r.id(), r.enabled(), r.variable(), type,
                type == null || type.usesSourceSelector() ? r.selector() : "",
                regex ? Objects.requireNonNullElse(r.regexSource(), ExtractRule.RegexSource.BODY) : null,
                regex ? r.group() : null, r.original());
    }

    private static WatchObservation withSource(WatchObservation o, WatchObservation.Source source) {
        if (source == o.source()) return o;
        boolean collection = source == WatchObservation.Source.JSON_COLLECTION;
        return new WatchObservation(o.id(), o.name(), source, collection ? "" : o.selector(),
                collection ? o.itemsPath() : "", collection ? o.keyPath() : "", collection ? o.valuePath() : "",
                o.valueType(), o.numberFormat());
    }

    private static WatchExpectation withType(WatchExpectation e, WatchExpectation.Type type) {
        if (type == e.type()) return e;
        return new WatchExpectation(e.id(), e.enabled(), e.keyPattern(), type,
                usesExpression(type) ? e.expression() : "",
                type == WatchExpectation.Type.DELTA_BETWEEN ? e.expression2() : "",
                type == WatchExpectation.Type.DELTA_EQUALS ? e.tolerance() : "", e.appliesTo());
    }

    private static boolean usesExpression(WatchExpectation.Type type) {
        return type != WatchExpectation.Type.CHANGED && type != WatchExpectation.Type.UNCHANGED;
    }

    private static boolean isCollection(WatchObservation o) {
        return o.source() == WatchObservation.Source.JSON_COLLECTION;
    }

    private static boolean isNumber(WatchObservation o) {
        return o.valueType() == WatchObservation.ValueType.NUMBER;
    }

    private static boolean manualSeparators(WatchObservation o) {
        return isNumber(o) && !o.numberFormat().auto();
    }

    private static WatchObservation withFormat(WatchObservation o, Function<WatchNumberFormat, WatchNumberFormat> change) {
        return new WatchObservation(o.id(), o.name(), o.source(), o.selector(), o.itemsPath(), o.keyPath(), o.valuePath(),
                o.valueType(), change.apply(o.numberFormat()));
    }

    private static boolean bool(Object value) {
        return Boolean.TRUE.equals(value);
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().strip();
    }

    private static String rawText(Object value) {
        return value == null ? "" : value.toString();
    }
}
