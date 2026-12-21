package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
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
        assertNotNull(options.get(0).children().get(0).onPick());
        assertNull(options.get(1).children().get(0).onPick());
    }

    @Test
    void valuesAreGroupedUnderTheirUser() {
        List<ChooserPopup.Option> options = CredentialCopyAction.options(List.of(
                new CredentialCopyAction.Entry("alice", "user", "username", "a", true),
                new CredentialCopyAction.Entry("alice", "user", "password", "p", true),
                new CredentialCopyAction.Entry("bob", "", "username", "b", false)), 0, entry -> { });
        assertEquals(List.of("alice (user)", "bob  (off)"), options.stream().map(ChooserPopup.Option::label).toList());
        assertEquals(List.of("username", "password"), options.get(0).children().stream().map(ChooserPopup.Option::label).toList());
        assertEquals("2 values", options.get(0).detail());
    }

    @Test
    void reopensTheLastUserForAFewMinutesOrTheOnlyUser() {
        List<CredentialCopyAction.Entry> two = List.of(new CredentialCopyAction.Entry("alice", "", "u", "a", true),
                new CredentialCopyAction.Entry("bob", "", "u", "b", true));
        assertEquals(List.of("bob"), CredentialCopyAction.openPath(two, "bob", 0, CredentialCopyAction.RECALL_MILLIS));
        assertEquals(List.of(), CredentialCopyAction.openPath(two, "bob", 0, CredentialCopyAction.RECALL_MILLIS + 1));
        assertEquals(List.of(), CredentialCopyAction.openPath(two, "gone", 0, 0));
        assertEquals(List.of("alice"), CredentialCopyAction.openPath(two.subList(0, 1), null, 0, 0));
    }

    private static AuthProfile profile(String id, String name, String role, Map<String, String> credentials, boolean enabled) {
        return new AuthProfile(id, name, role, AuthProfile.MANUAL_PROVIDER_ID, credentials, AuthState.empty(), enabled);
    }

    @org.junit.jupiter.api.Test
    void theClipboardIsClearedOnlyWhileItStillHoldsTheCopiedValue() throws Exception {
        var clipboard = new java.awt.datatransfer.Clipboard("test");
        clipboard.setContents(new java.awt.datatransfer.StringSelection("s3cret"), null);
        org.junit.jupiter.api.Assertions.assertTrue(CredentialCopyAction.clearIfStill(clipboard, "s3cret"));
        org.junit.jupiter.api.Assertions.assertEquals("", clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor));

        clipboard.setContents(new java.awt.datatransfer.StringSelection("something the user copied later"), null);
        org.junit.jupiter.api.Assertions.assertFalse(CredentialCopyAction.clearIfStill(clipboard, "s3cret"));
        org.junit.jupiter.api.Assertions.assertEquals("something the user copied later",
                clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor));
    }

    @org.junit.jupiter.api.Test
    void feedbackSaysWhenTheClipboardClears() {
        CredentialCopyAction.setClearAfterSeconds(30);
        try {
            var entry = new CredentialCopyAction.Entry("Alice", "", "password", "S3cr3t!", true);
            org.junit.jupiter.api.Assertions.assertTrue(CredentialCopyAction.copy(entry, 0, v -> { }).endsWith(" · clipboard clears in 30 s"));
        } finally {
            CredentialCopyAction.setClearAfterSeconds(0);
        }
    }
}
