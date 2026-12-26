package dev.nquangit.corestra.actions;

import burp.api.montoya.http.handler.TimingData;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.proxy.ProxyHttpRequestResponse;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Multi-request capture follows the order the requests were sent, not the table's display order. */
class FlowSenderCollectTest {
    private static final ZonedDateTime T0 = ZonedDateTime.parse("2026-12-21T10:00:00Z");

    private static HttpRequest request(String host, String path) {
        return ManualTestMessages.request(ManualTestMessages.service(host, 443, true), "GET", path, List.of(), "");
    }

    /** Selected entry with a send time. */
    private static HttpRequestResponse timed(String path, ZonedDateTime sent) {
        TimingData timing = ManualTestMessages.proxy(TimingData.class, (p, m, a) -> m.getName().equals("timeRequestSent") ? sent : null);
        return selected(request("api.test", path), null, Optional.of(timing));
    }

    /** Selected entry as Burp hands it out from Proxy history: no timing data. */
    private static HttpRequestResponse selected(String path, String response) {
        return selected(request("api.test", path), response, Optional.empty());
    }

    private static HttpRequestResponse selected(HttpRequest request, String response, Optional<TimingData> timing) {
        HttpResponse answer = response == null ? null : ManualTestMessages.response(response);
        return ManualTestMessages.proxy(HttpRequestResponse.class, (p, m, a) -> switch (m.getName()) {
            case "request" -> request;
            case "response" -> answer;
            case "timingData" -> timing;
            default -> null;
        });
    }

    private static ProxyHttpRequestResponse entry(int id, String path, String response) {
        return entry(id, request("api.test", path), request("api.test", path), response, response);
    }

    private static ProxyHttpRequestResponse entry(int id, HttpRequest original, HttpRequest sent, String original2, String shown) {
        return ManualTestMessages.proxy(ProxyHttpRequestResponse.class, (p, m, a) -> switch (m.getName()) {
            case "id" -> id;
            case "request" -> original;
            case "finalRequest" -> sent;
            case "originalResponse" -> original2 == null ? null : ManualTestMessages.response(original2);
            case "response" -> shown == null ? null : ManualTestMessages.response(shown);
            default -> null;
        });
    }

    private static List<String> paths(List<HttpRequestResponse> pairs) {
        return pairs.stream().map(pair -> pair.request().path()).toList();
    }

    private static List<String> bodies(List<HttpRequestResponse> pairs) {
        return pairs.stream().map(pair -> pair.response().bodyToString()).toList();
    }

    private static void assertOrder(List<String> expected, SentOrder order) {
        assertEquals("", order.problem());
        assertEquals(expected, paths(order.pairs()));
    }

    private static void assertKept(String problem, List<HttpRequestResponse> selected, SentOrder order) {
        assertEquals(selected, order.pairs());
        assertTrue(order.problem().contains(problem), order.problem());
    }

    @Test void newestFirstSelectionBecomesSendOrder() {
        var selected = List.of(timed("/api", T0.plusSeconds(2)), timed("/login", T0), timed("/me", T0.plusSeconds(1)));
        assertOrder(List.of("/login", "/me", "/api"), SentOrder.of(selected, () -> fail("send times are enough")));
    }

    @Test void oneRequestNeverReadsTheHistory() {
        assertOrder(List.of("/a"), SentOrder.of(List.of(selected("/a", "1")), () -> fail("not needed")));
    }

    @Test void proxyHistorySelectionWithoutTimingFollowsTheHistoryIds() {
        // Listed newest first, or sorted by any other column: the ids decide. The history itself may come in any order.
        var history = List.of(entry(9, "/api", "c"), entry(2, "/login", "a"), entry(5, "/me", "b"), entry(7, "/other", "x"));
        assertOrder(List.of("/login", "/me", "/api"), SentOrder.of(
                List.of(selected("/api", "c"), selected("/me", "b"), selected("/login", "a")), () -> history));
        assertOrder(List.of("/login", "/me", "/api"), SentOrder.of(
                List.of(selected("/me", "b"), selected("/api", "c"), selected("/login", "a")), () -> history));
    }

    @Test void theSameRequestSentTwiceIsToldApartByItsResponse() {
        var history = List.of(entry(1, "/me", "before"), entry(2, "/login", "in"), entry(3, "/me", "after"));
        SentOrder order = SentOrder.of(List.of(selected("/me", "after"), selected("/login", "in"), selected("/me", "before")), () -> history);
        assertEquals("", order.problem());
        assertEquals(List.of("before", "in", "after"), bodies(order.pairs()));
        assertOrder(List.of("/login", "/me"), SentOrder.of(List.of(selected("/me", "after"), selected("/login", "in")), () -> history));
    }

