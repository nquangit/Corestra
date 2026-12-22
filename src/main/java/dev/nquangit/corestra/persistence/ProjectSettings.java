package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;
import java.util.List;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.http.transform.TransformGroup;
import dev.nquangit.corestra.http.retry.LegacyGlobalRetryPolicy;
import dev.nquangit.corestra.http.retry.RetryConfig;
import dev.nquangit.corestra.session.SessionSelectionConfig;
import dev.nquangit.corestra.shadow.ShadowConfig;

/**
 * Immutable project-scoped settings for Corestra runtime behavior.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class ProjectSettings {
    /**
     * Default Burp Proxy listener host used by Proxy Pipeline mode.
     */
    public static final String DEFAULT_PROXY_HOST = "127.0.0.1";

    /**
     * Default Burp Proxy listener port used by Proxy Pipeline mode.
     */
    public static final int DEFAULT_PROXY_PORT = 8080;

    private final HttpSendMode sendMode;
    private final String proxyHost;
    private final int proxyPort;
    private final SessionSelectionConfig sessionSelection;
    private final RetryConfig retry;
    private final List<TransformGroup> transformGroups;
    private final List<FlowGroup> flowGroups;
    /** Manual Testing flow groups (same shape as {@link #flowGroups}). */
    private final List<FlowGroup> manualFlowGroups;
    /** Whether Flowise and Manual Testing runs copy their sent requests to Burp Organizer (absent = on). */
    private final boolean organizerLog;
    /** Whether Session Handler acts on live Burp traffic: injection, live extraction, re-login/resend and Burp session
     *  rules (absent = on). Off pauses all of it; Flowise, Manual Testing and Access sends are not affected. */
    private final boolean liveSessions;
    /** Per-host request limits for Access runs, races and Manual Testing sends (absent = none). */
    private final dev.nquangit.corestra.http.ThrottleLimits throttle;
    /** Shadow replay settings (absent = {@link ShadowConfig#defaults()}, off). */
    private final ShadowConfig shadow;
    /** Which live traffic gets {@code {{profile.*}}} filled (absent = Repeater and Intruder, not Proxy). */
    private final ProfileVariableConfig profileVariables;

    /**
     * Creates project settings.
     *
     * @param sendMode transport route; defaults to {@link HttpSendMode#STANDARD} when absent
     * @param proxyHost proxy listener host; defaults to {@value #DEFAULT_PROXY_HOST} when blank
     * @param proxyPort proxy listener port; must be in {@code 1..65535}
     * @param sessionSelection live-request session choice; disabled when absent
     * @param retry live-traffic retry profiles; {@link RetryConfig#defaults()} (disabled) when absent
     */
    public ProjectSettings(HttpSendMode sendMode, String proxyHost, int proxyPort,
                           SessionSelectionConfig sessionSelection, RetryConfig retry) {
        this(sendMode, proxyHost, proxyPort, sessionSelection, retry, List.of(), List.of(), List.of(), true, true, null, null, null, null);
    }

    /**
     * JSON creator. Projects saved with the first Global Retry format store a flat
     * {@code globalRetry} policy; it is migrated into a single profile when {@code retry} is absent.
     */
    @JsonCreator
    static ProjectSettings fromJson(
            @JsonProperty("sendMode") String sendMode,
            @JsonProperty("proxyHost") String proxyHost,
            @JsonProperty("proxyPort") int proxyPort,
            @JsonProperty("sessionSelection") SessionSelectionConfig sessionSelection,
            @JsonProperty("retry") RetryConfig retry,
            @JsonProperty("transformGroups") List<TransformGroup> transformGroups,
            @JsonProperty("flowGroups") List<FlowGroup> flowGroups,
            @JsonProperty("manualFlowGroups") List<FlowGroup> manualFlowGroups,
            @JsonProperty("organizerLog") Boolean organizerLog,
            @JsonProperty("liveSessions") Boolean liveSessions,
            @JsonProperty("throttle") dev.nquangit.corestra.http.ThrottleLimits throttle,
            @JsonProperty("globalRetry") LegacyGlobalRetryPolicy legacyRetry,
            @JsonProperty("shadow") ShadowConfig shadow,
            @JsonProperty("profileVariables") ProfileVariableConfig profileVariables) {
        return new ProjectSettings(sendModeOf(sendMode), proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups,
                manualFlowGroups, organizerLog == null || organizerLog, liveSessions == null || liveSessions, throttle, legacyRetry, shadow, profileVariables);
    }

    /** The project's default route; one saved by a newer Corestra reads as Standard (a step override never does). */
    private static HttpSendMode sendModeOf(String name) {
        if (name == null) return null;
        try {
            return HttpSendMode.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            dev.nquangit.corestra.diagnostics.CorestraLog.warn(dev.nquangit.corestra.diagnostics.CorestraLog.Area.STORAGE,
                    "Project settings", "Read unknown send mode '" + name + "' as Standard (saved by a newer Corestra?)", "");
            return HttpSendMode.STANDARD;
        }
    }

    private ProjectSettings(HttpSendMode sendMode, String proxyHost, int proxyPort,
                            SessionSelectionConfig sessionSelection, RetryConfig retry,
                            List<TransformGroup> transformGroups,
                            List<FlowGroup> flowGroups,
                            List<FlowGroup> manualFlowGroups,
                            boolean organizerLog,
                            boolean liveSessions,
                            dev.nquangit.corestra.http.ThrottleLimits throttle,
                            LegacyGlobalRetryPolicy legacyRetry,
                            ShadowConfig shadow,
                            ProfileVariableConfig profileVariables) {
        this.profileVariables = profileVariables == null ? ProfileVariableConfig.defaults() : profileVariables;
        this.organizerLog = organizerLog;
        this.liveSessions = liveSessions;
        this.throttle = throttle == null ? dev.nquangit.corestra.http.ThrottleLimits.NONE : throttle;
        this.shadow = shadow == null ? ShadowConfig.defaults() : shadow;
        this.sendMode = sendMode == null ? HttpSendMode.STANDARD : sendMode;
        this.proxyHost = normalizeHost(proxyHost);
        this.proxyPort = normalizePort(proxyPort);
        this.sessionSelection = Objects.requireNonNullElseGet(sessionSelection, SessionSelectionConfig::disabled);
        this.retry = retry != null ? retry : legacyRetry != null ? legacyRetry.toConfig() : RetryConfig.defaults();
        this.transformGroups = transformGroups == null ? List.of() : List.copyOf(transformGroups);
        this.flowGroups = flowGroups == null ? List.of() : List.copyOf(flowGroups);
        this.manualFlowGroups = manualFlowGroups == null ? List.of() : List.copyOf(manualFlowGroups);
    }

    /** Creates settings compatible with projects saved before the global retry policy existed. */
    public ProjectSettings(HttpSendMode sendMode, String proxyHost, int proxyPort,
                           SessionSelectionConfig sessionSelection) {
        this(sendMode, proxyHost, proxyPort, sessionSelection, (RetryConfig) null);
    }

    /** Creates settings compatible with projects without interactive session selection. */
    public ProjectSettings(HttpSendMode sendMode, String proxyHost, int proxyPort) {
        this(sendMode, proxyHost, proxyPort, null);
    }

    /** Returns live-request session choice settings. */
    public SessionSelectionConfig sessionSelection() { return sessionSelection; }

    /** Returns a copy with updated interactive selection conditions. */
    public ProjectSettings withSessionSelection(SessionSelectionConfig config) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, config, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns the project-wide live-traffic retry profiles. */
    public RetryConfig retry() { return retry; }

    /** Returns a copy with updated live-traffic retry profiles. */
    public ProjectSettings withRetry(RetryConfig config) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, config, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns project-scoped reusable transform groups. */
    public List<TransformGroup> transformGroups() { return transformGroups; }

    /** Returns a copy with replacement project-scoped transform groups. */
    public ProjectSettings withTransformGroups(List<TransformGroup> groups) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, groups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns the Flowise flow groups. */
    public List<FlowGroup> flowGroups() { return flowGroups; }

    /** Returns a copy with replacement Flowise flow groups. */
    public ProjectSettings withFlowGroups(List<FlowGroup> groups) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, groups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns the Manual Testing flow groups. */
    public List<FlowGroup> manualFlowGroups() { return manualFlowGroups; }

    /** Returns a copy with replacement Manual Testing flow groups. */
    public ProjectSettings withManualFlowGroups(List<FlowGroup> groups) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, groups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns whether Flowise and Manual Testing runs copy their sent requests to Burp Organizer. */
    public boolean organizerLog() { return organizerLog; }

    /** Returns a copy with Organizer evidence logging switched on or off. */
    public ProjectSettings withOrganizerLog(boolean enabled) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, enabled, liveSessions, throttle, null, shadow, profileVariables);
    }

    /** Returns whether Session Handler acts on live Burp traffic (false = paused). */
    public boolean liveSessions() { return liveSessions; }

    /** Returns a copy with live session handling resumed ({@code true}) or paused. */
    public ProjectSettings withLiveSessions(boolean enabled) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, enabled, throttle, null, shadow, profileVariables);
    }

    /** Returns the per-host request limits of Access runs, races and Manual Testing sends. */
    public dev.nquangit.corestra.http.ThrottleLimits throttle() { return throttle; }

    /** Returns a copy with these per-host request limits (null = none). */
    public ProjectSettings withThrottle(dev.nquangit.corestra.http.ThrottleLimits limits) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, limits, null, shadow, profileVariables);
    }

    /** Returns the Shadow replay settings. */
    public ShadowConfig shadow() { return shadow; }

    /** Returns a copy with replacement Shadow replay settings. */
    public ProjectSettings withShadow(ShadowConfig config) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, config, profileVariables);
    }

    /** Returns which live traffic gets {@code {{profile.*}}} placeholders filled. */
    public ProfileVariableConfig profileVariables() { return profileVariables; }

    /** Returns a copy with replacement profile variable settings. */
    public ProjectSettings withProfileVariables(ProfileVariableConfig config) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, config);
    }

    /**
     * Returns default project settings.
     *
     * @return default settings
     */
    public static ProjectSettings defaults() {
        return new ProjectSettings(HttpSendMode.STANDARD, DEFAULT_PROXY_HOST, DEFAULT_PROXY_PORT);
    }

    /**
     * Returns the selected HTTP send mode.
     *
     * @return send mode
     */
    public HttpSendMode sendMode() {
        return sendMode;
    }

    /**
     * Returns the proxy listener host used by Proxy Pipeline mode.
     *
     * @return proxy host
     */
    public String proxyHost() {
        return proxyHost;
    }

    /**
     * Returns the proxy listener port used by Proxy Pipeline mode.
     *
     * @return proxy port
     */
    public int proxyPort() {
        return proxyPort;
    }

    /**
     * Returns a copy with a new send mode.
     *
     * @param sendMode send mode
     * @return updated settings
     */
    public ProjectSettings withSendMode(HttpSendMode sendMode) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /**
     * Returns a copy with a new proxy host.
     *
     * @param proxyHost proxy host
     * @return updated settings
     */
    public ProjectSettings withProxyHost(String proxyHost) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    /**
     * Returns a copy with a new proxy port.
     *
     * @param proxyPort proxy port
     * @return updated settings
     */
    public ProjectSettings withProxyPort(int proxyPort) {
        return new ProjectSettings(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, null, shadow, profileVariables);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ProjectSettings that)) {
            return false;
        }
        return proxyPort == that.proxyPort
                && sendMode == that.sendMode
                && Objects.equals(proxyHost, that.proxyHost)
                && Objects.equals(sessionSelection, that.sessionSelection)
                && Objects.equals(retry, that.retry)
                && Objects.equals(transformGroups, that.transformGroups)
                && Objects.equals(flowGroups, that.flowGroups)
                && Objects.equals(manualFlowGroups, that.manualFlowGroups)
                && organizerLog == that.organizerLog
                && liveSessions == that.liveSessions
                && Objects.equals(throttle, that.throttle)
                && Objects.equals(shadow, that.shadow)
                && Objects.equals(profileVariables, that.profileVariables);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sendMode, proxyHost, proxyPort, sessionSelection, retry, transformGroups, flowGroups, manualFlowGroups, organizerLog, liveSessions, throttle, shadow, profileVariables);
    }

    @Override
    public String toString() {
        return "ProjectSettings{sendMode=" + sendMode
                + ", proxyHost='" + proxyHost + "', proxyPort=" + proxyPort + '}';
    }

    private static String normalizeHost(String host) {
        if (host == null || host.isBlank()) {
            return DEFAULT_PROXY_HOST;
        }
        return host.strip();
    }

    private static int normalizePort(int port) {
        if (port == 0) {
            return DEFAULT_PROXY_PORT;
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("proxyPort must be in range 1..65535");
        }
        return port;
    }
}
