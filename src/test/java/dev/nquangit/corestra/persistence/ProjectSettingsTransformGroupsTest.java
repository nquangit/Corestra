package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.http.transform.TransformGroup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectSettingsTransformGroupsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void transformGroupsRoundTripAndSurviveExistingWithers() throws Exception {
        ProjectSettings settings = ProjectSettings.defaults().withTransformGroups(List.of(
                new TransformGroup("jwt", List.of("base64Decode", "sha256"))));

        ProjectSettings changed = settings.withSendMode(HttpSendMode.PROXY_PIPELINE)
                .withProxyHost("proxy.test").withProxyPort(9090)
                .withSessionSelection(settings.sessionSelection()).withRetry(settings.retry());
        ProjectSettings restored = mapper.readValue(mapper.writeValueAsString(changed), ProjectSettings.class);

        assertEquals(changed, restored);
        assertEquals(settings.transformGroups(), restored.transformGroups());
    }

    @Test
    void oldJsonDefaultsTransformGroupsToEmpty() throws Exception {
        ProjectSettings settings = mapper.readValue(
                "{\"sendMode\":\"STANDARD\",\"proxyHost\":\"127.0.0.1\",\"proxyPort\":8080}",
                ProjectSettings.class);

        assertTrue(settings.transformGroups().isEmpty());
    }
}
