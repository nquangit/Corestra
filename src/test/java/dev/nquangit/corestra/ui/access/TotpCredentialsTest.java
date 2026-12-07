package dev.nquangit.corestra.ui.access;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Auth Profile TOTP tab: split/merge of stored credentials and the live code label. */
class TotpCredentialsTest {
    private static final String URI = "otpauth://totp/Corestra?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void storedCredentialsSplitByOtpauthValue() {
        Map<Boolean, Map<String, String>> split = AuthProfilesPanel.splitTotp(
                Map.of("username", "alice", "otp", URI));
        assertEquals(Map.of("username", "alice"), split.get(false));
        assertEquals(Map.of("otp", URI), split.get(true));
    }

    @Test
    void mergeRejectsAKeyDefinedInBothTabs() {
        assertEquals(Map.of("username", "alice", "otp", URI),
                AuthProfilesPanel.mergeCredentials(Map.of("username", "alice"), Map.of("otp", URI)));
        assertThrows(IllegalArgumentException.class,
                () -> AuthProfilesPanel.mergeCredentials(Map.of("otp", "x"), Map.of("otp", URI)));
    }

    @Test
    void untouchedStoredValuesSaveAsIsEvenWhenNotValidTotp() {
        // A legacy otpauth value the user never edited must not block saving an unrelated change.
        String legacyHotp = "otpauth://hotp/x?secret=GEZDGNBV&counter=1";
        TotpCredentialsPanel panel = new TotpCredentialsPanel(Map.of("legacy", legacyHotp));
        assertEquals(Map.of("legacy", legacyHotp), panel.values());
    }

    @Test
    void codeLabelShowsCodeAndCountdownOrAnErrorWithoutTheSecret() {
        // RFC 6238 SHA1 vector at T=59 s is 94287082; the 6-digit code is its last 6 digits.
        assertEquals("287082  (1s)", TotpCredentialsPanel.codeLabel(URI, 59_000L));
        assertEquals("", TotpCredentialsPanel.codeLabel(" ", 0L));
        String invalid = TotpCredentialsPanel.codeLabel("otpauth://totp/x?secret=bad!", 0L);
        assertTrue(invalid.startsWith("Invalid: "), invalid);
        assertFalse(invalid.contains("bad!"), invalid);
    }
}
