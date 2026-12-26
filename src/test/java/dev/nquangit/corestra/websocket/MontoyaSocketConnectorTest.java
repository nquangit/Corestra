package dev.nquangit.corestra.websocket;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import burp.api.montoya.websocket.TextMessage;
import burp.api.montoya.websocket.extension.ExtensionWebSocket;
import burp.api.montoya.websocket.extension.ExtensionWebSocketCreation;
import burp.api.montoya.websocket.extension.ExtensionWebSocketCreationStatus;
import burp.api.montoya.websocket.extension.ExtensionWebSocketMessageHandler;
import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.shadow.ShadowRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock("MontoyaObjectFactory")
class MontoyaSocketConnectorTest {
    private static final ShadowRequest UPGRADE = ShadowRequest.parse(true, "chat.test", 443, ("GET /ws HTTP/1.1\r\nHost: chat.test\r\n"
            + "Upgrade: websocket\r\nConnection: Upgrade\r\nCookie: sid=alice\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
    private MontoyaObjectFactory previous;

    @BeforeEach void setup() {
        previous = ObjectFactoryLocator.FACTORY;
        MontoyaObjectFactory base = ManualTestMessages.factory();
        ObjectFactoryLocator.FACTORY = ManualTestMessages.proxy(MontoyaObjectFactory.class, (p, m, a) -> m.getName().equals("byteArray")
                ? ManualTestMessages.bytes((byte[]) a[0]) : m.invoke(base, a));
    }

    @AfterEach void tearDown() {
        ObjectFactoryLocator.FACTORY = previous;
    }

    private static ExtensionWebSocketCreation creation(ExtensionWebSocketCreationStatus status, ExtensionWebSocket socket) {
        return ManualTestMessages.proxy(ExtensionWebSocketCreation.class, (p, m, a) -> switch (m.getName()) {
            case "status" -> status;
            case "webSocket" -> Optional.ofNullable(socket);
            case "upgradeResponse" -> Optional.empty();
            default -> null;
        });
    }

    @Test void upgradeIsSentAsCorestraOriginTrafficAndCloseUsesTheSocket() {
        CorestraTrafficOrigin origin = new CorestraTrafficOrigin();
        origin.activate();
        List<HttpRequest> sent = new ArrayList<>();
        List<Boolean> markedDuringOpen = new ArrayList<>();
        AtomicInteger closes = new AtomicInteger();
        ExtensionWebSocket socket = ManualTestMessages.proxy(ExtensionWebSocket.class, (p, m, a) -> {
            if (m.getName().equals("close")) closes.incrementAndGet();
            return null;
        });
        MontoyaSocketConnector connector = new MontoyaSocketConnector(request -> {
            sent.add(request);
            markedDuringOpen.add(origin.hasActiveMarker(request));
            return creation(ExtensionWebSocketCreationStatus.SUCCESS, socket);
        }, origin);

        ActorSockets.Connection connection = connector.open(UPGRADE, new ActorSockets.Listener() {
            @Override public void text(String text) { }
            @Override public void binary(byte[] payload) { }
            @Override public void closed() { }
        });

        assertEquals(List.of(true), markedDuringOpen, "the upgrade must carry a live Corestra-origin marker while Burp opens it");
        assertEquals("sid=alice", sent.getFirst().headerValue("Cookie"));
        assertEquals("chat.test", sent.getFirst().httpService().host());
        assertTrue(!origin.hasActiveMarker(sent.getFirst()), "the marker is released once the socket is open");
        connection.close();
        assertEquals(1, closes.get());
    }

    @Test void closingFromTheUiDoesNotWaitForTheSocketOnTheUiThread() throws Exception {
        CorestraTrafficOrigin origin = new CorestraTrafficOrigin();
        origin.activate();
        var closedOnUi = new java.util.concurrent.CompletableFuture<Boolean>();
        ExtensionWebSocket socket = ManualTestMessages.proxy(ExtensionWebSocket.class, (p, m, a) -> {
            if (m.getName().equals("close")) closedOnUi.complete(javax.swing.SwingUtilities.isEventDispatchThread());
            return null;
        });
        ActorSockets.Connection connection = new MontoyaSocketConnector(
                request -> creation(ExtensionWebSocketCreationStatus.SUCCESS, socket), origin).open(UPGRADE, null);

        javax.swing.SwingUtilities.invokeAndWait(connection::close);

        assertEquals(false, closedOnUi.get(5, java.util.concurrent.TimeUnit.SECONDS));
    }

    /** Burp sends the low byte of every char and hands over one char per byte (measured in Burp Professional 2026.12.4). */
    @Test void textCrossesBurpAsUtf8InBothDirections() {
        CorestraTrafficOrigin origin = new CorestraTrafficOrigin();
        origin.activate();
        List<byte[]> onTheWire = new ArrayList<>();
        List<String> received = new ArrayList<>();
        ExtensionWebSocketMessageHandler[] handler = new ExtensionWebSocketMessageHandler[1];
        ExtensionWebSocket socket = ManualTestMessages.proxy(ExtensionWebSocket.class, (p, m, a) -> {
            if (m.getName().equals("sendTextMessage")) {
                String text = (String) a[0];
                byte[] bytes = new byte[text.length()];
                for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) text.charAt(i);
                onTheWire.add(bytes);
            } else if (m.getName().equals("registerMessageHandler")) {
                handler[0] = (ExtensionWebSocketMessageHandler) a[0];
            }
            return null;
        });
        ActorSockets.Connection connection = new MontoyaSocketConnector(
                request -> creation(ExtensionWebSocketCreationStatus.SUCCESS, socket), origin).open(UPGRADE, new ActorSockets.Listener() {
            @Override public void text(String text) { received.add(text); }
            @Override public void binary(byte[] payload) { }
            @Override public void closed() { }
        });

        for (String text : List.of("Tú Quế 😀", "ú", "plain")) {
            connection.send(text);
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            assertEquals(text, new String(onTheWire.getLast(), StandardCharsets.UTF_8));
            handler[0].textMessageReceived(ManualTestMessages.proxy(TextMessage.class, (p, m, a) ->
                    m.getName().equals("payload") ? new String(utf8, StandardCharsets.ISO_8859_1) : null));
            assertEquals(text, received.getLast());
        }
    }

    @Test void failedUpgradeNamesTheStatus() {
        CorestraTrafficOrigin origin = new CorestraTrafficOrigin();
        origin.activate();
        MontoyaSocketConnector connector = new MontoyaSocketConnector(
                request -> creation(ExtensionWebSocketCreationStatus.NON_UPGRADE_RESPONSE, null), origin);
        var failure = assertThrows(IllegalStateException.class, () -> connector.open(UPGRADE, null));
        assertEquals("Burp could not open the WebSocket: non upgrade response", failure.getMessage());
    }
}
