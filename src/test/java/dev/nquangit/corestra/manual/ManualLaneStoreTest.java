package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import org.junit.jupiter.api.Test;
import java.util.*;
import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static dev.nquangit.corestra.manual.ManualRunOptions.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualLaneStoreTest {
    private final Map<String, String> data = new HashMap<>();
    private int writes;
    private final PersistedObject stored = proxy(PersistedObject.class, (p, m, a) -> switch (m.getName()) {
        case "getString" -> data.get(a[0]);
        case "setString" -> { writes++; data.put((String) a[0], (String) a[1]); yield null; }
        case "deleteString" -> { writes++; data.remove(a[0]); yield null; }
        default -> null;
    });

    private static final ManualLane ALICE = new ManualLane("l1", "Alice", "auth-1", "data-1", FIXED, "s1");
    private static final ManualLane BOB = new ManualLane("l2", "Bob", "auth-2", "", SCOPED, "");

    @Test void lanesRoundTripAcrossInstances() {
        new ManualLaneStore(stored).put("flow-a", List.of(ALICE, BOB));
        assertEquals(List.of(ALICE, BOB), new ManualLaneStore(stored).lanes("flow-a"));
    }

    @Test void missingFlowMigratesLegacySelectionWithoutWriting() {
        new ManualProfileSelections(stored).put("flow-a", new ManualProfileSelections.Selection("auth-1", "data-1"));
        String legacy = data.get(ManualProfileSelections.STORAGE_KEY);
        writes = 0;
        var lanes = new ManualLaneStore(stored).lanes("flow-a");
        assertEquals(1, lanes.size());
        var lane = lanes.get(0);
        assertEquals(List.of("Actor 1", "auth-1", "data-1", ""), List.of(lane.name(), lane.authProfileId(), lane.dataProfileId(), lane.sessionProfileId()));
        assertEquals(SCOPED, lane.sessionMode());
        assertFalse(lane.id().isBlank());
        assertEquals(lane.id(), new ManualLaneStore(stored).lanes("flow-a").get(0).id(), "default lane id must be stable across reads");
        var none = new ManualLaneStore(stored).lanes("flow-none");
        assertEquals(1, none.size());
        assertEquals("", none.get(0).authProfileId());
        assertEquals(0, writes);
        assertEquals(legacy, data.get(ManualProfileSelections.STORAGE_KEY));
        assertNull(data.get(ManualLaneStore.STORAGE_KEY));
    }

    @Test void putValidatesEmptyRemovesAndRetainDropsOldFlows() {
        var store = new ManualLaneStore(stored);
        assertThrows(IllegalArgumentException.class, () -> store.put("flow-a", List.of(BOB, new ManualLane("l3", "Carol", "", "", ASK, ""))));
        assertNull(data.get(ManualLaneStore.STORAGE_KEY));
        store.put("flow-a", List.of(ALICE));
        store.put("flow-b", List.of(BOB));
        store.put("flow-a", List.of());
        assertEquals("Actor 1", new ManualLaneStore(stored).lanes("flow-a").get(0).name());
        assertEquals(List.of(BOB), new ManualLaneStore(stored).lanes("flow-b"));
        store.retainFlows(Set.of("flow-x"));
        assertNull(data.get(ManualLaneStore.STORAGE_KEY));
    }

    @Test void unknownFieldsLoadAndMalformedDocumentIsQuarantined() {
        data.put(ManualLaneStore.STORAGE_KEY, "{\"flow-a\":[{\"id\":\"l1\",\"name\":\"A\",\"sessionMode\":\"NONE\",\"future\":1}]}");
        assertEquals(List.of(new ManualLane("l1", "A", "", "", NONE, "")), new ManualLaneStore(stored).lanes("flow-a"));
        data.put(ManualLaneStore.STORAGE_KEY, "not-json");
        var store = new ManualLaneStore(stored);
        assertEquals("Actor 1", store.lanes("flow-a").get(0).name());
        assertEquals("not-json", data.get(ManualLaneStore.STORAGE_KEY + ".quarantine"));
        assertNull(data.get(ManualLaneStore.STORAGE_KEY));
    }
}
