package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.http.transform.TransformGroup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransformGroupsDialogTest {
    private static final List<TransformGroup> GROUPS = List.of(
            new TransformGroup("jwt", List.of("stripPrefix:Bearer ", "base64Decode")),
            new TransformGroup("jwt-copy", List.of("trim")));

    @Test
    void validateRejectsBadDuplicateEmptyAndSelfReferencingGroups() {
        assertNull(TransformGroupsDialog.validate("sig", List.of("sha256"), GROUPS, -1));
        assertNull(TransformGroupsDialog.validate("jwt", List.of("trim"), GROUPS, 0), "editing keeps its own name");
        assertTrue(TransformGroupsDialog.validate("my group", List.of("trim"), GROUPS, -1).startsWith("Group name"));
        assertTrue(TransformGroupsDialog.validate("JWT", List.of("trim"), GROUPS, -1).contains("already exists"));
        assertEquals("Add at least one transform.", TransformGroupsDialog.validate("x", List.of(), GROUPS, -1));
        assertEquals("A group cannot use itself.", TransformGroupsDialog.validate("x", List.of("Group:X"), GROUPS, -1));
    }

    @Test
    void copyNameSkipsTakenNames() {
        assertEquals("jwt-copy2", TransformGroupsDialog.copyName("jwt", GROUPS));
        assertEquals("sig-copy", TransformGroupsDialog.copyName("sig", GROUPS));
    }
}
