package dev.nquangit.corestra.intel.flow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectRule.Target;
import dev.nquangit.corestra.flow.rule.RuleType;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.intel.RawHttpMessages;
import dev.nquangit.corestra.intel.SuggestionConfidence;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Suggests extract/inject rule pairs by matching values captured from earlier steps' responses
 * against the literal values in a later step's request.
 *
 * <p>Unlike name-based suggestions, this finds {@code Authorization: Bearer <token>} for an
 * {@code access_token} JSON field, CSRF tokens echoed into form fields, cookies, and identifiers
 * returned by one step and reused in a later step's path, query or JSON body. Values typed into an
 * earlier step's request and repeated in a later request are proposed as request-side extractors,
 * so editing the first request propagates; response sources win when both match. Analysis is
 * offline: it only reads each step's captured {@code lastResponseRaw} and request template.</p>
 *
 * <p>Page values (HTML {@code <input>}/{@code <meta>}, form action and {@code Location} parameters,
 * URL-encoded cookies) rank after JSON, header and cookie values and before request values. They are only
 * looked at when the target request sends them, so a page full of fields adds no noise.</p>
 */
public final class ValueCorrelationService {
    private static final int MAX_VALUES_PER_STEP = 2_000;
    private static final int MAX_JSON_DEPTH = 32;
    private static final int MAX_JSON_BODY_CHARS = 1_048_576;
    private static final int MAX_VALUE_CHARS = 4_096;
    /** SAMLResponse and ASP.NET __VIEWSTATE are routinely tens of KB, so page values may be longer. */
    private static final int MAX_PAGE_VALUE_CHARS = 262_144;
    private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final int MAX_ANCHOR_CHARS = 1_000;
    private static final Pattern LOCATION_SEPARATOR = Pattern.compile("[?&#]");
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern UUID_SHAPE = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern PATH_SAFE = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SCHEME_CREDENTIAL = Pattern.compile("([A-Za-z][A-Za-z0-9_-]*) +(\\S+)");
    private static final Set<String> COMMON_VALUES = Set.of(
            "true", "false", "null", "none", "ok", "success", "error", "failed", "active", "enabled",
            "disabled", "pending", "user", "admin", "default", "bearer", "json", "application/json");
    private static final Set<String> IGNORED_RESPONSE_HEADERS = Set.of(
            "date", "content-length", "content-type", "server", "connection", "cache-control", "expires",
            "pragma", "vary", "transfer-encoding", "last-modified", "accept-ranges", "keep-alive",
            "strict-transport-security", "x-content-type-options", "x-frame-options", "x-xss-protection",
            "content-security-policy", "referrer-policy", "permissions-policy", "age", "location",
            "content-encoding", "alt-svc", "via", "set-cookie");
    private static final Set<String> IGNORED_REQUEST_HEADERS = Set.of(
            "host", "content-length", "content-type", "accept", "accept-encoding", "accept-language",
            "user-agent", "connection", "origin", "referer", "cache-control", "pragma", "priority", "te",
            "upgrade-insecure-requests", "cookie", "dnt");

    private final ExtractionService extraction = new ExtractionService();
    private final ObjectMapper json = new ObjectMapper();
    private final ValueTransformService transforms = new ValueTransformService();

