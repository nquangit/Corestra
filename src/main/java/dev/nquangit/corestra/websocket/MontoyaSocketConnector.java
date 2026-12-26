package dev.nquangit.corestra.websocket;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.websocket.BinaryMessage;
import burp.api.montoya.websocket.TextMessage;
import burp.api.montoya.websocket.extension.ExtensionWebSocket;
import burp.api.montoya.websocket.extension.ExtensionWebSocketCreation;
import burp.api.montoya.websocket.extension.ExtensionWebSocketCreationStatus;
import burp.api.montoya.websocket.extension.ExtensionWebSocketMessageHandler;
import dev.nquangit.corestra.diagnostics.UiThreadGuard;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.shadow.ShadowRequest;

import javax.swing.SwingUtilities;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Opens extension WebSockets through Burp ({@code api.websockets().createWebSocket(HttpRequest)}): the whole upgrade request
 * is sent as given, so the actor's headers and cookies go with it. Montoya registers the message handler only after the
 * socket exists, so a message the server pushes in that instant can be missed.
 */
public final class MontoyaSocketConnector implements ActorSockets.Connector {
    private final Function<HttpRequest, ExtensionWebSocketCreation> creator;
    private final CorestraTrafficOrigin origin;

    /** @param origin marks the upgrade as Corestra traffic, so Session Handler, Auto Trigger, Shadow and Global Retry skip it */
    public MontoyaSocketConnector(MontoyaApi api, CorestraTrafficOrigin origin) {
        this(Objects.requireNonNull(api).websockets()::createWebSocket, origin);
    }

    MontoyaSocketConnector(Function<HttpRequest, ExtensionWebSocketCreation> creator, CorestraTrafficOrigin origin) {
        this.creator = Objects.requireNonNull(creator);
        this.origin = Objects.requireNonNull(origin);
    }

    @Override
    public ActorSockets.Connection open(ShadowRequest upgrade, ActorSockets.Listener listener) {
        HttpRequest request = HttpRequest.httpRequest(HttpService.httpService(upgrade.host(), upgrade.port(), upgrade.secure()),
                ByteArray.byteArray(upgrade.raw()));
        // Burp passes the upgrade through the extensions' HTTP handlers while createWebSocket runs: the origin marker
        // (stripped by CorestraTrafficOrigin before it leaves) makes every Corestra live handler leave it alone.
        ExtensionWebSocketCreation creation = origin.send(request, creator);
        if (creation.status() != ExtensionWebSocketCreationStatus.SUCCESS || creation.webSocket().isEmpty()) {
            String response = creation.upgradeResponse()
                    .map(r -> " (server answered " + r.statusCode() + " " + r.reasonPhrase() + ")").orElse("");
            throw new IllegalStateException("Burp could not open the WebSocket: "
                    + creation.status().name().toLowerCase(Locale.ROOT).replace('_', ' ') + response);
        }
        ExtensionWebSocket socket = creation.webSocket().get();
        socket.registerMessageHandler(new ExtensionWebSocketMessageHandler() {
            @Override
            public void textMessageReceived(TextMessage message) {
                listener.text(WireText.readable(message.payload())); // Burp hands over one char per byte
            }

            @Override
            public void binaryMessageReceived(BinaryMessage message) {
                listener.binary(message.payload().getBytes());
            }

            @Override
            public void onClose() {
                listener.closed();
            }
        });
        return new ActorSockets.Connection() {
            @Override
            public void send(String text) {
                UiThreadGuard.check("WebSocket message sent");
                socket.sendTextMessage(WireText.of(text));
            }

            @Override
            public void close() {
                if (!SwingUtilities.isEventDispatchThread()) {
                    socket.close();
                    return;
                }
                // "Close sockets" and closing the drawer run on the UI thread, which must not wait for the network.
                Thread closer = new Thread(() -> {
                    try {
                        socket.close();
                    } catch (RuntimeException ignored) {
                        // already gone
                    }
                }, "corestra-websocket-close");
                closer.setDaemon(true);
                closer.start();
            }
        };
    }
}
