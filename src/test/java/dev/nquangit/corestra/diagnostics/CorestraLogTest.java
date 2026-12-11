package dev.nquangit.corestra.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nquangit.corestra.diagnostics.CorestraLog.Area;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CorestraLogTest {
    private final MutableClock clock = new MutableClock();

    @AfterEach
    void uninstall() {
        CorestraLog.install(null);
    }

    @Test
    void dropsOldestBeyondCapacityNewestFirst() {
        CorestraLog log = new CorestraLog(2, clock);
        log.add(Area.FLOWISE, "a", "one");
        log.add(Area.FLOWISE, "a", "two");
        log.add(Area.FLOWISE, "a", "three");
        assertEquals(List.of("three", "two"), log.snapshot().stream().map(CorestraLog.Entry::message).toList());
    }

    @Test
    void clipsLongMessagesTo16k() {
        CorestraLog log = new CorestraLog(10, clock);
        log.add(Area.STORAGE, "", "x".repeat(40_000));
        String message = log.snapshot().get(0).message();
        assertEquals(CorestraLog.MAX_MESSAGE_CHARS, message.length());
        assertTrue(message.endsWith(CorestraLog.CLIPPED_SUFFIX));
    }

    @Test
    void collapsesConsecutiveIdenticalErrorsOnly() {
        CorestraLog log = new CorestraLog(10, clock);
        clock.now = 1_000;
        log.add(Area.SESSION, "Admin", "login failed");
        clock.now = 2_000;
        log.add(Area.SESSION, "Admin", "login failed");
        CorestraLog.Entry collapsed = log.snapshot().get(0);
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
        CorestraLog log = new CorestraLog(10, clock);
        AtomicInteger calls = new AtomicInteger();
        log.addListener(calls::incrementAndGet);
        log.add(Area.WATCH, "", "boom");
        log.clear();
        assertTrue(log.snapshot().isEmpty());
        assertEquals(2, calls.get());
    }

    @Test
    void sinkRecordsWithoutBurpPrefix() {
        CorestraLog log = new CorestraLog(10, clock);
        log.sink(Area.HOTKEYS).accept("Corestra: could not register hotkey");
        assertEquals("could not register hotkey", log.snapshot().get(0).message());
        assertEquals(Area.HOTKEYS, log.snapshot().get(0).area());
        assertEquals(CorestraLog.Level.ERROR, log.snapshot().get(0).level());
    }

    @Test
    void recordLevelDropsLessSevereEntriesAndBadgeCountsOnlyProblems() {
        CorestraLog log = new CorestraLog(10, clock);
        assertEquals(CorestraLog.Level.INFO, log.recordLevel());
        log.log(CorestraLog.Level.DEBUG, Area.SESSION, "", "dropped", "");
        log.log(CorestraLog.Level.INFO, Area.SESSION, "", "kept", "");
        log.log(CorestraLog.Level.WARN, Area.SESSION, "", "warn", "");
        assertEquals(List.of("warn", "kept"), log.snapshot().stream().map(CorestraLog.Entry::message).toList());
        assertEquals(1, log.reportedCount());
        log.setRecordLevel(CorestraLog.Level.DEBUG);
        log.log(CorestraLog.Level.DEBUG, Area.SESSION, "", "now kept", "a  b");
        assertEquals("a  b", log.snapshot().get(0).details());
    }

    @Test
    void entriesCarryTheThreadTraceAndDifferentTracesDoNotCollapse() {
        CorestraLog log = new CorestraLog(10, clock);
        try (var ignored = LogTrace.open("L-42")) {
            log.log(CorestraLog.Level.INFO, Area.SESSION, "", "same", "");
        }
        log.log(CorestraLog.Level.INFO, Area.SESSION, "", "same", "", "M-1");
        log.log(CorestraLog.Level.INFO, Area.SESSION, "", "same", "", "M-1");
        assertEquals(List.of("M-1", "L-42"), log.snapshot().stream().map(CorestraLog.Entry::trace).toList());
        assertEquals(2, log.snapshot().get(0).count());
        assertEquals("", LogTrace.current());
    }

    @Test
    void staticDebugSkipsTheDetailsSupplierWhenDebugIsOff() {
        CorestraLog log = new CorestraLog(10, clock);
        CorestraLog.install(log);
        CorestraLog.debug(Area.SESSION, "", "x", () -> { throw new AssertionError("must not build details"); });
        assertTrue(log.snapshot().isEmpty());
        log.setRecordLevel(CorestraLog.Level.DEBUG);
        CorestraLog.debug(Area.SESSION, "", "x", () -> "built");
        assertEquals("built", log.snapshot().get(0).details());
    }

    @Test
    void detailsSkipsBlankValues() {
        assertEquals("tool         REPEATER\nstatus       401",
                CorestraLog.details("tool", "REPEATER", "profile", "", "status", 401, "x", null));
    }

    @Test
    void staticReportGoesToInstalledLogOnly() {
        CorestraLog.report(Area.STORAGE, "", "ignored before install");
        CorestraLog log = new CorestraLog(10, clock);
        CorestraLog.install(log);
        CorestraLog.report(Area.STORAGE, "Flows", "quarantined");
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
