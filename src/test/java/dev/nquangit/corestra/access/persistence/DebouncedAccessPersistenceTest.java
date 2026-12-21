package dev.nquangit.corestra.access.persistence;

import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebouncedAccessPersistenceTest {
    @Test
    void manySavesInABurstWriteOnceWithTheLastDocument() throws Exception {
        List<AccessWorkspaceDocument> written = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch wrote = new CountDownLatch(1);
        AccessWorkspaceDocument last = document();
        try (DebouncedAccessPersistence persistence = new DebouncedAccessPersistence(document -> {
            written.add(document);
            wrote.countDown();
        }, 50L)) {
            for (int save = 0; save < 100; save++) persistence.accept(document());
            persistence.accept(last);

            assertTrue(wrote.await(5, TimeUnit.SECONDS));
            Thread.sleep(150L);
            assertEquals(1, written.size());
            assertSame(last, written.getFirst());
        }
    }

    @Test
    void closeWritesWhatIsPendingAndLaterSavesWriteAtOnce() {
        List<AccessWorkspaceDocument> written = new ArrayList<>();
        DebouncedAccessPersistence persistence = new DebouncedAccessPersistence(written::add, 60_000L);
        AccessWorkspaceDocument pending = document();
        persistence.accept(pending);
        assertTrue(written.isEmpty());

        persistence.close();
        assertEquals(List.of(pending), written);

        AccessWorkspaceDocument late = document();
        persistence.accept(late);
        assertEquals(List.of(pending, late), written);
    }

    @Test
    void failedWriteIsRetriedByTheNextFlush() {
        List<AccessWorkspaceDocument> written = new ArrayList<>();
        AtomicBoolean fail = new AtomicBoolean(true);
        DebouncedAccessPersistence persistence = new DebouncedAccessPersistence(document -> {
            if (fail.getAndSet(false)) throw new IllegalStateException("project file busy");
            written.add(document);
        }, 60_000L);
        AccessWorkspaceDocument document = document();
        persistence.accept(document);

        persistence.flush();
        assertTrue(written.isEmpty());
        persistence.flush();
        assertEquals(List.of(document), written);
        persistence.close();
    }

    private static AccessWorkspaceDocument document() {
        return new AccessWorkspaceDocument(AccessWorkspace.empty(), List.of());
    }
}
