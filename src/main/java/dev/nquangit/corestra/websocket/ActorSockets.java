package dev.nquangit.corestra.websocket;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.shadow.ShadowEngine;
import dev.nquangit.corestra.shadow.ShadowRequest;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * "Open this WebSocket as actors": the captured upgrade request is rendered once per actor the way Access Testing and
 * Shadow replay do ({@link ShadowEngine.Preparer}: log in if needed, strip the captured identity, apply the actor's
 * auth), each copy opens its own socket, typed messages go to every open socket, filled with that actor's values
 * ({@link Renderer}), and what comes back is kept per actor.
 * Memory only; nothing is judged.
 */
public final class ActorSockets implements AutoCloseable {
    /** Messages kept per actor; older ones are dropped. */
    static final int MAX_MESSAGES = 2000;
    /** Characters kept per message. */
    static final int MAX_TEXT = 65_536;

    public enum State { CONNECTING, OPEN, FAILED, CLOSED }

    /** {@code NOTE} = what happened to the socket or a message (reconnected, closed by the server, not opened, not sent). */
    public enum Direction { SENT, RECEIVED, NOTE }

    /** One message: {@code text} is the payload, or {@code (binary, N bytes) <hex>} for binary frames. */
    public record Message(Direction direction, String text, boolean binary, Instant at) { }

    /** An open socket. */
    public interface Connection {
        void send(String text);

        void close();
    }

    /** What a socket reports. */
    public interface Listener {
        void text(String text);

        void binary(byte[] payload);

        void closed();
    }

    /** Opens a socket from an upgrade request; throws {@link IllegalStateException} with a readable reason when it cannot. */
    public interface Connector {
        Connection open(ShadowRequest upgrade, Listener listener);
    }

    /** Fills a typed message with an actor's values right before it is sent to that actor's socket. */
    public interface Renderer {
        /**
         * May wait for a fresh TOTP code.
         *
         * @param note receives what the user must know although the message is sent
         * @throws IllegalStateException saying why the message must not be sent as this actor
         */
        String render(String actorId, String text, Consumer<String> note);
    }

    /** Names of the actors a message was sent as, and of those it was not (their column says why). */
    public record Sent(List<String> to, List<String> notTo) { }

    /** The kept messages and how many were ever logged, read together. */
    public record Log(long total, List<Message> messages) { }

    /** One actor's socket and messages. */
    public final class Lane implements Listener {
        private final String actorId;
        private final String name;
        private final List<Message> messages = new ArrayList<>();
        private long total;
        private volatile State state = State.CONNECTING;
        private volatile String detail = "";
        private volatile Connection connection;

        private Lane(String actorId, String name, Lane previous) {
            this.actorId = actorId;
            this.name = name;
            if (previous == null) return;
            messages.addAll(previous.messages()); // Reconnect continues the log
            messages.add(new Message(Direction.NOTE, "reconnected", false, clock.instant()));
            total = messages.size();
        }

        public String actorId() { return actorId; }

        public String name() { return name; }

        public State state() { return state; }

        /** Why it failed, or the upgrade request sent (for the tooltip). */
        public String detail() { return detail; }

        public List<Message> messages() {
            synchronized (messages) {
                return List.copyOf(messages);
            }
        }

        /** Messages ever logged here, dropped ones included: a view appends only what is new. */
        public long total() {
            synchronized (messages) {
                return total;
            }
        }

        public Log log() {
            synchronized (messages) {
                return new Log(total, List.copyOf(messages));
            }
        }

        @Override
        public void text(String text) {
            add(new Message(Direction.RECEIVED, clip(text), false, clock.instant()));
        }

        @Override
        public void binary(byte[] payload) {
            byte[] bytes = payload == null ? new byte[0] : payload;
            String hex = HexFormat.of().formatHex(bytes, 0, Math.min(bytes.length, 256));
            add(new Message(Direction.RECEIVED, "(binary, " + bytes.length + " bytes) " + hex + (bytes.length > 256 ? "…" : ""),
                    true, clock.instant()));
        }

        @Override
        public void closed() {
            if (state == State.OPEN) note("closed by the server");
            if (state == State.OPEN || state == State.CONNECTING) state = State.CLOSED;
            changed();
        }

        private void add(Message message) {
            synchronized (messages) {
                messages.add(message);
                total++;
                if (messages.size() > MAX_MESSAGES) messages.removeFirst();
            }
            changed();
        }

        private void note(String text) {
            add(new Message(Direction.NOTE, text, false, clock.instant()));
        }

