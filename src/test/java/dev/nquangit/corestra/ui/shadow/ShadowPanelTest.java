package dev.nquangit.corestra.ui.shadow;

import dev.nquangit.corestra.shadow.ShadowConfig;
import dev.nquangit.corestra.shadow.ShadowEngine;
import dev.nquangit.corestra.shadow.ShadowRequest;
import dev.nquangit.corestra.shadow.ShadowStore;
import org.junit.jupiter.api.Test;

import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ShadowPanelTest {
    private final ShadowStore store = new ShadowStore();
    private final AtomicReference<ShadowConfig> config = new AtomicReference<>(new ShadowConfig(true, List.of("a", "b"),
            null, null, null, null, null, null, List.of(), 60, 200, 2, 0));
    private final ShadowEngine engine = new ShadowEngine(config::get, (actor, original) -> original, request -> null, store,
            id -> id, Clock.systemUTC(), millis -> { });
    private final List<String> sentToRepeater = new ArrayList<>();

    private ShadowPanel panel() throws Exception {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("a", "Alice");
        names.put("b", "Anonymous - App");
        names.put("c", "Carol");
        AtomicReference<ShadowPanel> panel = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panel.set(new ShadowPanel(store, engine, config::get, config::set, () -> names,
                null, new ShadowPanel.Destinations() {
                    @Override public void repeater(ShadowStore.Row row, byte[] request, String tabName) { sentToRepeater.add(tabName); }
                    @Override public void manualTesting(ShadowStore.Row row, Component anchor) { }
                })));
        return panel.get();
    }

    private static byte[] response(int status, String body) {
        return ("HTTP/1.1 " + status + " X\r\n\r\n" + body).getBytes(StandardCharsets.ISO_8859_1);
    }

    private void row(String host, ShadowStore.Marker alice) {
        ShadowRequest request = ShadowRequest.parse(true, host, 443, ("GET /x HTTP/1.1\r\nHost: " + host + "\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        ShadowStore.Row row = store.add(1, request, response(200, "ok"), List.of("a", "b"), List.of("Alice", "Anonymous - App"));
        store.update(row.id(), new ShadowStore.Result("a", "Alice", alice, ShadowStore.Message.of(request.raw(), response(200, "ok")), null));
        store.update(row.id(), new ShadowStore.Result("b", "Anonymous - App", ShadowStore.Marker.FAILED, null, "login failed: x"));
    }

    @Test
    void rowsShowEachActorNewestFirstAndFilter() throws Exception {
        ShadowPanel panel = panel();
        row("one.test", ShadowStore.Marker.SAME);
        row("two.test", ShadowStore.Marker.DIFFERENT);
        SwingUtilities.invokeAndWait(panel::refresh);
        assertEquals(2, panel.rowCount());
        assertEquals("https://two.test/x", panel.cell(0, 2), "newest first");
        assertEquals("200 · 2", panel.cell(1, 3));
        SwingUtilities.invokeAndWait(() -> find(panel, "Only same as original", JCheckBox.class).doClick());
        assertEquals(1, panel.rowCount());
        assertEquals("https://one.test/x", panel.cell(0, 2));
    }

    @Test
    void settingsEditsAreUnsavedUntilSaved() throws Exception {
        ShadowPanel panel = panel();
        assertFalse(panel.hasUnsavedChanges());
        SwingUtilities.invokeAndWait(() -> find(panel, "Carol", JCheckBox.class).doClick());
        assertTrue(panel.hasUnsavedChanges());
        assertEquals(List.of("a", "b"), config.get().actors(), "nothing saved yet");
        AtomicReference<Boolean> saved = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> saved.set(panel.saveChanges()));
        assertTrue(saved.get());
        assertEquals(List.of("a", "b", "c"), config.get().actors());
        assertTrue(config.get().enabled(), "the switch state is kept");
        assertFalse(panel.hasUnsavedChanges());
        panel.close();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Component> T find(Container root, String text, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && child instanceof javax.swing.AbstractButton button && (text.equals(button.getText()) || text.equals(button.getName()))) {
                return (T) child;
            }
            if (child instanceof Container container) {
                T found = find(container, text, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
