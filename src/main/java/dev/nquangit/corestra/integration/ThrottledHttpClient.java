package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.execution.ExecutionFailureType;
import dev.nquangit.corestra.http.HostThrottle;
import dev.nquangit.corestra.persistence.HttpSendMode;

import java.util.Objects;

/**
 * Sends through {@link HostThrottle}: waits for a per-host slot (and, unless {@code delay} is off, the minimum gap
 * between request starts), then forwards to the transport. Sits below the session/actor layers, so the request it
 * sees is the final one.
 */
public final class ThrottledHttpClient implements HttpClient {
    private final HttpClient delegate;
    private final HostThrottle throttle;
    private final boolean delay;

    /**
     * @param delegate transport
     * @param throttle shared per-host limiter
     * @param delay false for race workers (concurrency limit only)
     */
    public ThrottledHttpClient(HttpClient delegate, HostThrottle throttle, boolean delay) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.throttle = Objects.requireNonNull(throttle, "throttle");
        this.delay = delay;
    }

    @Override
    public HttpResponse send(HttpRequest request) {
        try (HostThrottle.Permit ignored = acquire(request)) {
            return delegate.send(request);
        }
    }

    @Override
    public HttpResponse send(HttpRequest request, HttpSendMode sendModeOverride) {
        try (HostThrottle.Permit ignored = acquire(request)) {
            return delegate.send(request, sendModeOverride);
        }
    }

    private HostThrottle.Permit acquire(HttpRequest request) {
        try {
            return throttle.acquire(host(request), delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new HttpTransportException(ExecutionFailureType.CANCELLED,
                    "Stopped while waiting for the request throttle", interrupted);
        }
    }

    private static String host(HttpRequest request) {
        try {
            return request.httpService() == null ? "" : request.httpService().host();
        } catch (RuntimeException unavailable) {
            return "";
        }
    }
}
