package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.http.ThrottleLimits;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectSettingsThrottleTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void throttleRoundTripsAndSurvivesEveryWither() throws Exception {
        ThrottleLimits limits = new ThrottleLimits(2, 250);
        ProjectSettings changed = ProjectSettings.defaults().withThrottle(limits)
                .withSendMode(HttpSendMode.PROXY_PIPELINE).withProxyHost("proxy.test").withProxyPort(9090)
                .withRetry(ProjectSettings.defaults().retry()).withTransformGroups(List.of()).withFlowGroups(List.of())
                .withManualFlowGroups(List.of()).withOrganizerLog(false).withLiveSessions(false)
                .withSessionSelection(ProjectSettings.defaults().sessionSelection());

        ProjectSettings restored = mapper.readValue(mapper.writeValueAsString(changed), ProjectSettings.class);

        assertEquals(limits, restored.throttle());
        assertEquals(changed, restored);
    }

    @Test
    void oldDocumentsHaveNoThrottle() throws Exception {
        ProjectSettings settings = mapper.readValue(
                "{\"sendMode\":\"STANDARD\",\"proxyHost\":\"127.0.0.1\",\"proxyPort\":8080}", ProjectSettings.class);
        assertEquals(ThrottleLimits.NONE, settings.throttle());
    }
}
