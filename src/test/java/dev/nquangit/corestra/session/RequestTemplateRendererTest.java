package dev.nquangit.corestra.session;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestTemplateRendererTest {
    @Test
    void rendersOrdinaryValuesVerbatim() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "Authorization: {{auth.header.Authorization}}", Map.of("auth.header.Authorization", "$token\\value"), 0);

        assertEquals("Authorization: $token\\value", rendered.text());
        assertEquals(List.of(), rendered.unresolved());
        assertTrue(rendered.changed());
    }

    @Test
    void allowsWhitespaceInsideBraces() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "X-CSRF: {{  session.csrf  }}", Map.of("session.csrf", "abc"), 0);

        assertEquals("X-CSRF: abc", rendered.text());
    }

    @Test
    void appliesPipedTransformsAndKeepsFailingOnesUnresolved() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "X-Id: {{runtime.randomHex.4 | uppercase}} P={{credentials.password|urlEncode}} T={{session.t|prefix:Bearer }}",
                Map.of("runtime.randomHex.4", "9f3a", "credentials.password", "P@ss", "session.t", "abc"), 0);
        assertEquals("X-Id: 9F3A P=P%40ss T=Bearer abc", rendered.text());

        RequestTemplateRenderer.Rendered failed = RequestTemplateRenderer.render(
                "{{session.t|noSuchTransform}}", Map.of("session.t", "abc"), 0);
        assertEquals(List.of("{{session.t|noSuchTransform}}"), failed.unresolved());
    }

    @Test
    void rendersTotpAtTheSuppliedTime() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "X-OTP: {{totp:credentials.otp}}",
                Map.of("credentials.otp", "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"), 59_000);

        assertEquals("X-OTP: 287082", rendered.text());
        assertTrue(rendered.changed());
    }

    @Test
    void keepsMissingPlaceholdersAndReportsEachOriginalOnceInOrder() {
        String text = "{{auth.missing}} {{ data.second }} {{auth.missing}}";

        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(text, Map.of(), 0);

        assertEquals(text, rendered.text());
        assertEquals(List.of("{{auth.missing}}", "{{ data.second }}"), rendered.unresolved());
        assertFalse(rendered.changed());
    }

    @Test
    void keepsInvalidTotpSecretUnresolved() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "{{totp:credentials.otp}}", Map.of("credentials.otp", "not!base32"), 59_000);

        assertEquals("{{totp:credentials.otp}}", rendered.text());
        assertEquals(List.of("{{totp:credentials.otp}}"), rendered.unresolved());
        assertFalse(rendered.changed());
    }

    @Test
    void leavesUnknownNamespacesAndBareNamespaceUntouched() {
        String text = "{{foo.value}} {{data}}";

        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                text, Map.of("foo.value", "wrong", "data", "wrong"), 0);

        assertEquals(text, rendered.text());
        assertEquals(List.of(), rendered.unresolved());
        assertFalse(rendered.changed());
    }

    @Test
    void doesNotRenderPlaceholdersIntroducedByValues() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "{{auth.first}}", Map.of("auth.first", "{{session.second}}", "session.second", "secret"), 0);

        assertEquals("{{session.second}}", rendered.text());
        assertTrue(rendered.changed());
    }

    @Test
    void detectsOnlyOwnedPlaceholders() {
        assertTrue(RequestTemplateRenderer.hasPlaceholder("x {{auth.token}} y"));
        assertTrue(RequestTemplateRenderer.hasPlaceholder("{{ totp:data.otp }}"));
        assertFalse(RequestTemplateRenderer.hasPlaceholder("{{foo.value}} {{data}}"));
        assertFalse(RequestTemplateRenderer.hasPlaceholder(null));
    }

    @Test
    void exposesNamespacesAndBuildsCanonicalPlaceholders() {
        assertEquals(List.of("auth", "session", "credentials", "data", "runtime"), RequestTemplateRenderer.NAMESPACES);
        assertEquals("{{auth.token}}", RequestTemplateRenderer.placeholder("auth.token"));
        assertEquals("{{totp:credentials.otp}}", RequestTemplateRenderer.totpPlaceholder("credentials.otp"));
    }

    @Test
    void recognizesAndRendersRuntimeNamespaceValues() {
        RequestTemplateRenderer.Rendered rendered = RequestTemplateRenderer.render(
                "X-Request: {{runtime.randomHex.8}}", Map.of("runtime.randomHex.8", "c0ffee12"), 0);

        assertEquals("X-Request: c0ffee12", rendered.text());
        assertTrue(RequestTemplateRenderer.hasPlaceholder("{{runtime.uuid}}"));
    }

    @Test
    void treatsNullInputsAsEmpty() {
        assertEquals(new RequestTemplateRenderer.Rendered("", List.of(), false),
                RequestTemplateRenderer.render(null, null, 0));
    }
}
