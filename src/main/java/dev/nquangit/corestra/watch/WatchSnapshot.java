package dev.nquangit.corestra.watch;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One capture of all observation values (runtime only, never persisted).
 *
 * @param capturedAtMillis capture time (injected clock)
 * @param probeStatusCode  probe HTTP status, or 0 when no response
 * @param values           observation key to value, in observation/document order
 * @param errors           per-observation or probe errors; non-empty means partial or failed
 * @param probeBody        probe response body for the Watch console diff, at most {@link #MAX_BODY_CHARS}
 *                         characters ("" when none); memory only, never the probe's request or headers
 * @param actors           per-account captures of a multi-account watch, in the watch's account order (empty for a
 *                         watch without accounts); then {@code values} holds every account's values as
 *                         {@code "<account> · <key>"} and {@code errors} each account's errors as {@code "<account>: …"}
 */
public record WatchSnapshot(long capturedAtMillis, int probeStatusCode, Map<String, Value> values, List<String> errors,
                            String probeBody, List<Actor> actors) {
    /** Longest probe body kept per snapshot (256 KB of text); the rest is cut off. */
    public static final int MAX_BODY_CHARS = 256 * 1024;

    /**
     * Copies collections defensively, keeping insertion order, and caps the body.
     *
     * @param capturedAtMillis capture time
     * @param probeStatusCode  status code
     * @param values           values
     * @param errors           errors
     * @param probeBody        probe response body or null
     */
    public WatchSnapshot {
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values == null ? Map.of() : values));
        errors = errors == null ? List.of() : List.copyOf(errors);
        probeBody = probeBody == null ? "" : probeBody.length() > MAX_BODY_CHARS ? probeBody.substring(0, MAX_BODY_CHARS) : probeBody;
        actors = actors == null ? List.of() : List.copyOf(actors);
    }

    /** A single-account snapshot. */
    public WatchSnapshot(long capturedAtMillis, int probeStatusCode, Map<String, Value> values, List<String> errors,
                         String probeBody) {
        this(capturedAtMillis, probeStatusCode, values, errors, probeBody, List.of());
    }

    /**
     * One account's capture.
     *
     * @param actorId    Auth Profile id
     * @param name       account name shown in the UI ("(deleted profile)" when the Auth Profile is gone)
     * @param triggering whether this account sent the live request that started the run
     * @param snapshot   its capture (never multi-account itself)
     */
    public record Actor(String actorId, String name, boolean triggering, WatchSnapshot snapshot) {
    }

    /** Separator between the account name and the key in a multi-account snapshot's {@link #values}. */
    public static final String ACTOR_KEY_SEPARATOR = " · ";

    /**
     * Combines per-account captures: values/errors are flattened with the account name, the body and status code are
     * the triggering account's (else the first with a body).
     */
    public static WatchSnapshot ofActors(List<Actor> actors) {
        Map<String, Value> values = new LinkedHashMap<>();
        List<String> errors = new java.util.ArrayList<>();
        long at = 0;
        for (Actor actor : actors) {
            actor.snapshot().values().forEach((key, value) -> values.put(actor.name() + ACTOR_KEY_SEPARATOR + key, value));
            actor.snapshot().errors().forEach(error -> errors.add(actor.name() + ": " + error));
            at = Math.max(at, actor.snapshot().capturedAtMillis());
        }
        WatchSnapshot main = actors.stream().filter(Actor::triggering).map(Actor::snapshot).findFirst()
                .orElseGet(() -> actors.stream().map(Actor::snapshot).filter(s -> !s.probeBody().isEmpty()).findFirst()
                        .orElse(actors.isEmpty() ? null : actors.getFirst().snapshot()));
        if (actors.isEmpty()) errors.add("No account to probe as");
        return new WatchSnapshot(at, main == null ? 0 : main.probeStatusCode(), values, errors,
                main == null ? "" : main.probeBody(), actors);
    }

    /** The triggering account's id, or null when none was detected (or the watch has no accounts). */
    public String triggeringActorId() {
        return actors.stream().filter(Actor::triggering).map(Actor::actorId).findFirst().orElse(null);
    }

    /** A snapshot without a probe body. */
    public WatchSnapshot(long capturedAtMillis, int probeStatusCode, Map<String, Value> values, List<String> errors) {
        this(capturedAtMillis, probeStatusCode, values, errors, "");
    }

    /** This snapshot with the probe body dropped (history memory budget). */
    public WatchSnapshot withoutBody() {
        if (probeBody.isEmpty() && actors.stream().allMatch(a -> a.snapshot().probeBody().isEmpty())) return this;
        return new WatchSnapshot(capturedAtMillis, probeStatusCode, values, errors, "", actors.stream()
                .map(a -> new Actor(a.actorId(), a.name(), a.triggering(), a.snapshot().withoutBody())).toList());
    }

    /**
     * Returns a failed snapshot with no values.
     *
     * @param capturedAtMillis time
     * @param probeStatusCode  status code or 0
     * @param error            reason
     * @return failed snapshot
     */
    public static WatchSnapshot failed(long capturedAtMillis, int probeStatusCode, String error) {
        return new WatchSnapshot(capturedAtMillis, probeStatusCode, Map.of(), List.of(error));
    }

    /**
     * Returns whether the probe produced no values at all.
     *
     * @return true when failed
     */
    public boolean failed() {
        return values.isEmpty() && !errors.isEmpty();
    }

    /** End of the error for a list that was read and has no elements. */
    public static final String NO_ELEMENTS = "items path matched no elements";

    /** Nothing could be read. A list read as empty (the last item was just removed) is an answer, not a failure. */
    public boolean unread() {
        return failed() && (probeStatusCode >= 400 || !errors.stream().allMatch(error -> error.endsWith(NO_ELEMENTS)));
    }

    /**
     * One observed value.
     *
     * @param raw    text as found in the response
     * @param number parsed exact decimal for NUMBER observations, or null (TEXT, or unparseable)
     */
    public record Value(String raw, BigDecimal number) {
    }
}
