package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HotkeySettingsPanelTest {
    @Test
    void validChangesAutosaveInvalidOnesStayUnsavedAndDuplicatesAreAllowed() throws Exception {
        List<Map<HotkeyAction, String>> savedMaps = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            HotkeySettingsPanel panel = new HotkeySettingsPanel(Hotkeys.defaults(), savedMaps::add);
            int copyRules = HotkeyAction.COPY_RULES.ordinal();

            panel.set(copyRules, "Shift+A");          // types a capital letter: refused
            assertTrue(savedMaps.isEmpty(), "nothing saved while the only change is invalid");
            assertEquals("Shift+A", panel.shortcut(HotkeyAction.COPY_RULES), "the invalid entry stays visible");

            panel.set(HotkeyAction.ADD_TO_FLOW.ordinal(), ""); // valid while COPY_RULES is still invalid: saved alone
            assertEquals(1, savedMaps.size());
            assertEquals("", savedMaps.getLast().get(HotkeyAction.ADD_TO_FLOW));
            assertEquals(HotkeyAction.COPY_RULES.defaultCombo(), savedMaps.getLast().get(HotkeyAction.COPY_RULES));

            panel.set(copyRules, " ctrl + s ");        // same key as Manual Save: allowed, normalized
            assertEquals(2, savedMaps.size());
            assertEquals("Ctrl+S", savedMaps.getLast().get(HotkeyAction.COPY_RULES));
            assertEquals("Ctrl+S", savedMaps.getLast().get(HotkeyAction.MANUAL_SAVE));
            assertEquals("Ctrl+S", panel.shortcut(HotkeyAction.COPY_RULES));
        });
    }

    @Test
    void theFilterFindsActionsByNamePlaceAndKeysAndEditsTheRowShown() throws Exception {
        List<Map<HotkeyAction, String>> savedMaps = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            HotkeySettingsPanel panel = new HotkeySettingsPanel(Hotkeys.defaults(), savedMaps::add);
            panel.filter.setText(HotkeyAction.COPY_RULES.label());
            assertEquals(1, panel.table.getRowCount());
            assertEquals("1 of " + HotkeyAction.values().length, panel.filter.countText());
            panel.table.setRowSelectionInterval(0, 0);
            panel.table.setValueAt("Alt+J", 0, HotkeySettingsPanel.SHORTCUT);
            assertEquals("Alt+J", savedMaps.getLast().get(HotkeyAction.COPY_RULES));
            assertEquals(0, panel.table.getSelectedRow(), "the row stays selected");
            panel.filter.setText("alt+j");
            assertTrue(panel.table.getRowCount() >= 1);
        });
    }

    @Test
    void mergeValidKeepsSavedValuesForInvalidRows() {
        Map<HotkeyAction, String> saved = new EnumMap<>(Hotkeys.defaults());
        Map<HotkeyAction, String> edited = new EnumMap<>(saved);
        edited.put(HotkeyAction.COPY_RULES, "Shift+A");
        edited.put(HotkeyAction.MOVE_UP, "alt + j");
        Map<HotkeyAction, String> merged = HotkeySettingsPanel.mergeValid(saved, edited);
        assertEquals(saved.get(HotkeyAction.COPY_RULES), merged.get(HotkeyAction.COPY_RULES));
        assertEquals("Alt+J", merged.get(HotkeyAction.MOVE_UP));
        assertEquals(HotkeySettingsPanel.mergeValid(saved, saved), saved);
    }
}
