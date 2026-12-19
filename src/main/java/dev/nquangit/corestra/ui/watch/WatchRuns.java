package dev.nquangit.corestra.ui.watch;

import burp.api.montoya.http.message.params.HttpParameterType;
import burp.api.montoya.http.message.params.ParsedHttpParameter;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Shared, pure reading of Watch runs for the Board, the run table and the transfer ledger. Display only: values are
 * the server's text as observed, the change is AFTER − BEFORE of one run for one account. Nothing is summed across
 * accounts, converted or judged here.
 */
final class WatchRuns {
    static final String ARROW_UP = "▲", ARROW_DOWN = "▼";
    /** Longest request parameter value shown in a chip; the full value is in the tooltip. */
    static final int PARAM_VALUE_CHARS = 60;

    private WatchRuns() {
    }

    /**
     * One account of a run (one unnamed account for a watch without accounts).
     *
     * @param id         actor id, null for a watch without accounts
     * @param name       account name, "" for a watch without accounts
     * @param triggering whether this account sent the request
     * @param before     BEFORE snapshot of this account, null when missing
     * @param after      AFTER snapshot of this account, null when missing
     */
    record Account(String id, String name, boolean triggering, WatchSnapshot before, WatchSnapshot after) {
    }

    /**
     * One observation of one account in one run.
     *
     * @param before  value before ("—" when absent; "N items" for a collection)
     * @param after   value after, same form
     * @param delta   after − before when both are numbers (or counts), else null
     * @param changed whether the text differs
     */
    record Cell(String before, String after, BigDecimal delta, boolean changed) {
        /** "▲ +3", "▼ -50", "changed" (not numeric) or "0". */
        String change() {
            if (delta != null && delta.signum() != 0) return (delta.signum() > 0 ? ARROW_UP + " +" : ARROW_DOWN + " ") + plain(delta);
            return delta == null && changed ? "changed" : "0";
        }

        /** OK (in), BAD (out), WARN (non-numeric change), MUTED (no change). */
        Tone tone() {
            if (delta != null && delta.signum() != 0) return delta.signum() > 0 ? Tone.OK : Tone.BAD;
            return delta == null && changed ? Tone.WARN : Tone.MUTED;
        }

        boolean zero() {
            return tone() == Tone.MUTED;
        }
    }

    /** Accounts of a run in the watch's order. */
    static List<Account> accounts(WatchResult result) {
        if (result.actors().isEmpty()) return List.of(new Account(null, "", false, result.before(), result.after()));
        return result.actors().stream().map(a -> new Account(a.actorId(), a.name(), a.triggering(),
                part(result.before(), a.actorId()), part(result.after(), a.actorId()))).toList();
    }

    /** The snapshot of one account (null id = a watch without accounts, which uses the snapshot itself). */
    static WatchSnapshot part(WatchSnapshot snapshot, String actorId) {
        if (snapshot == null) return null;
        if (actorId == null) return snapshot.actors().isEmpty() ? snapshot : null;
        return snapshot.actors().stream().filter(a -> a.actorId().equals(actorId)).map(WatchSnapshot.Actor::snapshot)
                .findFirst().orElse(null);
    }

    /** BEFORE → AFTER of one observation. */
    static Cell cell(WatchObservation observation, WatchSnapshot before, WatchSnapshot after) {
        String name = observation.name();
        if (collection(observation)) {
            Integer was = before == null ? null : count(before, name), now = after == null ? null : count(after, name);
            BigDecimal delta = was == null || now == null ? null : BigDecimal.valueOf(now - was);
            return new Cell(items(was), items(now), delta, !Objects.equals(was, now));
        }
        WatchSnapshot.Value was = before == null ? null : before.values().get(name);
        WatchSnapshot.Value now = after == null ? null : after.values().get(name);
        BigDecimal delta = was != null && now != null && was.number() != null && now.number() != null
                ? now.number().subtract(was.number()) : null;
        return new Cell(was == null ? "—" : was.raw(), now == null ? "—" : now.raw(), delta,
                !Objects.equals(was == null ? null : was.raw(), now == null ? null : now.raw()));
    }

    static boolean collection(WatchObservation observation) {
        return observation.source() == WatchObservation.Source.JSON_COLLECTION
                || observation.source() == WatchObservation.Source.REGEX_COLLECTION;
    }

    static int count(WatchSnapshot snapshot, String name) {
        return (int) snapshot.values().keySet().stream().filter(k -> k.startsWith(name + "[")).count();
    }

    private static String items(Integer count) {
        return count == null ? "—" : count + (count == 1 ? " item" : " items");
    }

    static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** The newest run made around a live request (Repeater / manual send), or null. */
    static WatchResultHistory.Entry lastRequest(List<WatchResultHistory.Entry> timeline) {
        for (int i = timeline.size() - 1; i >= 0; i--) {
            if (timeline.get(i).kind() == WatchResultHistory.Kind.PASSIVE) return timeline.get(i);
        }
        return null;
    }

    /**
     * The request's parameters as sent, "name = value": the watch's request variables first, then the request's own
     * query, body, JSON, XML and multipart parameters not already listed (cookies left out). Values are clipped to
     * {@link #PARAM_VALUE_CHARS}.
     */
    static List<String> params(WatchResultHistory.Trigger trigger) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map.Entry<String, String> variable : trigger.variables().entrySet()) {
            if (seen.add(variable.getKey())) out.add(variable.getKey() + " = " + clip(variable.getValue()));
        }
        if (trigger.request() != null) {
            List<ParsedHttpParameter> parameters;
            try {
                parameters = trigger.request().parameters();
            } catch (RuntimeException unparsable) {
                parameters = List.of();
            }
            for (ParsedHttpParameter parameter : parameters) {
                if (parameter.type() == HttpParameterType.COOKIE) continue;
                if (seen.add(parameter.name())) out.add(parameter.name() + " = " + clip(parameter.value()));
            }
        }
        return out;
    }

    private static String clip(String value) {
        String text = value == null ? "" : value.replaceAll("\\s+", " ");
        return text.length() <= PARAM_VALUE_CHARS ? text : text.substring(0, PARAM_VALUE_CHARS - 1) + "…";
    }

    /** "POST https://bank/transfer", else the run's source. */
    static String request(WatchResultHistory.Entry entry) {
        return entry.trigger().summary().isBlank() ? entry.source() : entry.trigger().summary();
    }

    /** Name of the account that sent the request, "" when none. */
    static String sender(WatchResult result) {
        return result.actors().stream().filter(WatchResult.Actor::triggering).map(WatchResult.Actor::name).findFirst().orElse("");
    }
}
