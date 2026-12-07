package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import org.junit.jupiter.api.Test;
import java.util.*;
import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static org.junit.jupiter.api.Assertions.*;

class ManualProfileSelectionsTest {
    private final Map<String, String> data = new HashMap<>();
    private final PersistedObject stored = proxy(PersistedObject.class, (p, m, a) -> switch (m.getName()) {
        case "getString" -> data.get(a[0]);
        case "setString" -> { data.put((String) a[0], (String) a[1]); yield null; }
        case "deleteString" -> { data.remove(a[0]); yield null; }
        default -> null;
    });

    @Test void switchingProfileReplacesOnlyPreviousProfileValuesAndKeepsUserRows() {
        var current = new LinkedHashMap<String, String>();
        current.put("auth.token", "old-token"); current.put("auth.user", "alice"); current.put("mine", "kept");
        var next = Map.of("auth.token", "new-token", "data.id", "7");
        var merged = ManualProfileSelections.replaceProfileValues(current, Set.of("auth.token", "auth.user"), next);
        assertEquals(Map.of("auth.token", "new-token", "data.id", "7", "mine", "kept"), merged);
        // A profile value overrides a same-named user row; clearing the profile removes only its own keys.
        assertEquals(Map.of("mine", "kept"), ManualProfileSelections.replaceProfileValues(merged, next.keySet(), Map.of()));
    }

    @Test void selectionsRoundTripPerFlowAndEmptySelectionIsDropped() {
        var store = new ManualProfileSelections(stored);
        assertEquals(ManualProfileSelections.Selection.NONE, store.get("flow-a"));
        store.put("flow-a", new ManualProfileSelections.Selection("auth-1", "data-1"));
        store.put("flow-b", new ManualProfileSelections.Selection("auth-2", ""));
        var reloaded = new ManualProfileSelections(stored);
        assertEquals(new ManualProfileSelections.Selection("auth-1", "data-1"), reloaded.get("flow-a"));
        assertEquals(new ManualProfileSelections.Selection("auth-2", ""), reloaded.get("flow-b"));
        reloaded.put("flow-b", ManualProfileSelections.Selection.NONE);
        reloaded.retainFlows(Set.of("flow-b"));
        assertNull(data.get(ManualProfileSelections.STORAGE_KEY));
        assertEquals(ManualProfileSelections.Selection.NONE, new ManualProfileSelections(stored).get("flow-a"));
    }

    @Test void absentAndUnknownFieldsLoadAndMalformedDocumentIsQuarantined() {
        data.put(ManualProfileSelections.STORAGE_KEY, "{\"flow-a\":{\"authProfileId\":\"a\",\"future\":1}}");
        assertEquals(new ManualProfileSelections.Selection("a", ""), new ManualProfileSelections(stored).get("flow-a"));
        data.put(ManualProfileSelections.STORAGE_KEY, "not-json");
        var store = new ManualProfileSelections(stored);
        assertEquals(ManualProfileSelections.Selection.NONE, store.get("flow-a"));
        assertEquals("not-json", data.get(ManualProfileSelections.STORAGE_KEY + ".quarantine"));
        assertNull(data.get(ManualProfileSelections.STORAGE_KEY));
    }
}
