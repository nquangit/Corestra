package dev.nquangit.corestra.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class PwnFoxColoursTest {
    private static SessionTrafficContext context(String... headers) {
        return new SessionTrafficContext("PROXY", true, "GET", "example.com", "/api", List.of(headers), "", "https", 443);
    }

    private static SessionManager manager(Map<String, String> colours) {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
        InMemoryAccessRepository access = new InMemoryAccessRepository();
        access.saveAuthProvider(LinkedSessionAuthTest.provider());
        access.saveAuthProfile(new AuthProfile("alice", "Alice Nguyễn", "USER", "provider", Map.of(), AuthState.empty(), true));
        AuthManager auth = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> null, new AuthRuleEvaluator(), clock);
        SessionManager manager = LinkedSessionAuthTest.manager(new SessionProfileRepository(), access, auth, clock);
        manager.setPwnFoxColours(() -> colours);
        return manager;
    }

    @Test
    void mappedColourNamesTheAuthProfileLikeTheActorHeader() {
        SessionTrafficContext translated = manager(Map.of("blue", "alice"))
                .withPwnFoxActor(context("Host: example.com", "X-PwnFox-Color: Blue"));
        assertEquals(List.of("Host: example.com", "X-Corestra-User: Alice Nguyen"), translated.headers());
        assertEquals(443, translated.port());
    }

    @Test
    void anExplicitActorHeaderWinsAndUnmappedColoursOnlyLoseTheHeader() {
        SessionManager manager = manager(Map.of("blue", "alice"));
        assertEquals(List.of("X-Corestra-User: Bob"),
                manager.withPwnFoxActor(context("X-PwnFox-Color: blue", "X-Corestra-User: Bob")).headers());
        assertEquals(List.of("Host: a"), manager.withPwnFoxActor(context("Host: a", "x-pwnfox-color: red")).headers());
        SessionTrafficContext plain = context("Host: a");
        assertSame(plain, manager.withPwnFoxActor(plain));
    }

    @Test
    void coloursRoundTripInTheSelectionSettingsAndOldJsonHasNone() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        SessionSelectionConfig config = SessionSelectionConfig.disabled().withPwnFoxColours(Map.of("Blue", "alice", "red", ""));
        assertEquals(Map.of("blue", "alice"), config.pwnFoxColours());
        assertEquals(config, mapper.readValue(mapper.writeValueAsString(config), SessionSelectionConfig.class));
        assertEquals(Map.of(), mapper.readValue("{\"enabled\":false,\"toolTypes\":[\"REPEATER\"],\"timeoutSeconds\":300,"
                + "\"stripHeader\":\"X-User-Selection\"}", SessionSelectionConfig.class).pwnFoxColours());
    }
}
