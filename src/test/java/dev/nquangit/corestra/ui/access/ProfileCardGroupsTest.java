package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileCardGroupsTest {
    @Test
    void oneHeadingAndOneCardListPerOpenGroupAndOneSelectionAcrossGroups() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<JList<Object>> installed = new ArrayList<>();
            ProfileCardGroups view = new ProfileCardGroups(key -> { }, installed::add, header -> null);
            List<Object> rows = ProfileRows.rows(List.of(), List.of(
                    profile("a", "a"), profile("b", "b"),
                    new AuthProfile("c", "c", "", "gone", Map.of(), AuthState.empty(), true)), Set.of());

            view.rebuild(rows, java.util.Map.of());

            assertEquals(4, view.getComponentCount()); // Manual heading, its cards, Unknown heading, its cards
            assertEquals(2, installed.size());
            assertTrue(view.select("a"));
            assertEquals("a", view.selected().orElseThrow().id());
            assertTrue(view.select("c"));
            assertEquals("c", view.selected().orElseThrow().id());
            assertEquals(-1, installed.get(0).getSelectedIndex()); // the other group's selection was cleared

            view.rebuild(rows, java.util.Map.of()); // keeps the selected profile
            assertEquals("c", view.selected().orElseThrow().id());
            view.rebuild(ProfileRows.rows(List.of(), List.of(profile("a", "a")), Set.of(ProfileRows.MANUAL_KEY)), java.util.Map.of());
            assertFalse(view.select("a"));
        });
    }

    private static AuthProfile profile(String id, String name) {
        return new AuthProfile(id, name, "", AuthProfile.MANUAL_PROVIDER_ID, Map.of(), AuthState.empty(), true);
    }
}
