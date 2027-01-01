package dev.nquangit.corestra.http.transform;

import java.text.Normalizer;
import java.util.AbstractMap;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code {{profile.<name>.<key>}}}: reads one named profile's stored value, whatever session the request uses. The part
 * after the name is the ordinary key: {@code auth.*}/{@code credentials.*} (Auth Profile), {@code session.*} (standalone
 * Session profile), {@code data.*} (Data Profile). Read-only: never logs in, never writes. A key that cannot be resolved
 * is a problem the caller must stop the send for.
 */
public final class ProfileValues {
    public static final String PREFIX = "profile.";
    /** A placeholder naming a profile key; group 1 = the key. An escaped {@code \{{} is literal text. */
    private static final Pattern PLACEHOLDER = Pattern.compile("(?<!\\\\)\\{\\{\\s*(?:totp:)?(profile\\.[^\\s|{}]+)");
    private static volatile Supplier<List<Profile>> source = List::of;

    private ProfileValues() { }

    /**
     * One profile's readable values.
     *
     * @param name display name
     * @param namespaces first key segments this kind of profile answers, e.g. {@code auth}, {@code credentials}
     * @param enabled a disabled profile is never read
     * @param expiresAt when its login state ends (epoch millis, 0 = unknown); applies to {@code auth} and {@code session}
     * @param values values by ordinary key, e.g. {@code auth.token}
     * @param group the Auth Profile's group, "" for none; for pickers only, no placeholder names it
     */
    public record Profile(String name, Set<String> namespaces, boolean enabled, long expiresAt, Map<String, String> values, String group) {
        public Profile(String name, Set<String> namespaces, boolean enabled, long expiresAt, Map<String, String> values) {
            this(name, namespaces, enabled, expiresAt, values, "");
        }

        /** {@code profile.<name>.<key>}. */
        public String keyOf(String key) {
            return PREFIX + slug(name) + "." + key;
        }
    }

    /** Installs where the active project's profiles come from (read once per send that uses them). */
    public static void install(Supplier<List<Profile>> profiles) {
        source = Objects.requireNonNull(profiles, "profiles");
    }

    /** Disconnects the active project. */
    public static void reset() {
        source = List::of;
    }

    /** Every enabled profile a placeholder can name, for pickers. */
    public static List<Profile> all() {
        return source.get().stream().filter(p -> p.enabled() && !slug(p.name()).isEmpty()).toList();
    }

    public static boolean isProfileKey(String key) {
        return key != null && key.startsWith(PREFIX) && key.length() > PREFIX.length();
    }

    /** The name as written in a placeholder: lower case, no accents, every other character run is one {@code -}. */
    public static String slug(String name) {
        return Normalizer.normalize(Objects.requireNonNullElse(name, ""), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replace('đ', 'd').replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    /** Whether {@code key} reads {@code namespace} values of the profile called {@code name}, however the name is spelled in it. */
    public static boolean reads(String key, String name, String namespace) {
        if (!isProfileKey(key)) return false;
        String rest = key.substring(PREFIX.length());
        int dot = rest.indexOf('.');
        return dot > 0 && rest.startsWith(namespace + ".", dot + 1) && slug(rest.substring(0, dot)).equals(slug(name));
    }

    /** Distinct profile keys the placeholders of {@code text} name. */
    public static Set<String> keysIn(String text) {
        if (text == null || !text.contains(PREFIX)) return Set.of();
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) keys.add(matcher.group(1));
        return keys;
    }

    /** {@code variables} plus profile values, read from one snapshot of the profiles; explicit variables win. */
    public static Values over(Map<String, String> variables) {
        return new Values(variables, source, System.currentTimeMillis());
    }

    /**
     * {@link #over} after checking {@code keys}.
     *
     * @param warn receives "session expired" notes
     * @throws IllegalArgumentException naming every key that cannot be resolved and why (never a value)
     */
    public static Map<String, String> require(Collection<String> keys, Map<String, String> variables, Consumer<String> warn) {
        Values values = over(variables);
        List<String> problems = keys.stream().map(values::problem).filter(Objects::nonNull).toList();
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join("; ", problems));
        values.warnings().forEach(warn);
        return values;
    }

    /** A read-only variable map that also answers profile keys. Iteration shows only the underlying variables. */
    public static final class Values extends AbstractMap<String, String> {
        private final Map<String, String> underlying;
        private final Supplier<List<Profile>> profiles;
        private final long now;
        private final Map<String, String> found = new HashMap<>();
        private final Map<String, String> problems = new HashMap<>();
        private final Set<String> warnings = new LinkedHashSet<>();
        private final Map<String, String> slugs = new HashMap<>(); // a list of every variable asks for each profile's many times
        private List<Profile> snapshot;

        private Values(Map<String, String> underlying, Supplier<List<Profile>> profiles, long now) {
            this.underlying = Objects.requireNonNull(underlying, "variables");
            this.profiles = profiles;
            this.now = now;
        }

        /** Why {@code key} has no value, or null when it has one. */
        public String problem(String key) {
            return get(key) != null ? null : problems.getOrDefault(key, "'" + key + "' is not a profile variable");
        }

        /** Notes about the values read so far. */
        public List<String> warnings() {
            return List.copyOf(warnings);
        }

        @Override
        public String get(Object key) {
            if (underlying.containsKey(key)) return underlying.get(key);
            if (!(key instanceof String text) || !isProfileKey(text)) return null;
            if (!found.containsKey(text) && !problems.containsKey(text)) read(text);
            return found.get(text);
        }

        private void read(String full) {
            String rest = full.substring(PREFIX.length());
            int dot = rest.indexOf('.');
            String key = dot < 0 ? "" : rest.substring(dot + 1);
            int second = key.indexOf('.');
            if (dot < 1 || second < 1 || second == key.length() - 1) {
                problems.put(full, "'" + full + "': write profile.<name>.<auth|credentials|session|data>.<key>");
                return;
            }
            String slug = slug(rest.substring(0, dot));
            String namespace = key.substring(0, second);
            if (snapshot == null) snapshot = profiles.get();
            List<Profile> named = snapshot.stream()
                    .filter(p -> p.namespaces().contains(namespace) && slugs.computeIfAbsent(p.name(), ProfileValues::slug).equals(slug)).toList();
            if (named.isEmpty()) {
                problems.put(full, "'" + full + "': no profile named '" + slug + "' has " + namespace + ".* values");
            } else if (named.size() > 1) {
                problems.put(full, "'" + full + "': " + named.size() + " profiles are named '" + slug + "', rename one");
            } else if (!named.getFirst().enabled()) {
                problems.put(full, "'" + full + "': profile '" + named.getFirst().name() + "' is disabled or archived");
            } else {
                Profile profile = named.getFirst();
                String value = profile.values().get(key);
                if (value == null || value.isBlank()) {
                    problems.put(full, "'" + full + "': '" + profile.name() + "' has no value for " + key);
                    return;
                }
                found.put(full, value);
                if (profile.expiresAt() > 0 && profile.expiresAt() <= now && Set.of("auth", "session").contains(namespace)) {
                    warnings.add("'" + profile.name() + "' has expired; its stored " + key + " is sent anyway");
                }
            }
        }

        @Override
        public boolean containsKey(Object key) {
            return underlying.containsKey(key) || get(key) != null;
        }

        @Override
        public Set<Entry<String, String>> entrySet() {
            return Collections.unmodifiableMap(underlying).entrySet();
        }
    }
}
