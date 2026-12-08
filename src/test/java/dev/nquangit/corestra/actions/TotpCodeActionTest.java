package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.auth.AuthState;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpCodeActionTest {
    private static final String URI = "otpauth://totp/Corestra:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void listsOnlyOtpauthCredentialsAndDisambiguatesDuplicateNames() {
        Map<String, String> creds = new LinkedHashMap<>();
        creds.put("username", "alice");
        creds.put("otp", URI);
        List<TotpCodeAction.Entry> entries = TotpCodeAction.entries(List.of(
                profile("1", "Alice", "admin", creds, true),
                profile("2", "Alice", "", Map.of("mfa", URI), false),
                profile("3", "Bob", "", Map.of("password", "x"), true)));

        assertEquals(2, entries.size());
        assertEquals("otp", entries.get(0).key());
        assertTrue(entries.get(0).label().startsWith("Alice"));
        assertTrue(entries.get(0).label().contains("(admin)"));
        assertTrue(entries.get(1).label().endsWith("(off)"));
        assertTrue(!entries.get(0).profile().equals(entries.get(1).profile()), "duplicate names get a suffix");
    }

    @Test
    void detailShowsSpacedCodeAndSecondsLeft() {
        TotpCodeAction.Entry entry = new TotpCodeAction.Entry("Alice", "", "otp", URI, true);
        String code = Totp.code(URI, 59_000);
        assertEquals(code.substring(0, 3) + " " + code.substring(3) + "  ·  1s", TotpCodeAction.detail(entry, 59_000));
        assertTrue(TotpCodeAction.detail(new TotpCodeAction.Entry("A", "", "k", "otpauth://totp/x?secret=!!", true), 0)
                .startsWith("invalid:"));
    }

    @Test
    void copyComputesTheCodeAtCopyTimeAndWarnsNearRollover() {
        TotpCodeAction.Entry entry = new TotpCodeAction.Entry("Alice", "", "otp", URI, true);
        List<String> clipboard = new ArrayList<>();
        String feedback = TotpCodeAction.copy(entry, 59_000, clipboard::add);
        assertEquals(List.of(Totp.code(URI, 59_000)), clipboard);
        assertTrue(feedback.contains("expires in 1s"), feedback);
        assertTrue(TotpCodeAction.copy(entry, 31_000, clipboard::add).contains("29s left"));
    }

    @Test
    void invalidSecretsAreShownButNotPickable() {
        List<ChooserPopup.Option> options = TotpCodeAction.options(List.of(
                new TotpCodeAction.Entry("A", "", "ok", URI, true),
                new TotpCodeAction.Entry("B", "", "bad", "otpauth://totp/x?secret=!!", true)), 0, entry -> { });
        assertNotNull(options.get(0).onPick());
        assertNull(options.get(1).onPick());
    }

    private static AuthProfile profile(String id, String name, String role, Map<String, String> credentials, boolean enabled) {
        return new AuthProfile(id, name, role, AuthProfile.MANUAL_PROVIDER_ID, credentials, AuthState.empty(), enabled);
    }
}
