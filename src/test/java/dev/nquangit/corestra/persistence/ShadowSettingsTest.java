package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.shadow.ShadowConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShadowSettingsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void absentMeansDefaultsOff() throws Exception {
        ProjectSettings old = mapper.readValue("{\"sendMode\":\"STANDARD\",\"proxyHost\":\"127.0.0.1\",\"proxyPort\":8080}",
                ProjectSettings.class);
        assertEquals(ShadowConfig.defaults(), old.shadow());
        assertFalse(old.shadow().enabled());
        ShadowConfig partial = mapper.readValue("{\"enabled\":true,\"actors\":[\"a\"],\"later\":1}", ShadowConfig.class);
        assertEquals(List.of("PROXY"), partial.tools(), "fields a newer version adds or an older one lacks take defaults");
        assertEquals(ShadowConfig.SAFE_METHODS, partial.methods());
        assertEquals(ShadowConfig.DEFAULT_SKIP_EXTENSIONS, partial.skipExtensions());
        assertEquals(60, partial.dedupeSeconds(), "an absent dedupe window is the default, not 0 (= off)");
        assertEquals(250, partial.hostDelayMillis(), "an absent host delay is the default, not 0");
        assertEquals(200, partial.queueSize());
        assertEquals(2, partial.concurrency());
        ShadowConfig off = mapper.readValue("{\"dedupeSeconds\":0,\"hostDelayMillis\":0}", ShadowConfig.class);
        assertEquals(0, off.dedupeSeconds(), "an explicit 0 stays 0");
        assertEquals(0, off.hostDelayMillis());
    }

    @Test
    void roundTripsAndSurvivesOtherEdits() throws Exception {
        ShadowConfig shadow = new ShadowConfig(true, List.of("alice", "anon"), List.of("PROXY", "REPEATER"),
                ShadowConfig.Scope.HOSTS, List.of("*.app.test"), List.of("GET", "POST"), List.of("png"), List.of("image/"),
                List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.owner", false)), 30, 50, 3, 100);
        ProjectSettings settings = ProjectSettings.defaults().withShadow(shadow)
                .withLiveSessions(false).withOrganizerLog(false).withSendMode(HttpSendMode.PROXY_PIPELINE);
        assertEquals(shadow, settings.shadow());
        ProjectSettings restored = mapper.readValue(mapper.writeValueAsString(settings), ProjectSettings.class);
        assertEquals(settings, restored);
        assertEquals(shadow, restored.shadow());
        assertNotEquals(ProjectSettings.defaults(), ProjectSettings.defaults().withShadow(shadow.withEnabled(false)));
    }

    @Test
    void valuesAreNormalisedAndBounded() {
        ShadowConfig config = new ShadowConfig(true, List.of(" a ", "a", ""), List.of("proxy"), null, List.of("App.Test"),
                List.of("get"), List.of(".PNG"), List.of("Image/"), null, -5, 1_000_000, 99, -1);
        assertEquals(List.of("a"), config.actors());
        assertEquals(List.of("PROXY"), config.tools());
        assertEquals(List.of("app.test"), config.hosts());
        assertEquals(List.of("GET"), config.methods());
        assertEquals(List.of("png"), config.skipExtensions());
        assertEquals(List.of("image/"), config.skipContentTypes());
        assertEquals(0, config.dedupeSeconds());
        assertEquals(ShadowConfig.MAX_QUEUE, config.queueSize());
        assertEquals(ShadowConfig.MAX_CONCURRENCY, config.concurrency());
        assertEquals(0, config.hostDelayMillis());
    }
}
