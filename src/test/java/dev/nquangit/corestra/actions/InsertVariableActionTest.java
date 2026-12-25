package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.http.transform.Totp;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import org.junit.jupiter.api.Test;

import javax.swing.JTextArea;
import java.lang.reflect.Proxy;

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
    void variablesOfferTotpPlaceholdersWithLiveCodeAndRawValues() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("auth.token", "eyJhbGciOi");
        values.put("credentials.password", "hunter2");
        values.put("credentials.otp", URI);
        List<InsertVariableAction.Variable> variables = InsertVariableAction.variables(values, 59_000);

        assertEquals(List.of("{{auth.token}}", "{{credentials.password}}", "{{totp:credentials.otp}}"),
                variables.stream().map(InsertVariableAction.Variable::placeholder).toList());
        assertEquals("hunter2", variables.get(1).detail());
        assertEquals("TOTP " + Totp.code(URI, 59_000) + " · 1s", variables.get(2).detail());
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock("ProfileValues")
    void anyProfileIsOfferedWithoutASessionUnderShortNames() {
        dev.nquangit.corestra.http.transform.ProfileValues.install(() -> List.of(
                new dev.nquangit.corestra.http.transform.ProfileValues.Profile("Alice Smith", java.util.Set.of("credentials"), true, 0,
                        Map.of("credentials.otp", URI))));
        try {
            var variable = InsertVariableAction.profileVariables(59_000).get("Alice Smith").getFirst();
            assertEquals("{{totp:profile.alice-smith.credentials.otp}}", variable.placeholder());
            assertEquals("totp:credentials.otp", InsertVariableAction.shortName(variable));
            var options = InsertVariableAction.options(new InsertVariableAction.Offer(null, List.of()), v -> { });
            assertEquals(List.of(InsertVariableAction.PROFILES_GROUP), options.stream().map(o -> o.label()).toList());
        } finally {
            dev.nquangit.corestra.http.transform.ProfileValues.reset();
        }
    }

    @Test
    void previewShowsOnlyTheStartOfLongValues() {
        assertEquals("a\n b", InsertVariableAction.preview("session.x", "a\n b"));
        assertEquals("(empty)", InsertVariableAction.preview("session.x", ""));
        assertEquals("yyyyyyyy…", InsertVariableAction.preview("session.x", "y".repeat(60)));
        assertEquals("secret", InsertVariableAction.preview("credentials.password", "secret"));
    }

    @Test
    void writesIntoTheVisibleEditorTextOverTheSelectionCapturedWhenInvoked() {
        // Pretty view: the editor shows reformatted JSON (and "ư" is one character but two UTF-8 bytes),
        // so the visible offsets don't match the raw request bytes.
        JTextArea area = new JTextArea("POST /a HTTP/1.1\n\n{\n  \"name\": \"Hưng\",\n  \"id\": \"42\"\n}");
        int start = area.getText().indexOf("42");
        area.select(start, start + 2);
        InsertVariableAction.Target target = InsertVariableAction.target(requestEditor(), area);
        area.select(0, 0); // the picker took focus; the live selection no longer matters

        InsertVariableAction.insert(target, "{{auth.id}}", area);

        assertEquals("POST /a HTTP/1.1\n\n{\n  \"name\": \"Hưng\",\n  \"id\": \"{{auth.id}}\"\n}", area.getText());
    }

    @Test
    void insertsAtTheCapturedCaretWithoutSelection() {
        JTextArea area = new JTextArea("GET /a HTTP/1.1\nX-Token: \n");
        area.setCaretPosition(area.getText().indexOf('\n', 16));
        InsertVariableAction.Target target = InsertVariableAction.target(requestEditor(), area);
        area.setCaretPosition(0);

        InsertVariableAction.insert(target, "{{auth.token}}", area);

        assertEquals("GET /a HTTP/1.1\nX-Token: {{auth.token}}\n", area.getText());
    }

    private static MessageEditorHttpRequestResponse requestEditor() {
        return (MessageEditorHttpRequestResponse) Proxy.newProxyInstance(
                MessageEditorHttpRequestResponse.class.getClassLoader(), new Class<?>[]{MessageEditorHttpRequestResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "selectionContext" -> MessageEditorHttpRequestResponse.SelectionContext.REQUEST;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void everyKeyOfferedForATextBoxCanBeReadWhenItIsFilled() {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (String key : List.of("auth.token", "credentials.mật khẩu", "credentials.my key", "auth.cookie.a:b", "credentials.a|b", "credentials.{x}")) values.put(key, "v");
        values.put("credentials.mã otp", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP");
        List<String> offered = InsertVariableAction.union(List.of(Map.entry("Alice", values))).stream()
                .map(InsertVariableAction.Variable::placeholder).toList();
        assertEquals(List.of("{{auth.token}}", "{{credentials.mật khẩu}}", "{{credentials.my key}}", "{{auth.cookie.a:b}}",
                "{{totp:credentials.mã otp}}"), offered);
        for (String placeholder : offered) {
            assertEquals(List.of(), RequestTemplateRenderer.malformed(placeholder));
            assertEquals(List.of(), RequestTemplateRenderer.renderAll(placeholder, values, 59_000).unresolved(), placeholder);
        }
        assertEquals("\"V\"", RequestTemplateRenderer.renderAll("\"{{ credentials.my key | uppercase }}\"", values, 0).text());
    }

    @Test
    void runtimeTemplatesAreFoldedIntoOneRowAfterSessionVariables() {
        java.util.List<InsertVariableAction.Variable> variables = new java.util.ArrayList<>();
        variables.add(new InsertVariableAction.Variable("{{session.token}}", "abc"));
        variables.addAll(InsertVariableAction.RUNTIME);
        InsertVariableAction.Offer offer = new InsertVariableAction.Offer(null, variables);
        var options = InsertVariableAction.options(offer, v -> { });
        assertEquals(2, options.size());
        assertEquals("{{session.token}}", options.get(0).label());
        assertEquals(InsertVariableAction.RUNTIME.size(), options.get(1).children().size());
        assertTrue(options.get(1).folder());
    }
}
