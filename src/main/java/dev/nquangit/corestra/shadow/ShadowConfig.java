package dev.nquangit.corestra.shadow;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.manual.ManualIgnoreRules;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Project settings of Shadow replay (stored in {@code ProjectSettings.shadow}; absent fields take the defaults, so
 * new fields are only ever appended).
 *
 * @param enabled         replay live traffic at all (default off)
 * @param actors          Auth Profile ids to replay as (Anonymous profiles included), in column order
 * @param tools           Burp tool names whose traffic is replayed (default Proxy only)
 * @param scope           which hosts count as in scope
 * @param hosts           host names for {@link Scope#HOSTS} ({@code *.example.com} matches subdomains)
 * @param methods         methods replayed (default GET, HEAD, OPTIONS; others are opt-in)
 * @param skipExtensions  path extensions never replayed (static assets)
 * @param skipContentTypes response content types never replayed (prefix match, e.g. {@code image/})
 * @param ignoreRules     fields left out when bodies are compared (Manual Testing Compare format; built-ins always apply)
 * @param dedupeSeconds   window in which the same method + path template + body is replayed once (0 = off)
 * @param queueSize       requests waiting at most; more are dropped and counted
 * @param concurrency     replays running at once
 * @param hostDelayMillis pause between two replays to one host
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ShadowConfig(boolean enabled, List<String> actors, List<String> tools, Scope scope, List<String> hosts,
                           List<String> methods, List<String> skipExtensions, List<String> skipContentTypes,
                           List<ManualIgnoreRules.Rule> ignoreRules, int dedupeSeconds, int queueSize, int concurrency,
                           int hostDelayMillis) {
    /** Methods replayed unless the user opts in to more. */
    public static final List<String> SAFE_METHODS = List.of("GET", "HEAD", "OPTIONS");
    /** Every method the settings offer. */
    public static final List<String> ALL_METHODS = List.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE");
    public static final List<String> DEFAULT_SKIP_EXTENSIONS = List.of("js", "mjs", "css", "map", "png", "jpg", "jpeg",
            "gif", "svg", "ico", "webp", "avif", "bmp", "woff", "woff2", "ttf", "otf", "eot", "mp3", "mp4", "webm", "pdf");
    public static final List<String> DEFAULT_SKIP_CONTENT_TYPES = List.of("image/", "font/", "audio/", "video/",
            "text/css", "text/javascript", "application/javascript", "application/x-javascript");
    public static final int MAX_QUEUE = 10_000;
    public static final int MAX_CONCURRENCY = 8;
    public static final int MAX_HOST_DELAY_MILLIS = 60_000;
    public static final int MAX_DEDUPE_SECONDS = 86_400;
    public static final int MAX_ACTORS = 12;

    /** Which hosts count as in scope. */
    public enum Scope {
        /** Burp's target scope. */
        BURP,
        /** The host list of these settings. */
        HOSTS
    }

    public ShadowConfig {
        actors = clean(actors, false).stream().limit(MAX_ACTORS).toList();
        tools = tools == null ? List.of("PROXY") : clean(tools, true);
        scope = Objects.requireNonNullElse(scope, Scope.BURP);
        hosts = clean(hosts, false).stream().map(h -> h.toLowerCase(Locale.ROOT)).distinct().toList();
        methods = methods == null ? SAFE_METHODS : clean(methods, true);
        skipExtensions = skipExtensions == null ? DEFAULT_SKIP_EXTENSIONS
                : clean(skipExtensions, false).stream().map(e -> e.replaceFirst("^\\.", "").toLowerCase(Locale.ROOT)).distinct().toList();
        skipContentTypes = skipContentTypes == null ? DEFAULT_SKIP_CONTENT_TYPES
                : clean(skipContentTypes, false).stream().map(t -> t.toLowerCase(Locale.ROOT)).distinct().toList();
        ignoreRules = ignoreRules == null ? List.of() : ignoreRules.stream().filter(Objects::nonNull)
                .filter(rule -> !rule.builtIn()).toList();
        dedupeSeconds = clamp(dedupeSeconds, 0, MAX_DEDUPE_SECONDS);
        queueSize = queueSize <= 0 ? 200 : Math.min(queueSize, MAX_QUEUE);
        concurrency = concurrency <= 0 ? 2 : Math.min(concurrency, MAX_CONCURRENCY);
        hostDelayMillis = clamp(hostDelayMillis, 0, MAX_HOST_DELAY_MILLIS);
    }

    /** Stored JSON: an absent number takes its default (a primitive would read 0, which means "off" for dedupe and delay). */
    @JsonCreator
    static ShadowConfig fromJson(@JsonProperty("enabled") boolean enabled, @JsonProperty("actors") List<String> actors,
                                 @JsonProperty("tools") List<String> tools, @JsonProperty("scope") Scope scope,
                                 @JsonProperty("hosts") List<String> hosts, @JsonProperty("methods") List<String> methods,
                                 @JsonProperty("skipExtensions") List<String> skipExtensions,
                                 @JsonProperty("skipContentTypes") List<String> skipContentTypes,
                                 @JsonProperty("ignoreRules") List<ManualIgnoreRules.Rule> ignoreRules,
                                 @JsonProperty("dedupeSeconds") Integer dedupeSeconds, @JsonProperty("queueSize") Integer queueSize,
                                 @JsonProperty("concurrency") Integer concurrency,
                                 @JsonProperty("hostDelayMillis") Integer hostDelayMillis) {
        return new ShadowConfig(enabled, actors, tools, scope, hosts, methods, skipExtensions, skipContentTypes, ignoreRules,
                Objects.requireNonNullElse(dedupeSeconds, 60), Objects.requireNonNullElse(queueSize, 200),
                Objects.requireNonNullElse(concurrency, 2), Objects.requireNonNullElse(hostDelayMillis, 250));
    }

    /** Off, no actors, Proxy only, Burp scope, safe methods, static assets skipped, 60 s dedupe, 200 queued, 2 at once, 250 ms per host. */
    public static ShadowConfig defaults() {
        return new ShadowConfig(false, List.of(), null, Scope.BURP, List.of(), null, null, null, List.of(), 60, 200, 2, 250);
    }

    /** A copy switched on or off. */
    public ShadowConfig withEnabled(boolean on) {
        return new ShadowConfig(on, actors, tools, scope, hosts, methods, skipExtensions, skipContentTypes, ignoreRules,
                dedupeSeconds, queueSize, concurrency, hostDelayMillis);
    }

    /** Methods outside {@link #SAFE_METHODS} that these settings replay. */
    public List<String> unsafeMethods() {
        return methods.stream().filter(m -> !SAFE_METHODS.contains(m)).toList();
    }

    /** Ignore rules for comparing bodies: the Compare built-ins plus {@link #ignoreRules}. */
    public ManualIgnoreRules comparison() {
        return new ManualIgnoreRules(ignoreRules);
    }

    private static List<String> clean(List<String> values, boolean upper) {
        if (values == null) return List.of();
        return values.stream().filter(Objects::nonNull).map(String::strip).filter(v -> !v.isEmpty())
                .map(v -> upper ? v.toUpperCase(Locale.ROOT) : v).distinct().toList();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
