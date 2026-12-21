package dev.nquangit.corestra.shadow;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.HttpHandler;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.handler.HttpResponseReceived;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.handler.ResponseReceivedAction;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.integration.HttpClient;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Live handler of Shadow replay, registered after every other Corestra handler: it only reads the final exchange and
 * queues it, never changes or delays live traffic. Request side: notes the message of a chosen tool (not Corestra's
 * own sends). Response side: decides ({@link ShadowDecider}), dedupes and hands it to the {@link ShadowEngine}.
 */
public final class ShadowHttpHandler implements HttpHandler {
    private static final int MAX_NOTED = 4_096;
    private final Supplier<ShadowConfig> config;
    private final Predicate<String> inBurpScope;
    private final CorestraTrafficOrigin origin;
    private final ShadowEngine engine;
    private final ShadowDecider.Deduper deduper;
    private final Clock clock;
    private final Set<Integer> noted = new LinkedHashSet<>();

    public ShadowHttpHandler(Supplier<ShadowConfig> config, Predicate<String> inBurpScope, CorestraTrafficOrigin origin,
                             ShadowEngine engine, ShadowDecider.Deduper deduper, Clock clock) {
        this.config = Objects.requireNonNull(config);
        this.inBurpScope = Objects.requireNonNull(inBurpScope);
        this.origin = origin;
        this.engine = Objects.requireNonNull(engine);
        this.deduper = Objects.requireNonNull(deduper);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent request) {
        try {
            if ((origin == null || !origin.owns(request))
                    && ShadowDecider.takesTool(config.get(), request.toolSource().toolType().name())) {
                synchronized (noted) {
                    noted.add(request.messageId());
                    if (noted.size() > MAX_NOTED) noted.remove(noted.iterator().next());
                }
            }
        } catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.SHADOW, "Live traffic", "Could not read a live request", CorestraLog.describe(failure));
        }
        return RequestToBeSentAction.continueWith(request);
    }

    @Override
    public ResponseReceivedAction handleHttpResponseReceived(HttpResponseReceived response) {
        try {
            boolean taken;
            synchronized (noted) { taken = noted.remove(response.messageId()); }
            if (taken) take(response);
        } catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.SHADOW, "Live traffic", "Could not queue a live request", CorestraLog.describe(failure));
        }
        return ResponseReceivedAction.continueWith(response);
    }

    private void take(HttpResponseReceived response) {
        ShadowConfig current = config.get();
        HttpRequest request = response.initiatingRequest();
        HttpService service = request.httpService();
        ShadowDecider.Traffic traffic = new ShadowDecider.Traffic(response.toolSource().toolType().name(), request.method(),
                service.host(), request.path(), response.headerValue("Content-Type"));
        String url = request.url();
        String skip = ShadowDecider.skipReason(current, traffic, inBurpScope, url);
        if (skip != null) {
            CorestraLog.debug(CorestraLog.Area.SHADOW, "Live traffic", "Not replayed: " + skip, () -> url);
            return;
        }
        String key = ShadowDecider.dedupeKey(traffic.method(), traffic.host(), traffic.path(), request.body().getBytes());
        if (!deduper.first(key, clock.millis(), current.dedupeSeconds() * 1000L)) {
            CorestraLog.debug(CorestraLog.Area.SHADOW, "Live traffic", "Not replayed: same request within "
                    + current.dedupeSeconds() + " s", () -> url);
            return;
        }
        engine.submit(ShadowRequest.parse(service.secure(), service.host(), service.port(), request.toByteArray().getBytes()),
                response.toByteArray().getBytes());
    }

    /**
     * Sends through {@code client} (the actor-isolated transport over a Corestra-marked Montoya sender: no Session
     * Handler, Auto Trigger or Shadow pass) and returns the raw response.
     */
    public static ShadowEngine.Sender sender(HttpClient client) {
        return request -> {
            HttpResponse response = client.send(HttpRequest.httpRequest(
                    HttpService.httpService(request.host(), request.port(), request.secure()), ByteArray.byteArray(request.raw())));
            return response == null ? null : response.toByteArray().getBytes();
        };
    }
}
