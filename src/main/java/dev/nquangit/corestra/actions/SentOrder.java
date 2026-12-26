package dev.nquangit.corestra.actions;

import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.TimingData;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.proxy.ProxyHttpRequestResponse;
import dev.nquangit.corestra.ui.component.ChooserPopup;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Selected requests in the order they were sent. Burp lists them as its table shows them (often newest first) and gives
 * entries selected in Proxy history no timing data; such pairs are looked up in Proxy history, whose ids follow that
 * order. {@code problem} is empty when the order is known, else it says why the pairs are still as selected.
 */
record SentOrder(List<HttpRequestResponse> pairs, String problem) {
    /** What makes two messages the same one. */
    private record Message(String target, String request, String response) { }

    private record Placed(int id, HttpRequestResponse pair) { }

    /** Reads {@code history} (slow: keep it off the EDT) only when the send times do not settle the order. */
    static SentOrder of(List<HttpRequestResponse> selected, Supplier<List<ProxyHttpRequestResponse>> history) {
        if (selected.size() < 2) return new SentOrder(selected, "");
        if (selected.stream().allMatch(pair -> sentAt(pair) != null)) {
            return new SentOrder(selected.stream().sorted(Comparator.comparing(SentOrder::sentAt)).toList(), "");
        }
        Map<Message, List<HttpRequestResponse>> wanted = new LinkedHashMap<>();
        Set<String> paths = new HashSet<>();
        Set<String> requests = new HashSet<>();
        for (HttpRequestResponse pair : selected) {
            Message message = message(pair.request(), pair.response());
            wanted.computeIfAbsent(message, key -> new ArrayList<>()).add(pair);
            paths.add(pair.request().path());
            requests.add(message.request());
        }
        Map<Message, TreeSet<Integer>> found = new HashMap<>();
        for (ProxyHttpRequestResponse entry : history.get()) {
            try {
                // Path first, then the request, then the response: most entries are never read in full.
                for (HttpRequest request : Arrays.asList(entry.finalRequest(), entry.request())) {
                    if (request == null || !paths.contains(request.path()) || !requests.contains(request.toString())) continue;
                    for (HttpResponse response : Arrays.asList(entry.response(), entry.originalResponse())) {
                        found.computeIfAbsent(message(request, response), key -> new TreeSet<>()).add(entry.id());
                    }
                }
            } catch (RuntimeException unreadable) {
                // Malformed entry: if it was a selected one, that request is reported as not found.
            }
        }
        List<Placed> placed = new ArrayList<>();
        for (Map.Entry<Message, List<HttpRequestResponse>> entry : wanted.entrySet()) {
            List<HttpRequestResponse> same = entry.getValue();
            Set<Integer> ids = found.getOrDefault(entry.getKey(), new TreeSet<>());
            if (ids.size() != same.size()) {
                String name = ChooserPopup.clip(CaptureRequestIntoFlowAction.defaultName(same.getFirst().request()), 60);
                return new SentOrder(selected, ids.isEmpty() ? name + " is not in Proxy history"
                        : name + " is " + ids.size() + " times in Proxy history, " + same.size() + " selected");
            }
            int next = 0;
            for (int id : ids) placed.add(new Placed(id, same.get(next++)));
        }
        return new SentOrder(placed.stream().sorted(Comparator.comparingInt(Placed::id)).map(Placed::pair).toList(), "");
    }

    /** What to tell the user when the order is not known, else empty. */
    String note() {
        return problem.isEmpty() ? "" : "Kept as listed, the order they were sent is not known: " + problem;
    }

    private static Message message(HttpRequest request, HttpResponse response) {
        HttpService service = request.httpService();
        return new Message(service == null ? "" : service.secure() + " " + service.host() + ":" + service.port(),
                request.toString(), response == null ? "" : response.toString());
    }

    private static ZonedDateTime sentAt(HttpRequestResponse pair) {
        try {
            return pair.timingData() == null ? null : pair.timingData().map(TimingData::timeRequestSent).orElse(null);
        } catch (RuntimeException unavailable) {
            return null; // some Burp tools build pairs without timing
        }
    }
}
