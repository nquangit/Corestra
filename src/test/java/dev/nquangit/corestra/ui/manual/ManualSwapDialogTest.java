package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.manual.*;
import dev.nquangit.corestra.manual.ManualLaneRunner.*;
import dev.nquangit.corestra.manual.ManualLaneRunner.Action;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ManualSwapDialogTest {
    private static final FlowStep STEP = new FlowStep("s", "Transfer", true, "", new StoredRequestTemplate("POST", "https", "api.test", 443,
            "/t", List.of(), "{\"to\":\"{{to}}\",\"amount\":{{amount}}}"), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.CONTINUE_FLOW);

    private static ManualSwapModel model(String... lanes) {
        List<LaneSnapshot> snapshots = new ArrayList<>();
        for (String lane : lanes) snapshots.add(new LaneSnapshot(new Lane(lane, Map.of("to", lane + "-acct", "amount", "5"),
                ManualTestRunner.State.empty(), ManualRunOptions.defaults()), lane, null));
        return new ManualSwapModel(new Pause(new FlowDefinition("f", "F", "", true, List.of(STEP), null, null, null), 0, STEP, snapshots));
    }
    private static Stream<Component> all(Container root) {
        return Stream.concat(Stream.of(root), Arrays.stream(root.getComponents()).flatMap(c -> c instanceof Container k ? all(k) : Stream.of(c)));
    }
    private static JButton button(Container root, String text) {
        return all(root).filter(c -> c instanceof JButton b && b.getText().equals(text)).map(JButton.class::cast).findFirst().orElseThrow();
    }
    private static List<JTextArea> cells(Container root) {
        return all(root).filter(c -> c instanceof JTextArea a && a.isEditable()).map(JTextArea.class::cast).toList();
    }

    @Test void twoLanesSwapAllEditUndoAndContinue() {
        var model = model("alice", "bob");
        List<Decision> decisions = new ArrayList<>();
        var dialog = new ManualSwapDialog(model, "Paused", id -> id.toUpperCase(), id -> Color.RED, decisions::add);
        assertEquals(List.of("alice-acct", "bob-acct", "5", "5"), cells(dialog).stream().map(JTextArea::getText).toList());
        assertFalse(button(dialog, "Undo changes").isEnabled());
        button(dialog, "⇄ Swap all").doClick();
        assertEquals(List.of("bob-acct", "alice-acct", "5", "5"), cells(dialog).stream().map(JTextArea::getText).toList());
        assertNotEquals(cells(dialog).get(2).getBackground(), cells(dialog).get(0).getBackground(), "changed cell highlighted");
        button(dialog, "Undo changes").doClick();
        assertEquals("alice-acct", cells(dialog).getFirst().getText());
        cells(dialog).get(3).setText("7");
        button(dialog, "→").doClick(); // copies alice's "to" to bob
        button(dialog, "⇄ Swap sessions").doClick();
        button(dialog, "Continue").doClick();
        var decision = decisions.getFirst();
        assertEquals(Action.CONTINUE, decision.action());
        assertEquals("alice-acct", decision.variables().get("bob").get("to"));
        assertEquals("7", decision.variables().get("bob").get("amount"));
        assertEquals(Map.of("alice", "bob", "bob", "alice"), decision.sessionFrom());
        button(dialog, "Stop").doClick(); button(dialog, "Skip step").doClick();
        assertEquals(List.of(Action.CONTINUE, Action.STOP, Action.SKIP_STEP), decisions.stream().map(Decision::action).toList());
    }

    @Test void threeLanesChooseAPairAndOneLaneOnlyEdits() {
        var model = model("a", "b", "c");
        var dialog = new ManualSwapDialog(model, "Paused", id -> id, id -> null, d -> { });
        @SuppressWarnings("unchecked") var combos = all(dialog).filter(c -> c instanceof JComboBox).map(c -> (JComboBox<String>) c).toList();
        assertEquals(2, combos.size());
        combos.get(1).setSelectedItem("c");
        button(dialog, "⇄ Swap all").doClick();
        assertEquals("c-acct", model.value("a", "to")); assertEquals("b-acct", model.value("b", "to"));

        var single = new ManualSwapDialog(model("solo"), "Paused", id -> id, id -> null, d -> { });
        assertTrue(all(single).noneMatch(c -> c instanceof JButton b && b.getText().contains("Swap")));
        assertEquals(2, cells(single).size());
    }
}
