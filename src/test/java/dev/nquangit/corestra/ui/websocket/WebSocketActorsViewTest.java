package dev.nquangit.corestra.ui.websocket;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.shadow.ShadowRequest;
import dev.nquangit.corestra.websocket.ActorSockets;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebSocketActorsViewTest {
    @Test
    void summaryNamesTheActorsNotSentTo() {
        assertEquals("Sent to 2 actor(s)", WebSocketActorsView.summary(new ActorSockets.Sent(List.of("Alice", "Bob"), List.of())));
        assertEquals("Sent to 1 actor(s) · not sent to 2: Anonymous, Bob (their columns say why)",
                WebSocketActorsView.summary(new ActorSockets.Sent(List.of("Alice"), List.of("Anonymous", "Bob"))));
    }

    @Test
    void sendRunsOffTheEdtKeepsTheTemplateAndShowsTheOutcome() throws Exception {
        List<String> sent = new ArrayList<>();
        CountDownLatch release = new CountDownLatch(1);
        ActorSockets sockets = new ActorSockets((actor, original) -> original, (request, listener) -> new ActorSockets.Connection() {
            @Override public void send(String text) { sent.add(text); }
            @Override public void close() { }
        }, (actor, text, note) -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            try { release.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            if (actor.equals("b")) throw new IllegalStateException("{{auth.token}}: 'Bob' has no value for auth.token");
            return "A1";
        }, id -> id.equals("a") ? "Alice" : "Bob", Clock.systemUTC());
        ShadowRequest upgrade = ShadowRequest.parse(true, "chat.test", 443,
                "GET /ws HTTP/1.1\r\nHost: chat.test\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        WebSocketActorsView view = edt(() -> new WebSocketActorsView(sockets, upgrade, () -> List.of(user("a", "Alice"), user("b", "Bob"))));
        sockets.connect(upgrade, List.of("a", "b"));
        JTextComponent box = edt(() -> all(view, JTextComponent.class).filter(t -> t.isEditable()).findFirst().orElseThrow());
        JButton send = edt(() -> all(view, JButton.class).filter(b -> b.getText().equals("Send to all")).findFirst().orElseThrow());
        assertTrue(edt(() -> {
            box.setText("{{auth.token}}");
            boolean ready = send.isEnabled();
            send.doClick(0);
            return ready;
        }));
        assertFalse(edt(send::isEnabled), "one send at a time");
        JButton connect = edt(() -> all(view, JButton.class).filter(b -> b.getText().equals("Connect")).findFirst().orElseThrow());
        assertFalse(edt(connect::isEnabled), "a Reconnect now would replace the columns the outcome is written to");
        release.countDown();
        for (int i = 0; i < 200 && !edt(send::isEnabled); i++) Thread.sleep(20);
        assertTrue(edt(connect::isEnabled));
        assertEquals(List.of("A1"), sent);
        assertEquals("{{auth.token}}", edt(box::getText));
        String shown = edt(() -> String.join("\n", all(view, JTextComponent.class).map(JTextComponent::getText).toList()));
        assertTrue(shown.contains("Sent to 1 actor(s) · not sent to 1: Bob (their columns say why)"), shown);
        assertTrue(shown.contains(" → A1"), shown);
        assertTrue(shown.contains(" — not sent: {{auth.token}}: 'Bob' has no value for auth.token"), shown);
    }

    private static AuthProfile user(String id, String name) {
        return new AuthProfile(id, name, "user", "p1", Map.of(), AuthState.empty(), true);
    }

    private static <T> T edt(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static <T extends Component> Stream<T> all(Component root, Class<T> type) {
        Stream<T> self = type.isInstance(root) ? Stream.of(type.cast(root)) : Stream.empty();
        return root instanceof Container c ? Stream.concat(self, Stream.of(c.getComponents()).flatMap(x -> all(x, type))) : self;
    }
}
