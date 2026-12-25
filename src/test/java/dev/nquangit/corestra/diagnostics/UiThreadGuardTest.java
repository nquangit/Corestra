package dev.nquangit.corestra.diagnostics;

import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.integration.ProxyPipelineHttpClient;
import dev.nquangit.corestra.integration.watch.MontoyaWatchProbeClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiThreadGuardTest {
    private final CorestraLog log = new CorestraLog();

    @AfterEach
    void uninstall() {
        CorestraLog.install(null);
    }

    @Test
    void theUserGetsOneErrorPerCallerAndTheSendGoesOn() throws Exception {
        CorestraLog.install(log);
        UiThreadGuard.check("Request sent", false); // this thread is not the UI's
        assertEquals(List.of(), log.snapshot());

        for (int i = 0; i < 3; i++) SwingUtilities.invokeAndWait(() -> UiThreadGuard.check("Request sent", false));

        assertEquals(1, log.snapshot().size(), "same caller: once");
        var entry = log.snapshot().getFirst();
        assertEquals(1, entry.count());
        assertEquals(CorestraLog.Level.ERROR, entry.level());
        assertTrue(entry.message().startsWith("Request sent on the UI thread · UiThreadGuardTest."), entry.message());
        assertTrue(entry.details().contains("at java.desktop/java.awt.EventQueue.dispatchEvent"), entry.details());

        SwingUtilities.invokeAndWait(() -> UiThreadGuard.check("Request sent", false));
        assertEquals(2, log.snapshot().size(), "another caller");
    }

    /** Every way out to the network fails a test that uses it on the UI thread. */
    @Test
    void everySenderIsGuardedInTests() throws Exception {
        var request = proxy(burp.api.montoya.http.message.requests.HttpRequest.class, (p, m, a) -> null);
        var origin = new CorestraTrafficOrigin();
        assertRefused(() -> origin.send(request, marked -> null)); // Montoya client, race batches, WebSocket upgrades
        assertRefused(() -> new ProxyPipelineHttpClient(() -> null).send(request));
        try (var probes = new MontoyaWatchProbeClient(proxy(burp.api.montoya.MontoyaApi.class, (p, m, a) -> null), origin)) {
            assertRefused(() -> probes.fetch(null, Map.of(), List.of(), 1));
        }
    }

    private static void assertRefused(Runnable send) throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                send.run();
            } catch (Throwable failure) {
                thrown.set(failure);
            }
        });
        assertInstanceOf(AssertionError.class, thrown.get());
        assertTrue(thrown.get().getMessage().contains("on the UI thread · UiThreadGuardTest."), thrown.get().getMessage());
    }
}
