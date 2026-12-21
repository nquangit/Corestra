package dev.nquangit.corestra.shadow;

import dev.nquangit.corestra.manual.ManualIgnoreRules;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ShadowStoreTest {
    static byte[] response(int status, String body) {
        return ("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\n\r\n" + body).getBytes(StandardCharsets.ISO_8859_1);
    }

    static ShadowRequest get(String path) {
        return ShadowRequest.parse(true, "app.test", 443, ("GET " + path + " HTTP/1.1\r\nHost: app.test\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void equalityMarkerFollowsStatusAndBodyAfterIgnoreRules() {
        ManualIgnoreRules rules = ShadowConfig.defaults().comparison();
        assertEquals(ShadowStore.Marker.SAME, ShadowStore.compare(response(200, "{\"id\":1,\"updatedAt\":\"a\"}"),
                response(200, "{\"updatedAt\":\"b\",\"id\":1}"), rules), "built-in rules ignore timestamps; key order ignored");
        assertEquals(ShadowStore.Marker.SAME_STATUS, ShadowStore.compare(response(200, "{\"id\":1}"),
                response(201, "{\"id\":2}"), rules));
        assertEquals(ShadowStore.Marker.DIFFERENT, ShadowStore.compare(response(200, "{\"id\":1}"),
                response(403, "{\"error\":1}"), rules));
        ManualIgnoreRules user = new ShadowConfig(true, List.of(), null, null, null, null, null, null,
                List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.owner", false)), 0, 0, 0, 0).comparison();
        assertEquals(ShadowStore.Marker.SAME, ShadowStore.compare(response(200, "{\"id\":1,\"owner\":\"alice\"}"),
                response(200, "{\"id\":1,\"owner\":\"bob\"}"), user));
    }

    @Test
    void rowsStartPendingAndTakeEachActorsResult() {
        ShadowStore store = new ShadowStore();
        AtomicInteger changes = new AtomicInteger();
        store.addListener(changes::incrementAndGet);
        ShadowStore.Row row = store.add(5, get("/users/1?x=1"), response(200, "{}"), List.of("a", "b"), List.of("Alice", "Bob"));
        assertEquals("GET", row.method());
        assertEquals("https://app.test/users/1?x=1", row.url());
        assertEquals(200, row.original().status());
        assertEquals(List.of(ShadowStore.Marker.PENDING, ShadowStore.Marker.PENDING),
                row.results().values().stream().map(ShadowStore.Result::marker).toList());
        store.update(row.id(), new ShadowStore.Result("b", "Bob", ShadowStore.Marker.SAME, ShadowStore.Message.of(new byte[1], response(200, "{}")), null));
        ShadowStore.Row updated = store.row(row.id());
        assertEquals(List.of("a", "b"), List.copyOf(updated.results().keySet()), "column order kept");
        assertEquals(ShadowStore.Marker.SAME, updated.results().get("b").marker());
        store.remove(row.id());
        store.update(row.id(), updated.results().get("b")); // ignored: row gone
        assertTrue(store.rows().isEmpty());
        assertEquals(3, changes.get(), "add, update, remove; the ignored update fires nothing");
        assertEquals(0, store.bytes());
    }

    @Test
    void bodiesAreCutAtTheCapButTheLengthIsTheFullSize() {
        String big = "x".repeat(ShadowStore.BODY_CAP + 10);
        ShadowStore.Message message = ShadowStore.Message.of(null, response(200, big));
        assertTrue(message.cut());
        assertEquals(ShadowStore.BODY_CAP + 10, message.length());
        assertEquals(200, message.status());
        int headers = response(200, "").length;
        assertEquals(headers + ShadowStore.BODY_CAP, message.response().length);
        assertFalse(ShadowStore.Message.of(null, response(204, "")).cut());
    }

    @Test
    void oldestRowsAreEvictedFirst() {
        ShadowStore store = new ShadowStore();
        for (int i = 0; i < ShadowStore.MAX_ROWS + 3; i++) store.add(i, get("/r" + i), response(200, ""), List.of(), List.of());
        List<ShadowStore.Row> rows = store.rows();
        assertEquals(ShadowStore.MAX_ROWS, rows.size());
        assertEquals("https://app.test/r3", rows.getFirst().url());
        String body = "y".repeat(ShadowStore.BODY_CAP);
        int needed = (int) (ShadowStore.MAX_BYTES / ShadowStore.BODY_CAP) + 2;
        store.clear();
        for (int i = 0; i < needed; i++) store.add(i, get("/b" + i), response(200, body), List.of(), List.of());
        assertTrue(store.bytes() <= ShadowStore.MAX_BYTES);
        assertTrue(store.rows().size() < needed);
        assertEquals("https://app.test/b" + (needed - 1), store.rows().getLast().url());
    }
}
