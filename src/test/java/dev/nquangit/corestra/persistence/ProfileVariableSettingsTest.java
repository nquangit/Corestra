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
        assertEquals(java.util.Set.of(ProfileVariableConfig.Variable.values()), config.proxyVariables(), "all unless picked");

        for (var kinds : List.of(java.util.Set.of(ProfileVariableConfig.Variable.AUTH), java.util.Set.<ProfileVariableConfig.Variable>of())) {
            ProfileVariableConfig picked = new ProfileVariableConfig(true, true, true, Scope.HOSTS, List.of("a.test"), kinds);
            assertEquals(picked, mapper.readValue(mapper.writeValueAsString(picked), ProfileVariableConfig.class));
            assertEquals(kinds, picked.withProxy(false).withProxy(true).proxyVariables());
        }
        assertNotEquals(settings, settings.withProfileVariables(ProfileVariableConfig.defaults()));

        ProjectSettings newer = mapper.readValue("{\"liveSessions\":false,\"profileVariables\":{\"proxy\":true,\"proxyVariables\":[\"AUTH\",\"COOKIE\"]}}",
                ProjectSettings.class);
        assertFalse(newer.liveSessions(), "a kind of a newer Corestra costs no other setting");
        assertEquals(java.util.Set.of(ProfileVariableConfig.Variable.AUTH), newer.profileVariables().proxyVariables());
        assertEquals(java.util.Set.of(), mapper.readValue("{\"proxyVariables\":[\"COOKIE\"]}", ProfileVariableConfig.class).proxyVariables(),
                "never widened to all");
    }
}
