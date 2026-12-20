package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import org.junit.jupiter.api.Test;

import javax.swing.DefaultListModel;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ProfileRowsTest {
    @Test
    void rowsFollowProviderOrderPutAnonymousLastAndSpecialGroupsLast() {
        AuthProvider empty = provider("empty", "Empty");
        AuthProvider second = provider("second", "Second");
        AuthProvider first = provider("first", "First");
        List<Object> rows = ProfileRows.rows(List.of(empty, second, first), List.of(
                profile("first-b", "bob", "first"),
                AuthProfile.anonymous("first-anon", "Anonymous", "first", true),
                profile("second-a", "Alice", "second"),
                profile("manual", "Manual user", AuthProfile.MANUAL_PROVIDER_ID),
                profile("missing", "Lost", "gone"),
                profile("first-a", "Alice", "first")));

        assertEquals(List.of(
                        "Second · 1", "Alice",
                        "First · 3", "Alice", "bob", "Anonymous",
                        "Manual · 1", "Manual user",
                        "Unknown provider · 1", "Lost"),
                rows.stream().map(ProfileRowsTest::label).toList());
    }

    @Test
    void collapsedGroupsKeepOnlyTheirHeadingAndCardLayoutPadsEveryGroupToWholeRows() {
        AuthProvider first = provider("first", "First");
        List<AuthProfile> profiles = List.of(profile("a", "a", "first"), profile("b", "b", "first"),
                profile("c", "c", "first"), profile("m", "m", AuthProfile.MANUAL_PROVIDER_ID));

        List<Object> folded = ProfileRows.rows(List.of(first), profiles, java.util.Set.of("first"), 1);
        assertEquals(List.of("First · 3", "Manual · 1", "m"), folded.stream().map(ProfileRowsTest::label).toList());
        assertEquals(true, ((ProfileRows.Header) folded.get(0)).collapsed());
        assertEquals(3, ((ProfileRows.Header) folded.get(0)).profiles().size());

        List<Object> cards = ProfileRows.rows(List.of(first), profiles, java.util.Set.of(), 2);
        assertEquals(List.of("First · 3", "-", "a", "b", "c", ".", "Manual · 1", "-", "m", "."),
                cards.stream().map(ProfileRowsTest::label).toList());
        assertEquals(0, cards.size() % 2);
        assertEquals(cards.get(0), ProfileRows.headerOf(cards.get(1)));
    }

    @Test
    void selectionModelSkipsHeadersInTheNavigationDirection() {
        DefaultListModel<Object> model = new DefaultListModel<>();
        model.addElement(new ProfileRows.Header("One · 1", null, 1));
        model.addElement(profile("one", "One", AuthProfile.MANUAL_PROVIDER_ID));
        model.addElement(new ProfileRows.Header("Two · 1", null, 1));
        model.addElement(profile("two", "Two", AuthProfile.MANUAL_PROVIDER_ID));
        ProfileRows.SelectionModel selection = new ProfileRows.SelectionModel(model);

        selection.setSelectionInterval(1, 1);
        selection.setSelectionInterval(2, 2);
        assertEquals(3, selection.getLeadSelectionIndex());
        selection.setSelectionInterval(2, 2);
        assertEquals(1, selection.getLeadSelectionIndex());
        assertInstanceOf(AuthProfile.class, model.get(selection.getLeadSelectionIndex()));
    }

    @Test
    void rowPillShowsRelativeExpiryAndKeepsOtherStatesAsIs() {
        long now = 10_000_000L;
        AuthProfile valid = new AuthProfile("v", "v", "", "p", Map.of(),
                new AuthState(Map.of(), Map.of(), Map.of(), now + 12 * 60_000L + 5, now - 1), true);
        AuthProfile expired = new AuthProfile("e", "e", "", "p", Map.of(),
                new AuthState(Map.of(), Map.of(), Map.of(), now - 5 * 60_000L, now - 9 * 60_000L), true);
        AuthProfile soon = new AuthProfile("s", "s", "", "p", Map.of(),
                new AuthState(Map.of(), Map.of(), Map.of(), now + 30_000L, now - 1), true);
        AuthProfile hours = new AuthProfile("h", "h", "", "p", Map.of(),
                new AuthState(Map.of(), Map.of(), Map.of(), now + 3 * 3_600_000L, now - 1), true);
        AuthProfile fresh = profile("f", "f", "p");
        assertEquals("Valid · 12 min left", ProfileRowRenderer.pillText(valid, AuthProfilesPanel.authState(valid, now), now));
        assertEquals("Expired 5 min ago", ProfileRowRenderer.pillText(expired, AuthProfilesPanel.authState(expired, now), now));
        assertEquals("Valid · < 1 min left", ProfileRowRenderer.pillText(soon, AuthProfilesPanel.authState(soon, now), now));
        assertEquals("Valid · 3 h left", ProfileRowRenderer.pillText(hours, AuthProfilesPanel.authState(hours, now), now));
        assertEquals("Not acquired", ProfileRowRenderer.pillText(fresh, AuthProfilesPanel.authState(fresh, now), now));
    }

    private static String label(Object row) {
        if (row instanceof ProfileRows.Spacer spacer) return spacer.owner() == null ? "." : "-";
        return row instanceof ProfileRows.Header header ? header.title() : ((AuthProfile) row).name();
    }

    private static AuthProvider provider(String id, String name) {
        return new AuthProvider(id, name, "", true, "", "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 0L, AuthKeepAliveConfig.disabled());
    }

    private static AuthProfile profile(String id, String name, String providerId) {
        return new AuthProfile(id, name, "", providerId, Map.of(), AuthState.empty(), true);
    }
}
