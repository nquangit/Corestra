package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LiveSessionsSettingTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void onByDefaultAndWhenAbsent() throws Exception {
        assertTrue(ProjectSettings.defaults().liveSessions());
        assertTrue(mapper.readValue("{\"sendMode\":\"STANDARD\",\"proxyHost\":\"127.0.0.1\",\"proxyPort\":8080}",
                ProjectSettings.class).liveSessions());
    }

    @Test
    void pausedRoundTripsAndSurvivesOtherEdits() throws Exception {
        ProjectSettings paused = ProjectSettings.defaults().withLiveSessions(false)
                .withSendMode(HttpSendMode.PROXY_PIPELINE).withOrganizerLog(false);
        assertFalse(paused.liveSessions());
        assertNotEquals(ProjectSettings.defaults().withSendMode(HttpSendMode.PROXY_PIPELINE).withOrganizerLog(false), paused);

        ProjectSettings restored = mapper.readValue(mapper.writeValueAsString(paused), ProjectSettings.class);
        assertFalse(restored.liveSessions());
        assertEquals(paused, restored);
        assertTrue(restored.withLiveSessions(true).liveSessions());
    }
}
