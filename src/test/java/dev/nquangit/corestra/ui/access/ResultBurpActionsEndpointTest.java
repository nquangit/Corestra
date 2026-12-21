package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResultBurpActionsEndpointTest {
    private static final StoredRequestTemplate TARGET =
            new StoredRequestTemplate("GET", "https", "app.example", 8443, "/api/me", List.of(), "");

    @Test
    void eachPartIsFiledUnderItsOwnHost() {
        assertEquals(new ResultBurpActions.Endpoint("app.example", 8443, true),
                ResultBurpActions.endpoint(TARGET, "GET /api/me HTTP/1.1\r\nHost: app.example:8443\r\n\r\n"));
        assertEquals(new ResultBurpActions.Endpoint("app.example", 8443, true),
                ResultBurpActions.endpoint(TARGET, "GET /api/me HTTP/1.1\r\nHost: app.example\r\n\r\n"),
                "the target host without a port keeps the target's port");
        assertEquals(new ResultBurpActions.Endpoint("idp.example", 443, true),
                ResultBurpActions.endpoint(TARGET, "POST /oauth/token HTTP/1.1\r\nhost: idp.example\r\n\r\n"),
                "a login step on another host gets that host and the scheme's default port");
        assertEquals(new ResultBurpActions.Endpoint("idp.example", 9000, true),
                ResultBurpActions.endpoint(TARGET, "POST /t HTTP/1.1\r\nHost: idp.example:9000\r\n\r\n"));
        assertEquals(new ResultBurpActions.Endpoint("other.example", 80, false),
                ResultBurpActions.endpoint(TARGET, "GET http://other.example/x HTTP/1.1\r\n\r\n"),
                "an absolute request line names scheme and host itself");
        assertEquals(new ResultBurpActions.Endpoint("::1", 8080, true),
                ResultBurpActions.endpoint(TARGET, "GET / HTTP/1.1\r\nHost: [::1]:8080\r\n\r\n"));
        assertEquals(new ResultBurpActions.Endpoint("app.example", 8443, true),
                ResultBurpActions.endpoint(TARGET, "GET / HTTP/1.1\r\n\r\n"), "no Host header: the target");
    }
}
