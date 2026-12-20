package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import java.awt.Color;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class ActorAvatarTest {
    @Test
    void initialsUseTheFirstTwoPartsOrTheFirstTwoLetters() {
        assertEquals("Al", ActorAvatar.initials("alice"));
        assertEquals("TA", ActorAvatar.initials("tenantB-admin"));
        assertEquals("AA", ActorAvatar.initials("admin@acme.test"));
        assertEquals("?", ActorAvatar.initials("  "));
    }

    @Test
    void colourIsStableForEquivalentKeys() {
        Color first = ActorAvatar.colour(" Admin ");

        assertEquals(first, ActorAvatar.colour("admin"));
        assertEquals(first, ActorAvatar.colour("ADMIN"));
    }

    @Test
    void sixRolesGetSixColoursAndANewRoleKeepsTheOldOnes() {
        try {
            java.util.List<String> roles = new java.util.ArrayList<>(java.util.List.of("admin", "support", "user", "auditor", "read-only"));
            ActorAvatar.assignColours(roles);
            java.util.List<Color> before = roles.stream().map(ActorAvatar::colour).toList();
            assertEquals(5, new java.util.HashSet<>(before).size());

            roles.add("billing");
            ActorAvatar.assignColours(roles);
            assertEquals(before, roles.subList(0, 5).stream().map(ActorAvatar::colour).toList());
            assertEquals(6, roles.stream().map(ActorAvatar::colour).distinct().count());
            assertNotEquals(ActorAvatar.colour("admin"), ActorAvatar.colour("support"));
        } finally {
            ActorAvatar.assignColours(java.util.List.of());
        }
    }
}
