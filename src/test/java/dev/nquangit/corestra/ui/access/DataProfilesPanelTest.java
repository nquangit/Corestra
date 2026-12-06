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
