package dev.nquangit.corestra.diagnostics;

import dev.nquangit.corestra.diagnostics.CorestraLog.Entry;
import dev.nquangit.corestra.diagnostics.CorestraLog.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiWatchdogTest {
    private static final StackTraceElement QUEUE = new StackTraceElement("java.awt.EventQueue", "dispatchEvent", "EventQueue.java", 723);
    private static final StackTraceElement SLEEP = new StackTraceElement("java.lang.Thread", "sleep", "Thread.java", 509);
    private static final StackTraceElement SHOW = frame("ui.component.ChooserPopup", "show", 267);
    private static final StackTraceElement CLICK = frame("ui.flowise.FlowToolbar", "lambda$new$3", 88);
    private static final StackTraceElement BURP = new StackTraceElement("burp.Zabc", "a", null, -1);

    private final CorestraLog log = new CorestraLog();
    private final Deque<Runnable> posted = new ArrayDeque<>();
    private Supplier<UiWatchdog.Sample> stack = () -> sample(SLEEP, SHOW, CLICK, QUEUE);
    private long now = 1_000;
    private int sampled;
    private final UiWatchdog watchdog = new UiWatchdog(250, 500, 100, () -> now, posted::add, ui -> {
        sampled++;
        return stack.get();
    });

    @BeforeEach
    void install() {
        log.setRecordLevel(Level.DEBUG);
        CorestraLog.install(log);
        now += watchdog.step();
        posted.remove().run(); // the first event tells which thread is the UI thread
    }

    @AfterEach
    void uninstall() {
        CorestraLog.install(null);
    }

    /** Runs the watchdog's turns for {@code millis} while the UI does not answer, then lets it answer. */
    private void freeze(long millis) {
        block(millis);
        posted.remove().run();
        watchdog.step();
    }

    private void block(long millis) {
        long end = now + millis;
        for (long wait = watchdog.step(); now + wait <= end; wait = watchdog.step()) now += wait;
        now = end;
    }

    @Test
    void aHealthyUiIsNeverSampledAndHasOneEventWaitingAtMost() {
        for (int i = 0; i < 100; i++) {
            now += watchdog.step();
            assertEquals(1, posted.size());
            posted.remove().run();
        }
        freeze(450);
        assertEquals(0, sampled);
        assertEquals(List.of(), log.snapshot());
    }

    @Test
    void oneEntryNamesTheCorestraMethodAndHowLong() {
        freeze(1_600);
        Entry entry = only();
        assertEquals(Level.WARN, entry.level());
        assertEquals("UI blocked 1.6 s · ChooserPopup.show (ChooserPopup.java:267)", entry.message());
        assertTrue(entry.details().contains("at java.lang.Thread.sleep"), entry.details());
        assertFalse(entry.details().contains("Held by"), entry.details());
    }

    @Test
    void theTopmostMethodSeenInMostSamplesIsNamedNotTheOneSeenOnce() {
        StackTraceElement measure = frame("ui.component.Labels", "measure", 12);
        stack = () -> sampled % 5 == 0 ? sample(measure, SHOW, CLICK, QUEUE) : sample(SLEEP, SHOW, CLICK, QUEUE);
        freeze(1_600);
        assertTrue(only().message().endsWith("ChooserPopup.show (ChooserPopup.java:267)"), only().message());
    }

    @Test
    void differentCorestraMethodsInEverySampleAreStillCorestras() {
        stack = () -> sample(frame("ui.Panel" + sampled, "paint", 1), QUEUE);
        freeze(1_000);
        assertEquals(Level.WARN, only().level());
    }

    @Test
    void lambdasReadAsTheMethodTheyAreWrittenIn() {
        stack = () -> sample(SLEEP, CLICK, QUEUE);
        freeze(600);
        assertTrue(only().message().endsWith(" · FlowToolbar.new (FlowToolbar.java:88)"), only().message());
    }

    @Test
    void aFreezeOfBurpOrBehindACorestraDialogDoesNotBlameCorestra() {
        stack = () -> sample(SLEEP, BURP, QUEUE, SHOW, CLICK, QUEUE); // Corestra only opened the dialog Burp's event runs under
        freeze(1_600);
        assertEquals(Level.DEBUG, only().level());
        assertEquals("UI blocked 1.6 s, not by Corestra", only().message());
    }

    @Test
    void aLockWaitNamesTheLockAndItsHolder() {
        stack = () -> new UiWatchdog.Sample("AWT-EventQueue-0 (BLOCKED)", List.of(SHOW, QUEUE), "java.lang.Object@1f", "corestra-scheduler");
        freeze(700);
        assertTrue(only().details().contains("java.lang.Object@1f"), only().details());
        assertTrue(only().details().contains("corestra-scheduler"), only().details());
    }

    @Test
    void aSleepingMachineOrPausedJvmIsNotAFreeze() {
        watchdog.step();
        now += 3_600_000; // every thread stood still, then both go on
        now += watchdog.step();
        posted.remove().run();
        watchdog.step();
        assertEquals(List.of(), log.snapshot());
    }

    @Test
    void sleepInTheMiddleOfAFreezeIsNotCounted() {
        block(1_000);
        now += 3_600_000;
        freeze(600);
        String message = only().message();
        assertTrue(message.startsWith("UI blocked 1.") || message.startsWith("UI blocked 2."), message);
    }

    @Test
    void aFreezeThatDoesNotEndIsLoggedOnceWhileItLastsWithBoundedSampling() {
        block(60_000);
        assertEquals("UI blocked for 10.0 s and still blocked · ChooserPopup.show (ChooserPopup.java:267)",
                only().message().replaceAll("for 10\\.\\d s", "for 10.0 s"));
        assertEquals(20, sampled);
        assertEquals(1, posted.size());
        freeze(0);
        assertEquals("UI blocked 60.0 s · ChooserPopup.show (ChooserPopup.java:267)", log.snapshot().getFirst().message());
        assertEquals(2, log.snapshot().size());
    }

    @Test
    void repeatsOfOneCulpritBecomeOneLaterEntry() {
        freeze(600);
        freeze(900);
        freeze(700);
        assertEquals(1, log.snapshot().size());
        for (int i = 0; i < 300; i++) {
            if (!posted.isEmpty()) posted.remove().run();
            now += watchdog.step();
        }
        assertEquals(2, log.snapshot().size());
        assertEquals("UI blocked 2 more times within a minute, up to 0.9 s · ChooserPopup.show (ChooserPopup.java:267)",
                log.snapshot().getFirst().message());
    }

    /** The real thing: Swing's own thread, ThreadMXBean and the daemon thread, held by this class for 700 ms. */
    @Test
    void aRealBlockedUiThreadIsNamedAndCloseEndsTheThread() throws Exception {
        UiWatchdog real = UiWatchdog.start(50, 150, 25);
        try {
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(100); // one healthy round, so the watchdog knows the UI thread
            SwingUtilities.invokeAndWait(UiWatchdogTest::holdTheUi);
            waitFor(() -> warnings().size() == 1, 5_000);
            assertEquals(1, warnings().size(), () -> log.snapshot().toString());
            String message = warnings().getFirst().message();
            assertTrue(message.matches("UI blocked \\d\\.\\d s · UiWatchdogTest\\.holdTheUi \\(UiWatchdogTest\\.java:\\d+\\)"), message);
            assertTrue(warnings().getFirst().details().contains("TIMED_WAITING"), warnings().getFirst().details());
            assertEquals(1, threads());
        } finally {
            real.close();
        }
        waitFor(() -> threads() == 0, 2_000);
        assertEquals(0, threads());
    }

    private static void holdTheUi() {
        try {
            Thread.sleep(700);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private List<Entry> warnings() {
        return log.snapshot().stream().filter(entry -> entry.level() == Level.WARN).toList();
    }

    private static long threads() {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().equals("corestra-ui-watchdog")).count();
    }

    private static void waitFor(java.util.function.BooleanSupplier done, long millis) throws InterruptedException {
        for (long end = System.nanoTime() + millis * 1_000_000; System.nanoTime() < end && !done.getAsBoolean(); ) Thread.sleep(10);
    }

    private Entry only() {
        assertEquals(1, log.snapshot().size(), () -> log.snapshot().toString());
        return log.snapshot().getFirst();
    }

    private static StackTraceElement frame(String type, String method, int line) {
        return new StackTraceElement("dev.nquangit.corestra." + type, method, type.substring(type.lastIndexOf('.') + 1) + ".java", line);
    }

    private static UiWatchdog.Sample sample(StackTraceElement... frames) {
        return new UiWatchdog.Sample("AWT-EventQueue-0 (RUNNABLE)", List.of(frames), null, null);
    }
}
