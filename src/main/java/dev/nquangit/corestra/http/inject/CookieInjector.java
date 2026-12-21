package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Injects a cookie name=value pair into the {@code Cookie} request header(s).
 *
 * <p>Pairs are edited in place inside the header that holds them; every other byte of every
 * {@code Cookie} header (other pairs, duplicates, bare names, spacing, later headers) is kept.
 * Header names match case-insensitively, cookie names exactly.
 */
public final class CookieInjector {

    private static final String COOKIE_HEADER = "Cookie";

    /**
     * Injects the cookie {@code cookieName=value} into the headers.
     *
     * <p>Strategy semantics:
     * <ul>
     *   <li>{@link WriteStrategy#OVERWRITE} — replaces the value of every pair with that name, in place;
     *       when there is none, adds the pair to the first {@code Cookie} header.</li>
     *   <li>{@link WriteStrategy#APPEND} — adds the pair to the first {@code Cookie} header; existing
     *       pairs with the same name are kept.</li>
     *   <li>{@link WriteStrategy#SKIP_IF_PRESENT} — returns the headers unchanged when any {@code Cookie}
     *       header holds that name; otherwise adds the pair like OVERWRITE.</li>
     * </ul>
     * A new {@code Cookie} header is added at the end only when the request has none.
     *
     * @param headers    the current header lines in {@code "Name: Value"} format; must not be {@code null}
     * @param cookieName the name of the cookie to inject; must not be {@code null}
     * @param value      the cookie value to inject; must not be {@code null}
     * @param strategy   the write strategy; must not be {@code null}
     * @return an updated list of header lines
     */
    public List<String> inject(List<String> headers, String cookieName, String value, WriteStrategy strategy) {
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(cookieName, "cookieName");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(strategy, "strategy");
        if (hasLineBreak(cookieName) || hasLineBreak(value)) {
            throw new IllegalArgumentException("Cookie name and value must not contain line breaks");
        }

        List<String> result = new ArrayList<>(headers);
        int firstCookie = -1;
        boolean present = false;
        for (int line = 0; line < result.size(); line++) {
            String header = result.get(line);
            int colon = header.indexOf(':');
            if (colon < 0 || !header.substring(0, colon).strip().equalsIgnoreCase(COOKIE_HEADER)) continue;
            if (firstCookie < 0) firstCookie = line;
            String[] pairs = header.substring(colon + 1).split(";", -1);
            boolean changed = false;
            for (int index = 0; index < pairs.length; index++) {
                String pair = pairs[index];
                int equals = pair.indexOf('=');
                if (!(equals < 0 ? pair : pair.substring(0, equals)).strip().equals(cookieName)) continue;
                present = true;
                if (strategy == WriteStrategy.SKIP_IF_PRESENT) return headers;
                if (strategy == WriteStrategy.OVERWRITE) {
                    String head = equals < 0 ? pair.stripTrailing() + "=" : pair.substring(0, equals + 1);
                    pairs[index] = head + value + pair.substring(pair.stripTrailing().length());
                    changed = true;
                }
            }
            if (changed) result.set(line, header.substring(0, colon + 1) + String.join(";", pairs));
        }
        if (present && strategy == WriteStrategy.OVERWRITE) return result;
        String pair = cookieName + "=" + value;
        if (firstCookie < 0) {
            result.add(COOKIE_HEADER + ": " + pair);
            return result;
        }
        String header = result.get(firstCookie).stripTrailing();
        String existing = header.substring(header.indexOf(':') + 1);
        String separator = existing.isBlank() || existing.endsWith(";") ? " " : "; ";
        result.set(firstCookie, header + separator + pair);
        return result;
    }

    private static boolean hasLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }
}
