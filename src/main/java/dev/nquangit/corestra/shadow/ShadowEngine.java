package dev.nquangit.corestra.shadow;

import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Replays queued requests as every chosen actor: a bounded queue ({@link ShadowConfig#queueSize}; a full queue drops
 * and counts), {@link ShadowConfig#concurrency} workers, a pause of {@link ShadowConfig#hostDelayMillis} between two
 * sends to one host, and pause/resume. A row is added when a request is queued; each actor's result fills its cell.
 */
public final class ShadowEngine implements AutoCloseable {
    /** Renders the request an actor sends; throws with a readable reason when the actor cannot send. */
    @FunctionalInterface
    public interface Preparer {
        ShadowRequest prepare(String actorId, ShadowRequest original);
    }

    /** Sends one request (marked as Corestra traffic, outside the Session Handler) and returns the raw response. */
    @FunctionalInterface
    public interface Sender {
        byte[] send(ShadowRequest request);
    }

    /** Waits; injectable for tests. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /** Counters shown in the view. */
    public record Stats(int queued, int running, long replayed, long dropped, boolean paused) { }

    private final Supplier<ShadowConfig> config;
    private final Preparer preparer;
    private final Sender sender;
    private final ShadowStore store;
    private final Function<String, String> actorNames;
    private final Clock clock;
    private final Sleeper sleeper;
    private final ThreadPoolExecutor workers;
    private final AtomicInteger queued = new AtomicInteger();
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicLong replayed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final Map<String, Long> nextSendAt = new HashMap<>();
    private final Object pauseLock = new Object();
    private volatile boolean paused;
    private volatile boolean closed;

    /**
     * @param actorNames Auth Profile id → name (null when deleted)
     */
    public ShadowEngine(Supplier<ShadowConfig> config, Preparer preparer, Sender sender, ShadowStore store,
                        Function<String, String> actorNames, Clock clock, Sleeper sleeper) {
        this.config = Objects.requireNonNull(config);
        this.preparer = Objects.requireNonNull(preparer);
        this.sender = Objects.requireNonNull(sender);
        this.store = Objects.requireNonNull(store);
        this.actorNames = Objects.requireNonNull(actorNames);
        this.clock = Objects.requireNonNull(clock);
        this.sleeper = Objects.requireNonNull(sleeper);
        AtomicInteger threadNumber = new AtomicInteger();
        workers = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, "Corestra Shadow " + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        workers.allowCoreThreadTimeOut(true);
    }

    /**
     * Queues {@code request} (with the live response it got) for every chosen actor. Returns false when it was
     * dropped: queue full, engine closed or no actor chosen.
     */
    public boolean submit(ShadowRequest request, byte[] originalResponse) {
        ShadowConfig current = config.get();
        if (closed || current.actors().isEmpty()) return false;
        if (queued.incrementAndGet() > current.queueSize()) {
            queued.decrementAndGet();
            long count = dropped.incrementAndGet();
            CorestraLog.warn(CorestraLog.Area.SHADOW, "Queue", "Queue full: live request not replayed",
                    CorestraLog.details("Queue size", current.queueSize(), "Dropped so far", count));
            return false;
        }
        List<String> actors = current.actors();
        List<String> names = new ArrayList<>();
        for (String actor : actors) names.add(Objects.requireNonNullElse(actorNames.apply(actor), "(deleted profile)"));
        ShadowStore.Row row = store.add(clock.millis(), request, originalResponse, actors, names);
        resize(current.concurrency());
        try {
            workers.execute(() -> replay(row, request, originalResponse));
        } catch (RuntimeException rejected) { // closed meanwhile
            queued.decrementAndGet();
            dropped.incrementAndGet();
            return false;
        }
        return true;
    }

    private void replay(ShadowStore.Row row, ShadowRequest original, byte[] originalResponse) {
        try {
            awaitResumed();
        } catch (InterruptedException interrupted) {
            queued.decrementAndGet();
            Thread.currentThread().interrupt();
            return;
        }
        queued.decrementAndGet();
        running.incrementAndGet();
        try {
            for (ShadowStore.Result pending : row.results().values()) {
                if (closed || Thread.currentThread().isInterrupted()) return;
                store.update(row.id(), replayAs(pending, original, originalResponse));
            }
            replayed.incrementAndGet();
            CorestraLog.debug(CorestraLog.Area.SHADOW, "Replay", "Replayed " + original.method() + " " + original.url(),
                    () -> CorestraLog.details("Actors", row.results().size()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            running.decrementAndGet();
        }
    }

    private ShadowStore.Result replayAs(ShadowStore.Result pending, ShadowRequest original, byte[] originalResponse)
            throws InterruptedException {
        ShadowRequest prepared;
        try {
            prepared = preparer.prepare(pending.actorId(), original);
        } catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.SHADOW, pending.actorName(), "Not replayed: " + failure.getMessage(), "");
            return failed(pending, null, failure.getMessage());
        }
        waitForHost(original.host().toLowerCase(java.util.Locale.ROOT));
        byte[] response;
        try {
            response = sender.send(prepared);
        } catch (RuntimeException failure) {
            String reason = Objects.requireNonNullElse(failure.getMessage(), failure.getClass().getSimpleName());
            CorestraLog.warn(CorestraLog.Area.SHADOW, pending.actorName(), "Replay failed: " + reason, "");
            return failed(pending, prepared, reason);
        }
        if (response == null || response.length == 0) return failed(pending, prepared, "no response");
        ShadowStore.Marker marker = ShadowStore.compare(originalResponse, response, config.get().comparison());
        return new ShadowStore.Result(pending.actorId(), pending.actorName(), marker,
                ShadowStore.Message.of(prepared.raw(), response), null);
    }

    private static ShadowStore.Result failed(ShadowStore.Result pending, ShadowRequest prepared, String reason) {
        return new ShadowStore.Result(pending.actorId(), pending.actorName(), ShadowStore.Marker.FAILED,
                prepared == null ? null : ShadowStore.Message.of(prepared.raw(), null), reason);
    }

    /** Reserves the next send slot of {@code host} and sleeps until it starts. */
    private void waitForHost(String host) throws InterruptedException {
        long delay = config.get().hostDelayMillis();
        if (delay <= 0) return;
        long now = clock.millis();
        long start;
        synchronized (nextSendAt) {
            start = Math.max(now, nextSendAt.getOrDefault(host, 0L));
            nextSendAt.put(host, start + delay);
        }
        if (start > now) sleeper.sleep(start - now);
    }

    private void awaitResumed() throws InterruptedException {
        synchronized (pauseLock) {
            while (paused && !closed) pauseLock.wait();
        }
    }

    private synchronized void resize(int size) {
        if (workers.getMaximumPoolSize() == size) return;
        if (size > workers.getMaximumPoolSize()) {
            workers.setMaximumPoolSize(size);
            workers.setCorePoolSize(size);
        } else {
            workers.setCorePoolSize(size);
            workers.setMaximumPoolSize(size);
        }
    }

    /** Holds queued replays (running ones finish their current actor list). */
    public void pause() {
        paused = true;
        CorestraLog.info(CorestraLog.Area.SHADOW, "Queue", "Shadow replay paused", "");
    }

    public void resume() {
        synchronized (pauseLock) {
            paused = false;
            pauseLock.notifyAll();
        }
        CorestraLog.info(CorestraLog.Area.SHADOW, "Queue", "Shadow replay resumed", "");
    }

    public Stats stats() {
        return new Stats(Math.max(0, queued.get()), running.get(), replayed.get(), dropped.get(), paused);
    }

    /** Stops every worker; queued replays are dropped. */
    @Override
    public void close() {
        closed = true;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        workers.shutdownNow();
    }
}