    /**
     * Finds correlations for one step.
     *
     * @param flow flow containing the step
     * @param targetStep step whose request should receive inject rules
     * @return suggestions ordered by confidence, then request position
     * @throws java.util.concurrent.CancellationException when the thread is interrupted: large flows take seconds
     */
    public List<CorrelationSuggestion> suggest(FlowDefinition flow, FlowStep targetStep) {
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(targetStep, "targetStep");
        List<FlowStep> earlier = earlierEnabledSteps(flow, targetStep);
        if (earlier.isEmpty()) {
            return List.of();
        }

        Map<String, ValueSource> existing = new LinkedHashMap<>();
        Map<String, ValueSource> candidates = new LinkedHashMap<>();
        Map<String, ValueSource> pageCandidates = new LinkedHashMap<>();
        Map<String, ValueSource> requestCandidates = new LinkedHashMap<>();
        List<RequestValue> targets = requestValues(targetStep.requestTemplate());
        Set<String> sentValues = new HashSet<>();
        List<String> allRequests = flow.steps().stream().filter(FlowStep::enabled)
                .map(step -> requestText(step.requestTemplate())).toList();
        Set<String> takenVariables = new HashSet<>();
        flow.steps().forEach(step -> step.extractRules()
                .forEach(rule -> takenVariables.add(rule.targetVariableName().toLowerCase(Locale.ROOT))));
        StringBuilder requestsSoFar = new StringBuilder();
        for (FlowStep step : earlier) {
            stopWhenInterrupted();
            requestsSoFar.append(requestText(step.requestTemplate())).append('\n');
            // Decoded, because a typed e-mail address is percent-encoded in the raw request text.
            requestValues(step.requestTemplate()).forEach(sent -> sentValues.add(sent.value()));
            HttpMessageSnapshot request = RawHttpMessages.request(step.requestTemplate());
            HttpMessageSnapshot response = RawHttpMessages.responseFromBase64(step.lastResponseRaw()).orElse(null);
            for (ExtractRule rule : step.extractRules()) {
                if (!rule.enabled()) {
                    continue;
                }
                ExtractionResult result = extraction.extract(rule, request, response);
                if (result.isSuccess() && eligible(result.value(), MAX_PAGE_VALUE_CHARS)) {
                    existing.put(result.value(), new ValueSource(step, rule.targetVariableName(), null,
                            echoed(result.value(), requestsSoFar), null, null));
                }
            }
            if (response != null) {
                for (ResponseValue value : responseValues(response)) {
                    if (existing.containsKey(value.value())) {
                        continue;
                    }
                    candidates.put(value.value(), new ValueSource(step, value.suggestedName(), value.rule(),
                            echoed(value.value(), requestsSoFar), response, null));
                }
                for (Map.Entry<String, ResponseValue> entry : pageValues(response, targets).entrySet()) {
                    ResponseValue value = entry.getValue();
                    boolean echoed = sentValues.contains(value.value()) || echoed(value.value(), requestsSoFar);
                    ValueSource known = pageCandidates.get(entry.getKey());
                    // A page or redirect that only passes a sent value on must not hide the response that created it.
                    if (known == null || known.echoed() || !echoed) {
                        pageCandidates.put(entry.getKey(), new ValueSource(step, value.suggestedName(), value.rule(),
                                echoed, response, value.where()));
                    }
                }
            }
            for (ResponseValue value : requestSourceValues(step.requestTemplate(), request)) {
                // A value sent by every request of a 3+ step flow (host, client id) is environment, not flow state.
                if (allRequests.size() >= 3 && allRequests.stream().allMatch(text -> text.contains(value.value()))) {
                    continue;
                }
                // The first request that sent the value is its origin.
                requestCandidates.putIfAbsent(value.value(),
                        new ValueSource(step, value.suggestedName(), value.rule(), false, request, null));
            }
        }
        List<Map<String, ValueSource>> sources = List.of(existing, candidates, requestCandidates);

        Set<String> alreadyInjected = new HashSet<>();
        targetStep.injectRules().forEach(rule -> alreadyInjected.add(slot(rule.target(), rule.targetSelector())));
        Map<String, String> allocatedNames = new LinkedHashMap<>();
        List<CorrelationSuggestion> suggestions = new ArrayList<>();
        Set<String> emitted = new HashSet<>();
        for (RequestValue location : targets) {
            stopWhenInterrupted();
            Match match = match(location, sources);
            if (match == null || match.source().fromRequest()) {
                ValueSource sameName = pageCandidates.get(named(location.value(), location.name()));
                Match page = sameName == null ? match(location, List.of(pageCandidates))
                        : new Match(location.value(), sameName);
                // A page that only repeats what an earlier request sent is not the origin of the value.
                // Nor does a doubtful one (a row id) hide the request where the user can edit it.
                if (page != null && (match == null || !page.source().echoed() && doubt(page, location) == null)) {
                    match = page;
                }
            }
            if (match == null) {
                continue;
            }
            Target target = location.target();
            String selector = location.selector(match.value());
            if (selector == null || alreadyInjected.contains(slot(target, selector))
                    || !emitted.add(slot(target, selector))) {
                continue;
            }
            ValueSource source = match.source();
            String variable = source.newRule() == null
                    ? source.variable()
                    : allocatedNames.computeIfAbsent(source.newRule().id(),
                    ignored -> uniqueName(source.variable(), takenVariables));
            ExtractRule newRule = source.newRule() == null ? null : withVariable(source.newRule(), variable);
            if (newRule != null && source.where() == null && !extractsExactly(newRule, source.snapshot(), match.value())) {
                continue; // only propose extractors that reproduce the value with the runtime extractor
            }
            InjectRule inject = location.injectRule(match.value(), variable);
            if (inject == null) {
                continue;
            }
            SuggestionConfidence confidence = confidence(match.value(), source.echoed());
            // A request-sent word with no digit (route segment, "graphql", client name) is a constant, not state.
            if (newRule != null && newRule.sourceSide() == ExtractRule.SourceSide.REQUEST
                    && match.value().chars().noneMatch(Character::isDigit)) {
                confidence = SuggestionConfidence.LOW;
            }
            String doubt = doubt(match, location);
            if (doubt != null) {
                confidence = SuggestionConfidence.LOW;
            }
            suggestions.add(new CorrelationSuggestion(
                    source.step().id(),
                    source.step().name(),
                    variable,
                    newRule,
                    inject,
                    location.description(),
                    preview(match.value()),
                    confidence,
                    reason(source, match.value()) + (doubt == null ? "" : "; not ticked: " + doubt)));
        }
        suggestions.sort((left, right) -> Integer.compare(left.confidence().ordinal(), right.confidence().ordinal()));
        return List.copyOf(suggestions);
    }

