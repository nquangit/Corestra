package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("TransformGroups")
class TransformGroupsTest {
    @AfterEach
    void resetGroups() {
        TransformGroups.reset();
    }

    @Test
    void savesAndFindsGroupsCaseInsensitively() {
        AtomicReference<List<TransformGroup>> stored = new AtomicReference<>(List.of());
        TransformGroups.install(stored::get, stored::set);

        TransformGroups.save(List.of(new TransformGroup("JWT.v1", List.of("trim"))));

        assertEquals(List.of("trim"), TransformGroups.find("jwt.V1").orElseThrow().transforms());
        assertEquals("group:JWT.v1", TransformGroups.reference("JWT.v1"));
        assertTrue(TransformGroups.isReference("GrOuP: JWT.v1 "));
        assertEquals("JWT.v1", TransformGroups.referenceName("GrOuP: JWT.v1 "));
    }

    @Test
    void rejectsInvalidAndCaseInsensitiveDuplicateNames() {
        assertThrows(IllegalArgumentException.class, () -> new TransformGroup("bad name", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TransformGroup(" padded ", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TransformGroup(" ", List.of()));
        assertThrows(IllegalArgumentException.class, () -> TransformGroups.save(List.of(
                new TransformGroup("jwt", List.of()), new TransformGroup("JWT", List.of()))));
    }

    @Test
    void copiesTransformListsAndResetDisconnectsInstalledStorage() {
        java.util.ArrayList<String> transforms = new java.util.ArrayList<>(List.of("trim"));
        TransformGroup group = new TransformGroup("safe", transforms);
        transforms.add("uppercase");
        assertEquals(List.of("trim"), group.transforms());
        assertThrows(UnsupportedOperationException.class, () -> group.transforms().add("suffix:x"));

        TransformGroups.install(() -> List.of(group), ignored -> fail("reset sink must be a no-op"));
        TransformGroups.reset();
        TransformGroups.save(List.of(group));
        assertTrue(TransformGroups.all().isEmpty());
    }
}
