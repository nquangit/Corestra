package dev.nquangit.corestra.http.transform;

import dev.nquangit.corestra.http.transform.ProfileValues.Profile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("ProfileValues")
class ProfileValuesTest {
    @AfterEach void reset() { ProfileValues.reset(); }

    @Test
    void namesBecomeSlugs() {
        assertEquals("alice-smith", ProfileValues.slug("  Alice (Smith) "));
        assertEquals("dang-nguyen", ProfileValues.slug("Đặng Nguyễn"));
        assertEquals("profile.alice-smith.auth.token", auth("Alice Smith", true, 0).keyOf("auth.token"));
    }

    @Test
    void readsByNameAndKindAndKeepsOrdinaryVariables() {
        ProfileValues.install(() -> List.of(auth("Alice", true, 0),
                new Profile("Alice", Set.of("data"), true, 0, Map.of("data.cardId", "42"))));
        ProfileValues.Values values = ProfileValues.over(Map.of("x", "1"));

        assertEquals("tok", values.get("profile.alice.auth.token"));
        assertEquals("42", values.get("profile.alice.data.cardId"), "the same name in another kind is not a duplicate");
        assertEquals("1", values.get("x"));
        assertNull(values.get("auth.token"));
        assertEquals(Set.of("x"), values.keySet(), "profile values never spread into the run's own variables");
        assertEquals(List.of(), values.warnings());
    }

    @Test
    void everyMissingValueSaysWhy() {
        ProfileValues.install(() -> List.of(auth("Alice", true, 0), auth("Bob", true, 0), auth("bob!", true, 0),
                auth("Carol", false, 0)));
        ProfileValues.Values values = ProfileValues.over(Map.of());

        assertTrue(values.problem("profile.alicia.auth.token").contains("no profile named 'alicia'"));
        assertTrue(values.problem("profile.bob.auth.token").contains("2 profiles are named 'bob'"));
        assertTrue(values.problem("profile.carol.auth.token").contains("'Carol' is disabled"));
        assertTrue(values.problem("profile.alice.auth.nope").contains("'Alice' has no value for auth.nope"));
        assertTrue(values.problem("profile.alice.token").contains("write profile.<name>."));
        assertNull(values.problem("profile.alice.auth.token"));
        var error = assertThrows(IllegalArgumentException.class, () -> ProfileValues.require(
                List.of("profile.alice.auth.token", "profile.alice.auth.nope"), Map.of(), note -> { }));
        assertFalse(error.getMessage().contains("tok'"), "never a value");
    }

    @Test
    void expiredLoginIsStillReadWithANote() {
        ProfileValues.install(() -> List.of(auth("Alice", true, 1)));
        ProfileValues.Values values = ProfileValues.over(Map.of());
        assertEquals("pw", values.get("profile.alice.credentials.password"));
        assertEquals(List.of(), values.warnings(), "credentials do not expire");
        assertEquals("tok", values.get("profile.alice.auth.token"));
        assertEquals(1, values.warnings().size());
    }

    @Test
    void findsKeysOfPlaceholders() {
        assertEquals(Set.of("profile.a.auth.t", "profile.b.credentials.otp"),
                ProfileValues.keysIn("{{profile.a.auth.t|md5}} {{ totp:profile.b.credentials.otp }} \\{{profile.c.auth.t}} {{x}}"));
    }

    private static Profile auth(String name, boolean enabled, long expiresAt) {
        return new Profile(name, Set.of("auth", "credentials"), enabled, expiresAt,
                Map.of("auth.token", "tok", "credentials.password", "pw"));
    }
}
