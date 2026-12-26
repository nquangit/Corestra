package dev.nquangit.corestra.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ResponseDebugHeadersTest {
    @AfterEach
    void off() {
        ResponseDebugHeaders.setEnabled(false);
    }

    @Test
    void offByDefault() {
        assertFalse(ResponseDebugHeaders.isEnabled());
    }

    @Test
    void boundSessionShowsTheProfileUsedTheBindAndWhatWasInjected() {
        var note = new ResponseDebugHeaders.Note("[ida] phuongdv2", "General", "scope", "REPEATER", 3, 2,
                List.of("Rule 'Csrf': skipped — context variable 'csrf' not found"), true);

        Map<String, String> headers = ResponseDebugHeaders.headers(note, "re-login, resent");

        assertEquals("[ida] phuongdv2", headers.get(ResponseDebugHeaders.SESSION));
        assertEquals("General -> [ida] phuongdv2", headers.get(ResponseDebugHeaders.BOUND));
        assertEquals("tool=REPEATER; selected-by=scope; generation=3; rules=2 applied, 1 skipped (Csrf); "
                + "templates=rendered; relogin=re-login, resent", headers.get(ResponseDebugHeaders.DETAIL));
    }

    @Test
    void unboundAndUnmatchedRequestsSaySoWithoutABindHeader() {
        Map<String, String> plain = ResponseDebugHeaders.headers(
                new ResponseDebugHeaders.Note("Alice", "Alice", "scope", "PROXY", 1, 1, List.of(), false), null);
        Map<String, String> none = ResponseDebugHeaders.headers(ResponseDebugHeaders.Note.none("PROXY"), null);

        assertFalse(plain.containsKey(ResponseDebugHeaders.BOUND));
        assertEquals("tool=PROXY; selected-by=scope; generation=1; rules=1 applied", plain.get(ResponseDebugHeaders.DETAIL));
        assertEquals("none (no session profile matched)", none.get(ResponseDebugHeaders.SESSION));
        assertEquals("tool=PROXY", none.get(ResponseDebugHeaders.DETAIL));
    }

    @Test
    void theTargetCannotAddItsOwnCopies() {
        var note = new ResponseDebugHeaders.Note("Alice", "Alice", "scope", "PROXY", 1, 1, List.of(), false);
        var response = ResponseDebugHeaders.apply(ManualTestMessages.response("HTTP/1.1 200 OK\r\nx-corestra-session: Admin\r\n"
                + "X-Corestra-Session-Bound: Alice -> Admin\r\nX-Corestra-Session: Admin\r\n\r\nok"), note, null);
        assertEquals(List.of("X-Corestra-Session: Alice", "X-Corestra-Session-Detail: tool=PROXY; selected-by=scope; generation=1; rules=1 applied"),
                response.headers().stream().map(h -> h.name() + ": " + h.value()).toList());
    }

    @Test
    void valuesNeverBreakTheHeaderLine() {
        var note = new ResponseDebugHeaders.Note("Evil\r\nX-Injected: 1", "Evil\r\nX-Injected: 1", "scope", "PROXY", 1, 0,
                List.of(), false);

        assertEquals("Evil  X-Injected: 1", ResponseDebugHeaders.headers(note, null).get(ResponseDebugHeaders.SESSION));
    }
}
