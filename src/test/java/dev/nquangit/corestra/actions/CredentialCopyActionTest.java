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
        creds.put("unfilledOtp", Totp.EMPTY_URI);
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
                person("a", "A", "", "", true, Map.of("ok", URI)),
                person("b", "B", "", "", true, Map.of("bad", "otpauth://totp/x?secret=!!"))), 0, entry -> { });
        assertNotNull(options.get(0).children().get(0).onPick());
        assertNull(options.get(1).children().get(0).onPick());
    }

    @Test
    void valuesAreGroupedUnderTheirUser() {
        List<ChooserPopup.Option> options = CredentialCopyAction.options(List.of(
                person("1", "alice", "user", "", true, new java.util.LinkedHashMap<>(Map.of("username", "a", "password", "p"))),
                person("2", "bob", "", "", false, Map.of("username", "b"))), 0, entry -> { });
        assertEquals(List.of("alice (user)", "bob  (off)"), options.stream().map(ChooserPopup.Option::label).toList());
        assertEquals(List.of("password", "username"), options.get(0).children().stream().map(ChooserPopup.Option::label).sorted().toList());
        assertNull(options.getFirst().group(), "no headings without groups");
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
    void aBusyClipboardIsSaidInsteadOfThrown() {
        var entry = new CredentialCopyAction.Entry("Alice", "owner", "pass", "p1", true);
        String said = CredentialCopyAction.copy(entry, 0, text -> { throw new IllegalStateException("cannot open system clipboard"); });
        org.junit.jupiter.api.Assertions.assertTrue(said.contains("NOT copied"), said);
    }

    @Test
    void usersOfOneNameStayApartUnderTheirGroups() {
        List<String> picked = new java.util.ArrayList<>();
        List<ChooserPopup.Option> options = CredentialCopyAction.options(List.of(
                person("1", "maker", "MAKER", "GLOBEX Ltd", true, Map.of("password", "globex-pw")),
                person("2", "me", "", "", true, Map.of("password", "me-pw")),
                person("3", "maker", "MAKER", "ACME Corp", true, Map.of("password", "acme-pw"))), 0, entry -> picked.add(entry.secret()));
        assertEquals(List.of("ACME Corp", "GLOBEX Ltd", "No group"), options.stream().map(ChooserPopup.Option::group).toList());
        assertEquals(List.of("maker (MAKER)", "maker (MAKER)", "me"), options.stream().map(ChooserPopup.Option::label).toList());
        assertEquals("maker · GLOBEX Ltd (MAKER)", options.get(1).path());
        options.get(1).children().getFirst().onPick().run();
        assertEquals(List.of("globex-pw"), picked);
    }

    /** "maker" in the role "admin" reads like a user called "maker (admin)": each row still opens its own values. */
    @Test
    void aNameThatReadsLikeAnotherOnesNameAndRoleKeepsItsOwnPath() {
        List<AuthProfile> people = List.of(person("1", "maker", "admin", "", true, Map.of("password", "one")),
                person("2", "maker (admin)", "", "", true, Map.of("password", "two")));
        List<String> paths = CredentialCopyAction.options(people, 0, entry -> { }).stream().map(ChooserPopup.Option::path).toList();
        assertEquals(2, java.util.Set.copyOf(paths).size(), paths.toString());
        assertEquals(paths, CredentialCopyAction.entries(people).stream().map(CredentialCopyAction.Entry::user).toList(), "the last user reopens");
    }

    private static AuthProfile person(String id, String name, String role, String group, boolean enabled, Map<String, String> credentials) {
        return new AuthProfile(id, name, role, AuthProfile.MANUAL_PROVIDER_ID, credentials, AuthState.empty(), enabled).withGroup(group);
    }
}
