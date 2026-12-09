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
}
