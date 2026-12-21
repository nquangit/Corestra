package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WhoamiRequestTextTest {
    @Test
    void parsesTargetHeadersAndBodyAndFormatsBack() {
        StoredRequestTemplate request = WhoamiRequestText.parse("http://api.test:8080",
                "post /graphql HTTP/1.1\r\nContent-Type: application/json\r\n\r\n{\"query\":\"{me{id}}\"}");
        assertEquals(new StoredRequestTemplate("POST", "http", "api.test", 8080, "/graphql",
                List.of("Content-Type: application/json"), "{\"query\":\"{me{id}}\"}"), request);
        assertEquals("http://api.test:8080", WhoamiRequestText.target(request));
        assertEquals(request, WhoamiRequestText.parse(WhoamiRequestText.target(request), WhoamiRequestText.raw(request)));
    }

    @Test
    void targetComesFromAFullUrlOrTheHostHeader() {
        StoredRequestTemplate fromUrl = WhoamiRequestText.parse("", "GET https://api.test/v1/me?x=1");
        assertEquals("api.test", fromUrl.host());
        assertEquals(443, fromUrl.port());
        assertEquals("/v1/me?x=1", fromUrl.pathAndQuery());
        assertEquals("https://api.test", WhoamiRequestText.target(fromUrl));
        assertEquals("api.test", WhoamiRequestText.parse(" ", "GET /me HTTP/1.1\nHost: api.test").host());
    }

    @Test
    void blankMeansNoWhoamiAndMistakesAreNamed() {
        assertNull(WhoamiRequestText.parse("https://x", "  "));
        assertEquals("", WhoamiRequestText.raw(null));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> WhoamiRequestText.parse("", "GET /me"))
                .getMessage().contains("target"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> WhoamiRequestText.parse("https://x", "GET"))
                .getMessage().contains("first line"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> WhoamiRequestText.parse("ftp://x", "GET /me"))
                .getMessage().contains("http(s)"));
    }
}
