package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChooserPopupTest {
    private static final ChooserPopup.Option LOGIN = new ChooserPopup.Option("Login", "3 steps", true, false, () -> { });
    private static final ChooserPopup.Option ORDERS = new ChooserPopup.Option("Orders API", "1 step", false, false, () -> { });
    private static final ChooserPopup.Option NEW = new ChooserPopup.Option("New Flowise flow…", "", false, true, () -> { });

    @Test
    void clipShortensLongTextWithAnEllipsis() {
        assertEquals("abc", ChooserPopup.clip("abc", 3));
        assertEquals("ab…", ChooserPopup.clip("abcd", 2));
        assertEquals("", ChooserPopup.clip(null, 5));
    }

    @Test
    void filtersByLabelOrDetailCaseInsensitivelyAndKeepsActionRows() {
        List<ChooserPopup.Option> all = List.of(LOGIN, ORDERS, NEW);

        assertEquals(all, ChooserPopup.filter(all, " "));
        assertEquals(List.of(ORDERS, NEW), ChooserPopup.filter(all, "orders"));
        assertEquals(List.of(LOGIN, NEW), ChooserPopup.filter(all, "3 STEPS"));
        assertEquals(List.of(NEW), ChooserPopup.filter(all, "zzz"));
        assertEquals(List.of(ORDERS, NEW), ChooserPopup.filter(all, "ord 1"), "every word must match, in any order");
    }

    @Test
    void groupedRowsGetAHeaderWhenTheGroupChanges() {
        ChooserPopup.Option a1 = option("a1").inGroup("A");
        ChooserPopup.Option a2 = option("a2").inGroup("A");
        ChooserPopup.Option b1 = option("b1").inGroup("B");

        assertEquals(List.of("# A", "a1", "a2", "# B", "b1"), texts(ChooserPopup.rows(List.of(a1, a2, b1), "")));
        assertEquals(List.of("# B", "b1"), texts(ChooserPopup.rows(List.of(a1, a2, b1), "b")));
    }

    @Test
    void filteringAtTheTopSearchesInsideDrillDownRows() {
        ChooserPopup.Option alice = ChooserPopup.Option.folder("alice (user)", "2", List.of(option("username"), option("password")));
        ChooserPopup.Option bob = ChooserPopup.Option.folder("bob (admin)", "1", List.of(option("username")));
        List<ChooserPopup.Option> top = List.of(alice, bob);

        assertEquals(List.of("alice (user)", "bob (admin)"), texts(ChooserPopup.rows(top, "")));
        assertEquals(List.of("# alice (user)", "password"), texts(ChooserPopup.rows(top, "pass")));
        assertEquals(List.of("# bob (admin)", "username"), texts(ChooserPopup.rows(top, "bob user")));
    }

    @Test
    void levelFollowsThePathAndFallsBackToTheTop() {
        ChooserPopup.Option alice = ChooserPopup.Option.folder("alice", "", List.of(option("username")));
        List<ChooserPopup.Option> top = List.of(alice, option("other"));

        assertEquals(List.of("username"), ChooserPopup.level(top, List.of("alice")).stream().map(ChooserPopup.Option::label).toList());
        assertEquals(top, ChooserPopup.level(top, List.of("gone")));
        assertEquals(1, ChooserPopup.validPath(top, List.of("alice", "nope")).size());
    }

    private static ChooserPopup.Option option(String label) {
        return new ChooserPopup.Option(label, "", false, false, () -> { });
    }

    private static List<String> texts(List<ChooserPopup.Row> rows) {
        return rows.stream().map(r -> r.header() != null ? "# " + r.header() : r.option().label()).toList();
    }
}
