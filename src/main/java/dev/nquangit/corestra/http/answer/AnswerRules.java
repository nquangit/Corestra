package dev.nquangit.corestra.http.answer;

import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.http.Regexes;
import dev.nquangit.corestra.http.json.JsonPathSelector;
import dev.nquangit.corestra.http.retry.RetryCondition;
import dev.nquangit.corestra.http.retry.RetryConditionSource;
import dev.nquangit.corestra.http.retry.RetryMessage;
import dev.nquangit.corestra.http.retry.RetryRule;
import dev.nquangit.corestra.http.retry.RetryRuleEvaluator;
import dev.nquangit.corestra.persistence.Quarantine;
import dev.nquangit.corestra.persistence.StoredJson;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.PatternSyntaxException;

/**
 * What a server's answers mean, per host and optional path, for APIs that say "refused" in a 200 response. Used only to
 * judge and explain results: flows, If/Then rules and error strategies never read it.
 */
public final class AnswerRules {
    public static final String STORAGE_KEY = "corestra.answers";
    private static final String BY_STATUS_KEY = STORAGE_KEY + ".status";
    /** Starts {@link Answer#why()} of an answer that a rule decided. */
    public static final String WHY = "answer rule for ";
    static final String UNDECIDED = " does not decide it; ";
    private static final String WHAT = "Answer rules";
    private static final ObjectMapper JSON = StoredJson.mapper(WHAT);
    private static final int SHOWN = 80;
    private static final java.util.regex.Pattern LOGIN = java.util.regex.Pattern.compile("(?i)(^|/)(log-?in|sign-?in|log-?on)(\\.\\w+)?/?$");

    /**
     * One entry. Conditions of one group must all match, one matching group is enough (as in Global Retry).
     *
     * @param host    host, or host:port
     * @param path    regex the request path must contain; blank = every path of the host
     * @param message JSON path of the server's own words, shown with the answer; may be blank
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Rule(String host, String path, String message, List<RetryCondition> accepted, List<RetryCondition> refused) {
        public Rule {
            host = Objects.requireNonNullElse(host, "").strip().toLowerCase(Locale.ROOT);
            path = Objects.requireNonNullElse(path, "").strip();
            message = Objects.requireNonNullElse(message, "").strip();
            accepted = accepted == null ? List.of() : List.copyOf(accepted);
            refused = refused == null ? List.of() : List.copyOf(refused);
        }

        /** One entry per host and path; import merges by it. */
        @JsonProperty(value = "id", access = JsonProperty.Access.READ_ONLY)
        public String id() { return path.isEmpty() ? host : host + " " + path; }

        /** Why this entry cannot be used, or empty. */
        public Optional<String> problem() {
            if (host.isEmpty()) return Optional.of("Enter the host");
            if (accepted.stream().noneMatch(RetryCondition::enabled) && refused.stream().noneMatch(RetryCondition::enabled))
                return Optional.of("Say when a request was accepted, when it was refused, or both");
            try { if (!path.isEmpty()) Regexes.compile(path, 0); }
            catch (PatternSyntaxException invalid) { return Optional.of("Path is not a valid regex: " + invalid.getDescription()); }
            return message.isEmpty() ? Optional.empty() : JsonPathSelector.validate(message);
        }

        /** Changes when anything in this entry changes; for telling a changed rule from a changed server. */
        public String fingerprint() { return Integer.toHexString(toString().hashCode()); }

        /** Whether the refusal is told by the status too, so that the user has decided about statuses such as 401. */
        public boolean namesStatus() { return refused.stream().anyMatch(condition -> condition.enabled() && condition.source() == RetryConditionSource.STATUS); }

        /** Whether it is about this server, on any path: a rule without a port is for every port. */
        public boolean isFor(String requestHost) {
            String asked = requestHost.toLowerCase(Locale.ROOT);
            return host.equals(asked) || host.equals(asked.replaceFirst(":\\d+$", ""));
        }

