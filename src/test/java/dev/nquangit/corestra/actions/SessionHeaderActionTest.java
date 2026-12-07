package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionHeaderActionTest {

    @Test
    void replacesExistingHeaderUsingItsOwnCase() {
        List<Object> calls = new ArrayList<>();
        SessionHeaderAction.apply(request(calls, "Host", "x-corestra-user"),
                new SessionHeaderChoice("Alice", "X-Corestra-User", "Alice"));
        assertEquals(List.of("x-corestra-user", "Alice"), calls);
    }

    @Test
    void addsHeaderWhenAbsent() {
        List<Object> calls = new ArrayList<>();
        SessionHeaderAction.apply(request(calls, "Host"), new SessionHeaderChoice("Bob", "X-Corestra-User", "Bob"));
        assertEquals(List.of("X-Corestra-User", "Bob"), calls);
    }

    private static HttpRequest request(List<Object> calls, String... headerNames) {
        List<HttpHeader> headers = new ArrayList<>();
        for (String name : headerNames) {
            headers.add(proxy(HttpHeader.class, (method, args) -> method.equals("name") ? name : null));
        }
        return proxy(HttpRequest.class, (method, args) -> {
            if (method.equals("headers")) return headers;
            if (method.equals("withHeader") && args.length == 2) {
                calls.add(args[0]);
                calls.add(args[1]);
            }
            return null;
        });
    }

    private interface Handler {
        Object invoke(String method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (p, m, a) -> handler.invoke(m.getName(), a == null ? new Object[0] : a));
    }
}