    @Test void identicalPairsKeepTheirPlacesWhenAllOfThemAreSelected() {
        var history = List.of(entry(1, "/poll", "same"), entry(2, "/login", "in"), entry(3, "/poll", "same"));
        assertOrder(List.of("/poll", "/login", "/poll"), SentOrder.of(
                List.of(selected("/poll", "same"), selected("/poll", "same"), selected("/login", "in")), () -> history));
    }

    @Test void anIdenticalPairThatIsNotSelectedLeavesTheOrderUnknown() {
        var history = List.of(entry(1, "/poll", "same"), entry(2, "/login", "in"), entry(3, "/poll", "same"));
        var selected = List.of(selected("/poll", "same"), selected("/login", "in"));
        assertKept("GET /poll with the same response is 2 times in Proxy history, 1 selected", selected, SentOrder.of(selected, () -> history));
    }

    @Test void anIdenticalPairThatIsNotSelectedDoesNotMatterWhenEveryPlaceItCanHaveIsOnOneSide() {
        var history = List.of(entry(1, "/login", "in"), entry(2, "/login", "in"), entry(3, "/me", "m"), entry(4, "/poll", "same"),
                entry(5, "/poll", "same"), entry(6, "/poll", "same"));
        assertOrder(List.of("/login", "/me", "/poll", "/poll"), SentOrder.of(List.of(selected("/poll", "same"), selected("/poll", "same"),
                selected("/me", "m"), selected("/login", "in")), () -> history));
    }

    @Test void aRequestThatIsNotInTheHistoryLeavesTheOrderUnknown() {
        // Repeater traffic in Logger, Organizer or the Site map; the same path on another host is another request.
        var history = List.of(entry(1, "/a", "1"), entry(2, request("other.test", "/b"), request("other.test", "/b"), "2", "2"));
        var selected = List.of(selected("/b", "2"), selected("/a", "1"));
        assertKept("GET /b is not in Proxy history", selected, SentOrder.of(selected, () -> history));
    }

    @Test void anEditedEntryMatchesInItsOriginalAndItsSentForm() {
        var history = List.of(entry(1, request("api.test", "/typed"), request("api.test", "/edited"), "raw", "changed"), entry(2, "/next", "n"));
        assertOrder(List.of("/edited", "/next"), SentOrder.of(List.of(selected("/next", "n"), selected("/edited", "changed")), () -> history));
        assertOrder(List.of("/typed", "/next"), SentOrder.of(List.of(selected("/next", "n"), selected("/typed", "raw")), () -> history));
    }

    @Test void anUnreadableHistoryEntryIsPassedOver() {
        ProxyHttpRequestResponse broken = ManualTestMessages.proxy(ProxyHttpRequestResponse.class, (p, m, a) -> { throw new IllegalStateException("malformed"); });
        assertOrder(List.of("/a", "/b"), SentOrder.of(List.of(selected("/b", null), selected("/a", null)),
                () -> List.of(broken, entry(1, "/a", null), entry(2, "/b", null))));
    }

    @Test void sendingLooksTheOrderUpOffTheSwingThreadAndSaysWhenItCannot() throws Exception {
        var selected = List.of(selected("/me", "b"), selected("/login", "a"));
        var readOnEdt = new java.util.concurrent.atomic.AtomicBoolean();
        SentOrder known = handedOver(selected, () -> {
            readOnEdt.set(javax.swing.SwingUtilities.isEventDispatchThread());
            return List.of(entry(1, "/login", "a"), entry(2, "/me", "b"));
        });
        assertOrder(List.of("/login", "/me"), known);
        assertEquals("", known.note());
        assertFalse(readOnEdt.get());

        SentOrder unknown = handedOver(selected, () -> { throw new IllegalStateException("closed"); });
        assertKept("Proxy history could not be read (closed)", selected, unknown);
        assertTrue(unknown.note().startsWith("Kept as listed"), unknown.note());
    }

    private static SentOrder handedOver(List<HttpRequestResponse> selected, java.util.function.Supplier<List<ProxyHttpRequestResponse>> history)
            throws Exception {
        var sender = new FlowSender(new FlowSenderGroupTest().controller(), null, null, null, List::of, groups -> { }, history);
        var result = new java.util.concurrent.CompletableFuture<SentOrder>();
        sender.inSentOrder(selected, order -> {
            assertTrue(javax.swing.SwingUtilities.isEventDispatchThread());
            result.complete(order);
        });
        return result.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
}
