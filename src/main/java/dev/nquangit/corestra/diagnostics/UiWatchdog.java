package dev.nquangit.corestra.diagnostics;

import java.awt.EventQueue;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Logs what froze Burp's window. One daemon thread posts an empty event every {@code tick} ms (at most one waiting); while
 * it has not run after {@code limit} ms, the UI thread's stack is sampled. When the UI answers again, one WARN names the
 * Corestra method that held it, or a DEBUG entry says it was not Corestra. Modal dialogs keep running events, so they
 * raise nothing. Never touches the UI thread otherwise; {@link #close()} ends the thread.
 */
public final class UiWatchdog implements AutoCloseable {
    private static final String PACKAGE = "dev.nquangit.corestra.";
    private static final String SHADED = PACKAGE + "shaded.";
    private static final int MAX_SAMPLES = 20;
    /** A freeze this long is also logged while it lasts: it may never end. */
    static final long ONGOING_MILLIS = 10_000;
    /** Repeats of one culprit within this time become one later entry. */
    static final long REPEAT_MILLIS = 60_000;

    /** The UI thread at one moment; lock and owner are null when it waits for none. */
    record Sample(String thread, List<StackTraceElement> stack, String lock, String owner) { }

    /** The empty event; it also tells which thread is the UI thread now. */
    private final class Ping implements Runnable {
        private final long postedAt;
        private long ranAt;
        private volatile boolean ran;

        private Ping(long postedAt) { this.postedAt = postedAt; }

        @Override
        public void run() {
            ui = Thread.currentThread();
            ranAt = clock.getAsLong();
            ran = true;
        }
    }

    private record Verdict(String key, String culprit, String details) { }

    private static final class Repeats {
        private final long since;
        private int count;
        private long longest;
        private Verdict last;

        private Repeats(long since) { this.since = since; }
    }

    private final long tick;
    private final long limit;
    private final long sampleEvery;
    private final LongSupplier clock;
    private final Consumer<Runnable> poster;
    private final Function<Thread, Sample> sampler;
    private final List<Sample> samples = new ArrayList<>();
    private final Map<String, Repeats> repeats = new HashMap<>();
    private volatile Thread ui;
    private volatile boolean closed;
    private Thread worker;
    private Ping ping;
    private long due;
    private long asleep;
    private boolean ongoingLogged;

    UiWatchdog(long tick, long limit, long sampleEvery, LongSupplier clockMillis, Consumer<Runnable> poster,
               Function<Thread, Sample> sampler) {
        this.tick = tick;
        this.limit = limit;
        this.sampleEvery = sampleEvery;
        this.clock = Objects.requireNonNull(clockMillis);
        this.poster = Objects.requireNonNull(poster);
        this.sampler = Objects.requireNonNull(sampler);
        due = clock.getAsLong();
    }

    /** Starts watching Swing's event thread. */
    public static UiWatchdog start() {
        return start(250, 500, 100);
    }

    static UiWatchdog start(long tick, long limit, long sampleEvery) {
        UiWatchdog watchdog = new UiWatchdog(tick, limit, sampleEvery, () -> System.nanoTime() / 1_000_000,
                EventQueue::invokeLater, UiWatchdog::sample);
        watchdog.worker = new Thread(watchdog::watch, "corestra-ui-watchdog");
        watchdog.worker.setDaemon(true);
        watchdog.worker.start();
        return watchdog;
    }

    @Override
    public void close() {
        closed = true;
        if (worker != null) worker.interrupt();
    }

    private void watch() {
        try {
            while (!closed) Thread.sleep(step());
        } catch (InterruptedException stopped) {
            // closed
        } catch (Throwable failure) {
            if (!closed) CorestraLog.warn(CorestraLog.Area.EXTENSION, "Burp UI",
                    "The UI freeze check stopped; freezes are no longer logged", CorestraLog.describe(failure));
        }
    }

    /** One turn of the watchdog thread; returns how long to wait for the next one. */
    long step() {
        long now = clock.getAsLong();
        // This thread was held up too: the machine slept or the JVM was paused. That time is nobody's freeze.
        if (now - due > tick) asleep += now - due;
        long wait = check(now);
        due = now + wait;
        return wait;
    }

    private long check(long now) {
        logRepeats(now);
        if (ping != null && !ping.ran) {
            long blocked = now - ping.postedAt - asleep;
            if (ui == null) return tick; // the first event has not run yet: which thread to look at is unknown
            if (blocked < limit) return Math.min(tick, limit - blocked);
            if (samples.size() < MAX_SAMPLES) {
                Sample sample = sampler.apply(ui);
                if (sample != null && !ping.ran) samples.add(sample); // ran meanwhile: the stack shows something else
                return sampleEvery;
            }
            if (!ongoingLogged && blocked >= ONGOING_MILLIS) {
                ongoingLogged = true;
                log(verdict(), "UI blocked for " + seconds(blocked) + " and still blocked");
            }
            return tick;
        }
        if (ping != null && !samples.isEmpty()) ended(ping.ranAt - ping.postedAt - asleep, now);
        samples.clear();
        asleep = 0;
        ongoingLogged = false;
        ping = new Ping(now);
        poster.accept(ping);
        return tick;
    }

    private void ended(long blocked, long now) {
        if (blocked < limit) return;
        Verdict verdict = verdict();
        Repeats known = repeats.get(verdict.key());
        if (known == null) {
            repeats.put(verdict.key(), new Repeats(now));
            log(verdict, "UI blocked " + seconds(blocked));
            return;
        }
        known.count++;
        known.longest = Math.max(known.longest, blocked);
        known.last = verdict;
    }

    private void logRepeats(long now) {
        for (Iterator<Repeats> all = repeats.values().iterator(); all.hasNext(); ) {
            Repeats one = all.next();
            if (now - one.since < REPEAT_MILLIS) continue;
            all.remove();
            if (one.count > 0) log(one.last, "UI blocked " + one.count + " more time" + (one.count == 1 ? "" : "s")
                    + " within a minute, up to " + seconds(one.longest));
        }
    }

    private static void log(Verdict verdict, String what) {
        boolean ours = !verdict.key().isEmpty();
        CorestraLog.report(ours ? CorestraLog.Level.WARN : CorestraLog.Level.DEBUG, CorestraLog.Area.EXTENSION, "Burp UI",
                what + (ours ? " · " + verdict.culprit() : ", not by Corestra"), verdict.details());
    }

    /** Names the topmost Corestra method that was there in most samples; an empty key when most samples show none. */
    private Verdict verdict() {
        Map<List<StackTraceElement>, Integer> stacks = new HashMap<>();
        Map<String, Integer> methods = new HashMap<>();
        Sample usual = samples.getFirst();
        int ours = 0;
        for (Sample sample : samples) {
            if (stacks.merge(sample.stack(), 1, Integer::sum) > stacks.getOrDefault(usual.stack(), 0)) usual = sample;
            List<StackTraceElement> frames = corestraFrames(sample.stack());
            if (!frames.isEmpty()) ours++;
            new HashSet<>(frames.stream().map(UiWatchdog::method).toList()).forEach(name -> methods.merge(name, 1, Integer::sum));
        }
        String details = CorestraLog.details("Thread", usual.thread(), "Waiting for", usual.lock(), "Held by", usual.owner(),
                "Samples", stacks.get(usual.stack()) + " of " + samples.size() + " show this stack")
                + "\n\n" + String.join("\n", usual.stack().stream().map(frame -> "at " + frame).toList());
        if (ours * 2 < samples.size() || ours == 0) return new Verdict("", "", details);
        int most = Math.min(samples.size() / 2 + 1, methods.values().stream().mapToInt(Integer::intValue).max().orElse(0));
        List<Sample> order = new ArrayList<>(List.of(usual));
        order.addAll(samples);
        StackTraceElement culprit = order.stream().flatMap(sample -> corestraFrames(sample.stack()).stream())
                .filter(frame -> methods.get(method(frame)) >= most).findFirst().orElseThrow();
        return new Verdict(method(culprit), label(culprit), details);
    }

    /** Corestra's own frames of the event being handled, topmost first; a dialog's opener further down is not to blame. */
    static List<StackTraceElement> corestraFrames(List<StackTraceElement> stack) {
        return stack.stream()
                .takeWhile(frame -> !(frame.getClassName().equals("java.awt.EventQueue") && frame.getMethodName().equals("dispatchEvent")))
                .filter(frame -> frame.getClassName().startsWith(PACKAGE) && !frame.getClassName().startsWith(SHADED))
                .toList();
    }

    /** {@code ChooserPopup.show (ChooserPopup.java:267)}. */
    static String label(StackTraceElement frame) {
        String type = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1);
        return type + "." + frame.getMethodName().replaceFirst("^lambda\\$(\\w+)\\$\\d+$", "$1")
                + " (" + frame.getFileName() + ":" + frame.getLineNumber() + ")";
    }

    private static String method(StackTraceElement frame) {
        return frame.getClassName() + "." + frame.getMethodName();
    }

    private static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.1f s", millis / 1000.0);
    }

    private static Sample sample(Thread ui) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(ui.threadId(), Integer.MAX_VALUE);
        return info == null ? null : new Sample(info.getThreadName() + " (" + info.getThreadState() + ")",
                List.of(info.getStackTrace()), info.getLockName(), info.getLockOwnerName());
    }
}
