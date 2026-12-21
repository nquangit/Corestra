package dev.nquangit.corestra.access.persistence;

import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Coalesces Access Testing project writes: each save only remembers the newest document, and one background
 * write of it follows {@code delayMillis} later. A plan or race that saves many times rewrites (and
 * deep-compares) the stored document once per burst instead of once per save, and never while the caller
 * holds the repository lock. {@link #close()} (extension unload) writes what is pending; saves after it
 * write at once.
 */
public final class DebouncedAccessPersistence implements Consumer<AccessWorkspaceDocument>, AutoCloseable {
    private final Consumer<AccessWorkspaceDocument> sink;
    private final long delayMillis;
    private final AtomicReference<AccessWorkspaceDocument> pending = new AtomicReference<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "corestra-access-save");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean closed;

    /**
     * @param sink the real (synchronous) writer
     * @param delayMillis how long after the first save of a burst the write happens
     */
    public DebouncedAccessPersistence(Consumer<AccessWorkspaceDocument> sink, long delayMillis) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.delayMillis = Math.max(0L, delayMillis);
    }

    @Override
    public void accept(AccessWorkspaceDocument document) {
        pending.set(Objects.requireNonNull(document, "document"));
        if (closed) {
            flush();
            return;
        }
        if (scheduled.compareAndSet(false, true)) {
            try {
                scheduler.schedule(this::flush, delayMillis, TimeUnit.MILLISECONDS);
            } catch (RuntimeException rejected) {
                scheduled.set(false);
                flush();
            }
        }
    }

    /** Writes the newest pending document now, if any; a failed write stays pending for the next flush. */
    public synchronized void flush() {
        scheduled.set(false);
        AccessWorkspaceDocument document = pending.getAndSet(null);
        if (document == null) {
            return;
        }
        try {
            sink.accept(document);
        } catch (RuntimeException failure) {
            pending.compareAndSet(null, document); // keep it unless a newer document arrived meanwhile
            CorestraLog.error(CorestraLog.Area.STORAGE, "Access Testing", "Could not save Access Testing data; "
                    + "will retry with the next change or on unload", CorestraLog.describe(failure));
        }
    }

    /** Writes what is pending and stops the background writer; later saves write at once. */
    @Override
    public void close() {
        closed = true;
        scheduler.shutdownNow();
        flush();
    }
}
