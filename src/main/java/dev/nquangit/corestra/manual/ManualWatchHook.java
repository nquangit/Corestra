package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.integration.HttpMessageSnapshots;
import dev.nquangit.corestra.integration.RequestLogText;
import dev.nquangit.corestra.integration.watch.RepeaterWatchHttpHandler;
import dev.nquangit.corestra.integration.watch.WatchScopeMatcher;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchEngine;
import dev.nquangit.corestra.watch.WatchProbeContexts;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Runs Watch BEFORE/AFTER probes around manual sends (runtime toggle, off by default).
 *
 * <p>For the final request of a manual send (after session injection) the first enabled, configured
 * Watch whose scope matches is captured BEFORE, the request is sent, then AFTER is captured and
 * evaluated. Probes go through the {@link WatchEngine}'s probe client, which sends them as
 * Corestra-origin traffic. Watch problems become result notes and never block or fail the manual
 * request. Results reach listeners with the run id and the lane key from the lane resolver.</p>
 *
 * <p>"Probe as" an owner lane: the probe inherits headers from the most recent request that lane sent
 * to the same origin (remembered here at runtime only, never persisted).</p>
 */
public final class ManualWatchHook {
    /**
     * One delivered result.
     *
     * @param request   the manual request as sent (after session injection); null when unknown
     * @param variables request variables extracted from it
     */
    public record Result(String runId, String laneKey, WatchResult result, HttpRequest request, Map<String, String> variables) {
        public Result {
            variables = variables == null ? Map.of() : Map.copyOf(variables);
        }

        /** A result without its request. */
        public Result(String runId, String laneKey, WatchResult result) {
            this(runId, laneKey, result, null, Map.of());
        }
    }

    static final int MAX_REMEMBERED = 256;

