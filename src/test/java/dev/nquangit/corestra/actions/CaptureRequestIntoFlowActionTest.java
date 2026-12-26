package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.requests.HttpRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CaptureRequestIntoFlowActionTest {
    @Test
    void defaultNameKeepsTheCompleteRequestPath() {
        String path = "/" + "segment/".repeat(20);
        HttpRequest request = (HttpRequest) Proxy.newProxyInstance(
                HttpRequest.class.getClassLoader(), new Class<?>[]{HttpRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "method" -> "GET";
                    case "path" -> path;
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        assertEquals("GET " + path, CaptureRequestIntoFlowAction.defaultName(request));
    }

    @Test
    void aVirtualHostDifferentFromTheServiceIsKeptOnCapture() {
        var vhost = dev.nquangit.corestra.integration.ManualTestMessages.request(
                dev.nquangit.corestra.integration.ManualTestMessages.service("10.0.0.5", 443, true), "GET", "/",
                java.util.List.of(dev.nquangit.corestra.integration.ManualTestMessages.header("Host", "app.internal"),
                        dev.nquangit.corestra.integration.ManualTestMessages.header("Accept", "*/*")), "");
        var plain = dev.nquangit.corestra.integration.ManualTestMessages.request(
                dev.nquangit.corestra.integration.ManualTestMessages.service("api.test", 8443, true), "GET", "/",
                java.util.List.of(dev.nquangit.corestra.integration.ManualTestMessages.header("Host", "API.test:8443")), "");

        assertEquals(java.util.List.of("Host: app.internal", "Accept: */*"),
                CaptureRequestIntoFlowAction.toTemplate(vhost).headerLines());
        assertEquals(java.util.List.of(), CaptureRequestIntoFlowAction.toTemplate(plain).headerLines());
    }

    @Test
    void captureKeepsTheHttpVersionAndBinaryBodyBytes() {
        byte[] bytes = {'-', '-', 'b', '\r', '\n', (byte) 0xff, (byte) 0xd8, 0, 'x'};
        var service = dev.nquangit.corestra.integration.ManualTestMessages.service("api.test", 443, true);
        HttpRequest text = dev.nquangit.corestra.integration.ManualTestMessages.request(service, "POST", "/up",
                java.util.List.of(), "{\"name\":\"caf\u00c3\u00a9\"}");
        HttpRequest binary = dev.nquangit.corestra.integration.ManualTestMessages.proxy(HttpRequest.class, (p, m, a) -> switch (m.getName()) {
            case "httpVersion" -> "HTTP/2";
            case "body" -> dev.nquangit.corestra.integration.ManualTestMessages.bytes(bytes);
            default -> m.invoke(text, a);
        });

        var captured = CaptureRequestIntoFlowAction.toTemplate(binary);
        assertEquals("HTTP/2", captured.httpVersion());
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, captured.rawBody());
        assertEquals("HTTP/1.1", CaptureRequestIntoFlowAction.toTemplate(text).httpVersion());
        org.junit.jupiter.api.Assertions.assertNull(CaptureRequestIntoFlowAction.toTemplate(text).rawBody(), "UTF-8 text keeps no raw copy");
    }

    @Test
    void aRequestWithoutATargetServiceIsRefusedInsteadOfGoingToExampleCom() {
        HttpRequest noService = dev.nquangit.corestra.integration.ManualTestMessages.request(null, "GET", "/", java.util.List.of(), "");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> CaptureRequestIntoFlowAction.toTemplate(noService));
    }
}
