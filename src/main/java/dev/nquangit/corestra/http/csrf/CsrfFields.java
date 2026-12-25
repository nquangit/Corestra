package dev.nquangit.corestra.http.csrf;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Which request fields and headers carry a CSRF token, for the whole app of one Auth Provider. Off (the default) = tokens are
 * neither read nor replaced.
 */
public record CsrfFields(@JsonProperty("enabled") boolean enabled, @JsonProperty("names") List<String> names) {
    /** Names common frameworks use (Laravel, Rails, Django, Spring, ASP.NET, Angular, SAP). */
    public static final List<String> COMMON = List.of("_token", "csrf_token", "_csrf", "authenticity_token", "csrfmiddlewaretoken",
            "__RequestVerificationToken", "RequestVerificationToken", "X-CSRF-Token", "X-CSRFToken", "X-XSRF-TOKEN");
    /** Other names the same token is published under, tried after the field's own name. */
    private static final Map<String, List<String>> ALSO = Map.of(
            "_token", List.of("csrf-token"),
            "authenticity_token", List.of("csrf-token"),
            "requestverificationtoken", List.of("__requestverificationtoken"),
            "x-csrf-token", List.of("csrf-token", "_csrf", "csrf_token", "_token"),
            "x-csrftoken", List.of("csrfmiddlewaretoken"));
    /** Cookies that must carry the same secret as the field (double submit). */
    private static final Map<String, String> COOKIE = Map.of(
            "x-xsrf-token", "XSRF-TOKEN", "x-csrftoken", "csrftoken", "csrfmiddlewaretoken", "csrftoken");

    public CsrfFields {
        names = names == null ? List.of() : names.stream().filter(Objects::nonNull).map(String::strip)
                .filter(name -> !name.isEmpty()).distinct().toList();
    }

    /** Off, with the common names ready to switch on. */
    public static CsrfFields disabled() {
        return new CsrfFields(false, COMMON);
    }

    static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    /** Where the value of field {@code name} is read from, best first (lower-case names). */
    static List<String> sources(String name) {
        return Stream.concat(Stream.of(key(name)), ALSO.getOrDefault(key(name), List.of()).stream()).toList();
    }

    /** The cookie that goes with field {@code name}, or null. */
    static String cookie(String name) {
        return COOKIE.get(key(name));
    }
}
