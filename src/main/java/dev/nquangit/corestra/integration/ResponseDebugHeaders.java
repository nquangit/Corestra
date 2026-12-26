package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.responses.HttpResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Optional debug headers on live responses: which Session profile handled the request, whether it went through a bind,
 * and what was injected. Off by default (Burp preference {@link #PREFERENCE}); headers are added to the response Burp
 * shows (Proxy history, Repeater, Logger), never to the request sent to the target.
 */
public final class ResponseDebugHeaders {
    /** Burp user preference, shared by every project. */
    public static final String PREFERENCE = "corestra.debug.responseHeaders";
    /** The Session profile whose session was used (the bind target when bound). */
    public static final String SESSION = "X-Corestra-Session";
    /** "Source -> Target" when the selected profile is bound to another one. */
    public static final String BOUND = "X-Corestra-Session-Bound";
    /** Tool, how the profile was picked, auth generation, rules, templates and re-login. */
    public static final String DETAIL = "X-Corestra-Session-Detail";

    private static final Pattern RULE_NAME = Pattern.compile("^Rule '(.*?)'");
    private static volatile boolean enabled;

    private ResponseDebugHeaders() { }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * What a live request was sent with.
     *
     * @param profile    name of the profile whose session was used, or null when none matched
     * @param selected   name of the profile picked for the request (differs from {@code profile} when bound)
     * @param selectedBy "scope" or "choice"
     * @param problems   {@code RequestMutationResult.problems()} lines
     */
    public record Note(String profile, String selected, String selectedBy, String tool, long generation, int applied,
                       List<String> problems, boolean templated) {
        public Note {
            problems = problems == null ? List.of() : List.copyOf(problems);
        }

        public static Note none(String tool) {
            return new Note(null, null, "", tool, 0, 0, List.of(), false);
        }
    }

    /** Header name → single-line value, in display order. */
    public static Map<String, String> headers(Note note, String relogin) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (note.profile() == null) {
            headers.put(SESSION, "none (no session profile matched)");
            headers.put(DETAIL, "tool=" + oneLine(note.tool()));
            return headers;
        }
        headers.put(SESSION, oneLine(note.profile()));
        if (note.selected() != null && !note.selected().equals(note.profile())) {
            headers.put(BOUND, oneLine(note.selected()) + " -> " + oneLine(note.profile()));
        }
        StringBuilder detail = new StringBuilder("tool=").append(oneLine(note.tool()))
                .append("; selected-by=").append(note.selectedBy())
                .append("; generation=").append(note.generation())
                .append("; rules=").append(note.applied()).append(" applied");
        if (!note.problems().isEmpty()) {
            detail.append(", ").append(note.problems().size()).append(" skipped (")
                    .append(String.join(", ", note.problems().stream().map(ResponseDebugHeaders::ruleName).toList()))
                    .append(')');
        }
        if (note.templated()) detail.append("; templates=rendered");
        if (relogin != null && !relogin.isBlank()) detail.append("; relogin=").append(relogin);
        headers.put(DETAIL, oneLine(detail.toString()));
        return headers;
    }

    /** {@code response} with the debug headers added (existing ones of the same name replaced). */
    public static HttpResponse apply(HttpResponse response, Note note, String relogin) {
        HttpResponse updated = response;
        for (String name : List.of(SESSION, BOUND, DETAIL)) updated = without(updated, name);
        for (Map.Entry<String, String> header : headers(note, relogin).entrySet()) {
            updated = updated.withAddedHeader(header.getKey(), header.getValue());
        }
        return updated;
    }

    /** {@code response} without any copy of {@code name}: in a response Burp finds and removes only the exact spelling, one copy per call. */
    static HttpResponse without(HttpResponse response, String name) {
        HttpResponse updated = response;
        for (burp.api.montoya.http.message.HttpHeader header : response.headers())
            if (header.name().equalsIgnoreCase(name)) updated = updated.withRemovedHeader(header.name());
        return updated;
    }

    private static String ruleName(String problem) {
        Matcher matcher = RULE_NAME.matcher(problem);
        return matcher.find() ? matcher.group(1) : problem;
    }

    /** Header values must stay on one line: CR/LF from names or messages would split the response. */
    private static String oneLine(String value) {
        return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ');
    }
}
