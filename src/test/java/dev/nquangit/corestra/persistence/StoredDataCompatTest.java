package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.persistence.Persistence;
import dev.nquangit.corestra.config.CorestraSettingsKeys;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Documents saved by a newer Corestra still load; quarantined copies are never overwritten. */
class StoredDataCompatTest {
    private final Map<String, String> data = new LinkedHashMap<>();
    private final PersistedObject stored = (PersistedObject) Proxy.newProxyInstance(PersistedObject.class.getClassLoader(),
            new Class<?>[]{PersistedObject.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getString" -> data.get((String) args[0]);
                case "setString" -> { data.put((String) args[0], (String) args[1]); yield null; }
                case "deleteString" -> { data.remove((String) args[0]); yield null; }
                case "stringKeys" -> Set.copyOf(data.keySet());
                case "hashCode" -> 1;
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    private final Persistence persistence = (Persistence) Proxy.newProxyInstance(Persistence.class.getClassLoader(),
            new Class<?>[]{Persistence.class}, (proxy, method, args) -> switch (method.getName()) {
                case "extensionData" -> stored;
                case "hashCode" -> 1;
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    private final CorestraLog log = new CorestraLog();

    StoredDataCompatTest() {
        CorestraLog.install(log);
    }

    @AfterEach
    void uninstall() {
        CorestraLog.install(null);
    }

    @Test
    void flowsWithFieldsFromANewerVersionLoadAndTheFieldIsLogged() {
        String saved = new FlowSerializer().serialize(List.of(new FlowDefinition("f1", "Login", "", true, List.of(), null, null, null)))
                .replace("\"name\":\"Login\"", "\"name\":\"Login\",\"futureOption\":{\"a\":[1,2]}");
        data.put(CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT, saved);

        List<FlowDefinition> flows = new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()).loadAll();

        assertEquals("Login", flows.getFirst().name());
        assertNull(data.get(CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT_QUARANTINE));
        assertTrue(log.snapshot().stream().anyMatch(e -> e.level() == CorestraLog.Level.WARN
                && e.message().contains("futureOption")), log.snapshot().toString());
    }

    @Test
    void settingsWithANewerFieldAndUnknownSendModeKeepTheRest() {
        data.put(CorestraSettingsKeys.PROJECT_SETTINGS,
                "{\"sendMode\":\"QUANTUM\",\"proxyHost\":\"10.0.0.9\",\"proxyPort\":9090,\"newThing\":true}");

        ProjectSettings settings = new ProjectSettingsRepository(persistence).load();

        assertEquals("10.0.0.9", settings.proxyHost());
        assertEquals(9090, settings.proxyPort());
        assertEquals(HttpSendMode.STANDARD, settings.sendMode());
        assertNull(data.get(CorestraSettingsKeys.PROJECT_SETTINGS_QUARANTINE));
        assertTrue(log.snapshot().stream().anyMatch(e -> e.message().contains("QUANTUM")), log.snapshot().toString());
    }

    @Test
    void metadataWithANewerFieldKeepsItsName() {
        data.put(CorestraSettingsKeys.PROJECT_METADATA, "{\"name\":\"Bank\",\"owner\":\"me\",\"description\":\"\",\"note\":\"\","
                + "\"createdAtEpochMillis\":1,\"updatedAtEpochMillis\":2,\"tags\":[\"x\"]}");

        assertEquals("Bank", new ProjectMetadataRepository(persistence).load().name());
    }

    @Test
    void aSecondQuarantineKeepsTheFirstUnderATimestampedKey() {
        String key = CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT_QUARANTINE;
        data.put(CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT, "{first");
        new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()).loadAll();
        data.put(CorestraSettingsKeys.FLOW_STORAGE_DOCUMENT, "{second");
        new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()).loadAll();

        assertEquals("{second", data.get(key));
        List<String> older = Quarantine.olderCopies(stored, key);
        assertEquals(1, older.size());
        assertEquals("{first", data.get(older.getFirst()));
    }

    @Test
    void olderQuarantinedCopiesAreBounded() {
        String key = "k.quarantine";
        for (int i = 0; i < Quarantine.KEPT_OLDER + 4; i++) {
            Quarantine.move(stored, "Test", null, key, "doc" + i, new IllegalArgumentException("bad"));
        }
        List<String> older = Quarantine.olderCopies(stored, key);
        assertEquals(Quarantine.KEPT_OLDER, older.size());
        assertEquals("doc" + (Quarantine.KEPT_OLDER + 3), data.get(key));
        assertEquals("doc" + (Quarantine.KEPT_OLDER + 2), data.get(older.getLast()));
        assertEquals("doc3", data.get(older.getFirst()));
    }
}
