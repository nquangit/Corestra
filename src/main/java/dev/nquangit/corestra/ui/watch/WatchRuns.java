package dev.nquangit.corestra.ui.watch;

import burp.api.montoya.http.message.params.HttpParameterType;
import burp.api.montoya.http.message.params.ParsedHttpParameter;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shared, pure reading of Watch runs for the Board, the run table and the transfer ledger. Display only: values are
 * the server's text as observed, the change is AFTER − BEFORE of one run for one account. Nothing is summed across
 * accounts, converted or judged here.
 */
final class WatchRuns {
    static final String ARROW_UP = "▲", ARROW_DOWN = "▼";
    static final String NOT_READ = "not read";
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
     * @param unknown a side could not be read (the probe failed, or neither side has the value): never shown as "0"
     */
    record Cell(String before, String after, BigDecimal delta, boolean changed, boolean unknown) {
        /** "▲ +3", "▼ -50", "changed" (not numeric), {@link #NOT_READ} or "0". */
        String change() {
            if (unknown) return NOT_READ;
            if (delta != null && delta.signum() != 0) return (delta.signum() > 0 ? ARROW_UP + " +" : ARROW_DOWN + " ") + plain(delta);
            return delta == null && changed ? "changed" : "0";
        }

        /** OK (in), BAD (out), WARN (non-numeric change, not read), MUTED (no change). */
        Tone tone() {
            if (unknown) return Tone.WARN;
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
        boolean failed = before != null && before.unread() || after != null && after.unread();
        if (before != null && before.unread()) before = null;
        if (after != null && after.unread()) after = null; // a failed probe has no values: not "0 items"
        if (collection(observation)) {
            Integer was = before == null ? null : count(before, name), now = after == null ? null : count(after, name);
            BigDecimal delta = was == null || now == null ? null : BigDecimal.valueOf(now - was);
            return new Cell(items(was), items(now), delta, !Objects.equals(was, now),
                    failed || was == null && now == null);
        }
        WatchSnapshot.Value was = before == null ? null : before.values().get(name);
        WatchSnapshot.Value now = after == null ? null : after.values().get(name);
        BigDecimal delta = was != null && now != null && was.number() != null && now.number() != null
                ? now.number().subtract(was.number()) : null;
        return new Cell(was == null ? "—" : was.raw(), now == null ? "—" : now.raw(), delta,
                !Objects.equals(was == null ? null : was.raw(), now == null ? null : now.raw()),
                failed || was == null && now == null);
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

    // ── Run table (one run: accounts × observations) ──────────────────────────────────────────────

    /**
     * One run laid out for reading: a row per account, a column per observation.
     *
     * @param time         "HH:mm:ss"
     * @param request      e.g. "POST https://bank/api/transfer", or the run's source
     * @param sender       account that sent it, "" when none
     * @param params       request parameters, "name = value"
     * @param observations column names
     * @param accounts     row accounts (name, triggering)
     * @param cells        [account][observation]
     */
    record RunTable(String time, String request, String sender, List<String> params, List<String> observations,
                    List<Account> accounts, List<List<Cell>> cells) {
    }

    static RunTable runTable(WatchDefinition watch, WatchResultHistory.Entry entry) {
        List<Account> accounts = accounts(entry.result());
        List<List<Cell>> cells = new ArrayList<>();
        for (Account account : accounts) {
            List<Cell> row = new ArrayList<>();
            for (WatchObservation observation : watch.observations()) row.add(cell(observation, account.before(), account.after()));
            cells.add(row);
        }
        return new RunTable(WatchResultHistory.time(entry.receivedAtMillis()), request(entry), sender(entry.result()),
                params(entry.trigger()), watch.observations().stream().map(WatchObservation::name).toList(), accounts, cells);
    }

    // ── Ledger (one line per request) ─────────────────────────────────────────────────────────────

    /** One ledger column: an account's change of one observation. */
    record LedgerColumn(String account, String observation) {
        String title() {
            return account.isEmpty() ? "Δ " + observation : account + " Δ " + observation;
        }
    }

    /**
     * One request.
     *
     * @param entry   the run
     * @param time    "HH:mm:ss"
     * @param request e.g. "POST https://bank/api/transfer"
     * @param sender  account that sent it, "" when none
     * @param params  "name = value, …"
     * @param cells   one per column of the ledger, null when that run did not have the account
     */
    record LedgerRow(WatchResultHistory.Entry entry, String time, String request, String sender, String params, List<Cell> cells) {
    }

    record Ledger(List<LedgerColumn> columns, List<LedgerRow> rows) {
    }

    /**
     * Every run made around a live request, newest first, with each account's change per observation.
     *
     * @param hideUnchanged leave out columns that are unchanged (or missing) in every row
     */
    static Ledger ledger(WatchDefinition watch, List<WatchResultHistory.Entry> timeline, boolean hideUnchanged) {
        List<WatchResultHistory.Entry> requests = new ArrayList<>();
        for (int i = timeline.size() - 1; i >= 0; i--) {
            if (timeline.get(i).kind() == WatchResultHistory.Kind.PASSIVE) requests.add(timeline.get(i));
        }
        List<String> accountNames = new ArrayList<>();
        List<Map<String, Account>> byName = new ArrayList<>();
        for (WatchResultHistory.Entry entry : requests) {
            Map<String, Account> accounts = new LinkedHashMap<>();
            for (Account account : accounts(entry.result())) {
                accounts.put(account.name(), account);
                if (!accountNames.contains(account.name())) accountNames.add(account.name());
            }
            byName.add(accounts);
        }
        List<LedgerColumn> columns = new ArrayList<>();
        for (String account : accountNames) {
            for (WatchObservation observation : watch.observations()) columns.add(new LedgerColumn(account, observation.name()));
        }
        List<List<Cell>> grid = new ArrayList<>();
        for (Map<String, Account> accounts : byName) {
            List<Cell> row = new ArrayList<>();
            for (LedgerColumn column : columns) {
                Account account = accounts.get(column.account());
                WatchObservation observation = watch.observations().stream()
                        .filter(o -> o.name().equals(column.observation())).findFirst().orElseThrow();
                row.add(account == null ? null : cell(observation, account.before(), account.after()));
            }
            grid.add(row);
        }
        List<Integer> kept = new ArrayList<>();
        for (int c = 0; c < columns.size(); c++) {
            final int column = c;
            if (!hideUnchanged || grid.stream().anyMatch(row -> row.get(column) != null && !row.get(column).zero())) kept.add(c);
        }
        List<LedgerRow> rows = new ArrayList<>();
        for (int r = 0; r < requests.size(); r++) {
            WatchResultHistory.Entry entry = requests.get(r);
            List<Cell> cells = new ArrayList<>();
            for (int c : kept) cells.add(grid.get(r).get(c));
            rows.add(new LedgerRow(entry, WatchResultHistory.time(entry.receivedAtMillis()), request(entry),
                    sender(entry.result()), String.join(", ", params(entry.trigger())), cells));
        }
        return new Ledger(kept.stream().map(columns::get).toList(), rows);
    }

    /** Signed change for the ledger: "+0.0024", "-10", "0", "changed", "not read", "—" (account missing). */
    static String signed(Cell cell) {
        if (cell == null) return "—";
        if (cell.unknown()) return NOT_READ;
        if (cell.delta() != null) return (cell.delta().signum() > 0 ? "+" : "") + plain(cell.delta());
        return cell.changed() ? "changed" : "0";
    }

    /** The ledger as CSV (RFC 4180 quoting), columns as shown. */
    static String csv(Ledger ledger) {
        StringBuilder out = new StringBuilder();
        List<String> header = new ArrayList<>(List.of("Time", "Request", "From", "Parameters"));
        ledger.columns().forEach(c -> header.add(c.title()));
        appendCsv(out, header);
        for (LedgerRow row : ledger.rows()) {
            List<String> line = new ArrayList<>(List.of(row.time(), row.request(), row.sender(), row.params()));
            row.cells().forEach(cell -> line.add(signed(cell)));
            appendCsv(out, line);
        }
        return out.toString();
    }

    private static void appendCsv(StringBuilder out, List<String> fields) {
        for (int i = 0; i < fields.size(); i++) {
            String field = fields.get(i);
            if (i > 0) out.append(',');
            if (field.matches("(?s).*[\",\r\n].*")) out.append('"').append(field.replace("\"", "\"\"")).append('"');
            else out.append(field);
        }
        out.append("\r\n");
    }

    // ── Decimal alignment ─────────────────────────────────────────────────────────────────────────

    private static final Pattern DECIMAL = Pattern.compile("[+\\-−]?[0-9][0-9,  ]*(\\.[0-9]+)?");
    /** Same width as a digit in most fonts, so right-aligned numbers line up on the decimal point. */
    static final char FIGURE_SPACE = '\u2007';

    /**
     * Pads decimal numbers of one column on the right with figure spaces so that, right-aligned, their decimal
     * points line up ("100000.00", "25.0024" → "100000.00\u2007\u2007", "25.0024"). Non-numbers are left alone.
     */
    static List<String> alignDecimals(List<String> column) {
        int fraction = 0;
        for (String value : column) fraction = Math.max(fraction, fractionWidth(value));
        List<String> out = new ArrayList<>();
        for (String value : column) {
            int own = fractionWidth(value);
            if (own < 0 || fraction == 0) {
                out.add(value);
                continue;
            }
            int pad = own == 0 ? fraction + 1 : fraction - own; // + 1 for the missing point
            out.add(value + String.valueOf(FIGURE_SPACE).repeat(pad));
        }
        return out;
    }

    /** Digits after the point, 0 for an integer, -1 when not a plain decimal number. */
    private static int fractionWidth(String value) {
        if (value == null || !DECIMAL.matcher(value.strip()).matches()) return -1;
        int dot = value.indexOf('.');
        return dot < 0 ? 0 : value.strip().length() - value.strip().indexOf('.') - 1;
    }
}
