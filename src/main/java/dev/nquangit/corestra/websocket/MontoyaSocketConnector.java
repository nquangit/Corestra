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
import dev.nquangit.corestra.shadow.ShadowRequest;

import java.util.Locale;
import java.util.Objects;

/**
 * Opens extension WebSockets through Burp ({@code api.websockets().createWebSocket(HttpRequest)}): the whole upgrade request
 * is sent as given, so the actor's headers and cookies go with it. Montoya registers the message handler only after the
 * socket exists, so a message the server pushes in that instant can be missed.
 */
public final class MontoyaSocketConnector implements ActorSockets.Connector {
    private final MontoyaApi api;

    public MontoyaSocketConnector(MontoyaApi api) {
        this.api = Objects.requireNonNull(api);
    }

    @Override
    public ActorSockets.Connection open(ShadowRequest upgrade, ActorSockets.Listener listener) {
        HttpRequest request = HttpRequest.httpRequest(HttpService.httpService(upgrade.host(), upgrade.port(), upgrade.secure()),
                ByteArray.byteArray(upgrade.raw()));
        ExtensionWebSocketCreation creation = api.websockets().createWebSocket(request);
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
                listener.text(message.payload());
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
                socket.sendTextMessage(text);
            }

            @Override
            public void close() {
                socket.close();
            }
        };
    }
}
