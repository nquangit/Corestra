package dev.nquangit.corestra.access.race;

import burp.api.montoya.http.Http;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.SessionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Sends a race iteration with Burp's parallel send, {@code http().sendRequests(list)}: the single-packet
 * attack on HTTP/2 (Burp 2023.9.1+). Requests are marked as Corestra traffic exactly like the standard
 * transport, so the Session Handler and Auto Trigger leave the tested actor's requests alone.
 */
public final class MontoyaRaceBatchSender implements RaceBatchSender {
    private final Supplier<Http> http;
    private final CorestraTrafficOrigin origin;
    private final Supplier<HttpSendMode> sendMode;

    /**
     * @param http Burp's HTTP API
     * @param origin Corestra traffic marker, or null when not registered (tests)
     * @param sendMode current project send mode
     */
    public MontoyaRaceBatchSender(Supplier<Http> http, CorestraTrafficOrigin origin, Supplier<HttpSendMode> sendMode) {
        this.http = Objects.requireNonNull(http, "http");
        this.origin = origin;
        this.sendMode = Objects.requireNonNull(sendMode, "sendMode");
    }

    @Override
    public Optional<String> unavailableReason() {
        return sendMode.get() == HttpSendMode.PROXY_PIPELINE
                ? Optional.of("the project sends through the proxy pipeline, which has no parallel send")
                : Optional.empty();
    }

    @Override
    public List<HttpResponse> sendAll(List<HttpRequest> requests) {
        ArrayList<HttpRequest> plain = new ArrayList<>();
        for (HttpRequest request : requests) {
            // Corestra's actor marker only selects a session; it must never reach the target (as RoutingHttpClient).
            plain.add(request.hasHeader(SessionManager.ACTOR_HEADER)
                    ? request.withRemovedHeader(SessionManager.ACTOR_HEADER) : request);
        }
        List<HttpRequestResponse> sent = marked(plain, new ArrayList<>());
        ArrayList<HttpResponse> responses = new ArrayList<>();
        for (int index = 0; index < requests.size(); index++) {
            HttpRequestResponse item = sent == null || index >= sent.size() ? null : sent.get(index);
            responses.add(item == null || !item.hasResponse() ? null : item.response());
        }
        return responses;
    }

    /** Marks each request with its own origin lease (nested, so all leases stay open), then sends the batch. */
    private List<HttpRequestResponse> marked(List<HttpRequest> pending, List<HttpRequest> done) {
        if (pending.isEmpty()) {
            return http.get().sendRequests(done);
        }
        if (origin == null) {
            done.addAll(pending);
            return http.get().sendRequests(done);
        }
        return origin.send(pending.getFirst(), marked -> {
            done.add(marked);
            return marked(pending.subList(1, pending.size()), done);
        });
    }
}
