package dev.nquangit.corestra.actions;

import burp.api.montoya.http.handler.TimingData;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Multi-request capture follows the order the requests were sent, not the table's display order. */
class FlowSenderCollectTest {
    private static HttpRequestResponse pair(String path, ZonedDateTime sent) {
        HttpRequest request = ManualTestMessages.request(ManualTestMessages.service("api.test", 443, true), "GET", path, List.of(), "");
        TimingData timing = sent == null ? null : ManualTestMessages.proxy(TimingData.class, (p, m, a) ->
                m.getName().equals("timeRequestSent") ? sent : null);
        return ManualTestMessages.proxy(HttpRequestResponse.class, (p, m, a) -> switch (m.getName()) {
            case "request" -> request;
            case "timingData" -> Optional.ofNullable(timing);
            default -> null;
        });
    }

    private static List<String> paths(List<HttpRequestResponse> pairs) {
        return pairs.stream().map(pair -> pair.request().path()).toList();
    }

    @Test void newestFirstSelectionBecomesSendOrder() {
        ZonedDateTime t0 = ZonedDateTime.parse("2026-12-21T10:00:00Z");
        var selected = List.of(pair("/api", t0.plusSeconds(2)), pair("/login", t0), pair("/me", t0.plusSeconds(1)));
        assertEquals(List.of("/login", "/me", "/api"), paths(FlowSender.collect(Optional.empty(), selected)));
    }

    @Test void withoutTimingDataTheSelectionOrderIsKept() {
        var selected = List.of(pair("/b", null), pair("/a", ZonedDateTime.parse("2026-12-21T10:00:00Z")));
        assertEquals(List.of("/b", "/a"), paths(FlowSender.collect(Optional.empty(), selected)));
    }
}
