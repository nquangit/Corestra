package dev.nquangit.corestra.flow.rule;

import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.manual.ManualRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {{totp:key}} in Flowise inject templates and Manual Testing templates. */
class InjectValueTemplateTotpTest {
    static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    /** Renders and accepts the code of either side of a period boundary crossed during the call. */
    static void assertCurrentCode(String secret, String prefix, Supplier<String> render) {
        long before = System.currentTimeMillis();
        String rendered = render.get();
        long after = System.currentTimeMillis();
        assertTrue(List.of(prefix + Totp.code(secret, before), prefix + Totp.code(secret, after)).contains(rendered),
                rendered);
    }

    @Test
    void variableKeysReportTheSecretKeySoRequiredChecksStillWork() {
        assertEquals(List.of("credentials.otp", "user"),
                InjectValueTemplate.variableKeys("{{totp:credentials.otp}}-{{user}}"));
    }

    @Test
    void renderReplacesThePlaceholderWithTheCurrentCode() {
        assertCurrentCode(SECRET, "code=", () -> InjectValueTemplate.render("code={{ totp:credentials.otp }}",
                Map.of("credentials.otp", SECRET)));
        String uri = "otpauth://totp/x?secret=" + SECRET + "&digits=8";
        String rendered = InjectValueTemplate.render("{{totp:otp}}", Map.of("otp", uri));
        assertEquals(8, rendered.length());
    }

    @Test
    void renameKeepsTheTotpPrefix() {
        assertEquals("{{totp:credentials.mfa}} {{other}}", InjectValueTemplate.rename(
                "{{totp:credentials.otp}} {{other}}", Map.of("credentials.otp", "credentials.mfa")));
    }

    @Test
    void missingKeyAndBadSecretFailWithoutLeakingTheSecret() {
        assertThrows(IllegalArgumentException.class, () -> InjectValueTemplate.variableKeys("{{totp:}}"));
        assertThrows(IllegalArgumentException.class, () -> InjectValueTemplate.render("{{totp:otp}}", Map.of()));
        IllegalArgumentException bad = assertThrows(IllegalArgumentException.class,
                () -> InjectValueTemplate.render("{{totp:otp}}", Map.of("otp", "not!base32secret")));
        assertTrue(bad.getMessage().contains("'otp'"), bad.getMessage());
        assertFalse(bad.getMessage().contains("not!base32secret"), bad.getMessage());
    }

    @Test
    void manualTemplatesSupportPrefixAndTransformForms() {
        Map<String, String> variables = Map.of("otp", SECRET);
        assertCurrentCode(SECRET, "a=", () -> ManualRequestTemplate.render("a={{totp:otp}}", variables));
        assertCurrentCode(SECRET, "b=", () -> ManualRequestTemplate.render("b={{otp|totp}}", variables));
        assertThrows(IllegalArgumentException.class, () -> ManualRequestTemplate.render("{{totp:missing}}", variables));
    }
}
