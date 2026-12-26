package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Coalesces the writes of one large project document (flows, Access Testing): each save only remembers the newest
 * value, and one background write of it follows {@code delayMillis} later. A burst serialises the document once, and
 * never on the caller's thread or under its lock. {@link #close()} (extension unload) writes what is pending; saves
 * after it write at once. A failed write stays pending and is reported until a later one works.
 */
public final class BackgroundSave<T> implements Consumer<T>, AutoCloseable {
    private final String what;
    private final Consumer<T> sink;
    private final long delayMillis;
    private final AtomicReference<T> pending = new AtomicReference<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final ScheduledThreadPoolExecutor scheduler;
    private volatile boolean closed;
    private String problem;
    private Consumer<String> problemListener = reason -> { };

    /**
     * @param what the document's name in messages, e.g. "Flowise flows"
     * @param sink the real (synchronous) writer
     * @param delayMillis how long after the first save of a burst the write happens
     */
    public BackgroundSave(String what, Consumer<T> sink, long delayMillis) {
        this.what = Objects.requireNonNull(what, "what");
        this.sink = Objects.requireNonNull(sink, "sink");
        this.delayMillis = Math.max(0L, delayMillis);
        this.scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "corestra-save " + what);
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    @Override
    public void accept(T value) {
        pending.set(Objects.requireNonNull(value, "value")); // before the closed check: close() or this call writes it
        if (closed) flush();
        else if (scheduled.compareAndSet(false, true)) schedule(delayMillis);
    }

    /** Tries a failed write again now, off the calling thread. */
    public void retry() {
        schedule(0L);
    }

    private void schedule(long delay) {
        try {
            scheduler.schedule(this::flush, delay, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException closing) {
            flush();
        }
    }

    /** Writes the newest pending value now, if any, after a write that is running; a failed one stays pending. */
    public synchronized void flush() {
        scheduled.set(false);
        T value = pending.getAndSet(null);
        if (value == null) return;
        try {
            sink.accept(value);
            report(null);
        } catch (RuntimeException | Error failure) { // an Error (out of memory) would vanish in the executor
            pending.compareAndSet(null, value); // keep it unless a newer value arrived meanwhile
            CorestraLog.error(CorestraLog.Area.STORAGE, what, "Could not save " + what
                    + "; kept in memory and written again with the next change, Retry or unload", CorestraLog.describe(failure));
            report(failure.getMessage() == null || failure.getMessage().isBlank()
                    ? failure.getClass().getSimpleName() : failure.getMessage());
        }
    }

    /** Told the reason when a write fails and null when a later one works; hears a problem that exists already. */
    public synchronized void setProblemListener(Consumer<String> listener) {
        problemListener = Objects.requireNonNull(listener, "listener");
        if (problem != null) listener.accept(problem);
    }

    private void report(String reason) {
        if (problem == null && reason == null) return;
        problem = reason;
        problemListener.accept(reason);
    }

    /** Writes what is pending and ends the background thread; later saves write at once. */
    @Override
    public void close() {
        closed = true;
        scheduler.shutdown(); // not shutdownNow: an interrupt could break a write that is running
        flush();
        if (pending.get() != null) flush(); // no later save will try again
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS); // the class loader closes after unload
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
