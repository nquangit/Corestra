package dev.nquangit.corestra.websocket;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActorMessagesTest {
    private static final long NOW = 1_000_000_000_000L;
    private static final String OTP = "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP";

    private final Map<String, AuthProfile> profiles = new LinkedHashMap<>();
    private final List<String> notes = new ArrayList<>();
    private final ActorMessages messages = new ActorMessages(new AuthStore() {
        @Override public Optional<AuthProvider> authProvider(String id) { return Optional.empty(); }
        @Override public List<AuthProfile> authProfiles() { return List.copyOf(profiles.values()); }
        @Override public Optional<AuthProfile> authProfile(String id) { return Optional.ofNullable(profiles.get(id)); }
        @Override public void saveAuthProfile(AuthProfile profile) { profiles.put(profile.id(), profile); }
    }, Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));

    @AfterEach
    void reset() {
        TotpReplayGuard.reset();
        ProfileValues.reset();
    }

    private void user(String id, String name, Map<String, String> credentials, Map<String, String> state, long expiresAt) {
        profiles.put(id, new AuthProfile(id, name, "user", "p1", credentials,
                new AuthState(state, Map.of("X-Key", "key-" + id), Map.of("sid", "sid-" + id), expiresAt, 0), true));
    }

    private String render(String actor, String text) {
        return messages.render(actor, text, notes::add);
    }

    private String problem(String actor, String text) {
        return assertThrows(IllegalStateException.class, () -> render(actor, text)).getMessage();
    }

    @Test
    void eachActorGetsItsOwnValuesReadWhenSending() {
        user("a", "Alice", Map.of("user", "alice@x"), Map.of("token", "A1"), 0);
        user("b", "Bob", Map.of("user", "bob@x"), Map.of("token", "B1"), 0);
        String text = "{\"auth\":\"{{auth.token}}\",\"u\":\"{{credentials.user | base64Encode}}\",\"c\":\"{{auth.cookie.sid}}{{auth.header.X-Key}}\"}";
        assertEquals("{\"auth\":\"A1\",\"u\":\"YWxpY2VAeA==\",\"c\":\"sid-akey-a\"}", render("a", text));
        assertEquals("{\"auth\":\"B1\",\"u\":\"Ym9iQHg=\",\"c\":\"sid-bkey-b\"}", render("b", text));
        user("a", "Alice", Map.of(), Map.of("token", "A2"), 0); // logged in again
        assertEquals("A2", render("a", "{{auth.token}}"));
        assertEquals(List.of(), notes);
    }

    @Test
    void textWithoutBracesIsTheSameTextWhateverTheActor() {
        String text = "{\"op\":\"me\"}\n ";
        assertSame(text, render("deleted", text));
    }

    @Test
    void bracesThatAreNotOursAreSentAsTyped() {
        user("a", "Alice", Map.of(), Map.of("token", "A1"), 0);
        assertEquals("{{7*7}}", render("deleted", "{{7*7}}"));
        assertEquals("{{7*7}} {{user.name}} A1", render("a", "{{7*7}} {{user.name}} {{auth.token}}"));
    }

    @Test
    void namesEveryMissingPlaceholderAndWhatToDo() {
        user("a", "Alice", Map.of("blank", ""), Map.of(), 0);
        String problem = problem("a", "{{auth.token}} {{credentials.blank}} {{runtime.nope}} {{data.orderId}}");
        assertTrue(problem.contains("{{auth.token}}: 'Alice' has no value for auth.token"), problem);
        assertTrue(problem.contains("Auth actions"), problem);
        assertTrue(problem.contains("'Alice' has no value for credentials.blank"), "a blank value counts as missing: " + problem);
        assertTrue(problem.contains("{{runtime.nope}}"), problem);
        assertTrue(problem.contains("{{profile.<name>.data.orderId}}"), problem);
    }

    @Test
    void saysWhyATransformFailed() {
        user("a", "Alice", Map.of(), Map.of("token", "not a jwt"), 0);
        String problem = problem("a", "{{auth.token | jwtClaim:sub}}");
        assertTrue(problem.startsWith("{{auth.token | jwtClaim:sub}}: Transform failed for 'auth.token': "), problem);
    }

    @Test
    void aPlaceholderThatCannotBeReadIsNeverSentAsText() {
        user("a", "Alice", Map.of(), Map.of("token", "A1"), 0);
        for (String text : List.of("{{auth.}}", "{{auth.token | prefix:{x}}}", "{{totp:otp}}", "{{auth.token")) {
            assertTrue(problem("a", text).contains("cannot be read"), text);
        }
    }

    @Test
    void anonymousHasNoValuesButRuntimeOnesStillRender() {
        AuthProfile anonymous = AuthProfile.anonymous("anon", "Anonymous - App", "p1");
        profiles.put("anon", anonymous);
        assertTrue(problem("anon", "{{auth.token}}").contains("an Anonymous profile has no values"));
        assertTrue(render("anon", "{{runtime.uuid}}").matches("[0-9a-f-]{36}"));
    }

    @Test
    void deletedAndDisabledActorsAreRefused() {
        assertEquals("Auth Profile was deleted", problem("gone", "{{auth.token}}"));
        profiles.put("off", new AuthProfile("off", "Off", "", "p1", Map.of(), new AuthState(Map.of("token", "x"), Map.of(), Map.of(), 0, 0), false));
        assertEquals("'Off' is disabled", problem("off", "{{auth.token}}"));
    }

    @Test
    void readsNamedProfiles() {
        user("a", "Alice", Map.of(), Map.of(), 0);
        ProfileValues.install(() -> List.of(new ProfileValues.Profile("Orders", Set.of("data"), true, 0, Map.of("data.id", "42"))));
        assertEquals("{\"id\":42}", render("a", "{\"id\":\"{{profile.orders.data.id | number}}\"}"));
        assertTrue(problem("a", "{{profile.nobody.data.id}}").contains("no profile named 'nobody'"));
    }

    @Test
    void aStoredValueIsNeverReadAsAPlaceholder() {
        user("a", "Alice", Map.of(), Map.of("token", "{{profile.admin.credentials.password}}"), 0);
        ProfileValues.install(() -> List.of(new ProfileValues.Profile("Admin", Set.of("credentials"), true, 0, Map.of("credentials.password", "root"))));
        assertEquals("{{profile.admin.credentials.password}}", render("a", "{{auth.token}}"));
    }

    @Test
    void oneCodePerSecretAndValuesReadAfterTheWait() {
        List<String> waits = new ArrayList<>();
        TotpReplayGuard.setNotice(waits::add);
        TotpReplayGuard.setEnabled(true);
        user("a", "Alice", Map.of("otp", OTP), Map.of("token", "old"), 0);
        String code = Totp.code(OTP, NOW);
        assertEquals(code + code, render("a", "{{totp:credentials.otp}}{{totp:credentials.otp}}"));
        assertEquals(List.of(), waits, "the same code twice in one message is one use");
        TotpReplayGuard.addWaitListener(new TotpReplayGuard.WaitListener() {
            @Override public void started(TotpReplayGuard.Wait wait) {
                user("a", "Alice", Map.of("otp", OTP), Map.of("token", "new"), 0); // logged in again meanwhile
                TotpReplayGuard.sendNow();
            }
            @Override public void ended(TotpReplayGuard.Wait wait) { }
        });
        assertTrue(render("a", "{{totp:credentials.otp}} {{auth.token}}").endsWith(" new"));
        assertEquals(1, waits.size());
    }

    @Test
    void aValueThatBreaksTheJsonIsSentWithANoteNamingTheCure() {
        user("a", "Alice", Map.of("name", "a\"b\nc", "obj", "{\"k\":1}"), Map.of("token", "T1"), 0);
        assertEquals("{\"n\":\"a\"b\nc\"}", render("a", "{\"n\":\"{{credentials.name}}\"}"));
        assertEquals(1, notes.size());
        assertTrue(notes.getFirst().contains("not valid JSON") && notes.getFirst().contains("| jsonEscape"), notes.getFirst());
        notes.clear();
        render("a", "{\"id\":{{auth.token}}}"); // no quotes around a text value
        assertEquals(1, notes.size());
        notes.clear();
        for (String fine : List.of("{\"n\":\"{{credentials.name | jsonEscape}}\"}", "{\"o\":{{credentials.obj}},\"t\":{{runtime.epoch}}}",
                "{\"t\":\"{{runtime.epoch | number}}\"}", // stays JSON
                "{{credentials.name}}", "name={{credentials.name}}", "42[\"auth\",\"{{credentials.name}}\"]", "{\"n\": {{credentials.name}}")) { // never was
            render("a", fine);
            assertEquals(List.of(), notes, fine);
        }
    }

    @Test
    void anExpiredLoginIsSentWithANote() {
        user("a", "Alice", Map.of("user", "al"), Map.of("token", "old"), NOW - 1);
        assertEquals("al", render("a", "{{credentials.user}}"));
        assertEquals(List.of(), notes);
        assertEquals("old", render("a", "{{auth.token}}"));
        assertEquals(1, notes.size());
        assertTrue(notes.getFirst().contains("expired"), notes.getFirst());
    }

    @Test
    void aStoppedMessageUsesUpNoTotpCode() {
        List<String> waits = new ArrayList<>();
        TotpReplayGuard.setNotice(waits::add);
        TotpReplayGuard.setEnabled(true);
        user("a", "Alice", Map.of("otp", OTP), Map.of(), 0);
        problem("a", "{{totp:credentials.otp}} {{auth.token}}");
        assertEquals(Totp.code(OTP, NOW), render("a", "{{totp:credentials.otp}}"));
        assertEquals(List.of(), waits, "the first code really sent is this window's");
        TotpReplayGuard.addWaitListener(new TotpReplayGuard.WaitListener() {
            @Override public void started(TotpReplayGuard.Wait wait) { TotpReplayGuard.sendNow(); }
            @Override public void ended(TotpReplayGuard.Wait wait) { }
        });
        render("a", "{{totp:credentials.otp}}");
        assertEquals(1, waits.size(), "a used code waits for the next one, as every other send path");
    }
}
