package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.persistence.ProjectSettings;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Routes Corestra HTTP sends to either the standard Montoya transport or the proxy pipeline.
 */
public final class RoutingHttpClient implements HttpClient {
    private final Supplier<ProjectSettings> settingsSupplier;
    private final HttpClient standardClient;
    private final HttpClient proxyPipelineClient;

    /**
     * Creates a routing HTTP client.
     *
     * @param settingsSupplier supplies the current project settings
     * @param standardClient standard Montoya-backed client
     * @param proxyPipelineClient proxy-pipeline client
     */
    public RoutingHttpClient(
            Supplier<ProjectSettings> settingsSupplier,
            HttpClient standardClient,
            HttpClient proxyPipelineClient) {
        this.settingsSupplier = Objects.requireNonNull(settingsSupplier, "settingsSupplier");
        this.standardClient = Objects.requireNonNull(standardClient, "standardClient");
        this.proxyPipelineClient = Objects.requireNonNull(proxyPipelineClient, "proxyPipelineClient");
    }

    /**
     * Sends the request using the route selected by current project settings.
     *
     * @param request the request to send
     * @return the response received
     */
    @Override
    public HttpResponse send(HttpRequest request) {
        return send(request, null);
    }

    /** Sends using the request override when present, otherwise current Project settings. */
    @Override
    public HttpResponse send(HttpRequest request, HttpSendMode sendModeOverride) {
        // Corestra's actor marker only selects a session; it must never reach the target.
        if (request != null && request.hasHeader(dev.nquangit.corestra.session.SessionManager.ACTOR_HEADER)) {
            request = request.withRemovedHeader(dev.nquangit.corestra.session.SessionManager.ACTOR_HEADER);
        }
        HttpSendMode mode = sendModeOverride != null ? sendModeOverride
                : Objects.requireNonNullElse(settingsSupplier.get(), ProjectSettings.defaults()).sendMode();
        if (CorestraLog.isEnabled(CorestraLog.Level.DEBUG)) {
            CorestraLog.debug(CorestraLog.Area.EXTENSION, "Send mode", "Sending " + RequestLogText.of(request) + " via "
                    + mode + (sendModeOverride != null ? " (step override)" : ""), null);
        }
        if (mode == HttpSendMode.PROXY_PIPELINE) {
            return proxyPipelineClient.send(request);
        }
        return standardClient.send(request);
    }
}
