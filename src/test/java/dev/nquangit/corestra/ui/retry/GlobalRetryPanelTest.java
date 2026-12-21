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
}
