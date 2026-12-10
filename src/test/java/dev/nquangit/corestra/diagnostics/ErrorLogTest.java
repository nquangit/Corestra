package dev.nquangit.corestra.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nquangit.corestra.diagnostics.ErrorLog.Area;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ErrorLogTest {
    private final MutableClock clock = new MutableClock();

    @AfterEach
    void uninstall() {
        ErrorLog.install(null);
    }

    @Test
    void dropsOldestBeyondCapacityNewestFirst() {
        ErrorLog log = new ErrorLog(2, clock);
        log.add(Area.FLOWISE, "a", "one");
        log.add(Area.FLOWISE, "a", "two");
        log.add(Area.FLOWISE, "a", "three");
        assertEquals(List.of("three", "two"), log.snapshot().stream().map(ErrorLog.Entry::message).toList());
    }

    @Test
    void clipsLongMessagesTo16k() {
        ErrorLog log = new ErrorLog(10, clock);
        log.add(Area.STORAGE, "", "x".repeat(40_000));
        String message = log.snapshot().get(0).message();
        assertEquals(ErrorLog.MAX_MESSAGE_CHARS, message.length());
        assertTrue(message.endsWith(ErrorLog.CLIPPED_SUFFIX));
    }

    @Test
    void collapsesConsecutiveIdenticalErrorsOnly() {
        ErrorLog log = new ErrorLog(10, clock);
        clock.now = 1_000;
        log.add(Area.SESSION, "Admin", "login failed");
        clock.now = 2_000;
        log.add(Area.SESSION, "Admin", "login failed");
        ErrorLog.Entry collapsed = log.snapshot().get(0);
        assertEquals(1, log.snapshot().size());
        assertEquals(2, collapsed.count());
        assertEquals(1_000, collapsed.firstAtMillis());
        assertEquals(2_000, collapsed.lastAtMillis());

        log.add(Area.SESSION, "User", "login failed");
        log.add(Area.SESSION, "Admin", "login failed");
        assertEquals(3, log.snapshot().size());
        assertEquals(4, log.reportedCount());
    }

    @Test
    void clearEmptiesAndNotifiesListeners() {
        ErrorLog log = new ErrorLog(10, clock);
        AtomicInteger calls = new AtomicInteger();
        log.addListener(calls::incrementAndGet);
        log.add(Area.WATCH, "", "boom");
        log.clear();
        assertTrue(log.snapshot().isEmpty());
        assertEquals(2, calls.get());
    }

    @Test
    void sinkRecordsAndForwardsWithoutBurpPrefix() {
        ErrorLog log = new ErrorLog(10, clock);
        List<String> burp = new ArrayList<>();
        log.sink(Area.HOTKEYS, burp::add).accept("Corestra: could not register hotkey");
        assertEquals(List.of("Corestra: could not register hotkey"), burp);
        assertEquals("could not register hotkey", log.snapshot().get(0).message());
        assertEquals(Area.HOTKEYS, log.snapshot().get(0).area());
    }

    @Test
    void staticReportGoesToInstalledLogOnly() {
        ErrorLog.report(Area.STORAGE, "", "ignored before install");
        ErrorLog log = new ErrorLog(10, clock);
        ErrorLog.install(log);
        ErrorLog.report(Area.STORAGE, "Flows", "quarantined");
        assertEquals(1, log.snapshot().size());
    }

    private static final class MutableClock extends Clock {
        long now;

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        @Override public long millis() { return now; }
    }
}
