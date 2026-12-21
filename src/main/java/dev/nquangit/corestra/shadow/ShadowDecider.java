package dev.nquangit.corestra.shadow;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Which live exchanges Shadow replay takes (pure; the handler reads Burp's message into {@link Traffic}). */
public final class ShadowDecider {
    private static final Pattern ID_SEGMENT = Pattern.compile(
            "\\d+|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9a-fA-F]{16,}|[A-Za-z0-9_-]{24,}");

    private ShadowDecider() { }

    /**
     * Facts of one live exchange.
     *
     * @param tool        Burp tool name ({@code PROXY}, ...)
     * @param method      request method
     * @param host        target host
     * @param path        path and query
     * @param contentType response Content-Type, or null
     */
    public record Traffic(String tool, String method, String host, String path, String contentType) { }

    /** Whether traffic of {@code tool} is replayed at all (checked when the request is sent). */
    public static boolean takesTool(ShadowConfig config, String tool) {
        return config.enabled() && !config.actors().isEmpty() && tool != null
                && config.tools().contains(tool.toUpperCase(Locale.ROOT));
    }

    /**
     * Why {@code traffic} is not replayed, or null when it is.
     *
     * @param inBurpScope Burp's target scope, asked with the URL only for {@link ShadowConfig.Scope#BURP}
     * @param url         the request URL
     */
    public static String skipReason(ShadowConfig config, Traffic traffic, Predicate<String> inBurpScope, String url) {
        if (!config.enabled()) return "Shadow replay is off";
        if (config.actors().isEmpty()) return "no actors chosen";
        if (!takesTool(config, traffic.tool())) return "tool " + traffic.tool() + " not chosen";
        String method = traffic.method() == null ? "" : traffic.method().toUpperCase(Locale.ROOT);
        if (!config.methods().contains(method)) return "method " + method + " not chosen";
        if (config.scope() == ShadowConfig.Scope.HOSTS ? !hostMatches(config.hosts(), traffic.host())
                : !inBurpScope.test(url)) return "out of scope";
        String extension = extension(traffic.path());
        if (!extension.isEmpty() && config.skipExtensions().contains(extension)) return "static asset (." + extension + ")";
        String type = traffic.contentType() == null ? "" : traffic.contentType().strip().toLowerCase(Locale.ROOT);
        for (String skip : config.skipContentTypes()) if (!type.isEmpty() && type.startsWith(skip)) return "static content (" + skip + ")";
        return null;
    }

    /** {@code host} equals an entry or ends with {@code .domain} of a {@code *.domain} entry (case-insensitive). */
    public static boolean hostMatches(List<String> hosts, String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        for (String entry : hosts) {
            String e = entry.toLowerCase(Locale.ROOT);
            if (e.startsWith("*.") ? h.endsWith(e.substring(1)) || h.equals(e.substring(2)) : h.equals(e)) return true;
        }
        return false;
    }

    /** Lower-case extension of the last path segment (query ignored), or "". */
    static String extension(String path) {
        String p = path == null ? "" : path;
        int query = p.indexOf('?');
        if (query >= 0) p = p.substring(0, query);
        String segment = p.substring(p.lastIndexOf('/') + 1);
        int dot = segment.lastIndexOf('.');
        return dot <= 0 ? "" : segment.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Path with id-like segments (numbers, UUIDs, long hex or tokens) as {@code {id}} and query values dropped
     * (names kept, sorted): {@code /users/42/orders?b=1&a=2} → {@code /users/{id}/orders?a&b}.
     */
    static String pathTemplate(String path) {
        String p = path == null ? "/" : path;
        int query = p.indexOf('?');
        String base = query < 0 ? p : p.substring(0, query);
        String[] segments = base.split("/", -1);
        for (int i = 0; i < segments.length; i++) if (ID_SEGMENT.matcher(segments[i]).matches()) segments[i] = "{id}";
        StringBuilder out = new StringBuilder(String.join("/", segments));
        if (query >= 0) {
            TreeSet<String> names = new TreeSet<>();
            for (String pair : p.substring(query + 1).split("&")) if (!pair.isEmpty()) names.add(pair.split("=", 2)[0]);
            out.append('?').append(String.join("&", names));
        }
        return out.toString();
    }

    /** Method + host + path template + SHA-256 of the body. */
    public static String dedupeKey(String method, String host, String path, byte[] body) {
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body == null ? new byte[0] : body));
            return method + " " + (host == null ? "" : host.toLowerCase(Locale.ROOT)) + pathTemplate(path) + " " + hash;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Remembers dedupe keys for a window; bounded (oldest forgotten first). Thread-safe. */
    public static final class Deduper {
        static final int MAX_KEYS = 10_000;
        private final Map<String, Long> seen = new LinkedHashMap<>();

        /** True when {@code key} was not taken within {@code windowMillis} before {@code now} (and records it). */
        public synchronized boolean first(String key, long now, long windowMillis) {
            if (windowMillis <= 0) return true;
            Long last = seen.get(key);
            if (last != null && now - last < windowMillis) return false;
            seen.remove(key);
            seen.put(key, now);
            for (var oldest = seen.entrySet().iterator(); oldest.hasNext(); ) { // oldest first; the new key is last
                long at = oldest.next().getValue();
                if (seen.size() <= MAX_KEYS && now - at < windowMillis) break;
                oldest.remove();
            }
            return true;
        }

        public synchronized void clear() { seen.clear(); }

        synchronized int size() { return seen.size(); }
    }
}
