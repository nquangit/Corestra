package dev.nquangit.corestra.persistence;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackgroundSaveTest {
    @Test
    void manySavesInABurstWriteOnceWithTheLastValueOnAnotherThread() throws Exception {
        List<String> written = Collections.synchronizedList(new ArrayList<>());
        List<Thread> writers = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch wrote = new CountDownLatch(1);
        try (BackgroundSave<String> save = new BackgroundSave<>("Test", value -> {
            written.add(value);
            writers.add(Thread.currentThread());
            wrote.countDown();
        }, 50L)) {
            for (int i = 0; i < 100; i++) save.accept("old " + i);
            save.accept("last");

            assertTrue(wrote.await(5, TimeUnit.SECONDS));
            Thread.sleep(150L);
            assertEquals(List.of("last"), written);
            assertNotSame(Thread.currentThread(), writers.getFirst());
        }
        writers.getFirst().join(1_000L); // the pool counts as ended just before its thread is
        assertFalse(writers.getFirst().isAlive(), "no thread outlives close()");
    }

    @Test
    void closeWritesWhatIsPendingAndLaterSavesWriteAtOnce() {
        List<String> written = new ArrayList<>();
        BackgroundSave<String> save = new BackgroundSave<>("Test", written::add, 60_000L);
        save.accept("pending");
        assertTrue(written.isEmpty());

        save.close();
        assertEquals(List.of("pending"), written);

        save.accept("late");
        assertEquals(List.of("pending", "late"), written);
    }

    @Test
    void closeLetsARunningWriteEndUninterruptedAndThenWritesTheNewest() throws Exception {
        List<String> written = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean interrupted = new AtomicBoolean();
        CountDownLatch writing = new CountDownLatch(1);
        BackgroundSave<String> save = new BackgroundSave<>("Test", value -> {
            writing.countDown();
            try {
                if (value.equals("first")) Thread.sleep(200L);
            } catch (InterruptedException stopped) {
                interrupted.set(true);
            }
            written.add(value);
        }, 0L);
        save.accept("first");
        assertTrue(writing.await(5, TimeUnit.SECONDS));
        save.accept("second");

        save.close();

        assertEquals(List.of("first", "second"), written);
        assertFalse(interrupted.get());
    }

    @Test
    void aFailedWriteIsReportedUntilALaterOneWorks() throws Exception {
        List<String> written = Collections.synchronizedList(new ArrayList<>());
        List<String> problems = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean fail = new AtomicBoolean(true);
        BackgroundSave<String> save = new BackgroundSave<>("Test", value -> {
            if (fail.get()) throw new IllegalStateException("project file busy");
            written.add(value);
        }, 60_000L);
        save.accept("value");
        save.flush();
        save.setProblemListener(problems::add); // set later: hears the problem that exists already
        save.flush(); // fails again: said again, so Retry never looks dead
        assertEquals(List.of("project file busy", "project file busy"), problems);

        fail.set(false);
        CountDownLatch saved = new CountDownLatch(1);
        save.setProblemListener(reason -> { problems.add(reason); if (reason == null) saved.countDown(); });
        save.retry();
        assertTrue(saved.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("value"), written);
        assertEquals(Arrays.asList("project file busy", "project file busy", "project file busy", null), problems);
        save.close();
        assertEquals(List.of("value"), written);
    }

    @Test void transientFailureOnUnloadIsTriedAgain() {
        List<String> written = new ArrayList<>();
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        BackgroundSave<String> save = new BackgroundSave<>("Test", v -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("busy once");
            written.add(v);
        }, 60_000L);
        save.accept("edit");
        save.close();
        assertEquals(List.of("edit"), written);
    }
}
