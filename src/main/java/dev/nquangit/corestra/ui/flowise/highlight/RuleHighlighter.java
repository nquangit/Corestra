package dev.nquangit.corestra.ui.flowise.highlight;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.JsonBodyInjector;
import dev.nquangit.corestra.intel.RawHttpMessages;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Finds where a step's extract rules read and where its inject rules write, as character spans in the message text,
 * for the Flowise "Highlight" view. No Swing; reads only, never sends.
 *
 * <p>Locations come from the code the runtime uses: {@link HttpMessageSnapshot#regexInput} for regex text,
 * {@link ExtractionService} for extracted values and regex configuration, {@link JsonBodyInjector#valueSpans} /
 * {@link JsonBodyInjector#creationPoint} for JSON paths. The text is {@code regexInput(FULL_MESSAGE)} with CRLF shown
 * as LF. An inject rule that adds something (a header, query parameter, cookie, form or JSON field, SigV4 headers) is
 * an insertion point carrying the "phantom" text the view shows in its place.</p>
 */
public final class RuleHighlighter {
    /** Bodies larger than this (characters) are not highlighted and are shown truncated, with a notice. */
    public static final int MAX_BODY = 512 * 1024;

    private static final ExtractionService EXTRACTION = new ExtractionService();

    private RuleHighlighter() { }

    /** What a span shows. */
    public enum Kind { EXTRACT, INJECT, INJECT_MISSING, NO_MATCH }

    /**
     * One rule location in {@link Result#text()}. A span with {@code phantom != null} is an insertion point
     * ({@code start == end}): the rule adds {@code phantom} there, inline or ({@code ownLine}) as new line(s) after the
     * line holding {@code start}. {@link Kind#NO_MATCH} has {@code start == end == -1}.
     */
    public record Span(int start, int end, Kind kind, String ruleId, String ruleName, String variable,
                       String value, String detail, String phantom, boolean ownLine) {
        public boolean located() { return start >= 0; }

        public boolean insertion() { return phantom != null; }
    }

    /**
     * Display text (LF line ends), offset of the body in it, spans sorted by start, and an optional one-line notice
     * (body too large: no spans, body truncated).
     */
    public record Result(String text, int bodyStart, List<Span> spans, String notice) {
        public static final Result EMPTY = new Result("", 0, List.of(), null);
    }

    /** Both sides of a step, ready to show. */
    public record StepHighlight(Result request, Result response) { }

    /**
     * Highlights the selected step's request and response with its effective rules (shared flow rules included), using
     * values earlier steps' saved messages yield over the flow's default variables.
     */
    public static StepHighlight forStep(FlowDefinition flow, FlowStep step, HttpMessageSnapshot request,
                                        HttpMessageSnapshot response) {
        FlowStep effective = FlowStepEffective.of(flow, step);
        Map<String, String> values = knownValues(flow, step);
        List<ExtractRule> requestExtracts = effective.extractRules().stream()
                .filter(rule -> rule.sourceSide() == ExtractRule.SourceSide.REQUEST).toList();
        List<ExtractRule> responseExtracts = effective.extractRules().stream()
                .filter(rule -> rule.sourceSide() == ExtractRule.SourceSide.RESPONSE).toList();
        return new StepHighlight(highlight(request, requestExtracts, effective.injectRules(), values),
                highlight(response, responseExtracts, List.of(), values));
    }

    /**
     * Highlights one message.
     *
     * @param message  the message shown (request or response)
     * @param extracts extract rules whose side is this message's side
     * @param injects  inject rules (empty for a response)
     * @param values   known variable values for inject previews (missing keys mark the span)
     */
    public static Result highlight(HttpMessageSnapshot message, List<ExtractRule> extracts, List<InjectRule> injects,
                                   Map<String, String> values) {
        if (message.body().length() > MAX_BODY) {
            HttpMessageSnapshot head = new HttpMessageSnapshot(message.statusLine(), message.headers(),
                    message.body().substring(0, MAX_BODY));
            Layout layout = new Layout(head);
            return new Result(layout.displayText(), layout.display(layout.bodyStart), List.of(),
                    "Body is " + size(message.body().length()) + ": rules are not highlighted above 512 KB and only the "
                            + "first 512 KB is shown. Turn Highlight off to see the whole message.");
        }
        Layout layout = new Layout(message);
        List<Span> raw = new ArrayList<>();
        for (ExtractRule rule : extracts) if (rule.enabled()) raw.addAll(extract(layout, rule));
        for (InjectRule rule : injects) if (rule.enabled()) raw.addAll(inject(layout, rule, values));
        List<Span> spans = new ArrayList<>();
        for (Span span : raw) {
            spans.add(span.located() ? new Span(layout.display(span.start()), layout.display(span.end()), span.kind(),
                    span.ruleId(), span.ruleName(), span.variable(), span.value(), span.detail(), span.phantom(),
                    span.ownLine()) : span);
        }
        spans.sort(Comparator.comparingInt(Span::start)); // stable: rule order kept at one position
        return new Result(layout.displayText(), layout.display(layout.bodyStart), List.copyOf(spans), null);
    }

    /** Values earlier steps' saved responses (and requests) yield, over the flow's default variables. */
    public static Map<String, String> knownValues(FlowDefinition flow, FlowStep upTo) {
        Map<String, String> values = new LinkedHashMap<>();
        for (FlowStep step : flow.steps()) {
            if (upTo != null && step.id().equals(upTo.id())) break;
            HttpMessageSnapshot request = RawHttpMessages.request(step.requestTemplate());
            HttpMessageSnapshot response = RawHttpMessages.responseFromBase64(step.lastResponseRaw()).orElse(null);
            for (ExtractRule rule : FlowStepEffective.of(flow, step).extractRules()) {
                if (!rule.enabled()) continue;
                ExtractionResult result = EXTRACTION.extract(rule, request, response);
                if (result.isSuccess()) values.put(rule.targetVariableName(), result.value());
            }
        }
        return FlowStepEffective.withDefaults(flow, values);
    }

    private static String size(int chars) {
        return chars >= 1024 * 1024 ? String.format(java.util.Locale.ROOT, "%.1f MB", chars / (1024.0 * 1024))
                : chars / 1024 + " KB";
    }

    // ---------------------------------------------------------------- extract

    private static List<Span> extract(Layout m, ExtractRule rule) {
        ExtractionResult result = EXTRACTION.extract(rule, m.message, m.message);
        String value = result.isSuccess() ? result.value() : null;
        String variable = rule.targetVariableName();
        String selector = Objects.requireNonNullElse(rule.sourceSelector(), "");
        boolean response = rule.sourceSide() == ExtractRule.SourceSide.RESPONSE;
        List<int[]> found = new ArrayList<>();
        String detail = typeLabel(rule);
        switch (rule.extractorType().canonicalType()) {
            case HEADER -> {
                int line = m.header(selector);
                if (line >= 0) found.add(m.headerValue(line));
            }
            case COOKIE -> {
                int set = response ? ExtractionService.setCookieLine(m.message.headers(), selector) : -1;
                for (int line : response ? set < 0 ? List.<Integer>of() : List.of(set) : m.headers("Cookie")) {
                    int[] header = m.headerValue(line);
                    int end = header[1];
                    if (response) { // Set-Cookie: only the first segment is the pair
                        int semi = m.full.indexOf(';', header[0]);
                        if (semi >= 0 && semi < end) end = semi;
                    }
                    int[] pair = pairValue(m.full, header[0], end, ';', selector, false);
                    if (pair != null) { found.add(pair); break; }
                }
            }
            case JSON_PATH -> {
                JsonBodyInjector.valueSpans(m.message.body(), selector)
                        .forEach(span -> found.add(m.bodySpan(unquoted(m.message.body(), span))));
                if (found.isEmpty() && value != null && !value.isEmpty()) { // e.g. field-on-array broadcast
                    int at = m.message.body().indexOf(value);
                    if (at >= 0) {
                        found.add(m.bodySpan(new int[] {at, at + value.length()}));
                        detail += " (located by value)";
                    }
                }
            }
            case REGEX -> {
                ExtractionService.RegexConfiguration config = ExtractionService.regexConfiguration(rule);
                try {
                    Matcher matcher = Pattern.compile(config.pattern()).matcher(m.message.regexInput(rule.regexSource()));
                    int base = rule.regexSource() == ExtractRule.RegexSource.BODY ? m.bodyStart : 0;
                    int group = config.groupIndex();
                    if (matcher.find() && group <= matcher.groupCount() && matcher.start(group) >= 0) {
                        found.add(new int[] {base + matcher.start(group), base + matcher.end(group)});
                    }
                } catch (PatternSyntaxException invalid) {
                    detail = "invalid regex";
                }
            }
            case BODY_TEXT, BODY_RAW -> {
                if (!m.message.body().isEmpty()) found.add(new int[] {m.bodyStart, m.full.length()});
            }
            case STATUS_CODE -> {
                String line = m.message.statusLine();
                int space = line.indexOf(' ');
                if (space > 0) {
                    int end = line.indexOf(' ', space + 1);
                    found.add(new int[] {space + 1, end < 0 ? line.length() : end});
                }
            }
            default -> { }
        }
        if (found.isEmpty()) {
            return List.of(new Span(-1, -1, Kind.NO_MATCH, rule.id(), rule.name(), variable, value,
                    result.isSuccess() ? detail + ": not located in the text" : detail + ": " + result.failureReason(),
                    null, false));
        }
        List<Span> spans = new ArrayList<>();
        for (int[] span : found) {
            spans.add(new Span(span[0], span[1], Kind.EXTRACT, rule.id(), rule.name(), variable, value, detail, null, false));
        }
        return spans;
    }

    private static String typeLabel(ExtractRule rule) {
        String side = rule.sourceSide() == ExtractRule.SourceSide.REQUEST ? "request " : "";
        return switch (rule.extractorType().canonicalType()) {
            case HEADER -> side + "header " + rule.sourceSelector();
            case COOKIE -> side + "cookie " + rule.sourceSelector();
            case JSON_PATH -> side + "JSON " + rule.sourceSelector();
            case REGEX -> side + "regex (" + rule.regexSource().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ")";
            case BODY_TEXT -> side + "body text";
            case BODY_RAW -> side + "raw body";
            case STATUS_CODE -> "status code";
            default -> rule.extractorType().name();
        };
    }

    // ---------------------------------------------------------------- inject

    private static List<Span> inject(Layout m, InjectRule rule, Map<String, String> values) {
        List<String> keys = rule.referencedVariableKeys();
        String variable = rule.valueSourceType() == InjectRule.ValueSourceType.VARIABLE
                ? rule.valueSourceKey() : keys.isEmpty() ? rule.name() : keys.getFirst();
        boolean missing = keys.stream().anyMatch(key -> !values.containsKey(key));
        String value = switch (rule.valueSourceType()) {
            case VARIABLE -> values.get(rule.valueSourceKey());
            case STATIC -> rule.staticValue();
            case TEMPLATE -> preview(rule.staticValue(), values);
            case INTERACTIVE -> "(asked at send time)";
        };
        if (value != null && !rule.transformChain().isEmpty()) value += "  (before " + String.join(" | ", rule.transformChain()) + ")";
        String label = valueLabel(rule);
        Kind kind = missing ? Kind.INJECT_MISSING : Kind.INJECT;
        String selector = Objects.requireNonNullElse(rule.targetSelector(), "");
        List<Span> out = new ArrayList<>();
        List<Loc> found = new ArrayList<>();
        String failure = null;
        switch (rule.target()) {
            case REQUEST_HEADER -> {
                int line = m.header(selector);
                if (line >= 0) found.add(at(m.headerValue(line), "header " + selector));
                else found.add(new Loc(m.endOfHeaders(), m.endOfHeaders(), selector + ": " + label, true, "adds header " + selector));
            }
            case REQUEST_REMOVE_HEADER -> {
                value = "(removed)";
                for (int line : m.headers(selector)) {
                    found.add(new Loc(m.lineStart(line), m.lineStart(line) + m.lineLength(line), null, false, "removes header " + selector));
                }
                if (found.isEmpty()) failure = "removes header " + selector + ": not present";
            }
            case REQUEST_COOKIE -> {
                List<Integer> lines = m.headers("Cookie");
                for (int line : lines) {
                    int[] header = m.headerValue(line);
                    int[] pair = pairValue(m.full, header[0], header[1], ';', selector, false);
                    if (pair != null) { found.add(at(pair, "cookie " + selector)); break; }
                }
                if (found.isEmpty() && lines.isEmpty()) {
                    found.add(new Loc(m.endOfHeaders(), m.endOfHeaders(), "Cookie: " + selector + "=" + label, true, "adds cookie " + selector));
                } else if (found.isEmpty()) {
                    int end = m.headerValue(lines.getFirst())[1];
                    found.add(new Loc(end, end, "; " + selector + "=" + label, false, "adds cookie " + selector));
                }
            }
            case REQUEST_QUERY_PARAMETER -> {
                String line = m.message.statusLine();
                int pathStart = line.indexOf(' ') + 1;
                int pathEnd = line.lastIndexOf(' ');
                if (pathEnd <= pathStart) pathEnd = line.length();
                int question = line.indexOf('?', pathStart);
                boolean hasQuery = question >= 0 && question < pathEnd;
                int[] pair = hasQuery ? pairValue(m.full, question + 1, pathEnd, '&', selector, true) : null;
                if (pair != null) found.add(at(pair, "query " + selector));
                else found.add(new Loc(pathEnd, pathEnd, (hasQuery ? "&" : "?") + selector + "=" + label, false, "adds query " + selector));
            }
            case REQUEST_FORM_FIELD -> {
                String notForm = InjectionService.notUrlencodedReason(m.message.headers(), m.message.body());
                int[] pair = notForm != null ? null : pairValue(m.full, m.bodyStart, m.full.length(), '&', selector, true);
                if (notForm != null) failure = "form " + selector + ": skipped, " + notForm;
                else if (pair != null) found.add(at(pair, "form " + selector));
                else {
                    int end = m.full.length();
                    found.add(new Loc(end, end, (m.message.body().isEmpty() ? "" : "&") + selector + "=" + label, false,
                            "adds form field " + selector));
                }
            }
            case REQUEST_JSON_PATH -> {
                String body = m.message.body();
                JsonBodyInjector.valueSpans(body, selector).forEach(span ->
                        found.add(at(m.bodySpan(unquoted(body, span)), "JSON " + selector)));
                if (found.isEmpty()) {
                    var creation = JsonBodyInjector.creationPoint(body, selector);
                    if (creation.isPresent()) {
                        int offset = m.bodyStart + creation.get().offset();
                        found.add(new Loc(offset, offset, jsonPhantom(creation.get().fields(), label), true,
                                "creates JSON " + selector));
                    } else {
                        failure = "JSON " + selector + ": no match";
                    }
                }
            }
            case REQUEST_REGEX_REPLACEMENT, REQUEST_FULL_REGEX_REPLACEMENT -> {
                boolean full = rule.target() == InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT;
                String detail = full ? "regex (whole request)" : "regex (body)";
                try {
                    Matcher matcher = Pattern.compile(selector).matcher(full ? m.full : m.message.body());
                    int base = full ? 0 : m.bodyStart;
                    while (matcher.find()) {
                        if (matcher.end() > matcher.start()) {
                            found.add(new Loc(base + matcher.start(), base + matcher.end(), null, false, detail));
                        }
                    }
                    if (found.isEmpty()) failure = detail + ": no match";
                } catch (PatternSyntaxException invalid) {
                    failure = detail + ": invalid regex";
                }
            }
            case REQUEST_RAW_BODY_APPEND -> found.add(new Loc(m.full.length(), m.full.length(), label, false, "appends to body"));
            case REQUEST_RAW_BODY_REPLACE -> {
                if (m.message.body().isEmpty()) found.add(new Loc(m.full.length(), m.full.length(), label, false, "replaces body"));
                else found.add(new Loc(m.bodyStart, m.full.length(), null, false, "replaces body"));
            }
            case REQUEST_AWS_SIGV4 -> {
                variable = rule.name();
                kind = Kind.INJECT;
                value = "(signature computed at send time)";
                for (String header : List.of("Authorization", "X-Amz-Date")) {
                    int line = m.header(header);
                    if (line >= 0) found.add(at(m.headerValue(line), "SigV4 replaces " + header));
                    else found.add(new Loc(m.endOfHeaders(), m.endOfHeaders(), header + ": "
                            + (header.equals("Authorization") ? "AWS4-HMAC-SHA256 Credential=…, Signature=…" : "(send time)"),
                            true, "SigV4 adds " + header));
                }
            }
            default -> failure = dev.nquangit.corestra.ui.component.EnumLabels.label(rule.target());
        }
        if (found.isEmpty()) {
            return List.of(new Span(-1, -1, Kind.NO_MATCH, rule.id(), rule.name(), variable, value,
                    Objects.requireNonNullElse(failure, "no match"), null, false));
        }
        for (Loc loc : found) {
            out.add(new Span(loc.start(), loc.end(), kind, rule.id(), rule.name(), variable, value, loc.detail(),
                    loc.phantom(), loc.ownLine()));
        }
        return out;
    }

    /** A rule location: an existing range, or an insertion point carrying phantom text. */
    private record Loc(int start, int end, String phantom, boolean ownLine, String detail) { }

    private static Loc at(int[] span, String detail) {
        return new Loc(span[0], span[1], null, false, detail);
    }

    /** What an inject rule writes, as shown in a phantom: the placeholder or template, not its value. */
    static String valueLabel(InjectRule rule) {
        return switch (rule.valueSourceType()) {
            case VARIABLE -> "{{" + rule.valueSourceKey() + "}}";
            case STATIC, TEMPLATE -> Objects.requireNonNullElse(rule.staticValue(), "");
            case INTERACTIVE -> "(asked at send time)";
        };
    }

    private static String jsonPhantom(List<String> fields, String label) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) out.append('{');
            out.append('"').append(fields.get(i)).append("\": ");
        }
        out.append(label);
        out.append("}".repeat(fields.size() - 1));
        return out.toString();
    }

    /** Renders a TEMPLATE value for the tooltip; the template itself when it needs send-time or missing values. */
    private static String preview(String template, Map<String, String> values) {
        if (template == null) return "";
        if (template.contains(InjectValueTemplate.TOTP_PREFIX)) return template; // never consume a TOTP time-step
        try {
            return InjectValueTemplate.render(template, values);
        } catch (RuntimeException unresolved) {
            return template;
        }
    }

    /** A JSON string's span without its quotes; other values unchanged. */
    static int[] unquoted(String text, int[] span) {
        if (span[1] - span[0] >= 2 && text.charAt(span[0]) == '"' && text.charAt(span[1] - 1) == '"') {
            return new int[] {span[0] + 1, span[1] - 1};
        }
        return span;
    }

    /** Value span of the {@code name=value} pair named {@code name} inside {@code text[from, to)}, or null. */
    static int[] pairValue(String text, int from, int to, char separator, String name, boolean urlDecode) {
        int position = from;
        while (position < to) {
            int end = text.indexOf(separator, position);
            if (end < 0 || end > to) end = to;
            int start = position;
            while (start < end && text.charAt(start) == ' ') start++;
            int equals = text.indexOf('=', start);
            boolean hasValue = equals >= 0 && equals < end;
            String key = text.substring(start, hasValue ? equals : end).strip();
            if (key.equals(name) || urlDecode && decode(key).equals(name)) {
                return hasValue ? new int[] {equals + 1, end} : new int[] {end, end};
            }
            position = end + 1;
        }
        return null;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return text;
        }
    }

    /** Offsets of the start line, header lines and body inside {@code regexInput(FULL_MESSAGE)}. */
    private static final class Layout {
        final HttpMessageSnapshot message;
        final String full;
        final int bodyStart;
        private final int[] lineStarts;
        private final int[] removedBefore;

        Layout(HttpMessageSnapshot message) {
            this.message = message;
            this.full = message.regexInput(ExtractRule.RegexSource.FULL_MESSAGE);
            this.bodyStart = full.length() - message.body().length();
            lineStarts = new int[message.headers().size()];
            int position = message.statusLine().length() + 2;
            for (int i = 0; i < lineStarts.length; i++) {
                lineStarts[i] = position;
                position += message.headers().get(i).length() + 2;
            }
            removedBefore = new int[full.length() + 1];
            int removed = 0;
            for (int i = 0; i < full.length(); i++) {
                removedBefore[i] = removed;
                if (full.charAt(i) == '\r' && i + 1 < full.length() && full.charAt(i + 1) == '\n') removed++;
            }
            removedBefore[full.length()] = removed;
        }

        int display(int offset) { return offset - removedBefore[offset]; }

        String displayText() { return full.replace("\r\n", "\n"); }

        int[] bodySpan(int[] span) { return new int[] {bodyStart + span[0], bodyStart + span[1]}; }

        int lineStart(int header) { return lineStarts[header]; }

        int lineLength(int header) { return message.headers().get(header).length(); }

        int header(String name) {
            List<Integer> lines = headers(name);
            return lines.isEmpty() ? -1 : lines.getFirst();
        }

        List<Integer> headers(String name) {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < message.headers().size(); i++) {
                String line = message.headers().get(i);
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase(name.strip())) out.add(i);
            }
            return out;
        }

        int[] headerValue(int header) {
            String line = message.headers().get(header);
            int start = line.indexOf(':') + 1;
            while (start < line.length() && line.charAt(start) == ' ') start++;
            int end = line.length();
            while (end > start && Character.isWhitespace(line.charAt(end - 1))) end--;
            return new int[] {lineStarts[header] + start, lineStarts[header] + end};
        }

        /** End of the last header line (of the start line when there are none): where a new header goes. */
        int endOfHeaders() {
            return lineStarts.length == 0 ? message.statusLine().length()
                    : lineStarts[lineStarts.length - 1] + lineLength(lineStarts.length - 1);
        }
    }
}
