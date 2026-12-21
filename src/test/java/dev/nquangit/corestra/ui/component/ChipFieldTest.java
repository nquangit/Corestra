package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChipFieldTest {
    @Test
    void labelsChangeOnlyTheChipText() {
        ChipField field = ChipField.toggle(List.of("PROXY", "REPEATER")).labels(ChipField::titleCase);
        field.setValues(List.of("PROXY"));
        assertEquals("Proxy", ((AbstractButton) field.getComponent(0)).getText());
        ((AbstractButton) field.getComponent(1)).doClick();
        assertEquals(List.of("PROXY", "REPEATER"), field.getValues());
    }

    @Test
    void toggleChipsFollowOptionOrderAndNotifyOnClick() {
        ChipField field = ChipField.toggle(List.of("GET", "HEAD", "POST")).casing(ChipValues.Case.UPPER);
        List<List<String>> events = new ArrayList<>();
        field.addChangeListener(events::add);
        field.setValues(List.of("post", "*"));
        assertEquals(List.of("POST", "*"), field.getValues());
        assertTrue(events.isEmpty(), "setValues is silent");
        assertEquals(4, field.getComponentCount(), "options plus the unknown stored value");
        ((AbstractButton) field.getComponent(0)).doClick();
        assertEquals(List.of("GET", "POST", "*"), field.getValues());
        assertEquals(List.of(List.of("GET", "POST", "*")), events);
    }

    @Test
    void freeInputSplitsPastedTextIntoChips() throws Exception {
        ChipField field = ChipField.free("origin").validator(v -> v.startsWith("https://") ? null : "Needs https://");
        List<List<String>> events = new ArrayList<>();
        field.addChangeListener(events::add);
        SwingUtilities.invokeAndWait(() -> field.input().setText("https://a, https://b http"));
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(List.of("https://a", "https://b"), field.getValues());
        assertEquals("http", field.input().getText(), "text after the last separator stays editable");
        assertTrue(field.isAllValid());
        SwingUtilities.invokeAndWait(() -> field.input().replaceSelection(" "));
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(List.of("https://a", "https://b", "http"), field.getValues());
        assertFalse(field.isAllValid());
        assertEquals(2, events.size());
        long chips = List.of(field.getComponents()).stream().filter(c -> c instanceof AbstractButton).count();
        assertEquals(3, chips);
        Component last = field.getComponent(field.getComponentCount() - 1);
        assertTrue(last == field.input(), "input stays last");
    }
}
