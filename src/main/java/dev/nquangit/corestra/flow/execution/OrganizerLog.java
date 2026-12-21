package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.OrganizerLogMode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Copies each request a Flowise or Manual Testing run sent, with its response, to Burp Organizer as
 * evidence that survives a Burp restart and is found by Burp Search. Montoya has no collection API,
 * so every item lands in Organizer's Inbox; the first Notes line carries a flow tag
 * ({@code [Corestra Flowise #7c2e91ab]}) that stays the same when the flow is renamed and differs
 * for a duplicate (new flow id), so filtering on it lists every run of one flow.
 *
 * <p>Only runs whose context carries {@link #AREA} are logged (user-started Flowise and Manual
 * Testing runs); auth, setup, session-rule and Auto Trigger runs are not. The request is the one
 * Corestra handed to Burp ({@code TransportOptions.recordSent}), before extensions loaded below
 * Corestra rewrite it.
 */
public final class OrganizerLog {
    /** Context metadata: the run's area ({@link #FLOWISE} or {@link #MANUAL}); runs without it are not logged. */
    public static final String AREA = "corestra.organizer.area";
    /** {@link #AREA} value of Flowise runs. */
    public static final String FLOWISE = "Flowise";
    /** {@link #AREA} value of Manual Testing runs. */
    public static final String MANUAL = "Manual";

    /** Where entries go: Burp Organizer in production, a fake in tests. */
    public interface Sink {
        /**
         * Sends one exchange; {@code omitResponseBody} asks to keep only the response start line and headers.
         * Called on the sending thread; must not throw for ordinary Burp failures.
         */
        void send(HttpRequest request, HttpResponse response, String notes, boolean omitResponseBody);
    }

    private record Scope(FlowDefinition flow, FlowStep step) { }

    private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();
    private static volatile Sink sink;
    private static volatile Supplier<Boolean> enabled = () -> true;

    private OrganizerLog() { }

    /** Installs the sink and the project switch (bootstrap); {@code null} sink turns logging off. */
    public static void install(Sink target, Supplier<Boolean> projectEnabled) {
        enabled = projectEnabled == null ? () -> true : projectEnabled;
        sink = target;
    }

    /** Removes the sink (extension unload, tests). */
    public static void reset() {
        install(null, null);
    }

    /**
     * Runs one step of {@code flow} with {@code step} as the current Organizer scope. A thread-local scope
     * keeps the step executor's signature; the executor sends on the calling thread.
     */
    public static <T> T during(FlowDefinition flow, FlowStep step, Supplier<T> run) {
        Scope previous = SCOPE.get();
        SCOPE.set(new Scope(flow, step));
        try { return run.get(); }
        finally { if (previous == null) SCOPE.remove(); else SCOPE.set(previous); }
    }

    /** Called by the step executor after a request was sent and answered. Never throws. */
    public static void sent(ExecutionContext context, HttpRequest request, HttpResponse response) {
        Sink target = sink;
        Scope scope = SCOPE.get();
        String area = context == null ? null : context.metadata().get(AREA);
        if (target == null || scope == null || area == null || request == null || response == null) return;
        CorestraLog.Area logArea = MANUAL.equals(area) ? CorestraLog.Area.MANUAL_TESTING : CorestraLog.Area.FLOWISE;
        try {
            if (!Boolean.TRUE.equals(enabled.get())) return;
            OrganizerLogMode mode = OrganizerLogMode.effective(scope.flow(), scope.step());
            if (mode == OrganizerLogMode.OFF) {
                CorestraLog.debug(logArea, scope.step().name(), "Not copied to Organizer: the step's Organizer log is Off", () -> "");
                return;
            }
            boolean omit = mode == OrganizerLogMode.NO_RESPONSE_BODY;
            target.send(request, response, notes(area, scope.flow(), scope.step(), context.runId(),
                    omit ? omittedBody(response) : null), omit);
        } catch (RuntimeException failure) {
            CorestraLog.warn(logArea, scope.step().name(), "Could not copy the request to Burp Organizer",
                    CorestraLog.describe(failure));
        }
    }

    /**
     * Copies one exchange the user chose (Access evidence "Add to Organizer"): always sent, whatever the project switch,
     * because the user asked for it.
     *
     * @return false when no sink is installed (extension unloading)
     */
    public static boolean copy(HttpRequest request, HttpResponse response, String notes) {
        Sink target = sink;
        if (target == null) return false;
        target.send(Objects.requireNonNull(request, "request"), response, notes, false);
        return true;
    }

    /** Organizer Notes: the flow tag line, then the omitted-body note when there is one. */
    static String notes(String area, FlowDefinition flow, FlowStep step, String runId, String omitted) {
        String line = "[Corestra " + area + " #" + flowKey(area, flow.id()) + "] " + flow.name()
                + " · " + step.name() + " · run " + shortRun(runId);
        return omitted == null ? line : line + "\n" + omitted;
    }

    /**
     * The flow tag: 8 hex digits of SHA-256("corestra:" + area + ":" + flowId). It depends only on the
     * flow id, so a rename keeps it, a duplicate gets another, and Flowise and Manual never share one.
     */
    public static String flowKey(String area, String flowId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(("corestra:" + area.toLowerCase(Locale.ROOT)
                    + ":" + Objects.requireNonNull(flowId, "flowId")).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String shortRun(String runId) {
        String compact = runId == null ? "" : runId.replace("-", "");
        return compact.length() <= 8 ? compact : compact.substring(0, 8);
    }

    static String omittedBody(HttpResponse response) {
        int length = response.body() == null ? 0 : response.body().length();
        String type = response.headerValue("Content-Type");
        type = type == null || type.isBlank() ? "" : " " + type.split(";", 2)[0].strip();
        return "[response body omitted: " + size(length) + type + "]";
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }
}
