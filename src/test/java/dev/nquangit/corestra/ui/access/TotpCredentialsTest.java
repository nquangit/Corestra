package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.http.transform.Totp;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    @Test
    void codeCopyWarnsNearExpiryAndNeverCarriesTheSecret() {
        TotpCredentialsPanel.CodeCopy late = TotpCredentialsPanel.codeCopy(URI, 59_000L);
        assertEquals("287082", late.code());
        assertEquals("Copied, but it expires in 1s", late.feedback());
        assertEquals("Copied (30s left)", TotpCredentialsPanel.codeCopy(URI, 60_000L).feedback());
        assertNull(TotpCredentialsPanel.codeCopy(" ", 0L).code());
        TotpCredentialsPanel.CodeCopy invalid = TotpCredentialsPanel.codeCopy("otpauth://totp/x?secret=bad!", 0L);
        assertNull(invalid.code());
        assertFalse(invalid.feedback().contains("bad!"), invalid.feedback());
    }

    @Test
    void copyActionsPutTheCurrentCodeNotTheSecretOnTheClipboard() {
        List<String> clipboard = new ArrayList<>();
        TotpCredentialsPanel panel = new TotpCredentialsPanel(Map.of("otp", URI), clipboard::add);
        JTable table = findTable(panel);
        table.getActionMap().get("copy").actionPerformed(new ActionEvent(table, 0, "copy"));
        assertTrue(clipboard.isEmpty(), "nothing selected, nothing copied");

        table.setRowSelectionInterval(0, 0);
        long before = System.currentTimeMillis();
        table.getActionMap().get("copy").actionPerformed(new ActionEvent(table, 0, "copy")); // Ctrl+C
        long after = System.currentTimeMillis();
        assertEquals(1, clipboard.size());
        assertTrue(List.of(Totp.code(URI, before), Totp.code(URI, after)).contains(clipboard.get(0)), clipboard.toString());
        assertFalse(clipboard.get(0).contains("GEZDGNBV"));
        assertTrue(panel.copyStatusText().startsWith("Copied"), panel.copyStatusText());

        Object copyValue = table.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_C,
                        java.awt.event.InputEvent.CTRL_DOWN_MASK | java.awt.event.InputEvent.SHIFT_DOWN_MASK));
        table.getActionMap().get(copyValue).actionPerformed(new ActionEvent(table, 0, "copyValue")); // Ctrl+Shift+C
        assertEquals("{{totp:credentials.otp}}", clipboard.getLast());
    }

    @Test
    void inspectorDescribesSettingsAndLabelsWithoutShowingTheSecret() {
        String secret = "GEZDGNBVGY3TQOJQ";
        List<String> inspected = List.of(
                TotpCredentialsPanel.inspect("otpauth://totp/Label:alice%40x?secret=" + secret
                        + "&issuer=ACME&digits=8&period=45&algorithm=SHA256"),
                TotpCredentialsPanel.inspect("otpauth://totp/ACME Co:alice?secret=" + secret),
                TotpCredentialsPanel.inspect("otpauth://totp/alice?secret=" + secret),
                TotpCredentialsPanel.inspect(secret));

        assertEquals("Issuer: ACME · Account: alice@x · 8 digits · 45s · SHA256", inspected.get(0));
        assertEquals("Issuer: ACME Co · Account: alice · 6 digits · 30s · SHA1", inspected.get(1));
        assertEquals("Issuer: (none) · Account: alice · 6 digits · 30s · SHA1", inspected.get(2));
        assertEquals("Base32 secret: 6 digits, 30s period, SHA1", inspected.get(3));
        inspected.forEach(value -> assertFalse(value.contains(secret), value));

        String invalid = TotpCredentialsPanel.inspect("otpauth://totp/alice?secret=SENSITIVE!");
        assertTrue(invalid.startsWith("Invalid: "), invalid);
        assertFalse(invalid.contains("SENSITIVE!"), invalid);
        assertEquals("", TotpCredentialsPanel.inspect(" "));
    }

    @Test
    void inspectorTracksSelectionAndModelChanges() {
        TotpCredentialsPanel panel = testPanel(Map.of("otp", URI), text -> true);
        JTable table = findTable(panel);
        assertEquals("", panel.inspectorText());

        table.setRowSelectionInterval(0, 0);
        assertTrue(panel.inspectorText().startsWith("Issuer: (none) · Account: Corestra"), panel.inspectorText());
        table.getModel().setValueAt("GEZDGNBVGY3TQOJQ", 0, 1);
        assertEquals("Base32 secret: 6 digits, 30s period, SHA1", panel.inspectorText());
    }

    @Test
    void validQrTextAddsASelectedRowUsingAUniqueIssuerKey() {
        String uri = "otpauth://totp/ACME Co:alice?secret=GEZDGNBVGY3TQOJQ&issuer=ACME Co";
        TotpCredentialsPanel panel = testPanel(Map.of("acme_co", URI), text -> false);

        panel.applyDecoded(uri);

        assertEquals(uri, panel.secretAt(1));
        assertEquals(Map.of("acme_co", URI, "acme_co_2", uri), panel.values());
        assertEquals(1, findTable(panel).getSelectedRow());
    }

    @Test
    void nonTotpQrTextIsOnlyStoredAfterExplicitConfirmation() {
        String payment = "bitcoin:bc1qexample?amount=0.01";
        AtomicBoolean asked = new AtomicBoolean();
        TotpCredentialsPanel cancelled = testPanel(Map.of(), text -> {
            asked.set(true);
            return false;
        });
        cancelled.applyDecoded(payment);
        assertTrue(asked.get());
        assertEquals(0, findTable(cancelled).getRowCount());

        TotpCredentialsPanel accepted = testPanel(Map.of(), text -> true);
        accepted.applyDecoded(payment);
        assertEquals(payment, accepted.secretAt(0));
    }

    private static TotpCredentialsPanel testPanel(Map<String, String> values,
                                                   java.util.function.Predicate<String> confirm) {
        return new TotpCredentialsPanel(values, ignored -> { }, () -> null, confirm);
    }

    private static JTable findTable(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTable table) return table;
            if (child instanceof Container nested && findTable(nested) instanceof JTable table) return table;
        }
        return null;
    }
}
