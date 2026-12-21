package dev.nquangit.corestra.access.race;

import burp.api.montoya.http.Http;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.SessionManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MontoyaRaceBatchSenderTest {
    @Test
    void sendsOneBatchWithoutTheActorHeaderAndKeepsResponseOrder() {
        HttpResponse ok = proxy(HttpResponse.class, (method, args) -> null);
        List<List<HttpRequest>> batches = new ArrayList<>();
        Http http = proxy(Http.class, (method, args) -> {
            if (!method.equals("sendRequests")) throw new UnsupportedOperationException(method);
            @SuppressWarnings("unchecked") List<HttpRequest> requests = (List<HttpRequest>) args[0];
            batches.add(requests);
            return List.of(item(ok), item(null));
        });
        HttpRequest plain = request(false, null);
        HttpRequest stripped = request(false, null);
        HttpRequest withActor = request(true, stripped);

        List<HttpResponse> responses = new MontoyaRaceBatchSender(() -> http, null, () -> HttpSendMode.STANDARD)
                .sendAll(List.of(withActor, plain));

        assertEquals(1, batches.size());
        assertSame(stripped, batches.getFirst().get(0));
        assertSame(plain, batches.getFirst().get(1));
        assertSame(ok, responses.get(0));
        assertNull(responses.get(1));
    }

    @Test
    void proxyPipelineSendModeHasNoParallelSend() {
        MontoyaRaceBatchSender sender = new MontoyaRaceBatchSender(() -> null, null, () -> HttpSendMode.PROXY_PIPELINE);

        assertTrue(sender.unavailableReason().orElseThrow().contains("proxy pipeline"));
        assertTrue(new MontoyaRaceBatchSender(() -> null, null, () -> HttpSendMode.STANDARD).unavailableReason().isEmpty());
    }

    private static HttpRequestResponse item(HttpResponse response) {
        return proxy(HttpRequestResponse.class, (method, args) -> switch (method) {
            case "hasResponse" -> response != null;
            case "response" -> response;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private static HttpRequest request(boolean hasActor, HttpRequest withoutActor) {
        return proxy(HttpRequest.class, (method, args) -> switch (method) {
            case "hasHeader" -> hasActor && SessionManager.ACTOR_HEADER.equals(args[0]);
            case "withRemovedHeader" -> withoutActor;
            default -> throw new UnsupportedOperationException(method + Arrays.toString(args));
        });
    }

    private interface Handler {
        Object handle(String method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> type.getSimpleName();
                    default -> handler.handle(method.getName(), args);
                });
    }
}
