package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.manual.ManualLaneMatrix;
import dev.nquangit.corestra.manual.ManualMark;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ManualCompareViewTest {
    private static final FlowStep STEP = new FlowStep("s1", "Order", true, "", new StoredRequestTemplate("GET", "https", "x.test", 443, "/", List.of(), ""),
            List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);

    private static ManualLaneMatrix.Lane lane(String id, String body, long time, Map<String, String> vars) {
        String raw = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n" + body;
        return new ManualLaneMatrix.Lane(id, id, Map.of("s1", new ManualLaneMatrix.Exchange("GET /o HTTP/1.1\r\nAuthorization: Bearer " + id + "\r\n\r\n", raw, 5, time)), vars);
    }

    private static <T> T onEdt(java.util.concurrent.Callable<T> action) throws Exception {
        Object[] out = new Object[1]; Exception[] error = new Exception[1];
        SwingUtilities.invokeAndWait(() -> { try { out[0] = action.call(); } catch (Exception e) { error[0] = e; } });
        if (error[0] != null) throw error[0];
        @SuppressWarnings("unchecked") T value = (T) out[0];
        return value;
    }

    @Test void matrixAndPairDetailRunOnTheWorkerOnlyAndPairIsLazy() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        List<List<byte[]>> sent = new ArrayList<>();
        Map<String, ManualMark> marks = new HashMap<>();
        AtomicInteger saves = new AtomicInteger();
        String big = "{\"items\":[" + "1,".repeat(400_000) + "1],\"email\":\"alice@corp.example\"}";
        onEdt(() -> {
            var view = new ManualCompareView(sent::add, step -> { }, null);
            view.worker = queued::add; view.edt = Runnable::run;
            view.setData("Flow", List.of(STEP), List.of(lane("alice", big, 1, Map.of("credentials.username", "alice@corp.example")),
                    lane("bob", "{\"email\":\"alice@corp.example\"}", 2, Map.of())), marks, saves::incrementAndGet);
            assertNull(view.result(), "nothing is computed on the EDT");
            assertEquals(1, queued.size());
            assertEquals(0, view.matrixBuilds);
            queued.removeFirst().run();
            var cells = view.result().rows().getFirst().cells();
            assertEquals("A", cells.get("alice").group());
            assertEquals("B", cells.get("bob").group());
            assertEquals(1, cells.get("bob").seen());
            assertEquals(0, view.pairComputations, "pair detail is computed only for a selected cell");

            // Same data again (e.g. an actor chip click): no new work.
            view.setData("Flow", List.of(STEP), List.of(lane("alice", big, 1, Map.of("credentials.username", "alice@corp.example")),
                    lane("bob", "{\"email\":\"alice@corp.example\"}", 2, Map.of())), marks, saves::incrementAndGet);
            assertTrue(queued.isEmpty());

            JTable table = findTable(view);
            table.changeSelection(0, 3, false, false); // bob's cell
            assertEquals(1, queued.size(), "selecting a cell queues its pair detail");
            assertNull(view.detail());
            queued.removeFirst().run();
            assertEquals(1, view.pairComputations);
            var detail = view.detail();
            assertEquals("bob", detail.right());
            assertEquals("Authorization differs", detail.identity().getFirst().toString());
            assertEquals("credentials.username", detail.seen().seen().getFirst().source());

            // Marks are edited in the caller's map and reported for saving.
            int markColumn = table.getColumnCount() - 2;
            table.setValueAt(ManualMark.Kind.VULNERABLE, 0, markColumn);
            table.setValueAt("bob sees alice", 0, markColumn + 1);
            assertEquals(new ManualMark(ManualMark.Kind.VULNERABLE, "bob sees alice"), marks.get("s1"));
            assertEquals(2, saves.get());

            view.sendStep("s1");
            assertEquals(1, sent.size());
            assertEquals(2, sent.getFirst().size(), "Comparer receives every actor's response");
            assertTrue(new String(sent.getFirst().get(1), StandardCharsets.ISO_8859_1).endsWith("{\"email\":\"alice@corp.example\"}"));
            view.close();
            return null;
        });
    }

    @Test void ignoreRuleRegroupsAndReferenceChangeRebuilds() throws Exception {
        onEdt(() -> {
            var view = new ManualCompareView(x -> { }, step -> { }, null);
            view.worker = Runnable::run; view.edt = Runnable::run;
            view.setData("Flow", List.of(STEP), List.of(lane("alice", "{\"id\":1,\"serverTime\":1}", 1, Map.of()),
                    lane("bob", "{\"id\":1,\"serverTime\":2}", 2, Map.of())), new HashMap<>(), () -> { });
            assertEquals("B", view.result().rows().getFirst().cells().get("bob").group());
            view.applyRules(List.of(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, "$.serverTime", false)));
            assertEquals("A", view.result().rows().getFirst().cells().get("bob").group());
            assertTrue(view.result().rows().getFirst().allEqual());
            view.close();
            return null;
        });
    }

    @Test void anEmptyViewSaysWhyAndOffersTheOneActionThatHelps() throws Exception {
        onEdt(() -> {
            List<String> calls = new ArrayList<>();
            var view = new ManualCompareView(x -> { }, step -> { }, null);
            view.worker = Runnable::run; view.edt = Runnable::run;
            view.setEmptyActions(() -> calls.add("flow"), () -> calls.add("actor"), () -> calls.add("run"));
            var none = new ManualLaneMatrix.Lane("alice", "alice", Map.of(), Map.of());
            var bobNone = new ManualLaneMatrix.Lane("bob", "bob", Map.of(), Map.of());
            view.setData("Flow", List.of(STEP), List.of(none), new HashMap<>(), () -> { });
            emptyAction(view).doClick();
            view.setData("Flow", List.of(STEP), List.of(none, bobNone), new HashMap<>(), () -> { });
            emptyAction(view).doClick();
            assertEquals(List.of("actor", "run"), calls);
            view.setRunning(true);
            assertNull(emptyAction(view), "a run is already on its way");
            view.setRunning(false);
            var alice = lane("alice", "{\"id\":1}", 1, Map.of()); var bob = lane("bob", "{\"id\":1}", 2, Map.of());
            view.setData("Flow", List.of(STEP), List.of(alice, bob), new HashMap<>(), () -> { });
            assertTrue(findTable(view).getParent().getParent().getParent().getParent().isVisible());
            var hide = (javax.swing.JToggleButton) named(view, "manualCompareHideEqual");
            hide.doClick();
            assertEquals("Show all", emptyAction(view).getText());
            emptyAction(view).doClick();
            assertEquals(1, findTable(view).getRowCount());
            view.close();
            return null;
        });
    }

    @Test void theStepColumnStaysWhileActorsScrollSideways() throws Exception {
        onEdt(() -> {
            var view = new ManualCompareView(x -> { }, step -> { }, null);
            view.worker = Runnable::run; view.edt = Runnable::run;
            view.setData("Flow", List.of(STEP), List.of(lane("alice", "{}", 1, Map.of()), lane("bob", "{}", 2, Map.of())), new HashMap<>(), () -> { });
            var steps = (JTable) named(view, "manualCompareSteps");
            assertEquals("1 · Order", steps.getValueAt(0, 0));
            assertEquals(0, findTable(view).getColumnModel().getColumn(1).getPreferredWidth());
            steps.setRowSelectionInterval(0, 0);
            assertEquals(0, findTable(view).getSelectedRow());
            view.close();
            return null;
        });
    }

    private static javax.swing.JButton emptyAction(java.awt.Container view) { return (javax.swing.JButton) named(view, "manualCompareEmptyAction"); }
    private static java.awt.Component named(java.awt.Container root, String name) {
        for (java.awt.Component c : root.getComponents()) {
            if (name.equals(c.getName())) return c;
            if (c instanceof java.awt.Container k) { var hit = named(k, name); if (hit != null) return hit; }
        }
        return null;
    }

    private static JTable findTable(java.awt.Container root) {
        for (java.awt.Component c : root.getComponents()) {
            if (c instanceof JTable t && "manualCompareMatrix".equals(t.getName())) return t;
            if (c instanceof java.awt.Container k) { var t = findTable(k); if (t != null) return t; }
        }
        return null;
    }
}
