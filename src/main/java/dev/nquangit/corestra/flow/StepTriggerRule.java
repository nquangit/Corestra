package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.http.json.JsonPathSelector;
import dev.nquangit.corestra.session.SessionExecutionBinding;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Per-step auto-trigger rule.
 *
 * <p>When {@link #enabled()} and an incoming HTTP request matches ALL {@link #criteria()}, the
 * Corestra HTTP handler:
 * <ol>
 *   <li>Runs all enabled steps before this one (prerequisites) using their stored templates,
 *       building up the variable context.</li>
 *   <li>Applies this step's extract rules to the <em>live incoming request</em>.</li>
 *   <li>Applies this step's inject rules to the <em>live incoming request</em>.</li>
 *   <li>Forwards the modified request.</li>
 * </ol>
 *
 * <p>An empty {@link #criteria()} list means "match all requests". An empty
 * {@link #allowedToolTypes()} list means "all ordinary tools"; Extensions requires
 * an explicit EXTENSIONS/EXTENDER entry. Criteria are AND-ed ({@link MatchMode#ALL}) or OR-ed ({@link MatchMode#ANY}).
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
@JsonIgnoreProperties(ignoreUnknown = true)
public final class StepTriggerRule {
    /** Explicit empty selection; an absent/empty legacy list still selects all ordinary tools. */
    public static final String NO_TOOLS = "NONE";

    public enum ExecutionScope {
        MATCHED_STEP,
        STOP_AT_STEP,
        FULL_FLOW
    }

    /** How criteria combine: ALL (AND, the default) or ANY (OR). */
    public enum MatchMode {
        ALL,
        ANY
    }

    private final boolean enabled;
    private final List<String> allowedToolTypes;
    private final List<MatchCriterion> criteria;
    private final ExecutionScope scope;
    private final String stopAtStepId;
    private final boolean inheritSession;
    private final List<String> sessionOrigins;
    private final TriggerInputBindings inputBindings;
    private final MatchMode matchMode;
    private final TriggerAggregation aggregation;
    private final String sessionProviderId;
    private final boolean replaceSession;

    /** Creates a trigger with optional execution-wide session inheritance and exact extra origins. */
    @JsonCreator
    public StepTriggerRule(
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("allowedToolTypes") List<String> allowedToolTypes,
            @JsonProperty("criteria") List<MatchCriterion> criteria,
            @JsonProperty("scope") ExecutionScope scope,
            @JsonProperty("stopAtStepId") String stopAtStepId,
            @JsonProperty("inheritSession") boolean inheritSession,
            @JsonProperty("sessionOrigins") List<String> sessionOrigins,
            @JsonProperty("inputBindings") TriggerInputBindings inputBindings,
            @JsonProperty("matchMode") MatchMode matchMode,
            @JsonProperty("aggregation") TriggerAggregation aggregation,
            @JsonProperty("sessionProviderId") String sessionProviderId,
            @JsonProperty("replaceSession") boolean replaceSession) {
        this.replaceSession = replaceSession;
        this.sessionProviderId = sessionProviderId == null ? "" : sessionProviderId.strip();
        this.aggregation = Objects.requireNonNullElse(aggregation, TriggerAggregation.disabled());
        this.matchMode = Objects.requireNonNullElse(matchMode, MatchMode.ALL);
        this.inputBindings = Objects.requireNonNullElseGet(inputBindings, TriggerInputBindings::none);
        this.inheritSession = inheritSession;
        this.sessionOrigins = (sessionOrigins == null ? List.<String>of() : sessionOrigins).stream()
                .map(SessionExecutionBinding::normalizeOrigin).distinct().toList();
        this.enabled = enabled;
        this.allowedToolTypes = normalizeList(allowedToolTypes);
        this.criteria = criteria == null ? List.of()
                : List.copyOf(new ArrayList<>(criteria));
        this.scope = scope != null ? scope : ExecutionScope.MATCHED_STEP;
        String rawStopId = stopAtStepId == null ? "" : stopAtStepId.strip();
        this.stopAtStepId = (this.scope == ExecutionScope.STOP_AT_STEP) ? rawStopId : "";
    }

    /** Creates a trigger that never replaces the sign-in of the request's session. */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria, ExecutionScope scope,
                           String stopAtStepId, boolean inheritSession, List<String> origins, TriggerInputBindings inputs,
                           MatchMode matchMode, TriggerAggregation aggregation, String sessionProviderId) {
        this(enabled, tools, criteria, scope, stopAtStepId, inheritSession, origins, inputs, matchMode, aggregation,
                sessionProviderId, false);
    }

    /** Creates a trigger whose inherited session is the Session profile applied to the request. */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria, ExecutionScope scope,
                           String stopAtStepId, boolean inheritSession, List<String> origins, TriggerInputBindings inputs,
                           MatchMode matchMode, TriggerAggregation aggregation) {
        this(enabled, tools, criteria, scope, stopAtStepId, inheritSession, origins, inputs, matchMode, aggregation, "");
    }

    /** Creates a trigger without live-response aggregation. */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria, ExecutionScope scope,
                           String stopAtStepId, boolean inheritSession, List<String> origins, TriggerInputBindings inputs,
                           MatchMode matchMode) {
        this(enabled, tools, criteria, scope, stopAtStepId, inheritSession, origins, inputs, matchMode, null);
    }

    /** Creates a trigger whose criteria are all required (match mode ALL). */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria, ExecutionScope scope,
                           String stopAtStepId, boolean inheritSession, List<String> origins, TriggerInputBindings inputs) {
        this(enabled, tools, criteria, scope, stopAtStepId, inheritSession, origins, inputs, MatchMode.ALL);
    }

    /** Creates a trigger without profile inputs, compatible with existing callers. */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria,
                           ExecutionScope scope, String stopAtStepId, boolean inheritSession, List<String> origins) {
        this(enabled, tools, criteria, scope, stopAtStepId, inheritSession, origins, TriggerInputBindings.none());
    }

    /** Returns inputs supplied only to automatic executions of this trigger. */
    public TriggerInputBindings inputBindings() { return inputBindings; }

    /** Creates a legacy trigger without session inheritance. */
    public StepTriggerRule(boolean enabled, List<String> tools, List<MatchCriterion> criteria,
                           ExecutionScope scope, String stopAtStepId) {
        this(enabled, tools, criteria, scope, stopAtStepId, false, List.of());
    }

    /** Whether all executed steps must use the initiating request's session. */
    public boolean inheritSession() { return inheritSession; }

    /**
     * Auth Provider whose injection rules say where the triggering request carries its own session; blank = the
     * session is the Session profile applied to that request. Only used while {@link #inheritSession()}.
     */
    public String sessionProviderId() { return sessionProviderId; }

    /**
     * Whether this step's rules may put another sign-in over the one Session Handler applied to the request. Off (the
     * default): such a request is stopped, because it would leave as another user than its session names.
     */
    public boolean replaceSession() { return replaceSession; }

    /** Whether the run needs the Session profile the Session Handler applied to the triggering request. */
    public boolean inheritsProfileSession() { return inheritSession && sessionProviderId.isEmpty(); }

    /** Additional exact origins explicitly allowed to receive the inherited authentication. */
    public List<String> sessionOrigins() { return sessionOrigins; }

    /** Backward-compatible 3-arg constructor — scope defaults to MATCHED_STEP. */
    public StepTriggerRule(boolean enabled, List<String> allowedToolTypes, List<MatchCriterion> criteria) {
        this(enabled, allowedToolTypes, criteria, null, null);
    }

    /** Returns a disabled rule with no criteria. */
    public static StepTriggerRule disabled() {
        return new StepTriggerRule(false, List.of(), List.of());
    }

    /**
     * Returns a disabled rule pre-populated with {@link #criteriaFromTemplate} (Method, Host, Path of the captured
     * request).
     *
     * @param template the captured request template
     * @return a pre-populated, disabled rule
     */
    public static StepTriggerRule fromTemplate(StoredRequestTemplate template) {
        return new StepTriggerRule(false, List.of(), criteriaFromTemplate(template));
    }

    /**
     * Match rules that recognise the request of {@code template}: exact Method, then Host and Path (no query), all
     * exact (anchored; host and path are {@link Pattern#quote} literals, so /login does not match /login2); empty parts are skipped and a null template gives none.
     */
    public static List<MatchCriterion> criteriaFromTemplate(StoredRequestTemplate template) {
        if (template == null) return List.of();
        List<MatchCriterion> criteria = new ArrayList<>();
        String method = methodPattern(template.method() == null ? List.of() : List.of(template.method()));
        if (!method.isEmpty()) criteria.add(new MatchCriterion(MatchCriterion.MatchType.METHOD, "", method));
        String host = template.host();
        if (host != null && !host.isEmpty()) {
            criteria.add(new MatchCriterion(MatchCriterion.MatchType.HOST, "", "^" + Pattern.quote(host) + "$"));
        }
        String pathAndQuery = template.pathAndQuery() != null ? template.pathAndQuery() : "";
        int qIdx = pathAndQuery.indexOf('?');
        String pathOnly = qIdx >= 0 ? pathAndQuery.substring(0, qIdx) : pathAndQuery;
        if (!pathOnly.isEmpty()) {
            criteria.add(new MatchCriterion(MatchCriterion.MatchType.PATH, "", "^" + Pattern.quote(pathOnly) + "$"));
        }
        return List.copyOf(criteria);
    }

    // ── Accessors ─────────────────────────────────────────────────────────────

    public boolean enabled() { return enabled; }
    public List<String> allowedToolTypes() { return allowedToolTypes; }
    public List<MatchCriterion> criteria() { return criteria; }
    public ExecutionScope scope() { return scope; }
    public String stopAtStepId() { return stopAtStepId; }
    public MatchMode matchMode() { return matchMode; }
    /** What this trigger adds to the live response; {@link TriggerAggregation#disabled()} when absent. */
    public TriggerAggregation aggregation() { return aggregation; }

    /** Copy with another live-response aggregation; every other field is kept. */
    public StepTriggerRule withAggregation(TriggerAggregation value) {
        return new StepTriggerRule(enabled, allowedToolTypes, criteria, scope, stopAtStepId, inheritSession, sessionOrigins,
                inputBindings, matchMode, value, sessionProviderId, replaceSession);
    }

    /** Copy with other match rules; every other field is kept. */
    public StepTriggerRule withCriteria(List<MatchCriterion> value) {
        return new StepTriggerRule(enabled, allowedToolTypes, value, scope, stopAtStepId, inheritSession, sessionOrigins,
                inputBindings, matchMode, aggregation, sessionProviderId, replaceSession);
    }

    // ── Matching ──────────────────────────────────────────────────────────────

    /**
     * Returns {@code true} when the rule is satisfied by the given request attributes.
     * ALL criteria must match; an empty criteria list matches everything.
     *
     * @param toolTypeName Burp ToolType.name() (e.g. "PROXY")
     * @param host         request host
     * @param path         request path without query string
     * @param headers      all headers as "Name: Value" strings
     * @param body         request body text
     */
    public boolean matches(String toolTypeName, String host, String path,
                           List<String> headers, String body) {
        return matchesRequest(toolTypeName, "", host, path, headers, body);
    }

    /**
     * Returns whether this rule matches a complete live request, including its HTTP method.
     * The older overload remains for source compatibility; a METHOD criterion deliberately
     * does not match when that overload has no method available. The query is unknown here
     * (see {@link #matchesRequest(String, String, String, String, String, List, String)}).
     */
    public boolean matchesRequest(String toolTypeName, String method, String host, String path,
                                  List<String> headers, String body) {
        return matchesRequest(toolTypeName, method, host, path, null, headers, body);
    }

    /**
     * Returns whether this rule matches a live request.
     *
     * @param query raw query string without {@code ?}; {@code null} means unknown, in which case
     *              QUERY/URL/PARAMETER criteria count as satisfied (callers without the query only
     *              use matching as a permissive pre-check)
     */
    public boolean matchesRequest(String toolTypeName, String method, String host, String path, String query,
                                  List<String> headers, String body) {
        if (!isToolAllowed(toolTypeName)) return false;
        if (criteria.isEmpty()) return true;
        boolean any = matchMode == MatchMode.ANY;
        for (MatchCriterion c : criteria) {
            if (c.matchesRequest(method, host, path, query, headers, body) == any) return any;
        }
        return !any;
    }

    private boolean isToolAllowed(String typeName) {
        if ("EXTENSIONS".equals(typeName)) {
            return allowedToolTypes.contains("EXTENSIONS") || allowedToolTypes.contains("EXTENDER");
        }
        return allowedToolTypes.isEmpty() || allowedToolTypes.contains(typeName);
    }

    // ── equals / hashCode / toString ──────────────────────────────────────────

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StepTriggerRule that)) return false;
        return enabled == that.enabled
                && inheritSession == that.inheritSession
                && sessionOrigins.equals(that.sessionOrigins)
                && inputBindings.equals(that.inputBindings)
                && Objects.equals(allowedToolTypes, that.allowedToolTypes)
                && Objects.equals(criteria, that.criteria)
                && scope == that.scope
                && Objects.equals(stopAtStepId, that.stopAtStepId)
                && matchMode == that.matchMode
                && aggregation.equals(that.aggregation)
                && sessionProviderId.equals(that.sessionProviderId)
                && replaceSession == that.replaceSession;
    }

    @Override
    public int hashCode() {
        return Objects.hash(enabled, allowedToolTypes, criteria, scope, stopAtStepId, inheritSession, sessionOrigins, inputBindings, matchMode, aggregation, sessionProviderId, replaceSession);
    }

    @Override
    public String toString() {
        return "StepTriggerRule{enabled=" + enabled
                + ", allowedToolTypes=" + allowedToolTypes
                + ", matchMode=" + matchMode
                + ", criteria=" + criteria
                + ", scope=" + scope
                + ", stopAtStepId='" + stopAtStepId + "'}";
    }

    // ── Inner class: MatchCriterion ───────────────────────────────────────────

    /**
     * A single match criterion — one aspect of the request that must match a regex pattern.
     * Multiple criteria are AND-ed together in a {@link StepTriggerRule}.
     */
    @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
    public static final class MatchCriterion {

        /** The part of the request this criterion inspects. */
        public enum MatchType {
            /** Matches the request HTTP method, for example {@code ^POST$}. */
            METHOD,
            /** Matches against the request host. */
            HOST,
            /** Matches against the request path (no query string). */
            PATH,
            /** Matches against a specific request header's value. */
            HEADER,
            /** Matches against the full request body text. */
            BODY,
            /** Matches the raw query string (without {@code ?}). */
            QUERY,
            /** Matches the path plus {@code ?query} when present. */
            URL,
            /** Matches the value of the cookie named by the selector (an absent cookie never matches). */
            COOKIE,
            /** Matches the value of a query or urlencoded form parameter named by the selector. */
            PARAMETER,
            /** Matches the request Content-Type header. */
            CONTENT_TYPE,
            /**
             * Matches values a JSONPath selector (see {@code JsonPathSelector}) picks from a JSON request
             * body: true when any selected value matches the pattern; empty pattern = the path exists.
             */
            JSON_PATH,
            /** Matches the GraphQL operations of the request ({@code mutation UpdateUser}); empty pattern = any GraphQL request. */
            GRAPHQL_OPERATION;

            /** Whether this type reads a named header/cookie/parameter or a JSON path from the selector. */
            public boolean needsSelector() {
                return this == HEADER || this == COOKIE || this == PARAMETER || this == JSON_PATH;
            }
        }

        private final MatchType type;
        private final String selector;   // header/cookie/parameter name; empty for others
        private final String pattern;    // regex
        private final boolean negate;
        private final boolean ignoreCase;

        public MatchCriterion(MatchType type, String selector, String pattern) {
            this(type, selector, pattern, false, false);
        }

        @JsonCreator
        public MatchCriterion(
                @JsonProperty("type") MatchType type,
                @JsonProperty("selector") String selector,
                @JsonProperty("pattern") String pattern,
                @JsonProperty("negate") boolean negate,
                @JsonProperty("ignoreCase") boolean ignoreCase) {
            this.type = Objects.requireNonNullElse(type, MatchType.HOST);
            this.selector = selector == null ? "" : selector.strip();
            this.pattern = pattern == null ? "" : pattern.strip();
            this.negate = negate;
            this.ignoreCase = ignoreCase;
        }

        public MatchType type()     { return type; }
        public String selector()    { return selector; }
        public String pattern()     { return pattern; }
        public boolean negate()     { return negate; }
        public boolean ignoreCase() { return ignoreCase; }

        /**
         * Returns {@code true} when this criterion is satisfied by the given request attributes.
         * An empty pattern always matches.
         */
        public boolean matches(String host, String path, List<String> headers, String body) {
            return matchesRequest("", host, path, headers, body);
        }

        /** Matches this criterion against a complete request, including its HTTP method. */
        public boolean matchesRequest(String method, String host, String path, List<String> headers, String body) {
            return matchesRequest(method, host, path, null, headers, body);
        }

        /**
         * Matches this criterion against a request. A {@code null} query means unknown: QUERY, URL and
         * PARAMETER criteria are then satisfied. A METHOD criterion fails when the method is unknown and
         * an invalid regex never matches, regardless of {@link #negate()}.
         */
        public boolean matchesRequest(String method, String host, String path, String query,
                                      List<String> headers, String body) {
            if (type == MatchType.METHOD && (method == null || method.isBlank())) return false;
            if (query == null && (type == MatchType.QUERY || type == MatchType.URL || type == MatchType.PARAMETER)) return true;
            Pattern compiled;
            try {
                compiled = pattern.isEmpty() ? null
                        : dev.nquangit.corestra.http.Regexes.compile(pattern, ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
            } catch (PatternSyntaxException invalid) {
                return false;
            }
            List<String> safeHeaders = headers == null ? List.of() : headers;
            try {
                return matchesTarget(compiled, method, host, path, query, safeHeaders, body) != negate;
            } catch (dev.nquangit.corestra.http.Regexes.Timeout timeout) {
                // Runs on Burp's handler thread: a runaway pattern must neither block it nor match.
                dev.nquangit.corestra.diagnostics.CorestraLog.warn(dev.nquangit.corestra.diagnostics.CorestraLog.Area.FLOWISE,
                        "Auto trigger", "Trigger rule '" + pattern + "' " + timeout.getMessage() + "; treated as not matching", null);
                return false;
            }
        }

        private boolean matchesTarget(Pattern compiled, String method, String host, String path, String query,
                                      List<String> safeHeaders, String body) {
            if (type == MatchType.JSON_PATH) {
                return JsonPathSelector.bodyValues(body, selector).stream()
                        .anyMatch(value -> compiled == null || compiled.matcher(dev.nquangit.corestra.http.Regexes.bounded(value)).find());
            }
            if (type == MatchType.GRAPHQL_OPERATION) {
                String target = (path == null ? "" : path) + (query == null || query.isEmpty() ? "" : "?" + query);
                return dev.nquangit.corestra.http.graphql.GraphQl.parseRequest(method, target, findHeaderValue(safeHeaders, "Content-Type"), body)
                        .stream().anyMatch(op -> compiled == null || compiled.matcher(dev.nquangit.corestra.http.Regexes.bounded(op.label())).find());
            }
            String target = switch (type) {
                case METHOD       -> method;
                case HOST         -> host;
                case PATH         -> path;
                case HEADER       -> findHeaderValue(safeHeaders, selector);
                case BODY         -> body;
                case QUERY        -> query;
                case URL          -> (path == null ? "" : path) + (query.isEmpty() ? "" : "?" + query);
                case COOKIE       -> findCookieValue(safeHeaders, selector);
                case PARAMETER    -> findParameterValue(query, safeHeaders, body, selector);
                case CONTENT_TYPE -> findHeaderValue(safeHeaders, "Content-Type");
                case JSON_PATH, GRAPHQL_OPERATION -> null;
            };
            return target != null && (compiled == null || compiled.matcher(dev.nquangit.corestra.http.Regexes.bounded(target)).find());
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MatchCriterion that)) return false;
            return type == that.type
                    && negate == that.negate
                    && ignoreCase == that.ignoreCase
                    && Objects.equals(selector, that.selector)
                    && Objects.equals(pattern, that.pattern);
        }

        @Override
        public int hashCode() { return Objects.hash(type, selector, pattern, negate, ignoreCase); }

        @Override
        public String toString() {
            return "MatchCriterion{type=" + type
                    + ", selector='" + selector + '\''
                    + ", pattern='" + pattern + '\''
                    + ", negate=" + negate + ", ignoreCase=" + ignoreCase + "}";
        }

        /** Short label for the inspected request part, e.g. {@code Header Authorization}. */
        public String displayType() {
            return switch (type) {
                case METHOD       -> "Method";
                case HOST         -> "Host";
                case PATH         -> "Path";
                case HEADER       -> "Header " + selector;
                case BODY         -> "Body";
                case QUERY        -> "Query";
                case URL          -> "URL";
                case COOKIE       -> "Cookie " + selector;
                case PARAMETER    -> "Parameter " + selector;
                case CONTENT_TYPE -> "Content-Type";
                case JSON_PATH    -> "JSON " + selector;
                case GRAPHQL_OPERATION -> "GraphQL";
            };
        }

        /** Readable one-line summary, e.g. {@code Method is GET|POST} or {@code NOT Path ~ /admin}. */
        public String describe() {
            String not = negate ? "NOT " : "";
            if (type == MatchType.METHOD) {
                List<String> methods = methodsFromPattern(pattern);
                if (!methods.isEmpty()) return not + "Method is " + String.join("|", methods);
            }
            if (pattern.isEmpty()) {
                return not + displayType() + (type.needsSelector() ? " present" : " (any)");
            }
            java.util.regex.Matcher exact = EXACT_LITERAL.matcher(pattern); // ^\Q…\E$ from criteriaFromTemplate
            if (exact.matches()) return not + displayType() + " is " + exact.group(1) + (ignoreCase ? " (ignore case)" : "");
            return not + displayType() + " ~ " + pattern + (ignoreCase ? " (ignore case)" : "");
        }

        private static final Pattern EXACT_LITERAL = Pattern.compile("\\^\\\\Q((?:(?!\\\\E).)*)\\\\E\\$");
    }

    // ── Method pattern helpers ────────────────────────────────────────────────

    private static final Pattern METHOD_PATTERN =
            Pattern.compile("\\^(?:\\(\\?:([A-Z]+(?:\\|[A-Z]+)*)\\)|([A-Z]+))\\$");

    /** Builds an anchored method regex such as {@code ^(?:GET|POST)$}; empty when no methods are given. */
    public static String methodPattern(List<String> methods) {
        List<String> clean = methods == null ? List.of() : methods.stream()
                .filter(m -> m != null && m.strip().matches("[A-Za-z]+"))
                .map(m -> m.strip().toUpperCase(java.util.Locale.ROOT)).distinct().toList();
        return clean.isEmpty() ? "" : "^(?:" + String.join("|", clean) + ")$";
    }

    /**
     * Parses a pattern built by {@link #methodPattern} (or a plain {@code ^POST$}) back into its
     * methods; returns an empty list for any other (custom) regex.
     */
    public static List<String> methodsFromPattern(String pattern) {
        if (pattern == null) return List.of();
        java.util.regex.Matcher m = METHOD_PATTERN.matcher(pattern.strip());
        if (!m.matches()) return List.of();
        return List.of((m.group(1) != null ? m.group(1) : m.group(2)).split("\\|"));
    }

    // ── Shared helpers ────────────────────────────────────────────────────────

    static boolean matchesPattern(String pattern, String value) {
        if (pattern == null || pattern.isEmpty()) return true;
        if (value == null) return false;
        try {
            return Pattern.compile(pattern).matcher(value).find();
        } catch (PatternSyntaxException ignored) {
            return false;
        }
    }

    static String findHeaderValue(List<String> headers, String name) {
        if (name == null || name.isEmpty()) return "";
        String prefix = name.toLowerCase() + ":";
        for (String h : headers) {
            if (h.toLowerCase().startsWith(prefix)) {
                return h.substring(h.indexOf(':') + 1).strip();
            }
        }
        return "";
    }

    static String findCookieValue(List<String> headers, String name) {
        if (name == null || name.isEmpty()) return null;
        for (String h : headers) {
            int colon = h.indexOf(':');
            if (colon < 0 || !h.substring(0, colon).strip().equalsIgnoreCase("Cookie")) continue;
            for (String pair : h.substring(colon + 1).split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && pair.substring(0, eq).strip().equals(name)) return pair.substring(eq + 1).strip();
            }
        }
        return null;
    }

    static String findParameterValue(String query, List<String> headers, String body, String name) {
        if (name == null || name.isEmpty()) return null;
        String value = findEncodedParameter(query, name);
        if (value == null && body != null && findHeaderValue(headers, "Content-Type")
                .toLowerCase(java.util.Locale.ROOT).contains("application/x-www-form-urlencoded")) {
            value = findEncodedParameter(body, name);
        }
        return value;
    }

    private static String findEncodedParameter(String encoded, String name) {
        if (encoded == null || encoded.isEmpty()) return null;
        for (String pair : encoded.split("&")) {
            int eq = pair.indexOf('=');
            if (decode(eq >= 0 ? pair.substring(0, eq) : pair).equals(name)) {
                return eq >= 0 ? decode(pair.substring(eq + 1)) : "";
            }
        }
        return null;
    }

    private static String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return value;
        }
    }

    private static List<String> normalizeList(List<String> values) {
        if (values == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isBlank()) out.add(v.strip());
        }
        return List.copyOf(out);
    }
}
