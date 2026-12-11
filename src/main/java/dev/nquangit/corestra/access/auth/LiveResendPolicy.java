package dev.nquangit.corestra.access.auth;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What the Session Handler may do with a <em>live</em> request whose response matched a failure rule
 * (Auth Provider for linked profiles, the profile itself for standalone ones). Set by the user.
 *
 * <ul>
 *   <li>{@link #methods()}: methods that may be resent once after re-login. {@code *} allows every method;
 *       an empty list never resends (re-login still happens). Default GET, HEAD, OPTIONS.</li>
 *   <li>{@link #ignorePathRegex()}: requests whose path (with query) matches never trigger re-login and are never
 *       resent; the Session Handler also warns when it injects a session into one. Blank = none.
 *       Default: logout / logoff / signout / signoff / revoke.</li>
 * </ul>
 * Access Testing runs do not use this policy.
 */
public final class LiveResendPolicy {
    /** Methods resent by default: those that should not change server state. */
    public static final List<String> DEFAULT_METHODS = List.of("GET", "HEAD", "OPTIONS");
    /** Path regex of requests that end a session. */
    public static final String DEFAULT_IGNORE_PATH_REGEX = "(?i)(log|sign)[-_]?(out|off)|revoke";
    /** Wildcard method entry. */
    public static final String ANY_METHOD = "*";

    private static final LiveResendPolicy DEFAULTS = new LiveResendPolicy(DEFAULT_METHODS, DEFAULT_IGNORE_PATH_REGEX);

    private final List<String> methods;
    private final String ignorePathRegex;
    @JsonIgnore
    private final Pattern ignorePath;

    /**
     * Creates a policy. Absent values ({@code null}) take the defaults; methods are upper-cased and de-duplicated.
     *
     * @throws IllegalArgumentException when the regex does not compile or a method is not a token
     */
    @JsonCreator
    public LiveResendPolicy(@JsonProperty("methods") List<String> methods,
                            @JsonProperty("ignorePathRegex") String ignorePathRegex) {
        this.methods = normalizeMethods(methods == null ? DEFAULT_METHODS : methods);
        this.ignorePathRegex = ignorePathRegex == null ? DEFAULT_IGNORE_PATH_REGEX : ignorePathRegex.strip();
        try {
            this.ignorePath = this.ignorePathRegex.isEmpty() ? null : Pattern.compile(this.ignorePathRegex);
        } catch (PatternSyntaxException invalid) {
            throw new IllegalArgumentException("Ignore path regex is invalid: " + invalid.getDescription(), invalid);
        }
    }

    /** The default policy. */
    public static LiveResendPolicy defaults() {
        return DEFAULTS;
    }

    /** Methods that may be resent; may contain {@value #ANY_METHOD}. */
    @JsonProperty("methods")
    public List<String> methods() {
        return methods;
    }

    /** Path regex of ignored requests; blank when none. */
    @JsonProperty("ignorePathRegex")
    public String ignorePathRegex() {
        return ignorePathRegex;
    }

    /** Whether a request with {@code method} may be resent after re-login. */
    public boolean allowsResend(String method) {
        if (methods.contains(ANY_METHOD)) return true;
        return method != null && methods.contains(method.strip().toUpperCase(Locale.ROOT));
    }

    /** Whether a request with this path (query included) must not trigger re-login or be resent. */
    public boolean ignores(String pathWithQuery) {
        return ignorePath != null && pathWithQuery != null && ignorePath.matcher(pathWithQuery).find();
    }

    /** Returns a copy with other methods. */
    public LiveResendPolicy withMethods(List<String> newMethods) {
        return new LiveResendPolicy(newMethods == null ? List.of() : newMethods, ignorePathRegex);
    }

    /** Returns a copy with another ignore regex. */
    public LiveResendPolicy withIgnorePathRegex(String regex) {
        return new LiveResendPolicy(methods, regex == null ? "" : regex);
    }

    private static List<String> normalizeMethods(List<String> values) {
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) continue;
            String method = value.strip().toUpperCase(Locale.ROOT);
            if (!method.equals(ANY_METHOD) && !method.matches("[A-Z][A-Z0-9_-]{0,31}")) {
                throw new IllegalArgumentException("Not an HTTP method: " + value.strip());
            }
            normalized.add(method);
        }
        return List.copyOf(normalized);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LiveResendPolicy that && methods.equals(that.methods)
                && ignorePathRegex.equals(that.ignorePathRegex);
    }

    @Override
    public int hashCode() {
        return Objects.hash(methods, ignorePathRegex);
    }

    @Override
    public String toString() {
        return "LiveResendPolicy{methods=" + methods + ", ignorePathRegex='" + ignorePathRegex + "'}";
    }
}
