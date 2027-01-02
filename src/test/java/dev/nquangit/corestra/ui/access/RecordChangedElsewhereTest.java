package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.ui.component.OverlayHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.AbstractButton;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** A record drawer never writes over, or brings back, a record that changed or was deleted while the drawer was open. */
@ResourceLock("CorestraPromptDialogs")
class RecordChangedElsewhereTest {
    private static final AuthState OLD = state("old", 1_000L);
    private static final AuthState NEW = state("new", 2_000L);

    private final InMemoryAccessRepository repository = new InMemoryAccessRepository();
    private final AccessUiController controller = new AccessUiController(repository);
    private final List<String> asked = new ArrayList<>();
    private final ArrayDeque<String> answers = new ArrayDeque<>();
    private JFrame frame;
    private JTabbedPane tabs;
    private OverlayHost host;
    private AuthProfilesPanel profiles;
    private Timer dialogs;

    @BeforeEach
    void show() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        edt(() -> {
            tabs = new JTabbedPane();
            host = new OverlayHost(tabs);
            profiles = new AuthProfilesPanel(controller);
            tabs.addTab("Records", profiles);
            tabs.addTab("Other", new JPanel());
            host.setTabs(tabs);
            frame = new JFrame();
            frame.setContentPane(host);
            frame.setSize(1200, 700);
            frame.setVisible(true);
            // Answers each question with the next queued button (none queued = close it) and records its text.
            dialogs = new Timer(30, event -> {
                for (Window window : Window.getWindows()) {
                    if (!(window instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    JOptionPane pane = find(dialog, JOptionPane.class, ignored -> true);
                    if (pane == null) continue;
                    asked.add(String.valueOf(pane.getMessage()));
                    Object answer = answers.poll();
                    pane.setValue(java.util.Arrays.stream(pane.getOptions()).filter(option -> option instanceof javax.swing.AbstractButton button
                            && button.getText().equals(answer)).findFirst().orElse(JOptionPane.CLOSED_OPTION));
                }
            });
            dialogs.start();
            return null;
        });
    }

    @AfterEach
    void close() throws Exception {
        if (frame == null) return;
        edt(() -> {
            dialogs.stop();
            host.disposeAll();
            frame.dispose();
            return null;
        });
    }

    // ── Auth Profile ────────────────────────────────────────────────────────

    @Test
    void aCleanProfileDrawerNeverWritesAndShowsTheStoredValuesWhenShownAgain() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        store(alice, "Alice", "admin", NEW);
        hide();
        assertEquals(NEW, stored(alice).state());
        assertEquals("admin", stored(alice).role());
        showAgain();
        assertEquals("admin", field("Role").getText());
        assertEquals("new", table("accessToken").getValueAt(0, 1));
        assertEquals(List.of(), asked);
    }

