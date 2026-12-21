package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.http.inject.IdentityScrubber;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Sanity row for a compared pair: did the two requests really carry different identity material (credential
 * headers, session cookies, token query parameters)? Catches "bob's run sent alice's session". Facts only.
 */
public final class ManualRequestIdentity {
    private ManualRequestIdentity() { }

    private static final IdentityScrubber IDENTITY = new IdentityScrubber();

    public enum State {
        IDENTICAL("identical"), DIFFERS("differs"), ONLY_REFERENCE("only in reference"), ONLY_OTHER("only in other");
        private final String label;
        State(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** One identity item, e.g. "Authorization" or "Cookie sid" or "Query access_token". */
    public record Fact(String name, State state) {
        @Override public String toString() { return name + " " + state; }
    }

    /** Facts for every identity item either request carries, in reference order; empty when neither has any. */
    public static List<Fact> compare(String referenceRequest, String otherRequest) {
        Map<String, String> a = identity(referenceRequest), b = identity(otherRequest);
        Map<String, Boolean> names = new LinkedHashMap<>();
        a.keySet().forEach(k -> names.put(k, true)); b.keySet().forEach(k -> names.put(k, true));
        List<Fact> facts = new ArrayList<>();
        for (String name : names.keySet()) {
            String x = a.get(name), y = b.get(name);
            facts.add(new Fact(name, x == null ? State.ONLY_OTHER : y == null ? State.ONLY_REFERENCE : x.equals(y) ? State.IDENTICAL : State.DIFFERS));
        }
        return List.copyOf(facts);
    }

    static Map<String, String> identity(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        var message = RawHttpMessage.parse(raw.getBytes(StandardCharsets.ISO_8859_1));
        for (var header : message.headers()) {
            String lower = header.getKey().toLowerCase(Locale.ROOT);
            if (IDENTITY.isIdentityHeader(lower)) out.merge(header.getKey(), header.getValue(), (x, y) -> x + ", " + y);
            if (lower.equals("cookie")) for (String pair : header.getValue().split(";")) {
                int eq = pair.indexOf('=');
                String name = (eq < 0 ? pair : pair.substring(0, eq)).strip();
                if (!name.isEmpty() && IDENTITY.isIdentityCookie(name)) out.put("Cookie " + name, eq < 0 ? "" : pair.substring(eq + 1).strip());
            }
        }
        String target = message.target();
        int q = target.indexOf('?');
        if (q >= 0) for (String pair : target.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            String name = decode(eq < 0 ? pair : pair.substring(0, eq));
            if (IDENTITY.isIdentityQueryParameter(name)) out.put("Query " + name, eq < 0 ? "" : decode(pair.substring(eq + 1)));
        }
        return out;
    }

    private static String decode(String value) {
        try { return URLDecoder.decode(value, StandardCharsets.UTF_8); } catch (IllegalArgumentException e) { return value; }
    }
}