    private final Supplier<List<WatchDefinition>> definitions;
    private final WatchEngine engine;
    private final ExtractionService extraction;
    private final List<Consumer<Result>> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> settingsListeners = new CopyOnWriteArrayList<>();
    private final Map<String, List<String>> lastHeaders = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) { return size() > MAX_REMEMBERED; }
    };
    private volatile boolean enabled;
    private volatile Function<String, String> laneResolver = Function.identity();
    private volatile String probeAs = "";
    private volatile WatchProbeContexts probeContexts;
    private volatile dev.nquangit.corestra.watch.WatchTriggering triggering;
    private volatile Function<String, String> accountResolver = runId -> null;
    /** One watched send at a time: a parallel lane's send between BEFORE and AFTER would land in this delta. */
    private final java.util.concurrent.locks.ReentrantLock watchedSends = new java.util.concurrent.locks.ReentrantLock(true);

    /** Creates a disabled hook over the Watch repository contents and engine. */
    public ManualWatchHook(Supplier<List<WatchDefinition>> definitions, WatchEngine engine, ExtractionService extraction) {
        this.definitions = Objects.requireNonNull(definitions); this.engine = Objects.requireNonNull(engine);
        this.extraction = Objects.requireNonNull(extraction);
    }

    /** Turns Watch on manual sends on or off (runtime only). */
    public void setEnabled(boolean value) { if (enabled != value) { enabled = value; settingsChanged(); } }
    /** Returns whether Watch runs on manual sends. */
    public boolean isEnabled() { return enabled; }
    /** Maps a manual run id to its lane key; null restores the default (the run id itself). */
    public void setLaneResolver(Function<String, String> resolver) { laneResolver = resolver == null ? Function.identity() : resolver; }
    /** Probes as this owner lane key; null/blank = each lane probes as itself. */
    public void setProbeAs(String ownerLaneKey) {
        String value = ownerLaneKey == null ? "" : ownerLaneKey.strip();
        if (!value.equals(probeAs)) { probeAs = value; settingsChanged(); }
    }
    /** Called (on the caller's thread) after "Run Watch on manual sends" or "Probe as" changes, so every view stays in sync. */
    public void addSettingsListener(Runnable listener) { settingsListeners.add(Objects.requireNonNull(listener)); }
    private void settingsChanged() {
        for (Runnable listener : settingsListeners) {
            try { listener.run(); } catch (RuntimeException ignored) { /* a view must not break the toggle */ }
        }
    }
    /** Returns the owner lane key, or "" when each lane probes as itself. */
    public String probeAs() { return probeAs; }
    /** Remembers each matched send's variables and probe header lines here (for "Test probe"); null = off. */
    public void setProbeContexts(WatchProbeContexts contexts) { probeContexts = contexts; }
    /** Detects the account that sent a manual request (multi-account watches); null = never detected. */
    public void setTriggering(dev.nquangit.corestra.watch.WatchTriggering detector) { triggering = detector; }
    /** Maps a manual run id to the Auth Profile id of its lane (the triggering account); null = unknown. */
    public void setAccountResolver(Function<String, String> resolver) { accountResolver = resolver == null ? runId -> null : resolver; }
    /** Adds a result listener (called on the sending thread). */
    public void addListener(Consumer<Result> listener) { listeners.add(Objects.requireNonNull(listener)); }
    /** Removes a result listener. */
    public void removeListener(Consumer<Result> listener) { listeners.remove(listener); }

    /** Returns lane keys that have sent at least one manual request, oldest first. */
    public Set<String> knownLanes() {
        Set<String> lanes = new LinkedHashSet<>();
        synchronized (lastHeaders) { for (String key : lastHeaders.keySet()) lanes.add(key.substring(0, key.indexOf('\n'))); }
        return lanes;
    }

    /** Header lines of the last request {@code laneKey} sent to {@code origin} ({@code https://host:443}), or empty. */
    public List<String> lastHeaders(String laneKey, String origin) {
        synchronized (lastHeaders) {
            return lastHeaders.getOrDefault(laneKey + "\n" + origin.toLowerCase(Locale.ROOT), List.of());
        }
    }

    /** Forgets remembered lane headers. */
    public void clear() { synchronized (lastHeaders) { lastHeaders.clear(); } }

    /**
     * Sends {@code request} through {@code send}, wrapped in Watch BEFORE/AFTER when enabled and in scope.
     * Exceptions from {@code send} propagate unchanged; Watch problems never do.
     */
    public HttpResponse around(String runId, HttpRequest request, Supplier<HttpResponse> send) {
        String lane = lane(runId);
        String origin = origin(request);
        List<String> lines = headerLines(request);
        WatchDefinition definition = enabled ? matched(request) : null;
        if (definition == null) {
            remember(lane, origin, lines);
            return send.get();
        }
        try { watchedSends.lockInterruptibly(); }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new dev.nquangit.corestra.session.SessionBindingException("Manual run cancelled");
        }
        try {
            Pending pending = prepare(runId, definition, lane, origin, request, lines);
            remember(lane, origin, lines);
            HttpResponse response = send.get();
            finish(runId, lane, pending, request);
            return response;
        } finally {
            watchedSends.unlock();
        }
    }

    private void remember(String lane, String origin, List<String> lines) {
        if (!lines.isEmpty()) synchronized (lastHeaders) { lastHeaders.put(lane + "\n" + origin, lines); }
    }

    private WatchDefinition matched(HttpRequest request) {
        try { return match(request); }
        catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.WATCH, "", "Watch skipped on a manual send: watch lookup failed",
                    CorestraLog.describe(failure));
            return null;
        }
    }

    /** The lane's Auth Profile when the watch probes it, else the account detected from the request. */
    private String account(String runId, WatchDefinition definition, List<String> ownLines) {
        if (definition.actors().isEmpty()) return null;
        String own;
        try { own = accountResolver.apply(runId); } catch (RuntimeException unavailable) { own = null; }
        if (own != null && definition.actors().contains(own)) return own;
        dev.nquangit.corestra.watch.WatchTriggering detector = triggering;
        return detector == null ? null : detector.account(definition, ownLines, -1);
    }

    private Pending prepare(String runId, WatchDefinition definition, String lane, String origin, HttpRequest request, List<String> ownLines) {
        List<String> notes = new ArrayList<>();
        Map<String, String> variables = Map.of();
        List<String> inherited = List.of();
        WatchSnapshot before;
        try {
            variables = variables(definition, request, notes);
            List<String> lines = probeLines(lane, origin, ownLines, notes);
            inherited = WatchProbeContexts.inherited(definition, lines);
            WatchProbeContexts contexts = probeContexts;
            if (contexts != null) contexts.remember(definition.id(), variables, lines, "Manual Testing");
            String account = account(runId, definition, ownLines);
            before = engine.capture(definition, variables, inherited, account);
            if (before == null) before = WatchSnapshot.failed(System.currentTimeMillis(), 0, "BEFORE capture returned nothing");
        } catch (RuntimeException failure) {
            notes.add("BEFORE failed: " + describe(failure));
            before = WatchSnapshot.failed(System.currentTimeMillis(), 0, "BEFORE failed: " + describe(failure));
        }
        RepeaterWatchHttpHandler.logBefore(definition.name(), before, RequestLogText.of(request));
        return new Pending(definition, variables, inherited, before, notes);
    }

    private void finish(String runId, String lane, Pending pending, HttpRequest sent) {
        String request = RequestLogText.of(sent);
        WatchResult result;
        try {
            result = engine.complete(pending.definition, pending.variables, pending.inherited, pending.before, pending.notes);
            if (result == null) throw new IllegalStateException("AFTER produced no result");
        } catch (RuntimeException failure) {
            List<String> notes = new ArrayList<>(pending.notes); notes.add("AFTER failed: " + describe(failure));
            result = new WatchResult(pending.definition.id(), pending.definition.name(), WatchResult.Status.ERROR, List.of(), false, 0,
                    pending.before, WatchSnapshot.failed(System.currentTimeMillis(), 0, "AFTER failed"), notes);
        }
        RepeaterWatchHttpHandler.logResult(result, request);
        Result delivered = new Result(runId, lane, result, sent, pending.variables);
        for (Consumer<Result> listener : listeners) {
            try { listener.accept(delivered); } catch (RuntimeException ignored) { /* listeners must not fail the manual send */ }
        }
    }

    private WatchDefinition match(HttpRequest request) {
        List<WatchDefinition> all = definitions.get();
        if (all == null) return null;
        String host = request.httpService() == null ? "" : request.httpService().host();
        String path = request.path() == null ? "" : request.path();
        for (WatchDefinition definition : all) {
            if (definition == null || !definition.enabled() || !definition.probe().configured()) continue;
            try { if (WatchScopeMatcher.matches(definition.scope(), request.method(), host, path)) return definition; }
            catch (RuntimeException invalidPattern) {
                // Same as Repeater Watch: skip a watch with an invalid scope.
                CorestraLog.warn(CorestraLog.Area.WATCH, definition.name(), "Watch skipped: invalid scope pattern",
                        CorestraLog.describe(invalidPattern));
            }
        }
        return null;
    }

    private Map<String, String> variables(WatchDefinition definition, HttpRequest request, List<String> notes) {
        Map<String, String> variables = new LinkedHashMap<>();
        List<ExtractRule> rules = definition.requestVariables().stream()
                .filter(rule -> rule != null && rule.enabled() && rule.sourceSide() == ExtractRule.SourceSide.REQUEST).toList();
        if (rules.isEmpty()) return variables;
        HttpMessageSnapshot snapshot = HttpMessageSnapshots.request(request, rules);
        for (ExtractRule rule : rules) {
            ExtractionResult result = extraction.extract(rule, snapshot, null);
            if (result.isSuccess()) variables.put(result.targetVariable(), result.value());
            else notes.add("request variable '" + rule.targetVariableName() + "' not extracted: " + result.failureReason());
        }
        return variables;
    }

    private List<String> probeLines(String lane, String origin, List<String> own, List<String> notes) {
        String owner = probeAs;
        if (owner.isEmpty() || owner.equals(lane)) return own;
        List<String> ownerLines;
        synchronized (lastHeaders) { ownerLines = lastHeaders.get(owner + "\n" + origin); }
        if (ownerLines == null) {
            notes.add("probe as owner lane '" + owner + "': that lane has not sent a request to " + origin + " yet; probed as this lane");
            return own;
        }
        notes.add("probed with the headers of owner lane '" + owner + "' (its last request to " + origin + ")");
        return ownerLines;
    }

    private String lane(String runId) {
        try { String key = laneResolver.apply(runId); return key == null || key.isBlank() ? runId : key; }
        catch (RuntimeException failure) { return runId; }
    }

    private static String origin(HttpRequest request) {
        var service = request.httpService();
        if (service == null) return "";
        return (service.secure() ? "https" : "http") + "://" + service.host().toLowerCase(Locale.ROOT) + ":" + service.port();
    }

    private static List<String> headerLines(HttpRequest request) {
        try {
            List<String> lines = new ArrayList<>();
            for (HttpHeader header : request.headers()) lines.add(header.name() + ": " + header.value());
            return List.copyOf(lines);
        } catch (RuntimeException failure) { return List.of(); }
    }

    private static String describe(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    private record Pending(WatchDefinition definition, Map<String, String> variables, List<String> inherited,
                           WatchSnapshot before, List<String> notes) { }
}
