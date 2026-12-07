package dev.nquangit.corestra.access.variable;

import dev.nquangit.corestra.http.transform.Totp;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {{totp:scope.key}} in Access Testing templates. */
class TemplateRendererTotpTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private final TemplateRenderer renderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));

    @Test
    void rendersTheCurrentCodeOfAStoredSecret() {
        ScopedVariableStore store = ScopedVariableStore.empty().withData("otpSecret", SECRET);
        long before = System.currentTimeMillis();
        RenderResult result = renderer.render("otp={{ totp:data.otpSecret }}", store, RenderMode.STRICT);
        long after = System.currentTimeMillis();

        assertTrue(result.isSuccess());
        assertTrue(List.of("otp=" + Totp.code(SECRET, before), "otp=" + Totp.code(SECRET, after))
                .contains(result.rendered()), result.rendered());
        assertEquals(List.of(new ScopedVariableRef(VariableScope.DATA, "otpSecret")), result.resolvedVariables());
    }

    @Test
    void referencesPointAtTheSecretVariable() {
        assertEquals(List.of(new ScopedVariableRef(VariableScope.AUTH, "otp")),
                renderer.findVariableRefs("{{totp:auth.otp}}", RenderMode.STRICT));
    }

    @Test
    void missingOrInvalidSecretsStayUnresolvedWithoutLeakingTheValue() {
        RenderResult missing = renderer.render("{{totp:data.otpSecret}}", ScopedVariableStore.empty(), RenderMode.STRICT);
        assertFalse(missing.isSuccess());
        assertEquals("{{totp:data.otpSecret}}", missing.rendered());
        assertEquals(VariableErrorType.MISSING_VARIABLE, missing.unresolvedVariables().get(0).errorType());

        RenderResult invalid = renderer.render("{{totp:data.otpSecret}}",
                ScopedVariableStore.empty().withData("otpSecret", "bad!secret"), RenderMode.STRICT);
        assertFalse(invalid.isSuccess());
        assertFalse(invalid.unresolvedVariables().get(0).message().contains("bad!secret"));

        RenderResult blank = renderer.render("{{totp:}}", ScopedVariableStore.empty(), RenderMode.STRICT);
        assertEquals(VariableErrorType.INVALID_KEY, blank.unresolvedVariables().get(0).errorType());
    }
}
