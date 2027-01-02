package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.http.transform.QrCodesTest;
import dev.nquangit.corestra.http.transform.Totp;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Graphics;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.awt.image.ImageProducer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
    void fillingAnEmptyTemplateSecretSavesACanonicalUri() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var profile = new AuthProfile("alice", "Alice", "", AuthProfile.MANUAL_PROVIDER_ID,
                    Map.of("otp", Totp.EMPTY_URI), AuthState.empty(), false);
            var form = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), AuthProfileFormModel.from(profile), List.of());
            var panel = form.totpCredentials;
            assertEquals("", panel.secretAt(0));
            assertEquals(Map.of("otp", Totp.EMPTY_URI), panel.values());
            findTable(panel).getModel().setValueAt("gez dgnbv gy3t qojq gezd gnbv gy3t qojq", 0, 1);
            assertEquals(Map.of("otp", URI), form.toModel().toAuthProfile(profile.id()).credentials());

            var newPanel = new TotpCredentialsPanel(Map.of());
            ((javax.swing.table.DefaultTableModel) findTable(newPanel).getModel()).addRow(new Object[]{"otp", ""});
            assertThrows(IllegalArgumentException.class, newPanel::values);
        });
    }

    @Test
    void movingBlankBase32AndUriValuesRepairsAndFillsTotpRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TotpCredentialsPanel(Map.of("otp", Totp.EMPTY_URI));
            var credentials = new KeyValueTablePanel(Map.of("legacy", "", "otp", "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"),
                    "credentials.", "No values yet.", panel);
            credentials.moveToTotp(0);
            credentials.moveToTotp(0);
            assertEquals(Map.of(), credentials.values());
            assertEquals(Map.of("legacy", Totp.EMPTY_URI, "otp", URI), panel.values());
            assertNull(panel.take("another", URI));
            assertEquals(URI, panel.values().get("another"));
        });
    }

    @Test
    void refusingAMoveKeepsBothTablesAndNeverReportsTheSecret() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TotpCredentialsPanel(Map.of("otp", URI));
            String password = "password!123";
            var initial = Map.of("password", password, "otp", "JBSWY3DPEHPK3PXP");
            var credentials = new KeyValueTablePanel(initial, "credentials.", "No values yet.", panel);
            credentials.moveToTotp(0);
            credentials.moveToTotp(1);
            assertEquals(initial, credentials.values());
            assertEquals(Map.of("otp", URI), panel.values());
            String invalid = panel.take("password", password);
            assertTrue(invalid.startsWith("Not a TOTP secret: "));
            assertFalse(invalid.contains(password));
            assertEquals("TOTP already has a secret for otp", panel.take("otp", URI));
            assertEquals("TOTP key is required", panel.take(" ", URI));
        });
    }

    @Test
    void committingAnOtpauthUriMovesTheRowAfterTheTableEvent() throws Exception {
        var profile = new AuthProfile("alice", "Alice", "", AuthProfile.MANUAL_PROVIDER_ID,
                Map.of("otp", ""), AuthState.empty(), true);
        var form = new AuthProfilesPanel.AuthProfileFormPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            form[0] = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), AuthProfileFormModel.from(profile), List.of());
            JTable table = findTable(form[0].pages().get(1));
            table.editCellAt(0, 1);
            ((javax.swing.JTextField) table.getEditorComponent()).setText(URI);
            assertTrue(table.getCellEditor().stopCellEditing());
            assertEquals(1, table.getRowCount());
            assertEquals(Map.of(), form[0].totpCredentials.values());
        });
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, findTable(form[0].pages().get(1)).getRowCount());
            assertEquals(Map.of("otp", URI), form[0].totpCredentials.values());
            assertEquals(Map.of("otp", URI), form[0].toModel().credentials());
        });
    }

    @Test
    void choosingAProviderAddsWhatItReadsAndKeepsWhatWasTyped() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var options = List.of(AuthProviderOption.manual(), new AuthProviderOption("web", "Web"), new AuthProviderOption("app", "App"));
            var form = new AuthProfilesPanel.AuthProfileFormPanel(options, new AuthProfileFormModel("Bob", "", AuthProfile.MANUAL_PROVIDER_ID, true,
                    Map.of("note", "mine", "username", "bob"), Map.of(), Map.of(), Map.of(), 0L, 0L), List.of());
            Map<String, Boolean> web = new java.util.LinkedHashMap<>(), app = new java.util.LinkedHashMap<>();
            web.put("username", false); web.put("password", false); web.put("branch", false); web.put("otp", true);
            app.put("username", false); app.put("password", false); app.put("pin", false);
            int[] refreshed = {0};
            form.fillCredentialsFrom(id -> id.equals("web") ? web : id.equals("app") ? app : Map.of(), () -> refreshed[0]++);
            javax.swing.JComboBox<?> provider = findCombo(form.pages().getFirst(), "Web");

            provider.setSelectedIndex(1);
            assertEquals(Map.of("note", "mine", "username", "bob", "password", "", "branch", "", "otp", Totp.EMPTY_URI), form.toModel().credentials());
            provider.setSelectedIndex(1);
            assertEquals(1, refreshed[0], "the same provider again changes nothing");

            JTable table = findTable(form.pages().get(1));
            for (int row = 0; row < table.getRowCount(); row++) {
                if (table.getValueAt(row, 0).equals("password")) table.setValueAt("secret", row, 1);
            }
            provider.setSelectedIndex(2);
            assertEquals(Map.of("note", "mine", "username", "bob", "password", "secret", "pin", ""), form.toModel().credentials());
            provider.setSelectedIndex(0);
            assertEquals(Map.of("note", "mine", "username", "bob", "password", "secret"), form.toModel().credentials());
        });
    }

    private static javax.swing.JComboBox<?> findCombo(Container root, String item) {
        for (Component child : root.getComponents()) {
            if (child instanceof javax.swing.JComboBox<?> combo) {
                for (int i = 0; i < combo.getItemCount(); i++) if (String.valueOf(combo.getItemAt(i)).equals(item)) return combo;
            } else if (child instanceof Container container) {
                var found = findCombo(container, item);
                if (found != null) return found;
            }
        }
        return null;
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
        TotpCredentialsPanel panel = testPanel(Map.of("otp", URI), new ArrayList<>());
        JTable table = findTable(panel);
        assertEquals("", panel.inspectorText());

        table.setRowSelectionInterval(0, 0);
        assertTrue(panel.inspectorText().startsWith("Issuer: (none) · Account: Corestra"), panel.inspectorText());
        table.getModel().setValueAt("GEZDGNBVGY3TQOJQ", 0, 1);
        assertEquals("Base32 secret: 6 digits, 30s period, SHA1", panel.inspectorText());
    }

    @Test
    void inspectorKeepsLongLabelsFromQrCodes() {
        String inspected = TotpCredentialsPanel.inspect("otpauth://totp/" + "I".repeat(500) + ":" + "a".repeat(500)
                + "?secret=GEZDGNBVGY3TQOJQ");
        assertTrue(inspected.contains("I".repeat(500)), inspected);
        assertTrue(inspected.contains("a".repeat(500)), inspected);
        assertFalse(inspected.contains("…"), inspected);
    }

    @Test
    void validQrTextAddsASelectedRowUsingAUniqueIssuerKey() {
        String uri = "otpauth://totp/ACME Co:alice?secret=GEZDGNBVGY3TQOJQ&issuer=ACME Co";
        TotpCredentialsPanel panel = testPanel(Map.of("acme_co", URI), new ArrayList<>());

        panel.applyDecoded(uri);

        assertEquals(uri, panel.secretAt(1));
        assertEquals(Map.of("acme_co", URI, "acme_co_2", uri), panel.values());
        assertEquals(1, findTable(panel).getSelectedRow());
    }

    @Test
    void aQrPastedOnARowThatAlreadyHasASecretIsAddedAsANewRowNeverReplacingIt() {
        String uri = "otpauth://totp/GitLab:bob?secret=JBSWY3DPEHPK3PXP&issuer=GitLab";
        TotpCredentialsPanel panel = testPanel(Map.of("otp", URI), new ArrayList<>());
        findTable(panel).setRowSelectionInterval(0, 0);

        panel.applyDecoded(uri);

        assertEquals(Map.of("otp", URI, "gitlab", uri), panel.values());
        assertEquals(1, findTable(panel).getSelectedRow());
    }

    @Test
    void aQrPastedOnAnEmptyRowFillsItAndNamesABlankKey() {
        String uri = "otpauth://totp/GitLab:bob?secret=JBSWY3DPEHPK3PXP&issuer=GitLab";
        TotpCredentialsPanel panel = testPanel(Map.of(), new ArrayList<>());
        JTable table = findTable(panel);
        ((javax.swing.table.DefaultTableModel) table.getModel()).addRow(new Object[]{"", "", ""});
        table.setRowSelectionInterval(0, 0);

        panel.applyDecoded(uri);

        assertEquals(1, table.getRowCount());
        assertEquals(Map.of("gitlab", uri), panel.values());
    }

    @Test
    void bareBase32QrTextIsAValidSecretAndSavesCanonically() {
        List<String> shown = new ArrayList<>();
        TotpCredentialsPanel panel = testPanel(Map.of(), shown);

        panel.applyDecoded("JBSWY3DPEHPK3PXP");

        assertTrue(shown.isEmpty(), "a Base32 secret is a TOTP secret: " + shown);
        assertEquals(Map.of("otp", "otpauth://totp/Corestra?secret=JBSWY3DPEHPK3PXP"), panel.values());
    }

    @Test
    void nonTotpQrTextIsShownButNeverStoredSoTheProfileStaysSaveable() {
        String payment = "bitcoin:bc1qexample?amount=0.01";
        List<String> shown = new ArrayList<>();
        TotpCredentialsPanel panel = testPanel(Map.of("otp", URI), shown);
        findTable(panel).setRowSelectionInterval(0, 0);

        panel.applyDecoded(payment);

        assertEquals(List.of(payment), shown);
        assertEquals(URI, panel.secretAt(0));
        assertEquals(Map.of("otp", URI), panel.values());
        assertEquals("QR text is not a TOTP secret; not stored", panel.importStatusText());

        TotpCredentialsPanel empty = testPanel(Map.of(), new ArrayList<>());
        empty.applyDecoded(payment);
        assertEquals(0, findTable(empty).getRowCount());
    }

    @Test
    void pastedQrGoesToTheRowSelectedWhenPastingEvenIfTheSelectionMovesDuringDecode() throws Exception {
        String uri = "otpauth://totp/New:bob?secret=JBSWY3DPEHPK3PXP";
        String other = "otpauth://totp/Other?secret=GEZDGNBVGY3TQOJQ";
        CountDownLatch release = new CountDownLatch(1);
        Supplier<Image> clipboard = () -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return qrImage(uri);
        };
        TotpCredentialsPanel panel = new TotpCredentialsPanel(
                new java.util.TreeMap<>(Map.of("a", "", "b", other)), ignored -> { }, clipboard, ignored -> { });
        JTable table = findTable(panel);
        int rowA = panel.secretAt(0).isEmpty() ? 0 : 1;
        table.setRowSelectionInterval(rowA, rowA);

        panel.pasteQrImage();
        table.setRowSelectionInterval(1 - rowA, 1 - rowA);
        release.countDown();

        awaitStatus(panel);
        assertEquals("QR imported", panel.importStatusText());
        assertEquals(uri, panel.secretAt(rowA));
        assertEquals(other, panel.secretAt(1 - rowA));
    }

    @Test
    void pasteWithoutAnImageOrWithAnOversizedImageChangesNothing() throws Exception {
        TotpCredentialsPanel none = new TotpCredentialsPanel(Map.of(), ignored -> { }, () -> null, ignored -> { });
        none.pasteQrImage();
        awaitStatus(none);
        assertEquals("Clipboard has no image", none.importStatusText());
        assertEquals(0, findTable(none).getRowCount());

        TotpCredentialsPanel huge = new TotpCredentialsPanel(Map.of(), ignored -> { },
                () -> new BufferedImage(4000, 4000, BufferedImage.TYPE_BYTE_BINARY), ignored -> { });
        huge.pasteQrImage();
        awaitStatus(huge);
        assertTrue(huge.importStatusText().startsWith("QR import failed: image exceeds"), huge.importStatusText());
        assertEquals(0, findTable(huge).getRowCount());
    }

    @Test
    void nonBufferedClipboardImagesAreSizeCheckedBeforeCopying() {
        Image declaredHuge = new Image() {
            @Override public int getWidth(ImageObserver observer) { return 100_000; }
            @Override public int getHeight(ImageObserver observer) { return 100_000; }
            @Override public ImageProducer getSource() { throw new UnsupportedOperationException(); }
            @Override public Graphics getGraphics() { throw new UnsupportedOperationException(); }
            @Override public Object getProperty(String name, ImageObserver observer) { return null; }
        };
        var error = assertThrows(IllegalArgumentException.class, () -> TotpCredentialsPanel.buffered(declaredHuge));
        assertTrue(error.getMessage().startsWith("image exceeds"), error.getMessage());
    }

    @Test
    void importedFilesAreDecodedAndUnreadableFilesReportedWithoutPaths() throws Exception {
        Path file = Files.createTempFile("corestra-qr", ".png");
        try {
            Files.write(file, QrCodesTest.qrPng("from file"));
            assertEquals("from file", TotpCredentialsPanel.decodeFile(file));
        } finally {
            Files.deleteIfExists(file);
        }
        var missing = assertThrows(IllegalArgumentException.class, () -> TotpCredentialsPanel.decodeFile(file));
        assertEquals("could not read image file", missing.getMessage());
    }

    @Test
    void savingAProfileKeepsTheOrderOfItsKeys() {
        java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<>();
        for (String key : List.of("username", "password", "pin", "tenant", "device", "branch", "answer", "code")) values.put(key, "v");
        List<String> order = List.copyOf(values.keySet());

        assertEquals(order, List.copyOf(new AuthProfileFormModel("Alice", "", "shop", true, values, Map.of(), Map.of(), Map.of(), 0L, 0L).credentials().keySet()));
        var state = new dev.nquangit.corestra.auth.AuthState(values, values, values, 0L, 1L);
        assertEquals(order, List.copyOf(state.variables().keySet()));
        assertEquals(order, List.copyOf(state.cookies().keySet()));
        values.replaceAll((key, value) -> "GEZDGNBVGY3TQOJQ");
        assertEquals(order, List.copyOf(testPanel(values, new ArrayList<>()).values().keySet()));
    }

    private static void awaitStatus(TotpCredentialsPanel panel) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (panel.importStatusText() == null && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(10);
        }
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static Image qrImage(String text) {
        try {
            return ImageIO.read(new java.io.ByteArrayInputStream(QrCodesTest.qrPng(text)));
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static TotpCredentialsPanel testPanel(Map<String, String> values, List<String> shownNonTotp) {
        return new TotpCredentialsPanel(values, ignored -> { }, () -> null, shownNonTotp::add);
    }

    private static JTable findTable(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTable table) return table;
            if (child instanceof Container nested && findTable(nested) instanceof JTable table) return table;
        }
        return null;
    }
}
