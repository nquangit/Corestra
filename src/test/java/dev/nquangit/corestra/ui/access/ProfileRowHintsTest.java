package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import org.junit.jupiter.api.Test;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Point;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileRowHintsTest {
    /** An Auth Profile row says nothing on hover except the exact expiry behind its relative pill. */
    @Test
    void aProfileRowHasNoWholeRowTooltip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long now = System.currentTimeMillis();
            AuthProfile alice = new AuthProfile("a", "alice", "user", "manual-less", Map.of("username", "alice@acme.test",
                    "password", "secret"), new AuthState(Map.of("token", "t"), Map.of(), Map.of(), now + 30 * 60_000L, now), true);
            DefaultListModel<Object> model = new DefaultListModel<>();
            model.addElement(alice);
            JList<Object> list = new JList<>(model);
            list.setCellRenderer(new ProfileRowRenderer());
            list.setSize(700, 200);
            list.doLayout();
            Set<String> seen = new TreeSet<>();
            java.awt.Rectangle cell = list.getCellBounds(0, 0);
            for (int x = cell.x; x < cell.x + cell.width; x += 3) {
                for (int y = cell.y; y < cell.y + cell.height; y += 2) {
                    String hint = dev.nquangit.corestra.ui.component.PaintedHints.inList(list, new Point(x, y));
                    if (hint != null) seen.add(hint);
                }
            }
            assertEquals(1, seen.size(), seen.toString());
            assertTrue(seen.iterator().next().startsWith("Valid until"), seen.toString());
        });
    }
}
