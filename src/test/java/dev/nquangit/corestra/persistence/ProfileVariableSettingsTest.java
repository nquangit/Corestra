package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.persistence.ProfileVariableConfig.Scope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileVariableSettingsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void olderProjectsGetRepeaterAndIntruderButNotProxy() throws Exception {
        ProjectSettings old = mapper.readValue("{\"sendMode\":\"STANDARD\",\"proxyPort\":8080}", ProjectSettings.class);
        assertEquals(new ProfileVariableConfig(true, true, false, Scope.BURP_TARGET_SCOPE, List.of()), old.profileVariables());
        assertEquals(ProfileVariableConfig.defaults(), mapper.readValue("{}", ProfileVariableConfig.class));
    }

    @Test
    void settingsSurviveSavingAndEveryOtherChange() throws Exception {
        ProfileVariableConfig config = new ProfileVariableConfig(false, true, true, Scope.HOSTS, List.of("*.Shop.test", " ", "*.shop.test"));
        assertEquals(List.of("*.shop.test"), config.hosts());
        ProjectSettings settings = ProjectSettings.defaults().withProfileVariables(config).withLiveSessions(false).withOrganizerLog(false);
        assertEquals(config, settings.profileVariables());
        assertEquals(settings, mapper.readValue(mapper.writeValueAsString(settings), ProjectSettings.class));
        assertNotEquals(settings, settings.withProfileVariables(ProfileVariableConfig.defaults()));
    }
}
