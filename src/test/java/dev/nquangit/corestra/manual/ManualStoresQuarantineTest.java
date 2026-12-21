package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.persistence.Quarantine;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.Consumer;

import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static org.junit.jupiter.api.Assertions.*;

/** Every Manual Testing document: newer fields load, and a second unreadable document never overwrites the first copy. */
class ManualStoresQuarantineTest {
    private final Map<String, String> data = new LinkedHashMap<>();
    private final PersistedObject stored = proxy(PersistedObject.class, (p, m, a) -> switch (m.getName()) {
        case "getString" -> data.get(a[0]);
        case "setString" -> { data.put((String) a[0], (String) a[1]); yield null; }
        case "deleteString" -> { data.remove(a[0]); yield null; }
        case "stringKeys" -> new LinkedHashSet<>(data.keySet());
        default -> null;
    });

    @Test void lanes() {
        assertKeepsBothCopies(ManualLaneStore.STORAGE_KEY, d -> new ManualLaneStore(d));
    }

    @Test void marks() {
        assertKeepsBothCopies(ManualMarkStore.STORAGE_KEY, d -> new ManualMarkStore(d));
        data.put(ManualMarkStore.STORAGE_KEY, "{\"flow\":{\"s1\":{\"kind\":\"NOTE\",\"note\":\"n\",\"future\":1}}}");
        assertEquals(new ManualMark(ManualMark.Kind.NOTE, "n"), new ManualMarkStore(stored).marks("flow").get("s1"));
    }

    @Test void compareIgnoreRules() {
        assertKeepsBothCopies(ManualIgnoreRules.STORAGE_KEY, ManualIgnoreRules::load);
        data.put(ManualIgnoreRules.STORAGE_KEY, "[{\"where\":\"HEADER\",\"pattern\":\"X-A\",\"future\":true}]");
        assertEquals(List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.HEADER, "X-A", false)),
                ManualIgnoreRules.load(stored));
    }

    @Test void profileSelections() {
        assertKeepsBothCopies(ManualProfileSelections.STORAGE_KEY, d -> new ManualProfileSelections(d));
        data.put(ManualProfileSelections.STORAGE_KEY, "{\"f\":{\"authProfileId\":\"a\",\"dataProfileId\":\"d\",\"future\":1}}");
        assertEquals(new ManualProfileSelections.Selection("a", "d"), new ManualProfileSelections(stored).get("f"));
    }

    private void assertKeepsBothCopies(String key, Consumer<PersistedObject> load) {
        data.put(key, "first{");
        load.accept(stored);
        assertNull(data.get(key));
        data.put(key, "second{");
        load.accept(stored);
        assertNull(data.get(key));
        assertEquals("second{", data.get(key + ".quarantine"));
        List<String> older = Quarantine.olderCopies(stored, key + ".quarantine");
        assertEquals(1, older.size(), older.toString());
        assertEquals("first{", data.get(older.getFirst()));
        data.clear();
    }
}
