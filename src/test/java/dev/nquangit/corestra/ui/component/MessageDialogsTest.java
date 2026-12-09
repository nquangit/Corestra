package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MessageDialogsTest {
    @Test
    void shortMessagesStayPlainAndLongOnesWrap() {
        assertFalse(MessageDialogs.needsWrap("Delete step ‘Login’?"));
        assertFalse(MessageDialogs.needsWrap("line\n".repeat(MessageDialogs.MAX_LINES - 1)));
        String url = "https://app.test/" + "segment/".repeat(40);
        assertTrue(MessageDialogs.needsWrap("Delete step ‘POST " + url + "’?"));
        assertTrue(MessageDialogs.needsWrap("x\n".repeat(MessageDialogs.MAX_LINES + 1)));
        assertSame("short", MessageDialogs.fit("short"));
    }

    @Test
    void messageArraysAreFittedPartByPart() {
        Object[] parts = (Object[]) MessageDialogs.fit(new Object[]{"short", 42});
        assertEquals("short", parts[0]);
        assertEquals(42, parts[1]);
    }
}