        private boolean covers(String requestHost, String requestPath) {
            return isFor(requestHost) && ( path.isEmpty() || Regexes.find(Regexes.compile(path, 0), requestPath, false, CorestraLog.Area.EXTENSION, WHAT));
        }
    }

    public static final AnswerRules NONE = new AnswerRules(List.of());
    private final List<Rule> rules;

    public AnswerRules(List<Rule> rules) { this.rules = List.copyOf(rules); }

    public List<Rule> rules() { return rules; }

    /** The entry for a request: one with a matching path (the longest pattern) before the one for the whole host. */
    public Optional<Rule> covering(String host, String path) {
        return rules.stream().filter(rule -> rule.problem().isEmpty() && rule.covers(host, path))
                .max(java.util.Comparator.comparingInt(rule -> rule.path().length()));
    }

    /** @param rawRequest request as sent; its Host line and path choose the entry */
    public Answer read(String rawRequest, int status, String rawResponse) {
        if (status <= 0) return Answer.NO_ANSWER;
        String request = Objects.requireNonNullElse(rawRequest, "");
        return covering(host(request), path(request)).map(rule -> read(rule, request, status, rawResponse)).orElseGet(() -> withoutRule(status, rawResponse));
    }

    private static Answer withoutRule(int status, String rawResponse) {
        String to = location(status, rawResponse).replaceFirst("^(?:https?:)?//[^/?#]*", "").split("[?#]", 2)[0];
        return LOGIN.matcher(to).find() ? new Answer(Answer.Meaning.SESSION_LOST, status + ", sent to " + to, "it was sent to a login page", true) : Answer.byStatus(status);
    }

    /** Where a 3xx answer leads to, as sent; blank for every other answer. */
    public static String location(int status, String rawResponse) { return status < 300 || status > 399 ? "" : header(rawResponse, "Location"); }

    /** What {@code rule} says about an answer, whatever request it belongs to. */
    public static Answer read(Rule rule, String rawRequest, int status, String rawResponse) {
        RetryMessage message;
        try { message = RetryMessage.parse(rawResponse, method(rawRequest), path(rawRequest)); }
        catch (IllegalArgumentException unreadable) { return Answer.byStatus(status); }
        boolean accepted = matches(rule.accepted(), message, status), refused = matches(rule.refused(), message, status);
        String shown = shown(rule, status, message.body()), name = WHY + rule.id();
        if (accepted != refused) return new Answer(accepted ? Answer.Meaning.ACCEPTED : Answer.Meaning.REFUSED, shown, name, false);
        if (accepted) return new Answer(Answer.Meaning.UNCLEAR, shown, name + " says both accepted and refused", false);
        // A rule about 200 answers takes nothing away from what a plain 403 or a login page says.
        Answer plain = withoutRule(status, rawResponse);
        if (plain.is(Answer.Meaning.REFUSED)) return new Answer(plain.meaning(), shown, name + " does not decide it, status " + status + " does", true);
        if (plain.is(Answer.Meaning.SESSION_LOST)) return new Answer(plain.meaning(), status == 401 ? shown : plain.shown(), name + UNDECIDED + (status == 401 ? "status 401" : plain.why()), false);
        return ordinary(status) ? new Answer(Answer.Meaning.UNCLEAR, shown, name + " says neither accepted nor refused", false)
                : new Answer(Answer.Meaning.UNCLEAR, shown, name + " does not name status " + status, true);
    }

    /**
     * Whether a group that can speak about this answer matches. “code is not 0” is also true of a gateway's error page, so a JSON
     * condition says nothing about a body that is not JSON, and a status such as 429 or 502 has to be named by the group.
     */
    private static boolean matches(List<RetryCondition> conditions, RetryMessage message, int status) {
        boolean json = isJson(message.body());
        for (List<RetryCondition> group : RetryRule.of("answer", RetryRule.Action.STOP, conditions).enabledGroups()) {
            if (group.isEmpty() || !json && group.stream().anyMatch(condition -> condition.source() == RetryConditionSource.RESPONSE_JSON_PATH)) continue;
            if (!ordinary(status) && group.stream().noneMatch(condition -> names(condition, status))) continue;
            if (new RetryRuleEvaluator().matches(RetryRule.of("answer", RetryRule.Action.STOP, group), message)) return true;
        }
        return false;
    }

    /** Statuses an application gives on purpose; the others also come from a gateway, a limit, a login page or an ended session. */
    private static boolean ordinary(int status) { return status >= 200 && status < 300 || status != 401 && Answer.byStatus(status).is(Answer.Meaning.REFUSED); }

    private static boolean names(RetryCondition condition, int status) {
        if (condition.negate() || condition.operator() == StepConditionOperator.NOT_EQUALS || condition.operator() == StepConditionOperator.NOT_CONTAINS || condition.operator() == StepConditionOperator.NOT_EXISTS) return false;
        return switch (condition.source()) {
            case STATUS -> true;
            case RESPONSE_HEADER, RESPONSE_HEADERS, RESPONSE_FULL_MESSAGE -> status >= 300 && status <= 399; // where it leads to says what it means
            default -> false;
        };
    }

    private static boolean isJson(String body) {
        try { var root = JSON.readTree(body); return root != null && root.isContainerNode(); } catch (Exception other) { return false; }
    }

    /** "200, E409 Duplicate request": the status, the values the conditions read, and the server's own words. */
    private static String shown(Rule rule, int status, String body) {
        Set<String> selectors = new LinkedHashSet<>(), values = new LinkedHashSet<>();
        for (List<RetryCondition> list : List.of(rule.accepted(), rule.refused())) for (RetryCondition condition : list)
            if (condition.enabled() && condition.source() == RetryConditionSource.RESPONSE_JSON_PATH) selectors.add(condition.selector());
        if (!rule.message().isEmpty()) selectors.add(rule.message());
        for (String selector : selectors) values.addAll(JsonPathSelector.bodyValues(body, selector));
        String text = String.join(" ", values).replaceAll("\\s+", " ").strip();
        return text.isEmpty() ? String.valueOf(status) : status + ", " + (text.length() > SHOWN ? text.substring(0, SHOWN - 1) + "…" : text);
    }

    private static String method(String request) { return request == null ? "" : request.split("\\s", 2)[0]; }

    /** Path without the query of a raw request; blank when there is none. */
    public static String path(String request) {
        String[] parts = Objects.requireNonNullElse(request, "").split("\\r?\\n", 2)[0].split(" ");
        return parts.length < 2 ? "" : parts[1].replaceFirst("^https?://[^/]*", "").split("\\?", 2)[0];
    }

    /** Value of the Host line of a raw request; blank when there is none. */
    public static String host(String request) { return header(request, "Host"); }

    private static String header(String message, String name) {
        String text = Objects.requireNonNullElse(message, "");
        for (int at = 0; at < text.length(); ) { // a body can be large, so only the head is looked at
            int end = text.indexOf('\n', at);
            String line = text.substring(at, end < 0 ? text.length() : end).stripTrailing();
            if (line.isEmpty() || end < 0) break;
            if (line.length() > name.length() && line.charAt(name.length()) == ':' && line.regionMatches(true, 0, name, 0, name.length())) return line.substring(name.length() + 1).strip();
            at = end + 1;
        }
        return "";
    }

    /** The rules of the open project, kept in memory until the stored text changes (an import writes it directly). */
    public static final class Store {
        private final PersistedObject data;
        /** Hosts whose unknown codes the user leaves unclear, until Burp closes. */
        public final Set<String> leftUnclear = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
        private String read;
        private AnswerRules rules = NONE;

        public Store(PersistedObject data) { this.data = Objects.requireNonNull(data, "data"); }

        /** Runs after a choice was stored, on the thread that stored it. */
        public void onChange(Runnable listener) { listeners.add(listener); }

        public synchronized AnswerRules rules() {
            String raw = data.getString(STORAGE_KEY);
            if (Objects.equals(raw, read)) return rules;
            read = raw;
            rules = NONE;
            if (raw == null || raw.isBlank()) return rules;
            try { rules = new AnswerRules(JSON.readValue(raw, new TypeReference<List<Rule>>() { })); }
            catch (Exception unreadable) {
                Quarantine.move(data, WHAT, STORAGE_KEY, STORAGE_KEY + ".quarantine", raw, unreadable);
                read = data.getString(STORAGE_KEY);
            }
            return rules;
        }

        /** Stores {@code rule}; the entry for the same host and path is replaced. */
        public synchronized void put(Rule rule) {
            rule.problem().ifPresent(problem -> { throw new IllegalArgumentException(problem); });
            List<Rule> next = new ArrayList<>(rules().rules());
            next.removeIf(each -> each.id().equals(rule.id()));
            next.add(rule);
            save(next);
        }

        public synchronized void remove(Rule rule) { save(rules().rules().stream().filter(each -> !each.equals(rule)).toList()); }

        /** Hosts for which the user said that the HTTP status is enough: they are not asked about again. */
        public synchronized List<String> byStatus() {
            String raw = data.getString(BY_STATUS_KEY);
            return raw == null || raw.isBlank() ? List.of() : raw.lines().filter(line -> !line.isBlank()).toList();
        }

        public synchronized void keepByStatus(String host) {
            Set<String> hosts = new LinkedHashSet<>(byStatus());
            hosts.add(host.strip().toLowerCase(Locale.ROOT));
            data.setString(BY_STATUS_KEY, String.join("\n", hosts));
            listeners.forEach(Runnable::run);
        }

        public synchronized void askAgain(String host) {
            List<String> hosts = byStatus().stream().filter(each -> !each.equals(host)).toList();
            if (hosts.isEmpty()) data.deleteString(BY_STATUS_KEY); else data.setString(BY_STATUS_KEY, String.join("\n", hosts));
        }

        private void save(List<Rule> next) {
            try {
                if (next.isEmpty()) data.deleteString(STORAGE_KEY); else data.setString(STORAGE_KEY, JSON.writeValueAsString(next));
            } catch (Exception failed) { throw new IllegalStateException("Could not save the answer rules", failed); }
            listeners.forEach(Runnable::run);
        }
    }
}
