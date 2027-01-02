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

    @Test
    void dataIsOrderedAndNamedByTheCompanyOfItsOwner() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (String company : List.of("GLOBEX", "ACME")) {
            repository.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile(company, "maker", "", "manual", Map.of(), null, true).withGroup(company));
            repository.saveDataProfile(new DataProfile("d" + company, "Accounts", company, Map.of(), true));
        }
        repository.saveDataProfile(new DataProfile("free", "Shared", "", Map.of(), true));
        AccessUiController controller = new AccessUiController(repository);
        assertEquals(List.of("Accounts · GLOBEX", "Accounts · ACME", "Shared"),
                AccessUi.dataProfileOptions(controller).stream().map(AccessUi.Option::label).toList());
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTable table = find(new DataProfilesPanel(controller));
            assertEquals("maker · ACME", table.getValueAt(0, 1));
            assertEquals("Shared", table.getValueAt(2, 0));
        });
    }

    @Test
    void savingAProfileKeepsTheOrderOfItsKeys() {
        java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<>();
        for (String key : List.of("orderId", "customer", "address", "voucher", "phone", "branch", "amount", "note")) values.put(key, "v");
        List<String> order = List.copyOf(values.keySet());
        assertEquals(order, List.copyOf(new DataProfileFormModel("Alice data", "", true, values).values().keySet()));
        assertEquals(order, List.copyOf(new DataProfile("d1", "Alice data", "", values, true).values().keySet()));
    }

    private static javax.swing.JTable find(java.awt.Container root) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.JTable table) return table;
            javax.swing.JTable found = child instanceof java.awt.Container container ? find(container) : null;
            if (found != null) return found;
        }
        return null;
    }

    /** An Access plan reads the profiles while it runs; the page still shows them. */
    @Test
    void whileLockedNothingIsAddedDeletedOrTurnedOff() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveDataProfile(new DataProfile("d1", "Alice data", "", Map.of(), true));
        repository.saveDataProfile(new DataProfile("d2", "Bob data", "", Map.of(), true));
        SwingUtilities.invokeAndWait(() -> {
            DataProfilesPanel panel = new DataProfilesPanel(new AccessUiController(repository));
            javax.swing.JTable table = find(panel);
            panel.show("d2");
            assertEquals(1, table.getSelectedRow());
            List<DataProfile> before = List.copyOf(repository.dataProfiles());
            panel.setEditingEnabled(false);
            for (String key : List.of("DELETE", "SPACE")) {
                Object action = table.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(javax.swing.KeyStroke.getKeyStroke(key));
                table.getActionMap().get(action).actionPerformed(new java.awt.event.ActionEvent(table, 0, ""));
            }
            assertEquals(before, List.copyOf(repository.dataProfiles()));
            panel.setEditingEnabled(true);
            Object delete = table.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(javax.swing.KeyStroke.getKeyStroke("DELETE"));
            table.getActionMap().get(delete).actionPerformed(new java.awt.event.ActionEvent(table, 0, ""));
            assertEquals(1, repository.dataProfiles().size(), "the lock, not a dead key, kept it");
        });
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

    @Test
    void theAuthenticationPageDecidesTheLockAndOpensItAtAProfile() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveDataProfile(new DataProfile("d1", "Alice data", "", Map.of(), true));
        repository.saveDataProfile(new DataProfile("d2", "Bob data", "", Map.of(), true));
        SwingUtilities.invokeAndWait(() -> {
            AuthenticationPanel panel = new AuthenticationPanel(new AccessUiController(repository));
            panel.showDataProfile("d2");
            javax.swing.JTable table = find((java.awt.Container) panel.showSubTab("Data Profiles"));
            assertEquals(1, table.getSelectedRow());
            ((DataProfilesPanel) panel.showSubTab("Data Profiles")).setEditingEnabled(false);
            panel.refreshUi();
            assertEquals(true, table.isEnabled(), "the page decides the lock from the plan: none runs");
        });
    }
}
