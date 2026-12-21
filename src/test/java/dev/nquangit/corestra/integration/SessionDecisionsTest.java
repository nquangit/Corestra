package dev.nquangit.corestra.integration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SessionDecisionsTest {
    private static SessionDecisions.Decision decision(int messageId) {
        return new SessionDecisions.Decision(0, 1_000L, messageId, "Proxy", "GET /a", "example.com", "Alice", null,
                "scope", "sent with session", List.of("Bearer"), List.of(), null, null, null);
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
}