        private boolean send(String template) {
            if (state != State.OPEN) {
                note("not sent: the socket is " + (state == State.CONNECTING ? "still connecting" : "not open"));
                return false;
            }
            String text;
            try {
                // Stored values may be one char per byte: read back the bytes that go out, so the log shows what was sent.
                text = new String(WireText.bytes(WireText.of(renderer.render(actorId, template, this::note))), StandardCharsets.UTF_8);
            } catch (RuntimeException problem) {
                String reason = Objects.requireNonNullElse(problem.getMessage(), problem.getClass().getSimpleName());
                note("not sent: " + reason);
                CorestraLog.warn(CorestraLog.Area.WEBSOCKET, name, "WebSocket message not sent as " + name + ": " + reason, null);
                return false;
            }
            Connection open = connection;
            if (state != State.OPEN || open == null) { // waiting for a TOTP code can take half a minute
                note("not sent: the socket closed before the message was ready");
                return false;
            }
            try {
                open.send(text);
            } catch (RuntimeException failure) {
                state = State.FAILED;
                detail = "send failed: " + failure.getMessage();
                note(detail);
                return false;
            }
            add(new Message(Direction.SENT, clip(text), false, clock.instant()));
            return true;
        }

        private void shut() {
            Connection open = connection;
            connection = null;
            if (state == State.OPEN || state == State.CONNECTING) state = State.CLOSED; // first: this close is ours, not the server's
            if (open != null) {
                try {
                    open.close();
                } catch (RuntimeException ignored) {
                    // already gone
                }
            }
        }
    }

    private final ShadowEngine.Preparer preparer;
    private final Connector connector;
    private final Renderer renderer;
    private final Function<String, String> names;
    private final Clock clock;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile List<Lane> lanes = List.of();
    /** Bumped by every {@link #close()}; a connect run stops when it changes. */
    private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * @param preparer  renders the upgrade request as an actor ({@code ShadowPreparer})
     * @param connector opens a socket ({@link MontoyaSocketConnector} in Burp)
     * @param renderer  fills a typed message per actor ({@link ActorMessages})
     * @param names     Auth Profile id → name
     */
    public ActorSockets(ShadowEngine.Preparer preparer, Connector connector, Renderer renderer,
                        Function<String, String> names, Clock clock) {
        this.preparer = Objects.requireNonNull(preparer);
        this.connector = Objects.requireNonNull(connector);
        this.renderer = Objects.requireNonNull(renderer);
        this.names = Objects.requireNonNull(names);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Whether request headers ask for a WebSocket upgrade. */
    public static boolean isUpgrade(List<String> headers) {
        return headers.stream().anyMatch(line -> {
            int colon = line.indexOf(':');
            return colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase("Upgrade")
                    && line.substring(colon + 1).strip().equalsIgnoreCase("websocket");
        });
    }

    /** Calls {@code listener} (on any thread) after every change. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public List<Lane> lanes() {
        return lanes;
    }

    /** Closes the current sockets, then opens one per actor in order. Blocks (logins, upgrades): call off the EDT. */
    public void connect(ShadowRequest upgrade, List<String> actorIds) {
        close();
        int run = generation.get();
        List<Lane> fresh = new ArrayList<>();
        for (String id : actorIds) fresh.add(new Lane(id, Objects.requireNonNullElse(names.apply(id), id),
                lanes.stream().filter(lane -> lane.actorId.equals(id)).findFirst().orElse(null)));
        lanes = List.copyOf(fresh);
        changed();
        for (Lane lane : fresh) {
            if (generation.get() != run) { // closed meanwhile (drawer closed, unload): open nothing more
                lane.state = State.CLOSED;
                continue;
            }
            try {
                ShadowRequest prepared = preparer.prepare(lane.actorId, upgrade);
                lane.detail = WireText.readable(new String(prepared.raw(), StandardCharsets.ISO_8859_1));
                lane.connection = connector.open(prepared, lane);
                if (generation.get() != run) {
                    lane.shut(); // close() ran while this upgrade was in flight: nobody owns the socket any more
                    lane.state = State.CLOSED;
                } else if (lane.state == State.CONNECTING) { // the server may already have closed it
                    lane.state = State.OPEN;
                    CorestraLog.info(CorestraLog.Area.WEBSOCKET, lane.name, "Opened WebSocket " + upgrade.url() + " as " + lane.name, null);
                }
            } catch (RuntimeException failure) {
                lane.state = State.FAILED;
                lane.detail = Objects.requireNonNullElse(failure.getMessage(), failure.getClass().getSimpleName());
                lane.note("not opened: " + lane.detail);
                CorestraLog.warn(CorestraLog.Area.WEBSOCKET, lane.name, "WebSocket not opened as " + lane.name + ": " + lane.detail,
                        CorestraLog.describe(failure));
            }
            changed();
        }
        changed();
    }

    /** Sends {@code text} to every open socket, filled with that socket's actor's values. May block: call off the EDT. */
    public Sent send(String text) {
        List<String> to = new ArrayList<>();
        List<String> notTo = new ArrayList<>();
        for (Lane lane : lanes) (lane.send(text) ? to : notTo).add(lane.name);
        return new Sent(List.copyOf(to), List.copyOf(notTo));
    }

    @Override
    public void close() {
        generation.incrementAndGet();
        for (Lane lane : lanes) lane.shut();
        changed();
    }

    private void changed() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {
                // a view's problem never stops the sockets
            }
        }
    }

    private static String clip(String text) {
        String value = Objects.requireNonNullElse(text, "");
        return value.length() > MAX_TEXT ? value.substring(0, MAX_TEXT) + "… (" + value.length() + " chars)" : value;
    }
}
