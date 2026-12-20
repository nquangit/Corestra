package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import java.awt.Color;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
