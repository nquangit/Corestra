package dev.nquangit.corestra.ui.access;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessUiTest {
    @Test
    void anUntouchedNumberIsAcceptedInEveryLocale() {
        java.util.Locale before = java.util.Locale.getDefault();
        try {
            for (String tag : List.of("en-US", "vi-VN", "de-CH", "fr-FR", "ar-EG", "fa-IR", "hi-IN")) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag));
                javax.swing.JSpinner spinner = dev.nquangit.corestra.ui.component.NumberField.keepsTyped(new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(3600, 0, 100_000, 1)));
                assertEquals(3600, AccessUi.number(spinner, "TTL").intValue(), tag);
                ((javax.swing.JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setText("6x");
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> AccessUi.number(spinner, "TTL"), tag);
            }
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    @Test
    void aNumberFieldRewritingItsOwnTextIsNoEdit() throws Exception {
        int[] edits = {0};
        javax.swing.JSpinner spinner = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(5, 0, 10, 1));
        javax.swing.JFormattedTextField field = ((javax.swing.JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            AccessDrawers.watchChanges(spinner, () -> edits[0]++);
            field.setText(field.getText()); // what focus does
        });
        javax.swing.SwingUtilities.invokeAndWait(() -> assertEquals(0, edits[0]));
        javax.swing.SwingUtilities.invokeAndWait(() -> field.setText("7"));
        javax.swing.SwingUtilities.invokeAndWait(() -> org.junit.jupiter.api.Assertions.assertTrue(edits[0] > 0));
    }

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
