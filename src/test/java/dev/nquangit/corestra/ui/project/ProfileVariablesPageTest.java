package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileVariablesPageTest {
    @Test
    void everyChangeSavesAndReloadShowsWhatTheSessionsSwitchSaved() throws Exception {
        ProjectSettingsRepository settings = new ProjectSettingsRepository();
        SwingUtilities.invokeAndWait(() -> {
            int[] saves = {0};
            ProfileVariablesPage page = new ProfileVariablesPage(settings, () -> saves[0]++);
            assertEquals(List.of("REPEATER", "INTRUDER"), page.tools.getValues());
            assertFalse(page.proxy.isSelected());
            assertEquals(0, saves[0], "showing the settings saves nothing");

            page.proxy.doClick();
            assertTrue(settings.load().profileVariables().proxy());
            assertEquals(1, saves[0]);
            assertEquals(List.of("PROFILE", "CREDENTIALS", "AUTH", "SESSION", "RUNTIME"), page.proxyVariables.getValues());

            settings.save(settings.load().withProfileVariables(new ProfileVariableConfig(true, false, false,
                    ProfileVariableConfig.Scope.HOSTS, List.of("api.test"),
                    java.util.Set.of(ProfileVariableConfig.Variable.AUTH))));
            page.reload();
            assertFalse(page.proxy.isSelected());
            assertEquals(List.of("REPEATER"), page.tools.getValues());
            assertEquals(ProfileVariableConfig.Scope.HOSTS, page.scope.getSelected());
            assertEquals(List.of("api.test"), page.hosts.getValues());
            assertEquals(List.of("AUTH"), page.proxyVariables.getValues());
            assertEquals(1, saves[0]);
        });
    }
}
