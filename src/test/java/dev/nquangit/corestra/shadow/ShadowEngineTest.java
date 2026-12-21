package dev.nquangit.corestra.shadow;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static dev.nquangit.corestra.shadow.ShadowStoreTest.get;
import static dev.nquangit.corestra.shadow.ShadowStoreTest.response;
import static org.junit.jupiter.api.Assertions.*;

class ShadowEngineTest {
    private final ShadowStore store = new ShadowStore();
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<Long> sleeps = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<ShadowConfig> config = new AtomicReference<>(config(2, 1, 0));
    private ShadowEngine engine;

    private static ShadowConfig config(int queue, int concurrency, int hostDelay) {
        return new ShadowConfig(true, List.of("alice", "anon"), null, null, null, null, null, null, List.of(), 60,
                queue, concurrency, hostDelay);
    }

    private ShadowEngine engine(ShadowEngine.Preparer preparer, ShadowEngine.Sender sender) {
        engine = new ShadowEngine(config::get, preparer, sender, store,
                Map.of("alice", "Alice", "anon", "Anonymous - App")::get,
                Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC), sleeps::add);
        return engine;
    }

    @AfterEach
    void close() {
        if (engine != null) engine.close();
    }

    private static ShadowRequest as(String actor, ShadowRequest original) {
        List<String> headers = new ArrayList<>(original.headers());
        headers.add("X-Actor: " + actor);
        return original.with(original.requestLine(), headers, original.body());
    }

    private void awaitIdle() throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            ShadowEngine.Stats stats = engine.stats();
            if (stats.queued() == 0 && stats.running() == 0
                    && store.rows().stream().allMatch(r -> r.results().values().stream()
                    .noneMatch(x -> x.marker() == ShadowStore.Marker.PENDING))) return;
            Thread.sleep(10);
        }
        fail("engine did not finish: " + engine.stats());
    }

    @Test
    void replaysAsEveryActorAndMarksEachAgainstTheOriginal() throws Exception {
        engine((actor, original) -> as(actor, original), request -> {
            String actor = request.header("X-Actor");
            sent.add(actor + " " + request.path());
            return "anon".equals(actor) ? response(401, "{\"error\":\"login\"}") : response(200, "{\"id\":1}");
        });
        assertTrue(engine.submit(get("/users/1"), response(200, "{\"id\":1}")));
        awaitIdle();
        assertEquals(List.of("alice /users/1", "anon /users/1"), sent, "actors in column order");
        ShadowStore.Row row = store.rows().getFirst();
        assertEquals(ShadowStore.Marker.SAME, row.results().get("alice").marker());
        assertEquals(ShadowStore.Marker.DIFFERENT, row.results().get("anon").marker());
        assertEquals("Anonymous - App", row.results().get("anon").actorName());
        assertEquals(401, row.results().get("anon").message().status());
        assertEquals(1, engine.stats().replayed());
    }

    @Test
    void anActorThatCannotSendIsMarkedFailedAndTheOthersStillRun() throws Exception {
        engine((actor, original) -> {
            if (actor.equals("alice")) throw new IllegalStateException("login failed: locked");
            return as(actor, original);
        }, request -> { throw new IllegalStateException("connection refused"); });
        engine.submit(get("/a"), response(200, "{}"));
        awaitIdle();
        ShadowStore.Row row = store.rows().getFirst();
        assertEquals(ShadowStore.Marker.FAILED, row.results().get("alice").marker());
        assertEquals("login failed: locked", row.results().get("alice").error());
        assertNull(row.results().get("alice").message());
        assertEquals("connection refused", row.results().get("anon").error());
        assertNotNull(row.results().get("anon").message(), "the prepared request is kept");
    }

    @Test
    void aFullQueueDropsAndCountsWhilePausedThenResumeRunsTheRest() throws Exception {
        engine((actor, original) -> as(actor, original), request -> response(200, "{}"));
        engine.pause();
        assertTrue(engine.submit(get("/1"), response(200, "{}")));
        assertTrue(engine.submit(get("/2"), response(200, "{}")));
        assertFalse(engine.submit(get("/3"), response(200, "{}")), "queue size 2");
        ShadowEngine.Stats paused = engine.stats();
        assertEquals(2, paused.queued());
        assertEquals(1, paused.dropped());
        assertTrue(paused.paused());
        assertEquals(2, store.rows().size(), "a dropped request gets no row");
        Thread.sleep(50);
        assertTrue(sent.isEmpty() && store.rows().stream().allMatch(r -> r.results().values().stream()
                .allMatch(x -> x.marker() == ShadowStore.Marker.PENDING)), "nothing runs while paused");
        engine.resume();
        awaitIdle();
        assertEquals(2, engine.stats().replayed());
        assertFalse(engine.stats().paused());
    }

    @Test
    void waitsBetweenTwoSendsToOneHost() throws Exception {
        config.set(config(10, 1, 250));
        engine((actor, original) -> as(actor, original), request -> response(200, "{}"));
        engine.submit(get("/a"), response(200, "{}"));
        awaitIdle();
        // Fixed clock: the first send goes at once, the second waits one delay.
        assertEquals(List.of(250L), sleeps);
    }

    @Test
    void noActorsOrClosedMeansNothingIsQueued() {
        engine((actor, original) -> original, request -> response(200, ""));
        config.set(new ShadowConfig(true, List.of(), null, null, null, null, null, null, List.of(), 0, 0, 0, 0));
        assertFalse(engine.submit(get("/a"), response(200, "")));
        config.set(config(2, 1, 0));
        engine.close();
        assertFalse(engine.submit(get("/a"), response(200, "")));
        assertTrue(store.rows().isEmpty());
    }
}
