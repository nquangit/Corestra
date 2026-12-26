package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.persistence.Persistence;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static dev.nquangit.corestra.integration.ManualTestMessages.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** "One flow per request, in a new group" and Manual Testing group labels. */
class FlowSenderGroupTest {
    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private int writesLeft = Integer.MAX_VALUE;

    FlowWorkspaceController controller() {
        Map<String, String> store = new HashMap<>();
        PersistedObject data = proxy(PersistedObject.class, (p, m, a) -> switch (m.getName()) {
            case "getString" -> store.get(a[0]);
            case "setString" -> { if (writesLeft-- <= 0) throw new IllegalStateException("project file is full"); store.put((String) a[0], (String) a[1]); yield null; }
            case "deleteString" -> { store.remove(a[0]); yield null; }
            case "stringKeys" -> java.util.Set.copyOf(store.keySet());
            default -> null;
        });
        Persistence persistence = proxy(Persistence.class, (p, m, a) -> "extensionData".equals(m.getName()) ? data : null);
        return new FlowWorkspaceController(new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()));
    }

    private static HttpRequestResponse pair(String path) {
        var request = request(service("api.test", 443, true), "GET", path, List.of(header("Host", "api.test")), "");
        return proxy(HttpRequestResponse.class, (p, m, a) -> "request".equals(m.getName()) ? request : null);
    }

    @Test void everyRequestBecomesAFlowInOneNewGroupAndPickersLabelThemByGroup() {
        var flowise = controller(); var manual = controller();
        AtomicReference<List<FlowGroup>> groups = new AtomicReference<>(List.of(new FlowGroup("old", "Old", 0, false, List.of("x"))));
        List<List<FlowGroup>> saves = new ArrayList<>();
        var sender = new FlowSender(flowise, manual, null, null, groups::get, g -> { saves.add(g); groups.set(g); }, List::of);

        List<String> ids = sender.addAsGroup("  IDOR  ", List.of(pair("/a"), pair("/b")));

        assertEquals(ids, manual.flows().stream().map(FlowDefinition::id).toList());
        assertEquals(List.of("GET /a", "GET /b"), manual.flows().stream().map(FlowDefinition::name).toList());
        assertEquals(List.of(1, 1), manual.flows().stream().map(f -> f.steps().size()).toList());
        assertEquals(ids.getFirst(), manual.activeFlow().id());
        assertEquals(1, saves.size());
        FlowGroup created = groups.get().getLast();
        assertEquals("IDOR", created.name()); assertEquals(ids, created.flowIds()); assertEquals(1, created.color());
        assertEquals("IDOR → GET /a", sender.label(manual, manual.flows().getFirst()));
        assertEquals("GET /a", sender.label(flowise, manual.flows().getFirst())); // Flowise labels never use manual groups
    }

    @Test void aRefusedSaveLeavesNoHalfDoneGroupOrFlow() {
        var manual = controller();
        AtomicReference<List<FlowGroup>> groups = new AtomicReference<>(List.of());
        var sender = new FlowSender(controller(), manual, null, null, groups::get, groups::set, List::of);
        writesLeft = 0;
        assertThrows(IllegalStateException.class, () -> sender.addAsGroup("IDOR", List.of(pair("/a"), pair("/b"))));
        assertEquals(List.of(), groups.get());
        assertEquals(List.of(), manual.flows());

        writesLeft = 1; // one save is enough for any number of requests
        var flow = new FlowDefinition("f", "F", "", true, List.of(), null, null, null);
        var capture = new CaptureRequestIntoFlowAction(manual);
        assertEquals(3, capture.add(flow, List.of(pair("/a"), pair("/b"), pair("/c"))).size());
        assertThrows(IllegalStateException.class, () -> capture.captureAll("f", List.of(pair("/d"), pair("/e"))));
        assertEquals(List.of("GET /a", "GET /b", "GET /c"), manual.flows().getFirst().steps().stream().map(s -> s.name()).toList());
        assertEquals("GET /c", manual.selectedStep().name());
    }
}
