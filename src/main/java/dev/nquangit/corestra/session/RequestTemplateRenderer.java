package dev.nquangit.corestra.session;

import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.http.transform.PlaceholderPipe;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Renders session-owned placeholders in request text. */
public final class RequestTemplateRenderer {
    /** Placeholder namespaces owned by this renderer. */
    public static final List<String> NAMESPACES = List.of("auth", "session", "credentials", "data", "runtime");

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*(totp:)?((?:auth|session|credentials|data|runtime)\\.[A-Za-z0-9_.-]+)\\s*(\\|[^{}]*)?\\}\\}");
    /** Named profiles, filled from {@link dev.nquangit.corestra.http.transform.ProfileValues} whatever the session. */
    private static final Pattern PROFILE = Pattern.compile("\\{\\{\\s*(totp:)?(profile\\.[^\\s|{}]+)\\s*(\\|[^{}]*)?\\}\\}");
    /** Any of ours, as a browser or form writes it: {@code %7B%7Bprofile.alice.auth.token%7D%7D}. Possessive: a long run must not recurse. */
    private static final Pattern ENCODED = Pattern.compile(
            "(?i)%7B%7B((?:[a-z0-9_.*+:|-]|%(?!7[BD])[0-9a-f]{2})++)%7D%7D");
    /** Both kinds in one pass, so an inserted value is never read as a placeholder itself; a key may hold spaces and accents. */
    private static final Pattern ANY = Pattern.compile(
            "\\{\\{\\s*(totp:)?((?:auth|session|credentials|data|runtime|profile)\\.[^|{}]++)(\\|[^{}]*)?\\}\\}");
    /** How each of our placeholders starts. */
    private static final Pattern OPENING = Pattern.compile(
            "\\{\\{\\s*(?:totp:|(?:auth|session|credentials|data|runtime|profile)\\.)");
    private static final ValueTransformService TRANSFORMS = new ValueTransformService();

    private RequestTemplateRenderer() { }

    /**
     * Rendered request text and unresolved original placeholders.
     *
     * @param text rendered text
     * @param unresolved unresolved placeholders in first-seen order
     * @param changed whether at least one placeholder was replaced
     */
    public record Rendered(String text, List<String> unresolved, boolean changed) {
    }

    /** Renders owned placeholders using the supplied values and time. */
    public static Rendered render(String text, Map<String, String> values, long epochMillis) {
        return render(text, values, epochMillis, key -> true);
    }

    /** The same for the keys {@code allowed} accepts; other placeholders stay as written and are not reported. */
    public static Rendered render(String text, Map<String, String> values, long epochMillis, Predicate<String> allowed) {
        return render(PLACEHOLDER, text, values, epochMillis, allowed);
    }

    /** Renders {@code {{profile.*}}} placeholders only, those whose key {@code allowed} accepts. */
    public static Rendered renderProfiles(String text, Map<String, String> values, long epochMillis, Predicate<String> allowed) {
        return render(PROFILE, text, values, epochMillis, allowed);
    }

    /** Renders percent-encoded {@code {{profile.*}}} placeholders of a URL or form body; values go in percent-encoded. */
    public static Rendered renderEncodedProfiles(String text, Map<String, String> values, long epochMillis,
                                                 Predicate<String> allowed) {
        return renderEncoded(PROFILE, text, values, epochMillis, allowed);
    }

    /** The same for the session's own placeholders ({@code %7B%7Bauth.token%7D%7D}). */
    public static Rendered renderEncoded(String text, Map<String, String> values, long epochMillis, Predicate<String> allowed) {
        return renderEncoded(PLACEHOLDER, text, values, epochMillis, allowed);
    }

    private static Rendered renderEncoded(Pattern kind, String text, Map<String, String> values, long epochMillis,
                                          Predicate<String> allowed) {
        String source = text == null ? "" : text;
        Set<String> unresolved = new LinkedHashSet<>();
        boolean[] changed = {false};
        String output = ENCODED.matcher(source).replaceAll(match -> {
            String placeholder = URLDecoder.decode(match.group(), StandardCharsets.UTF_8);
            if (!kind.matcher(placeholder).matches()) return Matcher.quoteReplacement(match.group());
            Rendered rendered = render(kind, placeholder, values, epochMillis, allowed);
            unresolved.addAll(rendered.unresolved());
            if (!rendered.changed()) return Matcher.quoteReplacement(match.group());
            changed[0] = true;
            return Matcher.quoteReplacement(URLEncoder.encode(dev.nquangit.corestra.http.WireText.readable(rendered.text()), StandardCharsets.UTF_8).replace("+", "%20"));
        });
        return new Rendered(output, List.copyOf(unresolved), changed[0]);
    }

    /** The first {@code {{profile.*}}} placeholder, plain or percent-encoded (shown decoded), or null. */
    public static String firstProfilePlaceholder(String text) {
        if (text == null || !text.contains("profile.")) return null;
        Matcher plain = PROFILE.matcher(text);
        if (plain.find()) return plain.group();
        Matcher encoded = ENCODED.matcher(text);
        while (encoded.find()) {
            String placeholder = URLDecoder.decode(encoded.group(), StandardCharsets.UTF_8);
            if (PROFILE.matcher(placeholder).matches()) return placeholder;
        }
        return null;
    }

    /** Renders owned and {@code {{profile.*}}} placeholders in one pass. */
    public static Rendered renderAll(String text, Map<String, String> values, long epochMillis) {
        return render(ANY, text, values, epochMillis, key -> true);
    }

    /** {@code text} with each placeholder {@link #renderAll} fills replaced by {@code literal}. */
    public static String replaceAll(String text, String literal) {
        return ANY.matcher(text).replaceAll(Matcher.quoteReplacement(literal));
    }

    /** Whether something in {@code text} starts like one of our placeholders, readable or not. */
    public static boolean opensPlaceholder(String text) {
        return OPENING.matcher(text).find();
    }

    /** Placeholders that start like one of ours but cannot be read ({@code {{auth.token | prefix:{x}}}}): rendering leaves them as text. */
    public static List<String> malformed(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher opening = OPENING.matcher(text);
        while (opening.find()) {
            int start = opening.start();
            if (ANY.matcher(text).region(start, text.length()).lookingAt()) continue;
            int close = text.indexOf("}}", start);
            found.add(text.substring(start, Math.min(close < 0 ? text.length() : close + 2, start + 80)));
        }
        return List.copyOf(found);
    }

    private static Rendered render(Pattern placeholders, String text, Map<String, String> values, long epochMillis,
                                   Predicate<String> allowed) {
        String source = text == null ? "" : text;
        Map<String, String> variables = values == null ? Map.of() : values;
        Set<String> unresolved = new LinkedHashSet<>();
        Matcher matcher = placeholders.matcher(source);
        StringBuilder output = new StringBuilder();
        boolean changed = false;
        int last = 0;
        while (matcher.find()) {
            String key = matcher.group(2).strip();
            if (!allowed.test(key)) continue;
            String value = variables.get(key);
            if (value != null && matcher.group(1) != null) {
                try {
                    value = Totp.code(value, TotpReplayGuard.sendTime(value, epochMillis));
                } catch (IllegalArgumentException invalidSecret) {
                    value = null;
                }
            }
            List<String> transforms = List.of();
            try {
                if (matcher.group(3) != null) transforms = PlaceholderPipe.parse("x" + matcher.group(3)).transforms();
            } catch (IllegalArgumentException blankTransform) {
                value = null;
            }
            if (value != null && !transforms.isEmpty()) {
                try { // {{key|transform|...}}: a failing chain leaves the placeholder unresolved
                    value = PlaceholderPipe.apply(key, value, transforms, TRANSFORMS);
                } catch (IllegalArgumentException failedTransform) {
                    value = null;
                }
            }
            if (value == null) {
                unresolved.add(matcher.group());
                continue;
            }
            int start = matcher.start();
            int end = matcher.end();
            if (JsonCast.of(transforms).isPresent() && JsonCast.quoted(source, start, end)) { // "{{id|number}}" -> 42
                start--;
                end++;
            }
            output.append(source, last, start).append(value);
            last = end;
            changed = true;
        }
        output.append(source, last, source.length());
        return new Rendered(output.toString(), List.copyOf(unresolved), changed);
    }

    /** Returns whether text contains an owned placeholder. */
    public static boolean hasPlaceholder(String text) {
        return text != null && PLACEHOLDER.matcher(text).find();
    }

    /** Whether {@code text} may hold a percent-encoded placeholder ({@link #renderEncoded} decides). */
    public static boolean hasEncodedBraces(String text) {
        return text != null && ENCODED.matcher(text).find();
    }

    /** Returns the ordinary placeholder for a key. */
    public static String placeholder(String key) {
        return "{{" + key + "}}";
    }

    /** Returns the TOTP placeholder for a key. */
    public static String totpPlaceholder(String key) {
        return "{{totp:" + key + "}}";
    }
}
