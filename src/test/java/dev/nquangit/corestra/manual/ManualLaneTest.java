package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.session.SessionProfile;
import org.junit.jupiter.api.Test;
import java.util.*;
import static dev.nquangit.corestra.manual.ManualRunOptions.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualLaneTest {
    private static ManualLane lane(String id, String name, ManualRunOptions.Mode mode, String session) {
        return new ManualLane(id, name, "", "", mode, session);
    }

    private static SessionProfile session(String id, String linkedAuth, boolean enabled) {
        return new SessionProfile(id, "S " + id, enabled, false, null, linkedAuth, null, null, null, List.of(), List.of());
    }

    @Test void recordNormalizesNullsBlankNameAndMode() {
        var lane = new ManualLane(" l1 ", "  ", null, " d ", null, null);
        assertEquals(new ManualLane("l1", "Actor", "", "d", SCOPED, ""), lane);
        assertThrows(IllegalArgumentException.class, () -> lane("l", "A", FIXED, " "));
    }

    @Test void forAuthProfilePicksEnabledLinkedSessionElseScoped() {
        var sessions = List.of(session("off", "auth-1", false), session("on", "auth-1", true), session("other", "auth-2", true));
        var fixed = ManualLane.forAuthProfile("Alice", "auth-1", "data-1", sessions);
        assertEquals(FIXED, fixed.sessionMode());
        assertEquals("on", fixed.sessionProfileId());
        assertEquals("Alice", fixed.name());
        assertEquals("auth-1", fixed.authProfileId());
        assertEquals("data-1", fixed.dataProfileId());
        assertFalse(fixed.id().isBlank());
        assertNotEquals(fixed.id(), ManualLane.forAuthProfile("Alice", "auth-1", "data-1", sessions).id());

        var scoped = ManualLane.forAuthProfile("Bob", "auth-3", "", List.of(session("off", "auth-3", false)));
        assertEquals(SCOPED, scoped.sessionMode());
        assertEquals("", scoped.sessionProfileId());
    }

    @Test void validateComparesSessionsAfterRuntimeBinds() {
        var binds = Map.of("general", "alice");
        var lanes = List.of(lane("a", "Default", FIXED, "general"), lane("b", "Alice", FIXED, "alice"));
        ManualLane.validate(lanes);
        var same = assertThrows(IllegalArgumentException.class, () -> ManualLane.validate(lanes, binds));
        assertTrue(same.getMessage().contains("Default") && same.getMessage().contains("Alice"), same.getMessage());
        assertTrue(same.getMessage().contains("bound"), same.getMessage());

        var scoped = List.of(lane("a", "Default", SCOPED, ""), lane("b", "Alice", FIXED, "alice"));
        ManualLane.validate(scoped);
        assertThrows(IllegalArgumentException.class, () -> ManualLane.validate(scoped, binds));
        ManualLane.validate(List.of(lane("a", "Default", SCOPED, ""), lane("b", "Bob", FIXED, "bob")), binds);
    }

    @Test void validateRejectsConflictsAndNamesLanes() {
        ManualLane.validate(List.of(lane("a", "A", SCOPED, "")));
        ManualLane.validate(List.of(lane("a", "A", NONE, ""), lane("b", "B", NONE, ""), lane("c", "C", SCOPED, ""),
                lane("d", "D", FIXED, "s1"), lane("e", "E", FIXED, "s2")));

        var fixedDup = assertThrows(IllegalArgumentException.class,
                () -> ManualLane.validate(List.of(lane("a", "Alice", FIXED, "s1"), lane("b", "Bob", FIXED, "s1"))));
        assertTrue(fixedDup.getMessage().contains("Alice") && fixedDup.getMessage().contains("Bob"), fixedDup.getMessage());
        assertFalse(fixedDup.getMessage().contains("s1"), fixedDup.getMessage());

        var twoScoped = assertThrows(IllegalArgumentException.class,
                () -> ManualLane.validate(List.of(lane("a", "Alice", SCOPED, ""), lane("b", "Bob", SCOPED, ""))));
        assertTrue(twoScoped.getMessage().contains("Alice") && twoScoped.getMessage().contains("Bob"), twoScoped.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> ManualLane.validate(List.of(lane("a", "Alice", SCOPED, ""), lane("b", "Bob", ASK, ""))));

        var dupIds = assertThrows(IllegalArgumentException.class,
                () -> ManualLane.validate(List.of(lane("same-id", "Alice", NONE, ""), lane("same-id", "Bob", NONE, ""))));
        assertFalse(dupIds.getMessage().contains("same-id"), dupIds.getMessage());

        var tooMany = new ArrayList<ManualLane>();
        for (int i = 0; i <= ManualLane.MAX_LANES; i++) tooMany.add(lane("l" + i, "L" + i, NONE, ""));
        assertThrows(IllegalArgumentException.class, () -> ManualLane.validate(tooMany));
        ManualLane.validate(tooMany.subList(0, ManualLane.MAX_LANES));
    }

    @Test void optionsUseLaneSessionAndKeepBaseToolAndOrigins() {
        var base = new ManualRunOptions(SCOPED, "", "PROXY", List.of("https://a.example"));
        assertEquals(new ManualRunOptions(FIXED, "s1", "PROXY", base.additionalOrigins()), lane("a", "A", FIXED, "s1").options(base));
        assertEquals(NONE, lane("b", "B", NONE, "").options(base).mode());
    }
}
