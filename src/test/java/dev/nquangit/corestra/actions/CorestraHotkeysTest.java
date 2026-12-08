package dev.nquangit.corestra.actions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CorestraHotkeysTest {

    @Test
    void normalizesCaseAndSpacing() {
        assertEquals("Ctrl+Alt+F", CorestraHotkeys.normalize(" ctrl + alt + f "));
        assertEquals("Ctrl+Shift+F5", CorestraHotkeys.normalize("CTRL+shift+f5"));
        assertEquals("", CorestraHotkeys.normalize("  "));
    }

    @Test
    void rejectsInvalidCombos() {
        for (String bad : new String[]{"F", "Shift+F", "Ctrl+", "Ctrl+Alt", "Ctrl+Foo", "Ctrl+Ctrl+F", "Hyper+F", "Ctrl+F+G"}) {
            assertThrows(IllegalArgumentException.class, () -> CorestraHotkeys.normalize(bad), bad);
        }
    }

    @Test
    void validatesWholeSetAndAllowsDisabling() {
        CorestraHotkeys keys = new CorestraHotkeys("ctrl+alt+f", "", "Ctrl+Alt+H", "", "ctrl+alt+o", "");
        assertEquals(new CorestraHotkeys("Ctrl+Alt+F", "", "Ctrl+Alt+H", "", "Ctrl+Alt+O", ""), keys);
        assertThrows(IllegalArgumentException.class, () -> new CorestraHotkeys("Ctrl+Alt+F", "ctrl+alt+f", "", "", "", ""));
        assertThrows(IllegalArgumentException.class, () -> new CorestraHotkeys("", "", "", "", "Ctrl+Alt+V", "ctrl+alt+v"));
        assertEquals("Ctrl+Alt+F", CorestraHotkeys.defaults().addToFlow());
        assertEquals("Ctrl+Alt+O", CorestraHotkeys.defaults().totpCodes());
        assertEquals("Ctrl+Alt+V", CorestraHotkeys.defaults().insertVariable());
    }

    @Test
    void labelSuffixIsEmptyWhenDisabled() {
        assertEquals("", CorestraHotkeys.suffix(""));
        assertEquals("   Ctrl+Alt+M", CorestraHotkeys.suffix("Ctrl+Alt+M"));
    }
}
