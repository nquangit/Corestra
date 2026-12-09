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

class CredentialCopyActionTest {
    private static final String URI = "otpauth://totp/Corestra:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void listsEveryNonBlankCredentialAndDisambiguatesDuplicateNames() {
        Map<String, String> creds = new LinkedHashMap<>();
        creds.put("username", "alice");
        creds.put("blank", " ");
        creds.put("otp", URI);
        List<CredentialCopyAction.Entry> entries = CredentialCopyAction.entries(List.of(
                profile("1", "Alice", "admin", creds, true),
                profile("2", "Alice", "", Map.of("mfa", URI), false),
                profile("3", "Bob", "", Map.of("password", "x"), true)));

        assertEquals(List.of("username", "otp", "mfa", "password"), entries.stream().map(CredentialCopyAction.Entry::key).toList());
        assertTrue(entries.get(1).totp());
        assertTrue(!entries.get(0).totp());
        assertTrue(entries.get(0).label().startsWith("Alice"), entries.get(0).label());
        assertTrue(entries.get(0).label().contains("(admin)"), entries.get(0).label());
        assertTrue(entries.get(2).label().endsWith("(off)"), entries.get(2).label());
        assertTrue(!entries.get(0).profile().equals(entries.get(2).profile()), "duplicate names get a suffix");
    }

    @Test
    void plainCredentialShowsAndCopiesTheRawValue() {
        CredentialCopyAction.Entry entry = new CredentialCopyAction.Entry("Alice", "", "password", "S3cr3t!", true);
        List<String> clipboard = new ArrayList<>();
        assertEquals("S3cr3t!", CredentialCopyAction.detail(entry, 0));
        String feedback = CredentialCopyAction.copy(entry, 0, clipboard::add);
        assertEquals(List.of("S3cr3t!"), clipboard);
        assertEquals("Corestra: copied password (Alice)", feedback);
    }

    @Test
    void detailShowsSpacedCodeAndSecondsLeft() {
        CredentialCopyAction.Entry entry = new CredentialCopyAction.Entry("Alice", "", "otp", URI, true);
        String code = Totp.code(URI, 59_000);
        assertEquals(code.substring(0, 3) + " " + code.substring(3) + "  ·  1s", CredentialCopyAction.detail(entry, 59_000));
        assertTrue(CredentialCopyAction.detail(new CredentialCopyAction.Entry("A", "", "k", "otpauth://totp/x?secret=!!", true), 0)
                .startsWith("invalid:"));
    }

    @Test
    void copyComputesTheCodeAtCopyTimeAndWarnsNearRollover() {
        CredentialCopyAction.Entry entry = new CredentialCopyAction.Entry("Alice", "", "otp", URI, true);
        List<String> clipboard = new ArrayList<>();
        String feedback = CredentialCopyAction.copy(entry, 59_000, clipboard::add);
        assertEquals(List.of(Totp.code(URI, 59_000)), clipboard);
        assertTrue(feedback.contains("expires in 1s"), feedback);
        assertTrue(CredentialCopyAction.copy(entry, 31_000, clipboard::add).contains("29s left"));
    }

    @Test
    void invalidSecretsAreShownButNotPickable() {
        List<ChooserPopup.Option> options = CredentialCopyAction.options(List.of(
                new CredentialCopyAction.Entry("A", "", "ok", URI, true),
                new CredentialCopyAction.Entry("B", "", "bad", "otpauth://totp/x?secret=!!", true)), 0, entry -> { });
        assertNotNull(options.get(0).onPick());
        assertNull(options.get(1).onPick());
    }

    private static AuthProfile profile(String id, String name, String role, Map<String, String> credentials, boolean enabled) {
        return new AuthProfile(id, name, role, AuthProfile.MANUAL_PROVIDER_ID, credentials, AuthState.empty(), enabled);
    }
}
