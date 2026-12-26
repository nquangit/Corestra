package dev.nquangit.corestra.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.http.transform.DynamicValues;
import dev.nquangit.corestra.http.transform.PlaceholderPipe;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.integration.ProfileVariableSource;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import dev.nquangit.corestra.shadow.ShadowPreparer;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Fills the placeholders of a typed WebSocket message with one actor's stored values, read now: {@code {{auth.*}}},
 * {@code {{credentials.*}}}, {@code {{totp:…}}}, {@code {{runtime.*}}} and {@code {{profile.*}}}, with pipe transforms
 * ({@link RequestTemplateRenderer}). Never logs in. A message that cannot be filled completely is refused.
 */
public final class ActorMessages implements ActorSockets.Renderer {
    private static final Pattern LOGIN_VALUE = Pattern.compile("\\{\\{\\s*(?:totp:)?auth\\.");
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final ValueTransformService TRANSFORMS = new ValueTransformService();

    private final AuthStore auth;
    private final Clock clock;

    public ActorMessages(AuthStore auth, Clock clock) {
        this.auth = Objects.requireNonNull(auth);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public String render(String actorId, String text, Consumer<String> note) {
        if (!RequestTemplateRenderer.opensPlaceholder(text)) return text;
        // Filled once without reserving a TOTP code, so a refused message neither waits for one nor uses it up.
        Set<String> secrets = new LinkedHashSet<>();
        Map<String, Long> collecting = new HashMap<>() {
            @Override
            public Long get(Object secret) {
                secrets.add((String) secret);
                return clock.millis();
            }
        };
        List<String> notes = new ArrayList<>();
        String filled = TotpReplayGuard.withReserved(collecting, () -> fill(actorId, text, notes));
        if (!secrets.isEmpty()) {
            Map<String, Long> reserved = new HashMap<>();
            for (String secret : secrets) reserved.put(secret, TotpReplayGuard.sendTime(secret, clock.millis()));
            notes.clear();
            // Read again: tokens and timestamps are the ones valid after the wait for a fresh code.
            filled = TotpReplayGuard.withReserved(reserved, () -> fill(actorId, text, notes));
        }
        notes.forEach(note);
        return filled;
    }

    private String fill(String actorId, String text, List<String> notes) {
        AuthProfile actor = ShadowPreparer.usableActor(auth, actorId);
        Map<String, String> own = ProfileVariableSource.values(actor);
        own.values().removeIf(String::isBlank); // a blank value is a missing one, as for {{profile.*}}
        ProfileValues.Values stored = ProfileValues.over(own);
        Map<String, String> values = new DynamicValues().overlay(stored); // one set of runtime values per message
        Set<String> problems = new LinkedHashSet<>();
        for (String malformed : RequestTemplateRenderer.malformed(text)) {
            problems.add(malformed + ": cannot be read, check the name and the braces");
        }
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.renderAll(text, values, clock.millis());
        for (String placeholder : rendered.unresolved()) problems.add(placeholder + ": " + why(placeholder, actor, values, stored));
        if (!problems.isEmpty()) throw new IllegalStateException(String.join("; ", problems));
        long expiresAt = actor.state().expiresAtEpochMillis();
        if (expiresAt > 0 && expiresAt <= clock.millis() && LOGIN_VALUE.matcher(text).find()) {
            notes.add("the login of '" + actor.name() + "' has expired; its stored auth.* values are sent anyway");
        }
        notes.addAll(stored.warnings());
        // "0" fits inside quotes and without them; a bare number is any text that is only a placeholder, not a JSON message.
        if (json(RequestTemplateRenderer.replaceAll(text, "0")) && !json(rendered.text())) {
            notes.add("sent, but a value made it not valid JSON (a quote or line break in it, or no quotes around it):"
                    + " write \"{{… | jsonEscape}}\", in quotes, for that placeholder");
        }
        return rendered.text();
    }

    private static boolean json(String text) {
        try {
            return !JSON.readTree(text).isNumber();
        } catch (JsonProcessingException notJson) {
            return false;
        }
    }

    private String why(String placeholder, AuthProfile actor, Map<String, String> values, ProfileValues.Values stored) {
        try {
            PlaceholderPipe.Expression expression = PlaceholderPipe.parse(placeholder.substring(2, placeholder.length() - 2));
            boolean totp = expression.key().startsWith("totp:");
            String key = totp ? expression.key().substring("totp:".length()) : expression.key();
            String value = values.get(key);
            if (value == null) return missing(key, actor, stored);
            if (totp) value = Totp.code(value, clock.millis());
            PlaceholderPipe.apply(key, value, expression.transforms(), TRANSFORMS);
            return "could not be filled";
        } catch (IllegalArgumentException failure) {
            return failure.getMessage();
        }
    }

    private static String missing(String key, AuthProfile actor, ProfileValues.Values stored) {
        if (ProfileValues.isProfileKey(key)) return stored.problem(key);
        if (DynamicValues.isRuntimeKey(key)) return "not a runtime value";
        if (key.startsWith("data.") || key.startsWith("session.")) {
            return "an actor has only auth.* and credentials.* here; name the profile: {{profile.<name>." + key + "}}";
        }
        if (actor.anonymous()) return "an Anonymous profile has no values";
        return "'" + actor.name() + "' has no value for " + key + (key.startsWith("auth.")
                ? "; log in (Authentication > Auth Profiles > Auth actions…) or check the name"
                : "; add it to the Auth Profile (Authentication > Auth Profiles)");
    }
}
