package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DataProfilesPanelTest {
    @Test
    void aRefreshKeepsTheSelectedRow() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveDataProfile(new DataProfile("d1", "Alice data", "", Map.of(), true));
        repository.saveDataProfile(new DataProfile("d2", "Bob data", "", Map.of(), true));
        SwingUtilities.invokeAndWait(() -> {
            DataProfilesPanel panel = new DataProfilesPanel(new AccessUiController(repository));
            javax.swing.JTable table = find(panel);
            table.setRowSelectionInterval(1, 1);
            repository.saveDataProfile(new DataProfile("d1", "Alice renamed", "", Map.of(), true));
            panel.refreshUi();
            assertEquals("Alice renamed", table.getValueAt(0, 0));
            assertEquals(1, table.getSelectedRow());
        });
    }

    private static javax.swing.JTable find(java.awt.Container root) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.JTable table) return table;
            javax.swing.JTable found = child instanceof java.awt.Container container ? find(container) : null;
            if (found != null) return found;
        }
        return null;
    }

    @Test
    void clearAllDeletesEveryProfileThroughTheController() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveDataProfile(new DataProfile("d1", "Alice data", "", Map.of("accountId", "1"), true));
        repository.saveDataProfile(new DataProfile("d2", "Bob data", "", Map.of("accountId", "2"), true));
        AccessUiController controller = new AccessUiController(repository);
        SwingUtilities.invokeAndWait(() -> {
            DataProfilesPanel panel = new DataProfilesPanel(controller);
            panel.deleteAllProfiles();
        });
        assertEquals(List.of(), controller.dataProfiles());
    }
}
