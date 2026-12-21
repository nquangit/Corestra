package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ByteArray;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SessionDecisionsTest {
    private static SessionDecisions.Decision decision(int messageId) {
        return new SessionDecisions.Decision(0, 1_000L, messageId, "Proxy", "GET /a", "example.com", "Alice", null,
                "scope", "sent with session", List.of("Bearer"), List.of(), null, null, null, 0);
    }

    @Test
    void keepsTheNewestEntriesUpToItsCapacityAndNumbersThem() {
        SessionDecisions log = new SessionDecisions(3);
        for (int i = 1; i <= 5; i++) log.record(decision(i));
        List<SessionDecisions.Decision> entries = log.snapshot();
        assertEquals(List.of(5, 4, 3), entries.stream().map(SessionDecisions.Decision::messageId).toList(), "newest first");
        assertEquals(5, entries.getFirst().seq());
    }

    @Test
    void responseSideNotesUpdateTheRequestsEntryAndListenersHear() {
        SessionDecisions log = new SessionDecisions(10);
        AtomicInteger heard = new AtomicInteger();
        Runnable remove = log.addListener(heard::incrementAndGet);
        log.record(decision(7));
        log.update(7, d -> d.withRelogin("session lost, re-login, resent"));
        log.update(8, d -> d.withRelogin("ignored: no such message"));
        assertEquals("session lost, re-login, resent", log.snapshot().getFirst().relogin());
        assertEquals(2, heard.get());
        remove.run();
        log.clear();
        assertEquals(List.of(), log.snapshot());
        assertEquals(2, heard.get());
        assertNull(decision(1).relogin());
    }
    private static SessionDecisions.Decision withBytes(int messageId, int size) {
        return decision(messageId).withResponse(new byte[size], 200);
    }

    private static ByteArray bytesOf(byte[] data) {
        return (ByteArray) Proxy.newProxyInstance(ByteArray.class.getClassLoader(), new Class<?>[]{ByteArray.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "length" -> data.length;
                    case "getBytes" -> data.clone();
                    case "subArray" -> bytesOf(Arrays.copyOfRange(data, (int) args[0], (int) args[1]));
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aMessageIsKeptAsACappedByteCopy() {
        assertEquals(SessionDecisions.MESSAGE_CAP, SessionDecisions.capped(() -> bytesOf(new byte[200_000])).length);
        assertEquals(10, SessionDecisions.capped(() -> bytesOf(new byte[10])).length);
        assertNull(SessionDecisions.capped(() -> { throw new IllegalStateException("gone"); }));
    }

    @Test
    void theOldestEntriesDropOutPastTheTotalByteCap() {
        SessionDecisions log = new SessionDecisions(100, 1_000);
        for (int i = 1; i <= 4; i++) log.record(withBytes(i, 300));
        assertEquals(List.of(4, 3, 2), log.snapshot().stream().map(SessionDecisions.Decision::messageId).toList());
        assertEquals(900, log.bytes());
        log.update(4, d -> d.withResponse(new byte[700], 200));
        assertEquals(List.of(4, 3), log.snapshot().stream().map(SessionDecisions.Decision::messageId).toList());
        assertEquals(1_000, log.bytes());
        log.update(2, d -> d.withRelogin("evicted: nothing happens"));
        assertEquals(2, log.snapshot().size());
    }
}