    @Test
    void anOpenDrawerSaysThatItShowsOlderValuesAndLoadsTheStoredOnesOnClick() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        Thread.sleep(700); // one tick of the drawer's 500 ms timer
        assertTrue(edt(() -> outdatedPill() == null));
        store(alice, "Alice", "admin", NEW);
        Thread.sleep(700);
        assertEquals("user", field("Role").getText(), "never reloaded under the user's hands");
        edt(() -> {
            Component pill = outdatedPill();
            pill.dispatchEvent(new java.awt.event.MouseEvent(pill, java.awt.event.MouseEvent.MOUSE_CLICKED, 0L, 0, 3, 3, 1, false));
            return null;
        });
        assertEquals("admin", field("Role").getText());
        assertEquals("new", table("accessToken").getValueAt(0, 1));
        assertTrue(edt(() -> outdatedPill() == null));
    }

    private Component outdatedPill() {
        return find(host, dev.nquangit.corestra.ui.component.StatusPill.class,
                pill -> pill.isShowing() && "Changed elsewhere".equals(pill.getText()));
    }

    @Test
    void theMatrixButtonsWrapSoThatTheRunButtonStaysOnScreen() throws Exception {
        MatrixPanel matrix = edt(() -> {
            MatrixPanel created = new MatrixPanel(controller);
            tabs.setComponentAt(0, created);
            frame.setSize(1200, 700);
            frame.validate();
            frame.setSize(560, 700);
            frame.validate();
            return created;
        });
        edt(() -> null);
        Thread.sleep(300); // the resize event and the second layout
        edt(() -> {
            for (String text : List.of("▶ Start plan", "Copy summary")) { // Stop takes the place of Start plan
                AbstractButton button = find(matrix, AbstractButton.class, b -> text.equals(b.getText()));
                assertEquals(new java.awt.Rectangle(button.getSize()), button.getVisibleRect());
                assertTrue(button.getWidth() > 0);
            }
            return null;
        });
    }

    @Test
    void anEditKeepsWhatChangedElsewhereInOtherFields() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        type("Name", "Alice 2");
        store(alice, "Alice", "admin", NEW);
        hide();
        assertEquals("Alice 2", stored(alice).name());
        assertEquals("admin", stored(alice).role());
        assertEquals(NEW, stored(alice).state());
        assertEquals(List.of(), asked);
        showAgain();
        assertEquals("admin", field("Role").getText(), "the merged values are shown");
        assertEquals("Alice 2", field("Name").getText());
    }

    @Test
    void theSaveKeyMergesShowsTheResultAndAsksAboutASessionEditedDuringALogin() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        type("Name", "Alice 2");
        store(alice, "Alice", "admin", NEW);
        saveKey();
        assertEquals("Alice 2", stored(alice).name());
        assertEquals("new", table("accessToken").getValueAt(0, 1));
        edt(() -> {
            table("accessToken").setValueAt("typed", 0, 1);
            return null;
        });
        store(alice, "Alice 2", "admin", state("newer", 3_000L));
        answers.add("Keep editing");
        saveKey();
        assertEquals("newer", stored(alice).state().variables().get("accessToken"));
        assertTrue(asked.getFirst().contains("session values"), asked.toString());
        assertEquals("typed", table("accessToken").getValueAt(0, 1));
    }

    @Test
    void takingBackASavedSessionValueIsStored() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        for (String token : List.of("typed", "old")) {
            edt(() -> {
                table("accessToken").setValueAt(token, 0, 1);
                return null;
            });
            saveKey();
            assertEquals(token, stored(alice).state().variables().get("accessToken"));
        }
    }

    @Test
    void sessionValuesNeverStampedAreNotTakenForAnEdit() throws Exception {
        AuthProfile alice = controller.saveAuthProfile("", new AuthProfileFormModel("Alice", "user", AuthProfile.MANUAL_PROVIDER_ID,
                true, Map.of(), Map.of(), Map.of(), Map.of(), 0L, 0L, TotpReuse.PROJECT_DEFAULT, ""));
        repository.saveAuthProfile(new AuthProfile(alice.id(), "Alice", "user", AuthProfile.MANUAL_PROVIDER_ID, Map.of(),
                new AuthState(Map.of("accessToken", "imported"), Map.of(), Map.of(), 0L, 0L), true));
        open(stored(alice));
        edt(() -> {
            table("accessToken").setValueAt("typed", 0, 1);
            return null;
        });
        saveKey();
        store(alice, "Alice", "user", state("rotated", System.currentTimeMillis() + 5_000L)); // a login
        type("Role", "auditor");
        saveKey();
        assertEquals(List.of(), asked);
        assertEquals("auditor", stored(alice).role());
        assertEquals("rotated", stored(alice).state().variables().get("accessToken"));
    }

    @Test
    void theSameFieldChangedOnBothSidesIsAskedAboutNotGuessed() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        type("Role", "auditor");
        store(alice, "Alice B", "admin", OLD);
        hide();
        assertEquals("admin", stored(alice).role(), "hiding does not ask, so it does not write");
        showAgain();
        assertEquals("auditor", field("Role").getText(), "the edit is kept");

        answers.add("Keep editing");
        assertFalse(edt(host::closeDrawer));
        assertEquals("admin", stored(alice).role());
        assertTrue(asked.getFirst().contains("role") && asked.getFirst().contains("Alice"), asked.toString());

        answers.add("Use my values");
        assertTrue(edt(host::closeDrawer));
        assertEquals("auditor", stored(alice).role());
        assertEquals("Alice B", stored(alice).name(), "only the asked field is replaced");
        assertEquals(2, asked.size(), asked.toString());
    }

    @Test
    void aDeletedProfileWithEditsIsNeverStoredAgainUnasked() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        type("Role", "auditor");
        controller.deleteAuthProfile(alice.id());
        hide();
        assertEquals(List.of(), controller.authProfiles());
        showAgain();
        assertEquals("auditor", field("Role").getText());

        answers.add("Save as new");
        assertTrue(edt(host::closeDrawer));
        assertTrue(asked.getFirst().contains("was deleted"), asked.toString());
        AuthProfile saved = controller.authProfiles().getFirst();
        assertEquals("auditor", saved.role());
        assertFalse(saved.id().equals(alice.id()), "a new record, not the deleted one");
    }

    @Test
    void theEditsOfADeletedProfileCanBeDiscarded() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        type("Role", "auditor");
        controller.deleteAuthProfile(alice.id());
        answers.add("Discard");
        assertTrue(edt(host::closeDrawer));
        assertEquals(List.of(), controller.authProfiles());
        assertEquals(1, asked.size());
    }

    @Test
    void aCleanDrawerOfADeletedProfileJustGoesAway() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        hide();
        controller.deleteAuthProfile(alice.id());
        showAgain();
        assertFalse(edt(host::isDrawerOpen));
        assertEquals(List.of(), controller.authProfiles());
        assertEquals(List.of(), asked);
    }

    @Test
    void aLoginBetweenTwoSavesIsKept() throws Exception {
        AuthProfile alice = profile("Alice");
        open(alice);
        edt(() -> {
            table("accessToken").setValueAt("typed", 0, 1);
            return null;
        });
        hide();
        assertEquals("typed", stored(alice).state().variables().get("accessToken"));
        showAgain();
        assertTrue(edt(host::isDrawerOpen), "the same drawer saves twice");
        type("Role", "auditor");
        store(alice, stored(alice).name(), stored(alice).role(), NEW);
        hide();
        assertEquals("auditor", stored(alice).role());
        assertEquals(NEW, stored(alice).state());
        assertEquals(List.of(), asked);
    }

    @Test
    void togglingAListedProfileKeepsANewerLogin() throws Exception {
        AuthProfile alice = profile("Alice");
        store(alice, "Alice", "user", NEW);
        edt(() -> {
            profiles.toggleRow(alice).save(false); // the row still shows the old record
            return null;
        });
        assertEquals(NEW, stored(alice).state());
        assertFalse(stored(alice).enabled());
        controller.deleteAuthProfile(alice.id());
        assertThrows(IllegalArgumentException.class, () -> profiles.toggleRow(alice).save(true));
        assertEquals(List.of(), controller.authProfiles());
    }

    // ── Auth Provider ───────────────────────────────────────────────────────

    @Test
    void aProviderEditKeepsOtherFieldsAndAsksAboutTheSameOne() throws Exception {
        AuthProvider okta = provider("Okta", "");
        open(okta);
        type("Name", "Okta EU");
        storeProvider(okta, "Okta", "by import");
        hide();
        assertEquals("Okta EU", stored(okta).name());
        assertEquals("by import", stored(okta).description());
        assertEquals(List.of(), asked);

        edt(() -> { host.disposeAll(); return null; });
        showAgain();
        open(stored(okta));
        type("Description", "mine");
        storeProvider(okta, "Okta EU", "theirs");
        hide();
        assertEquals("theirs", stored(okta).description());
        showAgain();
        answers.add("Use my values");
        assertTrue(edt(host::closeDrawer));
        assertEquals("mine", stored(okta).description());
        assertTrue(asked.getFirst().contains("description"), asked.toString());
    }

    @Test
    void aCleanProviderDrawerShowsTheStoredValuesWhenShownAgain() throws Exception {
        AuthProvider okta = provider("Okta", "");
        open(okta);
        hide();
        storeProvider(okta, "Okta", "by import");
        showAgain();
        assertEquals("by import", field("Description").getText());
        assertEquals("by import", stored(okta).description());
    }

    @Test
    void aDeletedProviderIsNeverStoredAgainUnasked() throws Exception {
        AuthProvider okta = provider("Okta", "");
        open(okta);
        type("Description", "mine");
        controller.deleteAuthProvider(okta.id());
        hide();
        assertEquals(List.of(), controller.authProviders());
        showAgain();
        answers.add("Save as new");
        assertTrue(edt(host::closeDrawer));
        assertEquals("mine", controller.authProviders().getFirst().description());
        assertFalse(controller.authProviders().getFirst().id().equals(okta.id()));

        AuthProvider clean = controller.authProviders().getFirst();
        open(clean);
        controller.deleteAuthProvider(clean.id());
        assertTrue(edt(host::closeDrawer));
        assertEquals(List.of(), controller.authProviders());
        assertEquals(1, asked.size(), asked.toString());
    }

    @Test
    void theControllerRefusesToStoreADeletedRecordUnderItsOldId() {
        AuthProfile alice = profile("Alice");
        AuthProvider okta = provider("Okta", "");
        controller.deleteAuthProfile(alice.id());
        controller.deleteAuthProvider(okta.id());
        assertThrows(IllegalArgumentException.class, () -> controller.saveAuthProfile(alice.id(), AuthProfileFormModel.from(alice)));
        assertThrows(IllegalArgumentException.class, () -> controller.saveAuthProvider(okta.id(), AuthProviderFormModel.from(okta)));
        assertThrows(IllegalArgumentException.class, () -> AuthProvidersPanel.saveEnabled(controller, okta, false));
        assertEquals(List.of(), controller.authProfiles());
        assertEquals(List.of(), controller.authProviders());
    }

    // ── Editors with a Save button ──────────────────────────────────────────

    @Test
    void savingADataProfileThatChangedOrWasDeletedElsewhereAsksFirst() throws Exception {
        DataProfile data = controller.saveDataProfile("", new DataProfileFormModel("Alice data", "", true, Map.of("id", "1")));
        DataProfilesPanel panel = edt(() -> {
            DataProfilesPanel created = new DataProfilesPanel(controller);
            tabs.setComponentAt(0, created);
            created.showEditor(data);
            return created;
        });
        assertTrue(panel.isShowing());
        edt(() -> {
            find(host, JTextField.class, text -> "Alice data".equals(text.getText())).setText("Mine");
            return null;
        });
        controller.saveDataProfile(data.id(), new DataProfileFormModel("Alice data", "", true, Map.of("id", "2")));
        save();
        assertEquals("Alice data", controller.dataProfiles().getFirst().name(), "the closed question is a no");
        assertTrue(edt(host::isDrawerOpen));
        assertTrue(asked.getFirst().contains("changed elsewhere"), asked.toString());

        controller.deleteDataProfile(data.id());
        save();
        assertEquals(List.of(), controller.dataProfiles());
        assertTrue(asked.getLast().contains("deleted"), asked.toString());
        answers.add("Save anyway");
        save();
        assertEquals("Mine", controller.dataProfiles().getFirst().name());
        assertFalse(edt(host::isDrawerOpen));
    }

    @Test
    void closingAnEditedDrawerOffersSaveDiscardKeepEditing() throws Exception {
        DataProfile data = controller.saveDataProfile("", new DataProfileFormModel("Alice data", "", true, Map.of("id", "1")));
        DataProfilesPanel panel = edt(() -> {
            DataProfilesPanel created = new DataProfilesPanel(controller);
            tabs.setComponentAt(0, created);
            created.showEditor(data);
            return created;
        });
        type("Name", "Mine");
        answers.add("Keep editing");
        assertFalse(edt(host::closeDrawer));
        assertFalse(edt(host::closeDrawer), "✕ on the question keeps editing too");
        assertEquals("Mine", field("Name").getText());

        type("Name", " ");
        answers.add("Save");
        assertFalse(edt(host::closeDrawer), "a refused save keeps the drawer and says why");
        assertEquals("Alice data", controller.dataProfiles().getFirst().name());
        type("Name", "Mine");
        answers.add("Save");
        assertTrue(edt(host::closeDrawer));
        assertEquals("Mine", controller.dataProfiles().getFirst().name());

        edt(() -> { panel.showEditor(controller.dataProfiles().getFirst()); return null; });
        type("Name", "Again");
        saveKey();
        assertEquals("Again", controller.dataProfiles().getFirst().name(), "Ctrl+S saves");
        assertFalse(edt(host::isDrawerOpen));
        edt(() -> { panel.showEditor(controller.dataProfiles().getFirst()); return null; });
        type("Name", "Dropped");
        answers.add("Discard");
        assertTrue(edt(host::closeDrawer));
        assertEquals("Again", controller.dataProfiles().getFirst().name());
    }

    @Test
    void aHalfTypedTtlIsAnUnsavedEditAndIsNeverDroppedSilently() throws Exception {
        AuthProvider okta = provider("Okta", "");
        open(okta);
        JTextField ttl = edt(() -> ((javax.swing.JSpinner.DefaultEditor) find(host, javax.swing.JSpinner.class, any -> true).getEditor()).getTextField());
        edt(() -> { ttl.setText("6x"); return null; });
        answers.add("Keep editing");
        assertFalse(edt(host::closeDrawer));
        assertTrue(asked.getFirst().contains("6x"), asked.toString());
        assertEquals("6x", ttl.getText());
        edt(() -> { ttl.setText("60"); return null; });
        assertTrue(edt(host::closeDrawer));
        assertEquals(60L, stored(okta).stateTtlSeconds(), "typed but never confirmed with Enter");
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static AuthState state(String token, long at) {
        return new AuthState(Map.of("accessToken", token), Map.of(), Map.of(), 0L, at);
    }

    private AuthProfile profile(String name) {
        return controller.saveAuthProfile("", new AuthProfileFormModel(name, "user", AuthProfile.MANUAL_PROVIDER_ID, true,
                Map.of(), OLD.variables(), Map.of(), Map.of(), 0L, 1_000L, TotpReuse.PROJECT_DEFAULT, ""));
    }

    /** What an import, a list action or a login does to the record while its drawer is open. */
    private void store(AuthProfile profile, String name, String role, AuthState state) {
        controller.saveAuthProfile(profile.id(), AuthProfileFormModel.from(new AuthProfile(profile.id(), name, role,
                profile.providerId(), Map.of(), state, true)));
    }

    private AuthProvider provider(String name, String description) {
        return controller.saveAuthProvider("", providerForm(name, description));
    }

    private void storeProvider(AuthProvider provider, String name, String description) {
        controller.saveAuthProvider(provider.id(), providerForm(name, description));
    }

    private static AuthProviderFormModel providerForm(String name, String description) {
        return new AuthProviderFormModel(name, description, true, "", "", "", AuthFallbackPolicy.MANUAL_ONLY,
                AuthRetryPolicy.NO_RETRY, List.of(), List.of(), List.of());
    }

    private AuthProfile stored(AuthProfile profile) {
        return controller.authProfile(profile.id()).orElseThrow();
    }

    private AuthProvider stored(AuthProvider provider) {
        return controller.authProvider(provider.id()).orElseThrow();
    }

    private void open(AuthProfile profile) throws Exception {
        edt(() -> {
            profiles.openEditor(profile);
            return null;
        });
    }

    private void open(AuthProvider provider) throws Exception {
        edt(() -> AuthProvidersPanel.openEditor(profiles, controller, provider, AuthProviderFormModel.from(provider), null));
    }

    private void hide() throws Exception {
        edt(() -> {
            tabs.setSelectedIndex(1);
            return null;
        });
        edt(() -> null);
    }

    private void showAgain() throws Exception {
        edt(() -> {
            tabs.setSelectedIndex(0);
            return null;
        });
        edt(() -> null); // the reload runs after the drawer is on screen
        edt(() -> null);
    }

    /** Runs what the drawer save hotkey is bound to around the name field. */
    private void saveKey() throws Exception {
        edt(() -> {
            for (Container c = field("Name"); c != null; c = c.getParent()) {
                if (!(c instanceof JComponent component)) continue;
                Object name = component.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                        .get(Hotkeys.stroke(HotkeyAction.DRAWER_SAVE));
                Action action = name == null ? null : component.getActionMap().get(name);
                if (action == null || !action.isEnabled()) continue;
                action.actionPerformed(new ActionEvent(component, ActionEvent.ACTION_PERFORMED, ""));
                return null;
            }
            throw new AssertionError("no save key");
        });
        edt(() -> null);
    }

    private void save() throws Exception {
        edt(() -> {
            find(host, AbstractButton.class, button -> "Save".equals(button.getText())).doClick(0);
            return null;
        });
    }

    private JTextField field(String label) {
        return (JTextField) find(host, JLabel.class, text -> label.equals(text.getText())
                && text.getLabelFor() instanceof JTextField).getLabelFor();
    }

    private void type(String label, String text) throws Exception {
        edt(() -> {
            field(label).setText(text);
            return null;
        });
    }

    private JTable table(String key) {
        return find(host, JTable.class, table -> table.getRowCount() > 0 && key.equals(table.getValueAt(0, 0)));
    }

    private static <C extends Component> C find(Container root, Class<C> type, Predicate<C> wanted) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && wanted.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container container) {
                C found = find(container, type, wanted);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <V> V edt(Callable<V> action) throws Exception {
        FutureTask<V> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
