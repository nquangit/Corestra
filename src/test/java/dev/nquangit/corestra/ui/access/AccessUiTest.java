package dev.nquangit.corestra.ui.access;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessUiTest {
    private record Item(String id, String name) { }

    @Test
    void optionsShowNamesAndDisambiguateDuplicatesWithoutIds() {
        List<AccessUi.Option> options = AccessUi.options(
                List.of(new Item("uuid-1", "Alice"), new Item("uuid-2", "Bob"), new Item("uuid-3", "Alice"),
                        new Item("uuid-4", " ")),
                Item::id, Item::name);

        assertEquals(List.of("Alice #1", "Bob", "Alice #2", "(unnamed)"),
                options.stream().map(AccessUi.Option::toString).toList());
        assertEquals("uuid-3", options.get(2).id());
    }

    @Test
    void selectingUnknownIdKeepsItAsMissingOptionInsteadOfDroppingIt() {
        JComboBox<AccessUi.Option> combo = AccessUi.combo(
                List.of(new AccessUi.Option("a", "Alice")), "", "gone-id");

        assertEquals("gone-id", AccessUi.id(combo));
        assertEquals(AccessUi.MISSING, combo.getSelectedItem().toString());

        AccessUi.select(combo, "");
        assertEquals("", AccessUi.id(combo));
        AccessUi.select(combo, "a");
        assertEquals("a", AccessUi.id(combo));
    }

    @Test
    void humanizeReplacesLongKnownIdsWithQuotedNames() {
        Map<String, String> names = Map.of(
                "data-0b6f1c2e-aaaa", "Alice order",
                "t1", "Short");

        assertEquals("Missing data profile: \"Alice order\" (t1)",
                AccessUi.humanize("Missing data profile: data-0b6f1c2e-aaaa (t1)", names));
        assertEquals("", AccessUi.name(names, ""));
        assertEquals(AccessUi.MISSING, AccessUi.name(names, "unknown"));
        assertEquals("Short", AccessUi.name(names, "t1"));
    }
}
