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

    @Test
    void splitsCommaOrSpaceSeparatedLists() {
        assertEquals(List.of("GET", "HEAD"), GlobalRetryPanel.splitList("GET HEAD,"));
        assertEquals(List.of(), GlobalRetryPanel.splitList("  "));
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
    void conditionCellsFollowSourceAndOperatorAndUnusedValuesAreCleared() {
        GlobalRetryPanel.ConditionTableModel model = new GlobalRetryPanel.ConditionTableModel();
        model.add(new GlobalRetryPanel.ConditionRow(1));
        model.setValueAt(dev.nquangit.corestra.http.retry.RetryConditionSource.RESPONSE_HEADER, 0, GlobalRetryPanel.ConditionTableModel.SOURCE);
        model.setValueAt("Retry-After", 0, 3);
        model.setValueAt(dev.nquangit.corestra.flow.control.StepConditionOperator.CONTAINS, 0, GlobalRetryPanel.ConditionTableModel.OPERATOR);
        model.setValueAt("x", 0, 5);
        model.setValueAt(true, 0, 6);
        assertTrue(model.isCellEditable(0, 3));
        assertTrue(model.isCellEditable(0, 5));
        assertTrue(model.isCellEditable(0, 6));

        model.setValueAt(dev.nquangit.corestra.flow.control.StepConditionOperator.EXISTS, 0, GlobalRetryPanel.ConditionTableModel.OPERATOR);
        assertFalse(model.isCellEditable(0, 5));
        assertFalse(model.isCellEditable(0, 6));
        assertEquals("", model.getValueAt(0, 5));
        assertEquals(false, model.getValueAt(0, 6));

        model.setValueAt(dev.nquangit.corestra.http.retry.RetryConditionSource.STATUS, 0, GlobalRetryPanel.ConditionTableModel.SOURCE);
        assertFalse(model.isCellEditable(0, 3));
        assertEquals("", model.getValueAt(0, 3));
        assertEquals(1, model.conditions().size());

        model.setValueAt(dev.nquangit.corestra.flow.control.StepConditionOperator.NUMERIC_GT, 0, GlobalRetryPanel.ConditionTableModel.OPERATOR);
        assertTrue(model.isCellEditable(0, 5));
        assertFalse(model.isCellEditable(0, 6));
    }
}
