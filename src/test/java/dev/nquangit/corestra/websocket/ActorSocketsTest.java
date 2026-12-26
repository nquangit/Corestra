package dev.nquangit.corestra.websocket;

import dev.nquangit.corestra.shadow.ShadowRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActorSocketsTest {
    private static final ShadowRequest UPGRADE = ShadowRequest.parse(true, "chat.test", 443, ("GET /ws HTTP/1.1\r\nHost: chat.test\r\n"
            + "Upgrade: websocket\r\nConnection: Upgrade\r\nCookie: sid=captured\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));

    private final Map<String, ActorSockets.Listener> listeners = new HashMap<>();
    private final Map<String, List<String>> sent = new HashMap<>();
    private final List<String> openedWith = new ArrayList<>();
    private final AtomicInteger closed = new AtomicInteger();

    private ActorSockets sockets() {
        return sockets((actor, text, note) -> text);
    }

    private ActorSockets sockets(ActorSockets.Renderer renderer) {
        ActorSockets.Connector connector = (request, listener) -> {
            String actor = request.header("Cookie");
            openedWith.add(actor);
            if (actor.equals("sid=refused")) throw new IllegalStateException("upgrade refused: HTTP/1.1 403 Forbidden");
            listeners.put(actor, listener);
            return new ActorSockets.Connection() {
                @Override public void send(String text) { sent.computeIfAbsent(actor, k -> new ArrayList<>()).add(text); }
                @Override public void close() { closed.incrementAndGet(); }
            };
        };
        return new ActorSockets((actorId, original) -> {
            if (actorId.equals("broken")) throw new IllegalStateException("login failed: bad password");
            List<String> headers = original.headers().stream().filter(h -> !h.startsWith("Cookie:")).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            headers.add("Cookie: sid=" + actorId);
            return original.with(original.requestLine(), headers, original.body());
        }, connector, renderer, id -> "Name " + id, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    @Test
    void opensOneSocketPerActorWithItsOwnAuthAndSendsToEveryOpenOne() {
        ActorSockets sockets = sockets();
        AtomicInteger changes = new AtomicInteger();
        sockets.addListener(changes::incrementAndGet);
        sockets.connect(UPGRADE, List.of("alice", "bob", "broken", "refused"));
        assertEquals(List.of("sid=alice", "sid=bob", "sid=refused"), openedWith);
        List<ActorSockets.Lane> lanes = sockets.lanes();
        assertEquals(List.of("Name alice", "Name bob", "Name broken", "Name refused"), lanes.stream().map(ActorSockets.Lane::name).toList());
        assertEquals(ActorSockets.State.OPEN, lanes.get(0).state());
        assertEquals(ActorSockets.State.FAILED, lanes.get(2).state());
        assertEquals("login failed: bad password", lanes.get(2).detail());
        assertEquals("upgrade refused: HTTP/1.1 403 Forbidden", lanes.get(3).detail());

        assertEquals(2, sockets.send("{\"op\":\"me\"}").to().size());
        assertEquals(List.of("{\"op\":\"me\"}"), sent.get("sid=alice"));
        assertEquals(List.of("{\"op\":\"me\"}"), sent.get("sid=bob"));
        listeners.get("sid=bob").text("{\"user\":\"bob\"}");
        listeners.get("sid=bob").binary(new byte[]{1, 2, (byte) 0xff});
        List<ActorSockets.Message> bob = lanes.get(1).messages();
        assertEquals(3, bob.size());
        assertEquals(ActorSockets.Direction.SENT, bob.get(0).direction());
        assertEquals("{\"user\":\"bob\"}", bob.get(1).text());
        assertTrue(bob.get(2).binary());
        assertEquals("(binary, 3 bytes) 0102ff", bob.get(2).text());
        assertTrue(changes.get() > 0);

        listeners.get("sid=alice").closed();
        assertEquals(ActorSockets.State.CLOSED, lanes.get(0).state());
        assertEquals(1, sockets.send("x").to().size(), "only bob is still open");

        sockets.close();
        assertEquals(ActorSockets.State.CLOSED, lanes.get(1).state());
        assertEquals(2, closed.get());
        assertEquals(0, sockets.send("y").to().size());
    }

    @Test
    void reconnectClosesThePreviousSockets() {
        ActorSockets sockets = sockets();
        sockets.connect(UPGRADE, List.of("alice"));
        sockets.connect(UPGRADE, List.of("bob"));
        assertEquals(1, closed.get());
        assertEquals(List.of("Name bob"), sockets.lanes().stream().map(ActorSockets.Lane::name).toList());
    }

    @Test
    void reconnectContinuesTheLogOfTheSameActor() {
        ActorSockets sockets = sockets();
        sockets.connect(UPGRADE, List.of("alice"));
        sockets.send("one");
        sockets.connect(UPGRADE, List.of("alice", "refused"));
        assertEquals(List.of("one", "reconnected"), sockets.lanes().getFirst().messages().stream().map(ActorSockets.Message::text).toList());
        assertEquals(2, sockets.lanes().getFirst().total());
        assertEquals("not opened: upgrade refused: HTTP/1.1 403 Forbidden", sockets.lanes().get(1).messages().getFirst().text());
    }

    @Test
    void closingWhileConnectingClosesSocketsThatOpenAfterwards() {
        List<String> opened = new ArrayList<>();
        AtomicInteger closes = new AtomicInteger();
        ActorSockets[] holder = new ActorSockets[1];
        holder[0] = new ActorSockets((actorId, original) -> original, (request, listener) -> {
            opened.add("x");
            holder[0].close(); // the drawer closes while this upgrade is in flight
            return new ActorSockets.Connection() {
                @Override public void send(String text) { }
                @Override public void close() { closes.incrementAndGet(); }
            };
        }, (actor, text, note) -> text, id -> id, Clock.systemUTC());
        holder[0].connect(UPGRADE, List.of("alice", "bob"));
        assertEquals(1, opened.size(), "no further actor is opened after close");
        assertEquals(1, closes.get(), "the socket that opened after close is closed");
        assertTrue(holder[0].lanes().stream().allMatch(lane -> lane.state() == ActorSockets.State.CLOSED),
                holder[0].lanes().stream().map(l -> l.state().toString()).toList().toString());
        assertEquals(0, holder[0].send("x").to().size());
    }

    @Test
    void socketClosedDuringOpenStaysClosed() {
        ActorSockets sockets = new ActorSockets((actorId, original) -> original, (request, listener) -> {
            listener.closed(); // server hangs up before open() returns
            return new ActorSockets.Connection() {
                @Override public void send(String text) { throw new AssertionError("closed socket used"); }
                @Override public void close() { }
            };
        }, (actor, text, note) -> text, id -> id, Clock.systemUTC());
        sockets.connect(UPGRADE, List.of("alice"));
        assertEquals(ActorSockets.State.CLOSED, sockets.lanes().getFirst().state());
        assertEquals(0, sockets.send("x").to().size());
    }

    @Test
    void sendsEachActorItsOwnTextAndSaysWhoDidNotGetIt() {
        ActorSockets sockets = sockets((actor, text, note) -> {
            if (actor.equals("anon")) throw new IllegalStateException("{{auth.token}}: an Anonymous profile has no values");
            if (actor.equals("bob")) note.accept("Bob's login has expired");
            return text.replace("{{auth.token}}", "T-" + actor);
        });
        sockets.connect(UPGRADE, List.of("alice", "anon", "bob", "broken"));
        ActorSockets.Sent result = sockets.send("login {{auth.token}}");
        assertEquals(List.of("Name alice", "Name bob"), result.to());
        assertEquals(List.of("Name anon", "Name broken"), result.notTo());
        assertEquals(List.of("login T-alice"), sent.get("sid=alice"));
        assertEquals(List.of("login T-bob"), sent.get("sid=bob"));
        assertNull(sent.get("sid=anon"));
        assertEquals("not sent: the socket is not open", sockets.lanes().get(3).messages().getLast().text(), "every actor left out says why");
        assertEquals("login T-alice", sockets.lanes().get(0).messages().getFirst().text(), "the log shows the text really sent");
        ActorSockets.Message stopped = sockets.lanes().get(1).messages().getFirst();
        assertEquals(ActorSockets.Direction.NOTE, stopped.direction());
        assertEquals("not sent: {{auth.token}}: an Anonymous profile has no values", stopped.text());
        assertEquals(ActorSockets.State.OPEN, sockets.lanes().get(1).state(), "the socket itself is fine");
        assertEquals(List.of(ActorSockets.Direction.NOTE, ActorSockets.Direction.SENT),
                sockets.lanes().get(2).messages().stream().map(ActorSockets.Message::direction).toList());
    }

    @Test
    void theLogShowsAValueTakenFromAResponseAsText() {
        String stored = new String("Quế".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1); // as Burp reads it
        ActorSockets sockets = sockets((actor, text, note) -> text.replace("{{auth.name}}", stored));
        sockets.connect(UPGRADE, List.of("alice"));
        sockets.send("Tú {{auth.name}}");
        assertEquals("Tú Quế", sockets.lanes().getFirst().messages().getFirst().text());
    }

    @Test
    void aSocketClosedWhileItsMessageWasPreparedGetsNothing() {
        ActorSockets[] holder = new ActorSockets[1];
        holder[0] = sockets((actor, text, note) -> {
            holder[0].close(); // e.g. Close sockets during the wait for a fresh TOTP code
            return text;
        });
        holder[0].connect(UPGRADE, List.of("alice"));
        assertEquals(List.of("Name alice"), holder[0].send("x").notTo());
        assertNull(sent.get("sid=alice"));
        assertEquals("not sent: the socket closed before the message was ready", holder[0].lanes().getFirst().messages().getFirst().text());
    }

    @Test
    void recognisesUpgradeRequests() {
        assertTrue(ActorSockets.isUpgrade(UPGRADE.headers()));
        assertTrue(ActorSockets.isUpgrade(List.of("upgrade:  WebSocket")));
        assertFalse(ActorSockets.isUpgrade(List.of("Upgrade: h2c")));
        assertFalse(ActorSockets.isUpgrade(List.of()));
    }
}
