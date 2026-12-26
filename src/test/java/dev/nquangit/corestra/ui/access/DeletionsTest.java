package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.ui.component.UndoSlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Delete in the Access lists: undone exactly, or asked first with what uses the record or goes with it. */
class DeletionsTest {
    private final InMemoryAccessRepository repository = new InMemoryAccessRepository();
    private final AccessUiController controller = new AccessUiController(repository);
    private final UndoSlot slot = new UndoSlot();
    private final List<String> asked = new ArrayList<>();
    private final Deletions.Confirm real = Deletions.confirm;
    private boolean answer;

    @BeforeEach
    void setUp() {
        Deletions.confirm = (anchor, message, verb) -> {
            asked.add(message + " [" + verb + "]");
            return answer;
        };
        for (String id : List.of("d1", "d2", "d3", "d4")) {
            repository.saveDataProfile(new DataProfile(id, "Data " + id, "", Map.of("orderId", id), true));
        }
    }

    @AfterEach
    void restore() {
        Deletions.confirm = real;
    }

    @Test
    void undoRestoresContentAndPlaceAlsoAtTheTop() throws Exception {
        List<DataProfile> before = controller.dataProfiles();
        delete(List.of(before.get(2), before.get(0)));
        assertEquals(List.of("d2", "d4"), ids());
        assertEquals(List.of(), asked);
        undo();
        assertEquals(before, controller.dataProfiles());
        assertFalse(slot.available());
    }

    @Test
    void undoChangesNothingWhenTheIdExistsAgain() throws Exception {
        delete(List.of(controller.dataProfiles().get(0), controller.dataProfiles().get(1)));
        DataProfile imported = new DataProfile("d1", "Imported", "", Map.of(), true);
        repository.saveDataProfile(imported);
        undo();
        assertEquals(List.of("d3", "d4", "d1"), ids());
        assertEquals("Imported", controller.dataProfile("d1").orElseThrow().name());
    }

    @Test
    void aRecordInUseIsAskedAboutByTheNamesOfItsUsers() throws Exception {
        repository.saveTestCase(row("r1", "d2"));
        delete(List.of(controller.dataProfiles().get(1)));
        assertEquals(4, ids().size(), "kept");
        assertTrue(asked.getFirst().contains("Matrix row Row r1") && asked.getFirst().endsWith("[Delete data profile]"), asked.toString());
        answer = true;
        delete(List.of(controller.dataProfiles().get(1)));
        assertEquals(List.of("d1", "d3", "d4"), ids());
        undo();
        assertEquals(List.of("d1", "d2", "d3", "d4"), ids());
    }

    @Test
    void aMatrixRowWithResultsIsAskedAboutAndCannotBeUndone() throws Exception {
        repository.saveTestCase(row("r1", ""));
        repository.saveTestCase(row("r2", ""));
        repository.saveResult(new AccessTestResult("result", "r2", RunStatus.COMPLETED, Verdict.OK, "", 1L, 2L, "", "", List.of()));
        delete(List.of(controller.testCases().get(0)));
        assertEquals(List.of(), asked, "never run: nothing is lost");
        undo();
        assertEquals("r1", controller.testCases().getFirst().id());

        answer = true;
        delete(List.of(controller.testCases().get(1)));
        assertTrue(asked.getFirst().contains("evidence") && asked.getFirst().contains("cannot be undone"), asked.toString());
        assertFalse(slot.available());
        assertEquals(1, controller.testCases().size());
    }

    private void delete(List<?> records) throws Exception {
        SwingUtilities.invokeAndWait(() -> Deletions.delete(new JTable(new DefaultTableModel(0, 1)), 0, slot, controller, records, () -> { }));
    }

    private void undo() throws Exception {
        SwingUtilities.invokeAndWait(slot::run);
    }

    private List<String> ids() {
        return controller.dataProfiles().stream().map(DataProfile::id).toList();
    }

    private static AccessTestCase row(String id, String data) {
        return new AccessTestCase(id, "Row " + id, "template-1", "", "", SetupConfig.none(), new TargetBinding("auth", data, "", ""),
                ExpectedResult.DENY, "", List.of(), List.of(), true, RunStatus.PENDING, 0L);
    }
}
