package dev.nquangit.corestra.ui.retry;

import dev.nquangit.corestra.http.retry.RetryConfig;
import dev.nquangit.corestra.http.retry.RetryPresets;
import dev.nquangit.corestra.http.retry.RetryProfile;
import dev.nquangit.corestra.http.retry.RetryRule;
import dev.nquangit.corestra.persistence.ProjectSettings;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GlobalRetryPanelTest {

    @Test
    void clearAllRemovesRulesThenProfilesAndSaves() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            panel.addPreset("Cloudflare WAF block (stop)");
            panel.clearAllRules();
            assertEquals(List.of(), panel.workingProfiles().get(0).rules());
            panel.clearAllProfiles();
            assertEquals(List.of(), panel.workingProfiles());
            assertTrue(panel.save());
        });
        assertEquals(List.of(), repository.load().retry().profiles());
    }

    @Test
    void emptyStateCreatesAProfileAndReorderingChangesPriority() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            panel.clearAllProfiles();
            assertTrue(panel.showsEmptyState());
            assertEquals(-1, panel.selectedProfileTab());
            panel.addProfile();
            assertFalse(panel.showsEmptyState());
            assertEquals(List.of("Profile 1"), panel.workingProfiles().stream().map(RetryProfile::name).toList());
            assertEquals(0, panel.selectedProfileTab());
            panel.addProfile();
            assertEquals(1, panel.selectedProfileTab(), "a new profile is selected");
            panel.moveProfile(1, 0);
            assertEquals(0, panel.selectedProfileTab(), "the moved profile stays selected");
            assertTrue(panel.save());
        });
        assertEquals(List.of("Profile 2", "Profile 1"),
                repository.load().retry().profiles().stream().map(RetryProfile::name).toList());
    }

    @Test
    void editsAreUnsavedUntilSavedAndCheckingChangesNothing() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            assertFalse(panel.hasUnsavedChanges(), "freshly loaded");
            panel.addProfile();
            List<RetryProfile> before = panel.workingProfiles();
            assertTrue(panel.hasUnsavedChanges(), "a new profile is not stored yet");
            assertEquals(before, panel.workingProfiles(), "the check itself commits nothing");
            assertTrue(panel.saveChanges());
            assertFalse(panel.hasUnsavedChanges());
        });
        assertFalse(repository.load().retry().profiles().isEmpty(), "Ctrl+S stored the form");
    }

    @Test
    void savingTheLoadedFormKeepsProfilesRulesAndOtherSettings() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        RetryProfile cdn = new RetryProfile(null, "CDN host", true, List.of("PROXY", "SCANNER"), false, "cdn\\..*",
                "/api", List.of("GET"), RetryPresets.all().stream().map(RetryPresets.Preset::create).toList(),
                5, 250, 10_000, 1.5, false, 90, false);
        RetryConfig config = new RetryConfig(true, List.of(cdn, RetryProfile.standard("Default")));
        ProjectSettings settings = ProjectSettings.defaults().withProxyPort(9091).withRetry(config);
        repository.save(settings);

        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            assertEquals(config, panel.currentConfig(), "form round-trips every field");
            repository.save(settings.withRetry(RetryConfig.defaults()));
            panel.setAsk((message, options) -> 0); // save mine
            assertTrue(panel.save(), "form still holds the configuration loaded at construction");
        });
        assertEquals(settings, repository.load());
    }

    @Test
    void toolChipsReadAndWriteProfileTools() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        RetryProfile profile = new RetryProfile(null, "Tools", true, List.of("PROXY", "SCANNER"), false, "", "",
                List.of(), RetryProfile.standard("Default").rules(), 3, 1_000, 30_000, 2.0, true, 60, true);
        repository.save(ProjectSettings.defaults().withRetry(new RetryConfig(true, List.of(profile))));

        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            assertEquals(List.of("PROXY", "SCANNER"), panel.tools.getValues());
            panel.tools.setValues(List.of("REPEATER", "INTRUDER"));
            assertEquals(List.of("REPEATER", "INTRUDER"), panel.currentConfig().profiles().getFirst().toolTypes());
        });
    }

    @Test
    void presetsAreAddedToTheSelectedProfile() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            panel.addPreset("Cloudflare WAF block (stop)");
            List<RetryRule> rules = panel.workingProfiles().get(0).rules();
            assertEquals(List.of("Rate limited (429/503)", "Cloudflare WAF block"),
                    rules.stream().map(RetryRule::name).toList());
            assertEquals(RetryRule.Action.STOP, rules.get(1).action());
            assertTrue(panel.save());
        });
        assertEquals(2, repository.load().retry().profiles().get(0).rules().size());
    }

    /** Burp's look-and-feel renders HTML labels badly; UI text must be plain (see WrappedText). */
    @Test
    void uiSourcesDoNotUseHtmlLabels() throws IOException {
        Pattern html = Pattern.compile("\"\\s*<html", Pattern.CASE_INSENSITIVE);
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/dev/nquangit/corestra/ui"))) {
            List<Path> offenders = files.filter(path -> path.toString().endsWith(".java")).filter(path -> {
                try {
                    return html.matcher(Files.readString(path)).find();
                } catch (IOException exception) {
                    throw new IllegalStateException(exception);
                }
            }).toList();
            assertEquals(List.of(), offenders);
        }
    }

    @Test
    void conditionDraftsClearFieldsThatNoLongerApply() {
        ConditionDraft draft = ConditionDraft.blank()
                .withSource(dev.nquangit.corestra.http.retry.RetryConditionSource.RESPONSE_HEADER)
                .withSelector("Retry-After")
                .withOperator(dev.nquangit.corestra.flow.control.StepConditionOperator.CONTAINS)
                .withValue("x")
                .withCaseSensitive(true);
        assertNull(draft.error());
        assertTrue(draft.toCondition().caseSensitive());

        draft = draft.withOperator(dev.nquangit.corestra.flow.control.StepConditionOperator.EXISTS);
        assertEquals("", draft.value());
        assertFalse(draft.caseSensitive());

        draft = draft.withSource(dev.nquangit.corestra.http.retry.RetryConditionSource.STATUS);
        assertEquals("", draft.selector());
        assertNull(draft.error());

        draft = draft.withOperator(dev.nquangit.corestra.flow.control.StepConditionOperator.NUMERIC_GT);
        assertNotNull(draft.error(), "numeric comparison needs a number");
        assertEquals(1, GlobalRetryPanel.conditions(List.of(draft.withValue("499"))).size());
        ConditionDraft incomplete = draft;
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> GlobalRetryPanel.conditions(List.of(incomplete)));
        assertTrue(missing.getMessage().startsWith("Condition 1 (group 1)"), missing.getMessage());
    }

    @Test
    void listOperatorsUseChipsStoredAsACommaList() {
        ConditionDraft draft = ConditionDraft.blank()
                .withOperator(dev.nquangit.corestra.flow.control.StepConditionOperator.IN)
                .withValues(List.of("502", "503", "504"));
        assertTrue(draft.listValue());
        assertEquals("502,503,504", draft.value());
        assertEquals(List.of("502", "503"), draft.withValue(" 502, ,503 ").values());
        assertEquals(draft, ConditionDraft.of(draft.toCondition()));
    }

    private static List<String> names(GlobalRetryPanel panel) {
        return panel.workingProfiles().stream().map(RetryProfile::name).toList();
    }

    private static RetryConfig config(String name) {
        return new RetryConfig(true, List.of(RetryProfile.standard(name)));
    }

    @Test
    void defaultsAreAnEditAndAskBeforeReplacingOthers() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        repository.save(ProjectSettings.defaults().withRetry(config("Mine")));
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            panel.setAsk((message, options) -> { throw new AssertionError("nothing to lose: " + message); });
            panel.loadDefaults();
            assertEquals(List.of("Default"), names(panel));
            assertTrue(panel.hasUnsavedChanges(), "defaults are not stored yet");
            panel.reloadIfChanged(); // what hide and show does
            assertEquals(List.of("Default"), names(panel), "and stay on screen");

            panel.load(repository.load().retry());
            panel.addProfile();
            panel.setAsk((message, options) -> 1);
            panel.loadDefaults();
            assertEquals(List.of("Mine", "Profile 1"), names(panel), "kept editing");
            panel.setAsk((message, options) -> 0);
            panel.loadDefaults();
            assertEquals(List.of("Default"), names(panel));
            assertTrue(panel.saveChanges());
            assertFalse(panel.hasUnsavedChanges());
        });
        assertEquals(RetryConfig.defaults(), repository.load().retry());
    }

    @Test
    void rulesStoredElsewhereReloadACleanViewAndAskBeforeAnEditReplacesThem() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository(persistence(new java.util.concurrent.atomic.AtomicBoolean()));
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            repository.save(repository.load().withRetry(config("Imported")));
            panel.reloadIfChanged();
            assertEquals(List.of("Imported"), names(panel), "a clean view follows");

            panel.addProfile();
            repository.save(repository.load().withRetry(config("Undone")));
            panel.reloadIfChanged();
            assertEquals(List.of("Imported", "Profile 1"), names(panel), "edits stay");

            List<String> asked = new java.util.ArrayList<>();
            int[] answer = {2};
            panel.setAsk((message, options) -> {
                asked.add(message);
                return answer[0];
            });
            assertFalse(panel.save(), "cancelled");
            assertTrue(panel.hasUnsavedChanges());
            assertEquals("Undone", repository.load().retry().profiles().getFirst().name());
            answer[0] = 0;
            assertTrue(panel.save());
            assertEquals(List.of("Imported", "Profile 1"),
                    repository.load().retry().profiles().stream().map(RetryProfile::name).toList());

            panel.addProfile();
            assertTrue(panel.save(), "its own save is not a change made elsewhere");
            assertEquals(2, asked.size(), asked.toString());

            panel.addProfile();
            repository.save(repository.load().withRetry(config("Again")));
            answer[0] = 1;
            panel.save();
            assertEquals(List.of("Again"), names(panel));
            assertEquals("Again", repository.load().retry().profiles().getFirst().name());
            assertFalse(panel.hasUnsavedChanges());
        });
    }

    @Test
    void aFailedStoreAndAHalfTypedNumberStayUnsaved() throws Exception {
        var failing = new java.util.concurrent.atomic.AtomicBoolean();
        ProjectSettingsRepository repository = new ProjectSettingsRepository(persistence(failing));
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            var spinner = new javax.swing.JSpinner[1];
            findSpinner(panel, 60, spinner);
            var field = ((javax.swing.JSpinner.DefaultEditor) spinner[0].getEditor()).getTextField();
            field.setText("90");
            assertTrue(panel.hasUnsavedChanges(), "typed, not entered");
            assertEquals(60, spinner[0].getValue(), "asking commits nothing");
            failing.set(true);
            assertFalse(panel.saveChanges());
            assertTrue(panel.hasUnsavedChanges());
            failing.set(false);
            assertTrue(panel.saveChanges());
        });
        assertEquals(90, repository.load().retry().profiles().getFirst().maxTotalWaitSeconds());
    }

    @Test
    void theSaveBarSaysWhetherTheRulesAreSavedAndWhyNot() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        repository.save(ProjectSettings.defaults().withRetry(config("Mine")));
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            assertTrue(panel.saveBar().stateText().startsWith("Saved"), panel.saveBar().stateText());
            panel.addProfile();
            assertTrue(panel.saveBar().stateText().startsWith("Not saved"), panel.saveBar().stateText());
            var spinner = new javax.swing.JSpinner[1];
            findSpinner(panel, 60, spinner);
            ((javax.swing.JSpinner.DefaultEditor) spinner[0].getEditor()).getTextField().setText("-9");
            assertFalse(panel.save());
            assertTrue(panel.saveBar().stateText().contains("error above"), panel.saveBar().stateText());

            int[] answer = {2};
            panel.setAsk((message, options) -> {
                assertEquals(List.of("Save", "Discard", "Keep editing"), List.of(options));
                return answer[0];
            });
            assertFalse(panel.confirmLeave(), "Keep editing");
            answer[0] = 0;
            assertFalse(panel.confirmLeave(), "Save, but the form is invalid: stay");
            answer[0] = 1;
            assertTrue(panel.confirmLeave());
            assertEquals(List.of("Mine"), names(panel));
            assertTrue(panel.saveBar().stateText().startsWith("Saved"), panel.saveBar().stateText());
        });
    }

    @Test
    void removedRulesComeBackInPlaceUntilTheNextChange() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        repository.save(ProjectSettings.defaults().withRetry(config("Mine")));
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            panel.addPreset("Cloudflare WAF block (stop)");
            List<RetryRule> rules = panel.workingProfiles().getFirst().rules();
            panel.clearAllRules();
            assertEquals("Undo: Deleted 2 rules", panel.ruleUndo().label());
            panel.ruleUndo().run();
            assertEquals(rules, panel.workingProfiles().getFirst().rules());
            panel.clearAllRules();
            panel.addPreset("Cloudflare WAF block (stop)");
            assertFalse(panel.ruleUndo().available(), "another change came after it");
        });
    }

    @Test
    void revertDropsAHalfTypedNumber() throws Exception {
        ProjectSettingsRepository repository = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            GlobalRetryPanel panel = new GlobalRetryPanel(repository);
            var spinner = new javax.swing.JSpinner[1];
            findSpinner(panel, 60, spinner);
            ((javax.swing.JSpinner.DefaultEditor) spinner[0].getEditor()).getTextField().setText("-9");
            assertTrue(panel.hasUnsavedChanges());
            panel.load(repository.load().retry());
            assertFalse(panel.hasUnsavedChanges());
        });
    }

    private static void findSpinner(java.awt.Container root, int value, javax.swing.JSpinner[] found) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.JSpinner spinner && spinner.getValue().equals(value)) found[0] = spinner;
            else if (child instanceof java.awt.Container container) findSpinner(container, value, found);
        }
    }

    /** Project data in memory; writes fail while {@code failing} is set. */
    private static burp.api.montoya.persistence.Persistence persistence(java.util.concurrent.atomic.AtomicBoolean failing) {
        var data = new java.util.HashMap<String, String>();
        Object store = java.lang.reflect.Proxy.newProxyInstance(GlobalRetryPanelTest.class.getClassLoader(),
                new Class<?>[]{burp.api.montoya.persistence.PersistedObject.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> data.get((String) args[0]);
                    case "setString" -> {
                        if (failing.get()) throw new IllegalStateException("disk full");
                        yield data.put((String) args[0], (String) args[1]);
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (burp.api.montoya.persistence.Persistence) java.lang.reflect.Proxy.newProxyInstance(GlobalRetryPanelTest.class.getClassLoader(),
                new Class<?>[]{burp.api.montoya.persistence.Persistence.class}, (proxy, method, args) -> store);
    }
}
