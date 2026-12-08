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
}
