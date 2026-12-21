package dev.nquangit.corestra.integration;

import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.http.HostThrottle;
import dev.nquangit.corestra.http.ThrottleLimits;
import dev.nquangit.corestra.persistence.HttpSendMode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottledHttpClientTest {
    private static HttpRequest request(String host) {
        HttpService service = (HttpService) Proxy.newProxyInstance(HttpService.class.getClassLoader(),
                new Class<?>[]{HttpService.class}, (p, m, a) -> m.getName().equals("host") ? host : null);
        return (HttpRequest) Proxy.newProxyInstance(HttpRequest.class.getClassLoader(),
                new Class<?>[]{HttpRequest.class}, (p, m, a) -> m.getName().equals("httpService") ? service : null);
    }

    @Test
    void forwardsTheRequestAndSendModeAndReleasesTheSlot() {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(1, 0));
        AtomicReference<HttpSendMode> mode = new AtomicReference<>();
        HttpRequest sent = request("a.test");
        ThrottledHttpClient client = new ThrottledHttpClient(new HttpClient() {
            @Override public HttpResponse send(HttpRequest request) { return null; }
            @Override public HttpResponse send(HttpRequest request, HttpSendMode override) {
                assertSame(sent, request);
                mode.set(override);
                return null;
            }
        }, throttle, true);
        client.send(sent, HttpSendMode.PROXY_PIPELINE);
        client.send(sent, HttpSendMode.PROXY_PIPELINE); // would block if the first slot were kept
        assertEquals(HttpSendMode.PROXY_PIPELINE, mode.get());
    }

    @Test
    void aSecondRequestToTheSameHostWaitsWhileTheFirstIsInFlight() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(1, 0));
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        ThrottledHttpClient client = new ThrottledHttpClient(request -> {
            if (inFlight.getCount() > 0) {
                inFlight.countDown();
                try { finish.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            } else {
                second.countDown();
            }
            return null;
        }, throttle, false);
        Thread first = new Thread(() -> client.send(request("a.test")));
        first.start();
        assertTrue(inFlight.await(2, TimeUnit.SECONDS));
        Thread next = new Thread(() -> client.send(request("a.test")));
        next.start();
        assertFalse(second.await(150, TimeUnit.MILLISECONDS));
        assertEquals("throttled: 1 waiting", throttle.status());
        finish.countDown();
        assertTrue(second.await(2, TimeUnit.SECONDS));
        first.join(2000);
        next.join(2000);
    }

    @Test
    void anInterruptWhileWaitingCancelsTheSend() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(1, 0));
        HostThrottle.Permit held = throttle.acquire("a.test", true);
        ThrottledHttpClient client = new ThrottledHttpClient(request -> null, throttle, true);
        Thread.currentThread().interrupt();
        HttpTransportException failure = assertThrows(HttpTransportException.class, () -> client.send(request("a.test")));
        assertTrue(Thread.interrupted());
        assertEquals(dev.nquangit.corestra.flow.execution.ExecutionFailureType.CANCELLED, failure.failureType());
        held.close();
    }
}
