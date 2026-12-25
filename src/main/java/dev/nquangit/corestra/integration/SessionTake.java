package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.http.transform.JwtExpiry;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

/**
 * "Take session from this request": what one request gives an Auth Profile, read before anything is stored. The fields are
 * the Auth Provider's injection rules run backwards, plus the headers and cookies the profile itself stores.
 *
 * @param values    what would be stored, in rule order
 * @param taken     the same as state, for {@link dev.nquangit.corestra.session.SessionManager#takeSession}
 * @param problems  why nothing may be stored; empty when it can
 * @param warnings  what probably makes this the wrong request
 * @param notes     what is not taken or kept, and why
 * @param expiresAt expiry the stored session gets; 0 = not known
 * @param expiry    the same in words, and what happens then
 */
public record SessionTake(List<Value> values, AuthState taken, List<String> problems, List<String> warnings,
                          List<String> notes, long expiresAt, String expiry) {
    private static final String IN_STATE = "in Session Handler > State";

    /**
     * One value of the session.
     *
     * @param name    "auth.token"
     * @param current what the profile holds now, "" when nothing
     * @param from    the field it was read from
     */
    public record Value(String name, String value, String current, String from) { }

    /**
     * Reads {@code headers} ("Name: value" lines) and {@code pathAndQuery} for {@code profile}.
     *
     * @param provider     null for a manual profile
     * @param all          the Auth Profiles in use, to notice another user's session
     * @param loginOutputs state keys the provider's login and refresh flows return
     */
    public static SessionTake read(AuthProfile profile, AuthProvider provider, List<AuthProfile> all, Set<String> loginOutputs,
                                   AuthManager auth, String pathAndQuery, List<String> headers, long now) {
        AuthState old = profile.state();
        Map<String, String> stored = named(old);
        Map<String, Value> values = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>(), warnings = new ArrayList<>(), notes = new ArrayList<>();
        Map<String, String> unread = new LinkedHashMap<>(); // needed value -> why its rule cannot give it
        List<String> later = new ArrayList<>(); // fields this request lacks and Live extract brings
        for (AuthInjectionRule rule : provider == null ? List.<AuthInjectionRule>of() : provider.injectionRules()) {
            if (!rule.enabled()) continue;
            RequestSessionCapture.Field field = RequestSessionCapture.field(rule, pathAndQuery, headers);
            String label = "Rule '" + rule.name() + "' (" + (rule.location() == AuthInjectionLocation.AWS_SIGV4
                    ? "AWS SigV4" : field.place()) + ")";
            if (field.keys().isEmpty() && rule.location() != AuthInjectionLocation.AWS_SIGV4) continue; // a fixed value
            List<String> session = field.keys().stream().filter(key -> key.startsWith("auth.")).toList();
            switch (rule.location()) {
                case BODY_JSON, BODY_FORM, PATH -> {
                    notes.add(label + " is not read: Corestra does not apply body and path rules.");
                    continue;
                }
                default -> { }
            }
            credentials(field, profile, warnings);
            if (session.isEmpty()) {
                notes.add(label + " has nothing to take: Corestra fills it when it sends, not from {{auth.…}}.");
                continue;
            }
            if (field.problem() != RequestSessionCapture.Problem.UNREADABLE && twoValues(problems, field.place(),
                    RequestSessionCapture.values(rule.location(), pathAndQuery, headers, rule.target()))) continue;
            switch (field.problem()) {
                case UNREADABLE -> session.forEach(key -> unread.putIfAbsent(base(key), label
                        + " cannot be read back from a request"));
                case MISSING -> {
                    // Without a login a session token that is missing here never comes back: only a CSRF token may be.
                    if (session.stream().allMatch(key -> provider.liveExtractKeys().contains(variable(base(key)))
                            && !loginOutputs.contains(variable(base(key))) && (!AuthManager.neverLogsIn(provider)
                            || AuthManager.csrfToken(provider, variable(base(key)))))) {
                        later.add(field.place());
                        warnings.add(label + " is not in this request. Live extract reads it from the next response; until then it is not sent.");
                    } else {
                        problems.add("The request has no " + field.place() + " (rule '" + rule.name()
                                + "'). Pick a request that carries it, or disable the rule in Auth Provider '" + provider.name() + "'.");
                    }
                }
                case OTHER_SHAPE -> problems.add("The request's " + field.place() + " is '" + field.value() + "', which does not look like '"
                        + rule.valueTemplate() + "' (rule '" + rule.name() + "'). Pick another request or change the rule.");
                case NONE -> session.forEach(key -> {
                    if (key.contains("|")) {
                        unread.putIfAbsent(base(key), label + " changes the value with '" + key.substring(key.indexOf('|') + 1).strip()
                                + "', which cannot be undone");
                    } else {
                        put(values, stored, problems, key, field.variables().get(key), field.place()
                                + (rule.valueTemplate().strip().equals("{{" + key + "}}") ? "" : ": " + rule.valueTemplate()));
                    }
                });
            }
        }
        old.headers().keySet().forEach(name -> own(values, stored, problems, "auth.header." + name,
                RequestSessionCapture.values(AuthInjectionLocation.HEADER, "", headers, name), "header " + name));
        old.cookies().keySet().forEach(name -> own(values, stored, problems, "auth.cookie." + name,
                RequestSessionCapture.values(AuthInjectionLocation.COOKIE, "", headers, name), "cookie " + name));
        unread.forEach((key, why) -> {
            if (values.containsKey(key)) return; // another rule gave it
            if (stored.getOrDefault(key, "").isBlank()) {
                problems.add(why + ", and '" + profile.name() + "' has no " + key + " yet. Set it " + IN_STATE + ", then take the session again.");
            } else {
                warnings.add(why + ": " + key + " keeps its stored value. Change it " + IN_STATE + " if it belongs to the old session.");
            }
        });
        if (values.isEmpty() && problems.isEmpty()) {
            problems.add(provider == null
                    ? "'" + profile.name() + "' is a manual profile that stores no header or cookie, so nothing says where its session is."
                    + " Add the header or cookie " + IN_STATE + ", or use an Auth Provider with an injection rule such as cookie sid = {{auth.sid}}."
                    : !later.isEmpty() ? "The request carries nothing of the session: it has no " + String.join(", no ", later) + ". Pick a request that carries it."
                    : "No enabled injection rule of Auth Provider '" + provider.name() + "' holds a session value."
                    + " Add one there, such as cookie sid = {{auth.sid}}.");
        }

        AuthState taken = state(values.values(), old);
        AuthState next = auth.afterTaking(old, taken, provider);
        List<String> kept = named(next).keySet().stream().filter(key -> !values.containsKey(key) && !unread.containsKey(key)).toList();
        if (!kept.isEmpty()) {
            notes.add("Kept from the stored session, as this request does not show " + (kept.size() == 1 ? "it: " : "them: ") + String.join(", ", kept) + ".");
        }
        if (provider != null && AuthManager.renews(provider) && !checks(provider) && next.expiresAtEpochMillis() == 0L) {
            warnings.add("Auth Provider '" + provider.name() + "' logs in before every use (state TTL 0), so the taken session is"
                    + " replaced at once. Give it a TTL first.");
        } else if (provider != null && AuthManager.canLogIn(provider)) {
            notes.add("Auth Provider '" + provider.name() + "' can log in or refresh by itself: that replaces this session, and may"
                    + " end the one in the browser.");
        }
        if (!values.isEmpty() && values.values().stream().allMatch(value -> value.value().equals(value.current()))) {
            warnings.add("These values are stored already. If the target refuses them, pick a request sent after the new login:"
                    + " the Session Handler may have put the stored session into this one.");
        }
        expired(values.values(), now, warnings);
        all.stream().filter(other -> !other.id().equals(profile.id()) && !other.anonymous())
                .forEach(other -> compare(values.values(), other, warnings));
        return new SessionTake(List.copyOf(values.values()), taken, List.copyOf(problems), List.copyOf(warnings),
                List.copyOf(notes), next.expiresAtEpochMillis(), expiry(next.expiresAtEpochMillis(), provider));
    }

    /** Whether a keep-alive or validate flow looks at the stored session before any login replaces it. */
    private static boolean checks(AuthProvider provider) {
        return provider.keepAlive().enabled() || (provider.fallbackPolicy() == AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN
                && !provider.validateFlowId().isBlank());
    }

    private static String expiry(long expiresAt, AuthProvider provider) {
        boolean renews = provider != null && AuthManager.renews(provider), logsIn = provider != null && AuthManager.canLogIn(provider);
        if (expiresAt > 0L) {
            return "Valid until " + time(expiresAt) + (renews ? checks(provider)
                    ? ", then Auth Provider '" + provider.name() + "' checks it with its keep-alive or validate flow."
                    : ", then Auth Provider '" + provider.name() + "' renews it."
                    : logsIn ? ". Auth Provider '" + provider.name() + "' runs no flow by itself: after that live traffic and Access Testing still send it, a Manual"
                    + " Testing actor needs a login or a session taken again."
                    : ", then it has to be taken again.");
        }
        if (renews) return checks(provider) ? "Checked by the Auth Provider's keep-alive or validate flow before it is used (state TTL 0)."
                : "Not reused: the Auth Provider's state TTL is 0.";
        return "Expiry not known: it is used until you replace it."
                + (provider != null && provider.failureRules().stream().noneMatch(rule -> rule.enabled())
                ? " Auth Provider '" + provider.name() + "' has no failure rule, so nothing will tell you when the target refuses it: add one, such as status 401."
                : "");
    }

    /** The request's credentials.* fields name the user too: another value than the profile's is another user's request. */
    private static void credentials(RequestSessionCapture.Field field, AuthProfile profile, List<String> warnings) {
        field.variables().forEach((key, value) -> {
            String own = key.startsWith("credentials.") ? profile.credentials().getOrDefault(key.substring("credentials.".length()), "") : value;
            if (!own.equals(value) && !value.contains("{{")) {
                warnings.add("The request's " + field.place() + " has " + key + " '" + value + "', but '" + profile.name() + "' has "
                        + (own.isBlank() ? "none" : "'" + own + "'") + ": it may be another user's request. " + key + " is not changed.");
            }
        });
    }

    private static boolean twoValues(List<String> problems, String place, List<String> found) {
        if (found.size() < 2) return false;
        String problem = "The request has " + found.size() + " different values for " + place + ": '" + String.join("', '", found)
                + "'. Pick a request that has one.";
        if (!problems.contains(problem)) problems.add(problem);
        return true;
    }

    private static void own(Map<String, Value> values, Map<String, String> stored, List<String> problems, String key,
                            List<String> found, String place) {
        if (twoValues(problems, place, found)) return;
        String value = found.isEmpty() ? null : found.getFirst();
        if (values.containsKey(key) && (value == null || value.isBlank())) return; // a rule read it from another field
        if (value == null || value.isBlank()) {
            problems.add("The request has no " + place + ", which this profile stores and sends. Pick a request that carries it,"
                    + " or delete it " + IN_STATE + ".");
        } else {
            put(values, stored, problems, key, value, place);
        }
    }

    private static void put(Map<String, Value> values, Map<String, String> stored, List<String> problems, String key,
                            String value, String from) {
        if (value.contains("{{")) {
            problems.add("The request's " + from + " is the placeholder '" + value + "', not a session: Corestra fills it when it sends."
                    + " Pick the request as it was sent, in Logger or Proxy history.");
            return;
        }
        Value earlier = values.putIfAbsent(key, new Value(key, value, stored.getOrDefault(key, ""), from));
        if (earlier != null && !earlier.value().equals(value)) {
            problems.add(key + " has two values in this request: '" + earlier.value() + "' (" + earlier.from() + ") and '" + value
                    + "' (" + from + "). Pick a request where they agree.");
        }
    }

    private static void expired(Collection<Value> values, long now, List<String> warnings) {
        for (Value value : values) {
            OptionalLong expiry = JwtExpiry.expiresAt(value.value());
            if (expiry.isPresent() && expiry.getAsLong() <= now) {
                warnings.add(value.name() + " expired at " + time(expiry.getAsLong())
                        + " by this computer's clock: the target will probably refuse it. Pick a newer request; if you store this one, it is sent anyway.");
            }
        }
    }

    /** Two users with the same value: the browser may be logged in as the other one. A value the profile had already says nothing. */
    private static void compare(Collection<Value> values, AuthProfile other, List<String> warnings) {
        Set<String> theirs = new HashSet<>(named(other.state()).values());
        List<String> same = values.stream().filter(value -> !value.value().equals(value.current()) && theirs.contains(value.value()))
                .map(Value::name).toList();
        if (!same.isEmpty()) {
            warnings.add(String.join(", ", same) + (same.size() == 1 ? " equals the current value" : " equal the current values")
                    + " of '" + other.name() + "': the browser may be logged in as " + other.name()
                    + ". Continue only if both users share " + (same.size() == 1 ? "it." : "them."));
        }
    }

    /** "2026-12-25 14:30" on this computer. */
    public static String time(long epochMillis) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMillis));
    }

    private static String base(String key) {
        return (key.contains("|") ? key.substring(0, key.indexOf('|')) : key).strip();
    }

    private static String variable(String key) {
        return key.substring("auth.".length());
    }

    /** Every stored value under the name templates use ({@code auth.token}, {@code auth.header.X}, {@code auth.cookie.sid}). */
    private static Map<String, String> named(AuthState state) {
        Map<String, String> all = new LinkedHashMap<>();
        state.variables().forEach((key, value) -> all.put("auth." + key, value));
        state.headers().forEach((key, value) -> all.put("auth.header." + key, value));
        state.cookies().forEach((key, value) -> all.put("auth.cookie." + key, value));
        return all;
    }

    /** The values where the profile holds them; a header or cookie it does not store itself becomes a variable. */
    private static AuthState state(Collection<Value> values, AuthState old) {
        Map<String, String> variables = new LinkedHashMap<>(), headers = new LinkedHashMap<>(), cookies = new LinkedHashMap<>();
        for (Value value : values) {
            String key = variable(value.name());
            if (key.startsWith("header.") && old.headers().containsKey(key.substring(7))) headers.put(key.substring(7), value.value());
            else if (key.startsWith("cookie.") && old.cookies().containsKey(key.substring(7))) cookies.put(key.substring(7), value.value());
            else variables.put(key, value.value());
        }
        return new AuthState(variables, headers, cookies, 0L, 0L);
    }

    /** The same with {@code warning} first. */
    public SessionTake withWarning(String warning) {
        List<String> all = new ArrayList<>(warnings);
        all.addFirst(warning);
        return new SessionTake(values, taken, problems, List.copyOf(all), notes, expiresAt, expiry);
    }

    /** Never prints the values. */
    @Override
    public String toString() {
        return "SessionTake[" + values.size() + " values, " + problems.size() + " problems]";
    }
}