    private static void stopWhenInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Stopped");
        }
    }

    // ------------------------------------------------------------------ producers

    private List<ResponseValue> responseValues(HttpMessageSnapshot response) {
        List<ResponseValue> values = new ArrayList<>();
        Set<String> seenCookieNames = new HashSet<>();
        Set<String> seenHeaderNames = new HashSet<>();
        for (String line : response.headers()) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).strip();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("set-cookie")) {
                String pair = line.substring(colon + 1).strip().split(";", 2)[0];
                int equals = pair.indexOf('=');
                if (equals > 0 && seenCookieNames.add(pair.substring(0, equals).strip())) {
                    String cookie = pair.substring(0, equals).strip();
                    addVerified(values, response, ExtractorType.COOKIE, cookie, cookie);
                }
            } else if (!IGNORED_RESPONSE_HEADERS.contains(lower) && seenHeaderNames.add(lower)) {
                addVerified(values, response, ExtractorType.HEADER, name, headerVariable(name));
            }
        }
        String body = response.body();
        String trimmed = body.stripLeading();
        if ((trimmed.startsWith("{") || trimmed.startsWith("[")) && body.length() <= MAX_JSON_BODY_CHARS) {
            try {
                visitJson(json.readTree(body), "", new ArrayList<>(), values, response, 0);
            } catch (Exception ignored) {
                // Not JSON after all: cookies and headers are still analysed.
            }
        }
        return values;
    }

    /**
     * Values of the page or redirect that the target request sends, each with a verified extractor. A regex over a
     * large page is only run for those, so the cost follows the request, not the number of fields in the page.
     * Keyed by value, and by {@link #named} for a field the request sends under the same name.
     */
    private Map<String, ResponseValue> pageValues(HttpMessageSnapshot response, List<RequestValue> targets) {
        Set<String> sent = new HashSet<>();
        Set<String> names = new HashSet<>();
        List<String> headers = new ArrayList<>();
        for (RequestValue target : targets) {
            sent.add(target.value());
            names.add(target.name());
            if (target.kind() == RequestKind.HEADER) {
                headers.add(target.value());
            }
        }
        Predicate<String> wanted = value -> eligible(value, MAX_PAGE_VALUE_CHARS) && (sent.contains(value)
                || value.length() >= 8 && headers.stream().anyMatch(header -> containsAsToken(header, value)));

        Map<String, ResponseValue> values = new LinkedHashMap<>();
        Set<String> cookies = new HashSet<>();
        for (String line : response.headers()) {
            int colon = line.indexOf(':');
            String header = colon < 0 ? "" : line.substring(0, colon).strip();
            String content = line.substring(colon + 1).strip();
            if (header.equalsIgnoreCase("set-cookie")) {
                String pair = content.split(";", 2)[0];
                int equals = pair.indexOf('=');
                if (equals > 0 && pair.indexOf('%', equals) > 0 && cookies.add(pair.substring(0, equals).strip())) {
                    String cookie = pair.substring(0, equals).strip();
                    ExtractRule rule = new ExtractRule(UUID.randomUUID().toString(), "Extract value", true,
                            ExtractRule.SourceSide.RESPONSE, ExtractorType.COOKIE, cookie, "value", List.of("urldecode"));
                    ExtractionResult decoded = extraction.extract(rule, null, response);
                    if (decoded.isSuccess() && wanted.test(decoded.value())) {
                        values.putIfAbsent(decoded.value(), new ResponseValue(decoded.value(), cookie + "_decoded", rule,
                                "cookie '" + cookie + "', URL-decoded,"));
                    }
                }
            } else if (header.equalsIgnoreCase("location")) {
                addLocationParameters(content, response, wanted, names, values);
            }
        }
        String body = response.body();
        String start = body.length() > 64 ? body.substring(0, 64).stripLeading() : body.stripLeading();
        if (!start.startsWith("{") && !start.startsWith("[")) {
            addFields(body, response, wanted, names, values);
        }
        return values;
    }

    private void addLocationParameters(String location, HttpMessageSnapshot response, Predicate<String> wanted,
                                       Set<String> names, Map<String, ResponseValue> values) {
        String[] parts = LOCATION_SEPARATOR.split(location);
        for (int index = 1; index < parts.length; index++) {
            int equals = parts[index].indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String rawName = parts[index].substring(0, equals);
            String name = decode(rawName).orElse(rawName);
            String value = decode(parts[index].substring(equals + 1)).orElse("");
            String key = names.contains(name) ? named(value, name) : value;
            if (!wanted.test(value) || values.containsKey(key)) {
                continue;
            }
            ExtractRule rule = responseRegex("(?im)^Location:[^\\r\\n]*?[?&#]" + literal(rawName) + "=([^&#\\r\\n]+)",
                    1, ExtractRule.RegexSource.HEADERS, "urldecode");
            if (extractsExactly(rule, response, value)) {
                ResponseValue found = new ResponseValue(value, name, rule, "redirect (Location) parameter '" + name + "'");
                values.put(key, found);
                values.putIfAbsent(value, found);
            }
        }
    }

    private void addFields(String body, HttpMessageSnapshot response, Predicate<String> wanted, Set<String> names,
                           Map<String, ResponseValue> values) {
        Map<String, HtmlFields.Field> sameName = new LinkedHashMap<>();
        Map<String, HtmlFields.Field> anyName = new LinkedHashMap<>();
        Map<Map<String, String>, List<Anchor>> anchorsByForm = new IdentityHashMap<>();
        Map<FieldAnchor, HtmlFields.Field> holders = new HashMap<>();
        Set<FieldAnchor> ambiguous = new HashSet<>();
        HtmlFields.scan(body, field -> {
            for (Anchor anchor : anchorsByForm.computeIfAbsent(field.form(), ValueCorrelationService::anchors)) {
                FieldAnchor key = new FieldAnchor(fieldKey(field), anchor.attribute(), anchor.key());
                HtmlFields.Field other = holders.putIfAbsent(key, field);
                if (other != null && other.form() != field.form() && !other.value().equals(field.value())) {
                    ambiguous.add(key);
                }
            }
            String value = decoded(field, field.value());
            if (wanted.test(value)) {
                String name = decoded(field, field.name());
                if (names.contains(name)) {
                    sameName.putIfAbsent(named(value, name), field);
                } else {
                    anyName.putIfAbsent(value, field);
                }
            }
        });
        sameName.values().forEach(field -> addField(field, ambiguous, response, true, values));
        anyName.forEach((value, field) -> {
            if (!values.containsKey(value)) {
                addField(field, ambiguous, response, false, values);
            }
        });
    }

    private void addField(HtmlFields.Field field, Set<FieldAnchor> ambiguous, HttpMessageSnapshot response, boolean sameName,
                          Map<String, ResponseValue> values) {
        String value = decoded(field, field.value());
        String name = decoded(field, field.name());
        String where = (field.tag().equals("form") ? "form action parameter" : "HTML " + field.tag()) + " '" + name + "'";
        for (ExtractRule rule : fieldRules(field, ambiguous)) {
            if (extractsExactly(rule, response, value)) {
                ResponseValue found = new ResponseValue(value, name, rule, where);
                if (sameName) {
                    values.putIfAbsent(named(value, name), found);
                }
                values.putIfAbsent(value, found);
                return;
            }
        }
    }

    /** Key of a page value that also carries the name of the request field, so equal values keep their own source. */
    private static String named(String value, String name) {
        return value + "\u0000" + name;
    }

    private static String fieldKey(HtmlFields.Field field) {
        return field.tag() + " " + field.name().toLowerCase(Locale.ROOT);
    }

    /** The ways to say where a field is, widest first: anywhere in the page, then the form's action path, id and name. */
    private static List<Anchor> anchors(Map<String, String> form) {
        List<Anchor> anchors = new ArrayList<>(List.of(new Anchor("", "", "")));
        for (String key : List.of("action", "id", "name")) {
            // The query of an action often holds per-visit values, so only its path identifies the form.
            String text = form.getOrDefault(key, "");
            if (key.equals("action")) {
                text = text.split("[?#;]", 2)[0];
            }
            if (!text.isBlank() && text.length() <= MAX_ANCHOR_CHARS) {
                anchors.add(new Anchor(key, text, text.toLowerCase(Locale.ROOT))); // the rules ignore case
            }
        }
        return anchors;
    }

    /**
     * Rules that read a field by its name whatever the attribute order and quotes. A name that several forms use with
     * different values is only read inside its own form, found by the first of action, id and name that no other of
     * those forms has: otherwise a later response would silently yield the other form's value.
     *
     * <p>Every part stops at the next {@code <} or {@code >} and the walk through a form is possessive, so a scan
     * reads each character a fixed number of times and never overflows the stack.</p>
     */
    private static List<ExtractRule> fieldRules(HtmlFields.Field field, Set<FieldAnchor> ambiguous) {
        boolean parameter = field.tag().equals("form");
        // Followed by '&#' the value would go on with an entity: no match is better than half a value.
        String action = "[^<>]*?\\saction\\s*+=\\s*+[\"']?[^\"'<>\\s]*?[?&;#]" + literal(field.name())
                + "=([^&#\"'<>\\s]++)(?!&#)";
        String named = "<" + field.tag() + "\\b(?=" + attribute("name", field.name()) + "[\"'\\s/>])";
        String value = "[^<>]*?\\s" + HtmlFields.Field.valueAttribute(field.tag())
                + "\\s*+=\\s*+([\"']?)([^\"'<>]+?)\\1(?=\\s|/?>)";
        List<Anchor> usable = anchors(field.form()).stream()
                .filter(anchor -> !ambiguous.contains(new FieldAnchor(fieldKey(field), anchor.attribute(), anchor.key())))
                .toList();
        if (!usable.isEmpty() && usable.getFirst().attribute().isEmpty()) {
            return List.of(parameter
                    ? responseRegex("(?i)<form\\b" + action, 1, ExtractRule.RegexSource.BODY, "urldecode")
                    : responseRegex("(?i)" + named + value, 2, ExtractRule.RegexSource.BODY, "htmlDecode"));
        }
        List<ExtractRule> rules = new ArrayList<>();
        for (Anchor anchor : usable) {
            // Quoted, a blank does not end the value: name="login" is not name="login help".
            String text = literal(anchor.text());
            String query = anchor.attribute().equals("action") ? "?#;" : "";
            String form = "(?i)<form\\b(?=[^<>]*?\\s" + anchor.attribute() + "\\s*+=\\s*+(?:[\"']" + text + "[\"'" + query + "]|"
                    + text + "[\\s>" + query + "]))";
            rules.add(parameter
                    ? responseRegex(form + action, 1, ExtractRule.RegexSource.BODY, "urldecode")
                    : responseRegex(form + "(?:(?!</?form\\b|" + named + ")[\\s\\S])*+<" + field.tag() + "\\b" + value,
                    2, ExtractRule.RegexSource.BODY, "htmlDecode"));
        }
        return rules;
    }

    private static String attribute(String name, String value) {
        return "[^<>]*?\\s" + name + "\\s*+=\\s*+[\"']?" + literal(value);
    }

    private static String literal(String text) {
        return PLAIN_NAME.matcher(text).matches() ? text : Pattern.quote(text);
    }

    private static ExtractRule responseRegex(String pattern, int group, ExtractRule.RegexSource source, String transform) {
        return new ExtractRule(UUID.randomUUID().toString(), "Extract value", true, ExtractRule.SourceSide.RESPONSE,
                ExtractorType.REGEX, pattern, "value", List.of(transform), source, group, RuleType.EXTRACT);
    }

    /** A name or value as the browser sends it: an action parameter is percent-encoded inside the HTML attribute. */
    private String decoded(HtmlFields.Field field, String text) {
        String plain = htmlDecode(text);
        return field.tag().equals("form") ? decode(plain).orElse("") : plain;
    }

    private String htmlDecode(String text) {
        return text.indexOf('&') < 0 ? text : transforms.apply(text, List.of("htmlDecode")).value();
    }

    private void visitJson(JsonNode node, String pointer, List<String> names, List<ResponseValue> values,
                           HttpMessageSnapshot response, int depth) {
        if (node == null || node.isNull() || depth > MAX_JSON_DEPTH || values.size() >= MAX_VALUES_PER_STEP) {
            return;
        }
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                List<String> childNames = new ArrayList<>(names);
                childNames.add(field.getKey());
                visitJson(field.getValue(), pointer + "/" + escapePointer(field.getKey()), childNames, values,
                        response, depth + 1);
            }
        } else if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                visitJson(node.get(index), pointer + "/" + index, names, values, response, depth + 1);
            }
        } else if (node.isTextual() || node.isNumber()) {
            String value = node.asText();
            if (eligible(value)) {
                values.add(new ResponseValue(value, jsonVariable(names),
                        rule(ExtractorType.JSON_PATH, "pointer:" + pointer, "value")));
            }
        }
    }

    private void addVerified(List<ResponseValue> values, HttpMessageSnapshot response, ExtractorType type,
                             String selector, String suggestedName) {
        ExtractRule rule = rule(type, selector, "value");
        ExtractionResult result = extraction.extract(rule, null, response);
        if (result.isSuccess() && eligible(result.value())) {
            values.add(new ResponseValue(result.value(), suggestedName, rule));
        }
    }

    /**
     * Values an earlier request sends, each with a request-side extractor verified to reproduce it
     * from that request (same enumeration as the injection targets).
     */
    private List<ResponseValue> requestSourceValues(StoredRequestTemplate template, HttpMessageSnapshot request) {
        List<ResponseValue> values = new ArrayList<>();
        for (RequestValue location : requestValues(template)) {
            String value = location.value();
            String name = location.name();
            ExtractRule rule;
            String variable = name;
            if (location.kind() == RequestKind.HEADER) {
                Matcher credential = SCHEME_CREDENTIAL.matcher(value);
                variable = headerVariable(name);
                if (credential.matches()) { // "Bearer <token>": carry only the credential
                    value = credential.group(2);
                    rule = requestRegex("(?im)^" + Pattern.quote(name) + ":[ \\t]*" + Pattern.quote(credential.group(1))
                            + "[ \\t]+(\\S+)", ExtractRule.RegexSource.HEADERS, List.of());
                } else {
                    rule = requestRule(ExtractorType.HEADER, name);
                }
            } else if (location.kind() == RequestKind.PATH) {
                variable = name.isEmpty() ? "pathValue" : camel(new String[]{name, "id"});
                rule = requestRegex("^\\S+ /(?:[^/?# ]*/){" + location.segmentIndex() + "}([^/?# ]+)",
                        ExtractRule.RegexSource.HEADERS, List.of());
            } else {
                rule = switch (location.target()) {
                    case REQUEST_COOKIE -> requestRule(ExtractorType.COOKIE, name);
                    case REQUEST_JSON_PATH -> requestRule(ExtractorType.JSON_PATH, name);
                    case REQUEST_QUERY_PARAMETER -> requestRegex("^\\S+ [^ ?]*\\?(?:[^ #]*&)?" + Pattern.quote(name)
                            + "=([^&# ]*)", ExtractRule.RegexSource.HEADERS, List.of());
                    case REQUEST_FORM_FIELD -> requestRegex("(?:^|&)" + Pattern.quote(name) + "=([^&]*)",
                            ExtractRule.RegexSource.BODY, List.of());
                    default -> null;
                };
                if (location.target() == Target.REQUEST_JSON_PATH) {
                    variable = jsonVariable(List.of(name.replaceAll("\\[\\d+]", "").split("\\.")));
                }
            }
            if (rule == null || !eligible(value)) {
                continue;
            }
            if (!extractsExactly(rule, request, value)) {
                if (rule.extractorType() != ExtractorType.REGEX) {
                    continue;
                }
                // Query and form values are percent-encoded on the wire.
                rule = requestRegex(rule.sourceSelector(), rule.regexSource(), List.of("urldecode"));
                if (!extractsExactly(rule, request, value)) {
                    continue;
                }
            }
            values.add(new ResponseValue(value, variable, rule));
        }
        return values;
    }

    private static ExtractRule requestRule(ExtractorType type, String selector) {
        return new ExtractRule(UUID.randomUUID().toString(), "Extract value", true,
                ExtractRule.SourceSide.REQUEST, type, selector, "value", List.of());
    }

    private static ExtractRule requestRegex(String pattern, ExtractRule.RegexSource source, List<String> transforms) {
        return new ExtractRule(UUID.randomUUID().toString(), "Extract value", true, ExtractRule.SourceSide.REQUEST,
                ExtractorType.REGEX, pattern, "value", transforms, source, 1, RuleType.EXTRACT);
    }

    // ------------------------------------------------------------------ consumers

    private List<RequestValue> requestValues(StoredRequestTemplate request) {
        List<RequestValue> values = new ArrayList<>();
        String pathAndQuery = Objects.requireNonNullElse(request.pathAndQuery(), "");
        int queryStart = pathAndQuery.indexOf('?');
        String path = queryStart < 0 ? pathAndQuery : pathAndQuery.substring(0, queryStart);
        if (!path.contains("//") && path.startsWith("/")) {
            String[] segments = path.substring(1).split("/", -1);
            for (int index = 0; index < segments.length; index++) {
                if (!segments[index].isEmpty()) {
                    values.add(RequestValue.pathSegment(index, segments[index], index == 0 ? "" : segments[index - 1]));
                }
            }
        }
        if (queryStart >= 0) {
            String query = pathAndQuery.substring(queryStart + 1);
            int fragment = query.indexOf('#');
            for (Map.Entry<String, String> pair : pairs(fragment < 0 ? query : query.substring(0, fragment))) {
                values.add(RequestValue.exact(Target.REQUEST_QUERY_PARAMETER, pair.getKey(), pair.getValue(),
                        "Query " + pair.getKey()));
            }
        }
        String contentType = "";
        for (String line : request.headerLines()) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).strip();
            String value = line.substring(colon + 1).strip();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("content-type")) {
                contentType = value.toLowerCase(Locale.ROOT);
            }
            if (lower.equals("cookie")) {
                for (String part : value.split(";")) {
                    int equals = part.indexOf('=');
                    if (equals > 0) {
                        String cookie = part.substring(0, equals).strip();
                        values.add(RequestValue.exact(Target.REQUEST_COOKIE, cookie,
                                part.substring(equals + 1).strip(), "Cookie " + cookie));
                    }
                }
            } else if (!IGNORED_REQUEST_HEADERS.contains(lower) && !lower.startsWith("sec-")) {
                values.add(RequestValue.header(name, value));
            }
        }
        String body = Objects.requireNonNullElse(request.body(), "");
        if (contentType.contains("application/x-www-form-urlencoded")) {
            for (Map.Entry<String, String> pair : pairs(body)) {
                values.add(RequestValue.exact(Target.REQUEST_FORM_FIELD, pair.getKey(), pair.getValue(),
                        "Form " + pair.getKey()));
            }
        } else if (contentType.contains("json") || body.stripLeading().startsWith("{")) {
            try {
                JsonNode root = json.readTree(body);
                if (root != null && root.isObject()) {
                    collectJsonLeaves(root, "", values, 0);
                }
            } catch (Exception ignored) {
                // Malformed JSON bodies cannot receive structured JSON injection.
            }
        }
        return values;
    }

    private void collectJsonLeaves(JsonNode node, String path, List<RequestValue> values, int depth) {
        if (node == null || depth > MAX_JSON_DEPTH) {
            return;
        }
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                String key = field.getKey();
                if (key.isEmpty() || key.contains(".") || key.contains("[") || key.contains("]") || key.startsWith("$")
                        || key.chars().allMatch(Character::isDigit)) {
                    continue;
                }
                collectJsonLeaves(field.getValue(), path.isEmpty() ? key : path + "." + key, values, depth + 1);
            }
        } else if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                collectJsonLeaves(node.get(index), path + "[" + index + "]", values, depth + 1);
            }
        } else if ((node.isTextual() || node.isNumber()) && !path.isEmpty()) {
            values.add(node.isNumber()
                    ? new RequestValue(RequestKind.EXACT, Target.REQUEST_JSON_PATH, path, node.asText(), -1,
                    "JSON " + path + " (number)", List.of("number"))
                    : RequestValue.exact(Target.REQUEST_JSON_PATH, path, node.asText(), "JSON " + path));
        }
    }

    private Match match(RequestValue location, List<Map<String, ValueSource>> ordered) {
        if (location.kind() == RequestKind.HEADER) {
            Match exact = lookup(location.value(), ordered);
            if (exact != null) {
                return exact;
            }
            Match best = null;
            for (Map<String, ValueSource> sources : ordered) {
                for (Map.Entry<String, ValueSource> entry : sources.entrySet()) {
                    String value = entry.getKey();
                    if (value.length() >= 8 && containsAsToken(location.value(), value)
                            && (best == null || value.length() > best.value().length())) {
                        best = new Match(value, entry.getValue());
                    }
                }
                if (best != null) {
                    return best;
                }
            }
            return null;
        }
        return lookup(location.value(), ordered);
    }

    private static Match lookup(String value, List<Map<String, ValueSource>> ordered) {
        if (!eligible(value, MAX_PAGE_VALUE_CHARS)) {
            return null;
        }
        for (Map<String, ValueSource> sources : ordered) {
            ValueSource source = sources.get(value);
            if (source != null) {
                return new Match(value, source);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ helpers

    /** True for a value specific enough to correlate: not blank, short, common or a bare decimal/date. */
    public static boolean eligible(String value) {
        return eligible(value, MAX_VALUE_CHARS);
    }

    private static boolean eligible(String value, int maxChars) {
        if (value == null) {
            return false;
        }
        String trimmed = value.strip();
        if (!trimmed.equals(value) || trimmed.isEmpty() || trimmed.length() > maxChars) {
            return false;
        }
        if (trimmed.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        if (COMMON_VALUES.contains(trimmed.toLowerCase(Locale.ROOT))) {
            return false;
        }
        boolean digitsOnly = trimmed.chars().allMatch(Character::isDigit);
        if (digitsOnly) {
            return trimmed.length() >= 3;
        }
        if (trimmed.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.' || ch == '-')) {
            return false; // decimals, negative numbers, dates such as 2024-01-01 are too ambiguous
        }
        return trimmed.length() >= 5;
    }

    private static SuggestionConfidence confidence(String value, boolean echoed) {
        if (echoed) {
            return SuggestionConfidence.LOW;
        }
        if (JWT.matcher(value).matches() || UUID_SHAPE.matcher(value).matches()) {
            return SuggestionConfidence.HIGH;
        }
        boolean hasLetter = value.chars().anyMatch(Character::isLetter);
        boolean hasDigit = value.chars().anyMatch(Character::isDigit);
        if (value.length() >= 16 && hasLetter && hasDigit) {
            return SuggestionConfidence.HIGH;
        }
        if (value.length() >= 6 || value.chars().allMatch(Character::isDigit)) {
            return SuggestionConfidence.MEDIUM;
        }
        return SuggestionConfidence.LOW;
    }

    /**
     * A word such as {@code Login}, {@code webapp} or a plain URL: the same on every visit, unlike a token. A mixed-case
     * value of 8+ letters under the same name may be a short random id (Keycloak {@code tab_id}), so it is not one.
     */
    private static boolean looksConstant(String value, boolean sameName) {
        return value.chars().noneMatch(Character::isDigit) && (value.length() < (sameName ? 8 : 16)
                || value.equals(value.toLowerCase(Locale.ROOT)) || value.equals(value.toUpperCase(Locale.ROOT)));
    }

    /**
     * Why a value of a page or redirect must not be applied unless the user ticks it, or null. A number in a page is
     * often a row id: once the list changes, the rule would act on another object. Under another name only a token-like
     * value counts, also once it is extracted; a decoded cookie always goes to another name.
     */
    private static String doubt(Match match, RequestValue location) {
        ValueSource source = match.source();
        String value = match.value();
        ExtractRule rule = source.newRule() != null ? source.newRule() : source.step().extractRules().stream()
                .filter(existing -> existing.targetVariableName().equals(source.variable())).findFirst().orElse(null);
        if (rule == null || rule.sourceSide() == ExtractRule.SourceSide.REQUEST
                || source.where() == null && (source.newRule() != null || rule.extractorType() != ExtractorType.REGEX)) {
            return null;
        }
        boolean sameName = source.newRule() != null ? location.name().equalsIgnoreCase(source.variable())
                : withoutSuffix(location.name()).equalsIgnoreCase(withoutSuffix(source.variable()));
        if (source.newRule() != null) {
            if (looksConstant(value, sameName)) {
                return "it looks like a fixed word";
            }
            if (rule.extractorType() == ExtractorType.COOKIE) {
                return null;
            }
            if (rule.regexSource() == ExtractRule.RegexSource.BODY && value.chars().allMatch(Character::isDigit)) {
                return "a number read from a page may belong to another row next time";
            }
        }
        return sameName || confidence(value, false) == SuggestionConfidence.HIGH ? null
                : "the page has it under another name and it does not look like a token";
    }

    /** A name as {@link #uniqueName} spells it, without the number that tells later extractors apart. */
    private static String withoutSuffix(String name) {
        return name.replaceAll("[^A-Za-z0-9_-]", "_").replaceFirst("(?<=\\D)\\d+$", "");
    }

    private static String reason(ValueSource source, String value) {
        String origin = source.newRule() == null
                ? "extractor {{" + source.variable() + "}} of step '" + source.step().name() + "' yields this value"
                : source.newRule().sourceSide() == ExtractRule.SourceSide.REQUEST
                ? "request of step '" + source.step().name() + "' sends this value; editing it there propagates here"
                : (source.where() == null ? "" : source.where() + " in the ") + "captured response of step '"
                + source.step().name() + "' contains this value";
        if (source.echoed()) {
            return origin + "; the value also appears in an earlier request, so it may be a fixed input";
        }
        return origin + " (" + value.length() + " chars)";
    }

    private boolean extractsExactly(ExtractRule rule, HttpMessageSnapshot snapshot, String expected) {
        if (snapshot == null) {
            return false;
        }
        boolean request = rule.sourceSide() == ExtractRule.SourceSide.REQUEST;
        ExtractionResult result = extraction.extract(rule, request ? snapshot : null, request ? null : snapshot);
        return result.isSuccess() && expected.equals(result.value());
    }

    private static boolean echoed(String value, StringBuilder requestsSoFar) {
        return requestsSoFar.indexOf(value) >= 0;
    }

    private static String requestText(StoredRequestTemplate request) {
        return request.method() + " " + request.pathAndQuery() + "\n"
                + String.join("\n", request.headerLines()) + "\n\n" + request.body();
    }

    private static boolean containsAsToken(String haystack, String needle) {
        int index = haystack.indexOf(needle);
        while (index >= 0) {
            boolean leftOk = index == 0 || !Character.isLetterOrDigit(haystack.charAt(index - 1));
            int end = index + needle.length();
            boolean rightOk = end == haystack.length() || !Character.isLetterOrDigit(haystack.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            index = haystack.indexOf(needle, index + 1);
        }
        return false;
    }

    private static List<FlowStep> earlierEnabledSteps(FlowDefinition flow, FlowStep targetStep) {
        List<FlowStep> earlier = new ArrayList<>();
        for (FlowStep step : flow.steps()) {
            if (step.id().equals(targetStep.id())) {
                return earlier;
            }
            if (step.enabled()) {
                earlier.add(step);
            }
        }
        return List.of();
    }

    private static List<Map.Entry<String, String>> pairs(String encoded) {
        List<Map.Entry<String, String>> pairs = new ArrayList<>();
        if (encoded == null || encoded.isBlank()) {
            return pairs;
        }
        for (String pair : encoded.split("&")) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            Optional<String> name = decode(pair.substring(0, equals));
            Optional<String> value = decode(pair.substring(equals + 1));
            if (name.isPresent() && value.isPresent()) {
                pairs.add(Map.entry(name.get(), value.get()));
            }
        }
        return pairs;
    }

    private static Optional<String> decode(String value) {
        try {
            return Optional.of(URLDecoder.decode(value, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static String slot(Target target, String selector) {
        String normalized = target == Target.REQUEST_HEADER ? selector.toLowerCase(Locale.ROOT) : selector;
        return target + "\u0000" + normalized;
    }

    private static ExtractRule rule(ExtractorType type, String selector, String variable) {
        return new ExtractRule(UUID.randomUUID().toString(), "Extract " + variable, true,
                ExtractRule.SourceSide.RESPONSE, type, selector, variable, List.of());
    }

    private static ExtractRule withVariable(ExtractRule template, String variable) {
        return new ExtractRule(template.id(), "Extract " + variable + " (suggested)", true,
                template.sourceSide(), template.extractorType(), template.sourceSelector(), variable,
                template.transformChain(), template.regexSource(), template.regexGroupIndex(), RuleType.EXTRACT);
    }

    private static String uniqueName(String base, Set<String> taken) {
        String cleaned = base.replaceAll("[^A-Za-z0-9_-]", "_"); // dots would read as a variable store
        if (cleaned.isBlank() || cleaned.chars().allMatch(ch -> ch == '_')) {
            cleaned = "value";
        }
        String name = cleaned;
        for (int suffix = 2; taken.contains(name.toLowerCase(Locale.ROOT)); suffix++) {
            name = cleaned + suffix;
        }
        taken.add(name.toLowerCase(Locale.ROOT));
        return name;
    }

    static String headerVariable(String header) {
        String stripped = header.toLowerCase(Locale.ROOT).startsWith("x-") ? header.substring(2) : header;
        return camel(stripped.split("[-_]"));
    }

    static String jsonVariable(List<String> names) {
        if (names.isEmpty()) {
            return "value";
        }
        String last = names.getLast();
        if (names.size() >= 2 && (last.equalsIgnoreCase("id") || last.equalsIgnoreCase("uuid"))) {
            return camel(new String[]{names.get(names.size() - 2), last});
        }
        return last;
    }

    private static String camel(String[] parts) {
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            String lower = part.toLowerCase(Locale.ROOT);
            if (result.isEmpty()) {
                result.append(part.equals(part.toUpperCase(Locale.ROOT)) ? lower : Character.toLowerCase(part.charAt(0))
                        + part.substring(1));
            } else {
                result.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
            }
        }
        return result.isEmpty() ? "value" : result.toString();
    }

    static String preview(String value) {
        return value.length() <= MAX_VALUE_CHARS ? value
                : value.substring(0, 200) + "… (" + value.length() + " chars)";
    }

    private static String escapePointer(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }

    // ------------------------------------------------------------------ records

    /**
     * {@code snapshot} is the message {@code newRule} reads (request or response side); {@code where} names the place
     * of a page value and is null for every other source.
     */
    private record ValueSource(FlowStep step, String variable, ExtractRule newRule, boolean echoed,
                               HttpMessageSnapshot snapshot, String where) {
        boolean fromRequest() {
            return newRule != null && newRule.sourceSide() == ExtractRule.SourceSide.REQUEST;
        }
    }

    /** Attribute of a form that tells it apart ({@code key} = text in lower case); empty for "anywhere in the page". */
    private record Anchor(String attribute, String text, String key) {
    }

    private record FieldAnchor(String field, String attribute, String key) {
    }

    private record ResponseValue(String value, String suggestedName, ExtractRule rule, String where) {
        ResponseValue(String value, String suggestedName, ExtractRule rule) {
            this(value, suggestedName, rule, null);
        }
    }

    private record Match(String value, ValueSource source) {
    }

    private enum RequestKind { EXACT, HEADER, PATH }

    /** {@code transforms} are added to an EXACT rule: {@code number} keeps a numeric JSON field numeric. */
    private record RequestValue(RequestKind kind, Target target, String name, String value, int segmentIndex,
                                String description, List<String> transforms) {
        RequestValue(RequestKind kind, Target target, String name, String value, int segmentIndex, String description) {
            this(kind, target, name, value, segmentIndex, description, List.of());
        }

        static RequestValue exact(Target target, String name, String value, String description) {
            return new RequestValue(RequestKind.EXACT, target, name, value, -1, description);
        }

        static RequestValue header(String name, String value) {
            return new RequestValue(RequestKind.HEADER, Target.REQUEST_HEADER, name, value, -1, "Header " + name);
        }

        static RequestValue pathSegment(int index, String value, String previousSegment) {
            return new RequestValue(RequestKind.PATH, Target.REQUEST_FULL_REGEX_REPLACEMENT, previousSegment, value, index,
                    "Path segment " + (index + 1));
        }

        String selector(String matchedValue) {
            if (kind == RequestKind.PATH) {
                if (!PATH_SAFE.matcher(matchedValue).matches()) {
                    return null;
                }
                // Lookarounds keep the match to the segment itself, so the rule can use a literal
                // VARIABLE value (no $-group syntax for runtime values to break).
                // Java look-behinds need an obvious maximum length, so earlier segments are unrolled.
                return "(?<=^\\S{1,24} /" + "[^/?# ]{0,512}/".repeat(segmentIndex) + ")"
                        + Pattern.quote(matchedValue) + "(?=[/?# ])";
            }
            return name;
        }

        InjectRule injectRule(String matchedValue, String variable) {
            String id = UUID.randomUUID().toString();
            String ruleName = "Inject {{" + variable + "}} into " + description;
            return switch (kind) {
                case EXACT -> new InjectRule(id, ruleName, true, target, name,
                        InjectRule.ValueSourceType.VARIABLE, variable, "", InjectRule.WriteStrategy.OVERWRITE, transforms);
                case HEADER -> {
                    if (value.equals(matchedValue)) {
                        yield new InjectRule(id, ruleName, true, target, name,
                                InjectRule.ValueSourceType.VARIABLE, variable, "", InjectRule.WriteStrategy.OVERWRITE);
                    }
                    if (value.contains("{") || value.contains("}") || value.indexOf(matchedValue) != value.lastIndexOf(matchedValue)) {
                        yield null;
                    }
                    yield new InjectRule(id, ruleName, true, target, name, InjectRule.ValueSourceType.TEMPLATE, "",
                            value.replace(matchedValue, "{{" + variable + "}}"), InjectRule.WriteStrategy.OVERWRITE);
                }
                case PATH -> {
                    String selector = selector(matchedValue);
                    // urlencode keeps a later runtime value with '/', '?' or spaces inside its segment.
                    yield selector == null ? null : new InjectRule(id, ruleName, true, target, selector,
                            InjectRule.ValueSourceType.VARIABLE, variable, "",
                            InjectRule.WriteStrategy.OVERWRITE, List.of("urlencode"));
                }
            };
        }
    }
}
