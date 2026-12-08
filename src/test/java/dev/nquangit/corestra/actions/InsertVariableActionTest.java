package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.http.transform.Totp;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InsertVariableActionTest {
    private static final String URI = "otpauth://totp/Corestra:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void spliceInsertsAtCaretOrReplacesSelectionWithClampedOffsets() {
        byte[] raw = "GET /a HTTP/1.1\r\n".getBytes(StandardCharsets.UTF_8);
        assertEquals("GET /a{{auth.id}} HTTP/1.1\r\n", text(InsertVariableAction.splice(raw, 6, 6, "{{auth.id}}")));
        assertEquals("GET {{auth.id}} HTTP/1.1\r\n", text(InsertVariableAction.splice(raw, 4, 6, "{{auth.id}}")));
        assertEquals("GET /a HTTP/1.1\r\nX", text(InsertVariableAction.splice(raw, 999, 999, "X")));
        assertEquals("XGET /a HTTP/1.1\r\n", text(InsertVariableAction.splice(raw, -5, -1, "X")));
    }

    @Test
    void variablesOfferTotpPlaceholdersWithLiveCodeAndMaskSecrets() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("auth.token", "eyJhbGciOi");
        values.put("credentials.password", "hunter2");
        values.put("credentials.otp", URI);
        List<InsertVariableAction.Variable> variables = InsertVariableAction.variables(values, 59_000);

        assertEquals(List.of("{{auth.token}}", "{{credentials.password}}", "{{totp:credentials.otp}}"),
                variables.stream().map(InsertVariableAction.Variable::placeholder).toList());
        assertTrue(variables.get(1).detail().startsWith("••••••"), variables.get(1).detail());
        assertEquals("TOTP " + Totp.code(URI, 59_000) + " · 1s", variables.get(2).detail());
    }

    @Test
    void previewShortensLongValuesOnOneLine() {
        assertEquals("a b", InsertVariableAction.preview("session.x", "a\n b"));
        assertEquals("(empty)", InsertVariableAction.preview("session.x", ""));
        assertTrue(InsertVariableAction.preview("session.x", "y".repeat(60)).endsWith("…"));
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
