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

    /** Components a user can see: hidden cards (the other editor of a side) are skipped. */
    private static Stream<Component> visible(Container root) {
        return Stream.concat(Stream.of(root), Arrays.stream(root.getComponents()).filter(Component::isVisible)
                .flatMap(c -> c instanceof Container k ? visible(k) : Stream.of(c)));
    }
    /** The editor each side of the Request / Body tab shows. */
    private static List<JTextArea> requestEditors(Container root) {
        return all(root).filter(c -> c instanceof JPanel p && "requestSide".equals(p.getName())).flatMap(p -> visible((Container) p))
                .filter(c -> c instanceof JTextArea).map(JTextArea.class::cast).toList();
    }
    private static JTabbedPane tabs(Container root) {
        return all(root).filter(c -> c instanceof JTabbedPane).map(JTabbedPane.class::cast).findFirst().orElseThrow();
    }
    private static void settle() throws Exception {
        for (int i = 0; i < 200; i++) { SwingUtilities.invokeAndWait(() -> { }); Thread.sleep(5); }
    }

    @Test void requestTabShowsThePairSideBySideRendersLazilyAndContinueSendsOnlyEditedRequests() throws Exception {
        var model = model("alice", "bob", "carol");
        List<Decision> decisions = new ArrayList<>(); List<String> rendered = Collections.synchronizedList(new ArrayList<>());
        ManualSwapDialog.Renderer renderer = (draft, lane) -> {
            rendered.add(lane);
            String to = draft.variables().getOrDefault(lane, Map.of()).getOrDefault("to", "?");
            return "POST /t HTTP/1.1\r\nX-Lane: " + lane + "\r\n\r\n{\"to\":\"" + to + "\"}";
        };
        var dialog = new ManualSwapDialog(model, "Paused", id -> id, id -> Color.RED, decisions::add, renderer, ManualSwapDialog.RequestEditor::plain);
        settle();
        assertTrue(rendered.isEmpty(), "nothing is rendered until the Request tab is opened");
        var tabs = all(dialog).filter(c -> c instanceof JTabbedPane).map(JTabbedPane.class::cast).findFirst().orElseThrow();
        assertEquals(List.of("Variables", "Request"), List.of(tabs.getTitleAt(0), tabs.getTitleAt(1)));
        SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(1)); settle();
        var editors = requestEditors(dialog);
        assertEquals(2, editors.size(), "one tab, the Left/Right pair side by side");
        assertTrue(editors.get(0).getText().contains("X-Lane: alice") && editors.get(1).getText().contains("X-Lane: bob"));
        assertEquals(List.of("alice", "bob"), rendered.stream().sorted().toList()); // both sides render concurrently

        SwingUtilities.invokeAndWait(() -> editors.get(0).setText(editors.get(0).getText().replace("/t", "/admin")));
        SwingUtilities.invokeAndWait(() -> { tabs.setSelectedIndex(0); model.edit("bob", "to", "mallory"); model.edit("alice", "to", "x"); tabs.setSelectedIndex(1); });
        settle();
        // The first two renders ran concurrently (any order); the re-render after the edit is bob's alone.
        assertEquals(3, rendered.size(), rendered.toString());
        assertEquals(List.of("alice", "bob"), rendered.subList(0, 2).stream().sorted().toList());
        assertEquals("bob", rendered.get(2), "only the unedited actor is rendered again");
        assertTrue(requestEditors(dialog).get(1).getText().contains("mallory"));
        assertTrue(requestEditors(dialog).get(0).getText().contains("/admin"), "a hand edit is kept");
        assertTrue(all(dialog).anyMatch(c -> c instanceof JLabel l && l.getText().contains("session/variables changed since this edit")),
                "the hand edit is flagged stale after a variable change");

        // Choosing another pair shows that actor; edits of actors outside the pair are kept.
        var combos = all(dialog).filter(c -> c instanceof JComboBox).map(JComboBox.class::cast).toList();
        SwingUtilities.invokeAndWait(() -> combos.get(1).setSelectedItem("carol")); settle();
        assertTrue(requestEditors(dialog).get(1).getText().contains("X-Lane: carol"));

        SwingUtilities.invokeAndWait(() -> button(dialog, "Continue").doClick());
        var decision = decisions.getFirst();
        assertEquals(Set.of("alice"), decision.requests().keySet());
        assertTrue(decision.requests().get("alice").startsWith("POST /admin"));
        SwingUtilities.invokeAndWait(() -> button(dialog, "Skip step").doClick());
        assertTrue(decisions.get(1).requests().isEmpty(), "edited requests only apply to Continue");
    }

    @Test void bodyTabEditsTheSameRequestAndEmptyBodiesStayEmpty() throws Exception {
        var model = model("alice", "bob");
        List<Decision> decisions = new ArrayList<>();
        ManualSwapDialog.Renderer renderer = (draft, lane) -> lane.equals("alice")
                ? "POST /t HTTP/1.1\r\nContent-Length: 12\r\n\r\n{\"to\":\"x\"}" : "GET /t HTTP/1.1\r\nX-Lane: bob\r\n\r\n";
        var dialog = new ManualSwapDialog(model, "Paused", id -> id, id -> Color.RED, decisions::add, renderer, ManualSwapDialog.RequestEditor::plain);
        var tabs = tabs(dialog);
        assertEquals(List.of("Variables", "Request", "Body"), List.of(tabs.getTitleAt(0), tabs.getTitleAt(1), tabs.getTitleAt(2)));
        SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(2)); settle();
        var bodies = requestEditors(dialog);
        assertEquals(List.of("{\"to\":\"x\"}", ""), bodies.stream().map(JTextArea::getText).toList(), "only the body; none = empty");

        SwingUtilities.invokeAndWait(() -> bodies.get(0).setText("{\"to\":\"mallory\"}"));
        SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(1));
        var requests = requestEditors(dialog);
        assertEquals("POST /t HTTP/1.1\r\nContent-Length: 12\r\n\r\n{\"to\":\"mallory\"}", requests.get(0).getText(), "the body edit is in the request");
        assertEquals("GET /t HTTP/1.1\r\nX-Lane: bob\r\n\r\n", requests.get(1).getText(), "an untouched empty body changes nothing");
        SwingUtilities.invokeAndWait(() -> requests.get(1).setText(requests.get(1).getText().replace("X-Lane: bob", "X-Lane: eve")));
        SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(2));
        SwingUtilities.invokeAndWait(() -> requestEditors(dialog).get(1).setText("a=1"));

        SwingUtilities.invokeAndWait(() -> button(dialog, "Continue").doClick()); // sent from the Body tab: no tab change first
        var requestsSent = decisions.getFirst().requests();
        assertEquals("POST /t HTTP/1.1\r\nContent-Length: 12\r\n\r\n{\"to\":\"mallory\"}", requestsSent.get("alice"));
        assertEquals("GET /t HTTP/1.1\r\nX-Lane: eve\r\n\r\na=1", requestsSent.get("bob"), "request and body edits both kept");
    }

    @Test void bodyOfAndWithBodySplitAtTheFirstBlankLine() {
        assertEquals("", ManualSwapDialog.bodyOf("GET / HTTP/1.1\r\nHost: a\r\n\r\n"));
        assertEquals("x\r\n\r\ny", ManualSwapDialog.bodyOf("POST / HTTP/1.1\r\n\r\nx\r\n\r\ny"));
        assertEquals("b", ManualSwapDialog.bodyOf("POST / HTTP/1.1\nA: 1\n\nb"));
        assertEquals("", ManualSwapDialog.bodyOf("GET / HTTP/1.1"));
        assertEquals("POST / HTTP/1.1\r\n\r\nnew", ManualSwapDialog.withBody("POST / HTTP/1.1\r\n\r\nold", "new"));
        assertEquals("GET / HTTP/1.1\r\nA: 1\r\n\r\nb", ManualSwapDialog.withBody("GET / HTTP/1.1\r\nA: 1\r\n", "b"));
        assertEquals("GET / HTTP/1.1\n\nb", ManualSwapDialog.withBody("GET / HTTP/1.1", "b"));
        assertEquals("GET / HTTP/1.1", ManualSwapDialog.withBody("GET / HTTP/1.1", ""));
        String raw = "PUT / HTTP/1.1\r\nA: 1\r\n\r\n{}";
        assertEquals(raw, ManualSwapDialog.withBody(raw, ManualSwapDialog.bodyOf(raw)), "lossless round trip");
    }

    @Test void opensOnTheChosenTabAndReportsTabChanges() throws Exception {
        assertEquals(ManualSwapDialog.OpenTab.VARIABLES, ManualSwapDialog.OpenTab.parse(null));
        assertEquals(ManualSwapDialog.OpenTab.BODY, ManualSwapDialog.OpenTab.parse("BODY"));
        assertEquals(1, ManualSwapDialog.OpenTab.REQUEST.index(2));
        assertEquals(2, ManualSwapDialog.OpenTab.LAST_USED.index(2));
        assertEquals(0, ManualSwapDialog.OpenTab.LAST_USED.index(null));
        assertEquals(0, ManualSwapDialog.OpenTab.LAST_USED.index(7));

        List<Integer> changes = new ArrayList<>(); List<String> rendered = Collections.synchronizedList(new ArrayList<>());
        var dialog = new ManualSwapDialog(model("alice"), "Paused", id -> id, id -> Color.RED, d -> { },
                (draft, lane) -> { rendered.add(lane); return "POST / HTTP/1.1\r\n\r\nbody"; }, ManualSwapDialog.RequestEditor::plain,
                new ManualSwapDialog.View(ManualSwapDialog.RequestEditor::plain, 2, changes::add));
        settle();
        assertEquals(2, tabs(dialog).getSelectedIndex());
        assertEquals(List.of("alice"), rendered, "the tab it opens on renders at once");
        assertEquals("body", requestEditors(dialog).getFirst().getText());
        assertTrue(changes.isEmpty(), "opening is not a user change");
        SwingUtilities.invokeAndWait(() -> tabs(dialog).setSelectedIndex(0));
        assertEquals(List.of(0), changes);
    }

    @Test void renderFailureIsShownAndNothingIsOverridden() throws Exception {
        List<Decision> decisions = new ArrayList<>();
        var dialog = new ManualSwapDialog(model("alice"), "Paused", id -> id, id -> Color.RED, decisions::add,
                (draft, lane) -> { throw new IllegalStateException("missing variables: token"); }, ManualSwapDialog.RequestEditor::plain);
        var tabs = all(dialog).filter(c -> c instanceof JTabbedPane).map(JTabbedPane.class::cast).findFirst().orElseThrow();
        SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(1)); settle();
        assertTrue(all(dialog).anyMatch(c -> c instanceof JLabel l && l.getText().equals("Not rendered: missing variables: token")));
        assertEquals(1, requestEditors(dialog).size());
        SwingUtilities.invokeAndWait(() -> button(dialog, "Continue").doClick());
        assertTrue(decisions.getFirst().requests().isEmpty());
    }

    @Test void requestTabFitsA1280x720BurpWindow() throws Exception {
        var dialog = new ManualSwapDialog(model("alice", "bob"), "Paused", id -> id, id -> Color.RED, d -> { },
                (draft, lane) -> "GET / HTTP/1.1\r\n\r\n", ManualSwapDialog.RequestEditor::plain);
        var size = dialog.getPreferredSize();
        assertTrue(size.width <= 1240 && size.height <= 680, size.toString());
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

    @Test void untickedActorsStopHereAndAtLeastOneMustGoOn() {
        List<Decision> decisions = new ArrayList<>();
        var dialog = new ManualSwapDialog(model("a", "b", "c"), "Paused", id -> "Actor " + id, id -> null, decisions::add);
        var boxes = all(dialog).filter(c -> c instanceof JCheckBox b && b.getText().startsWith("Actor ")).map(JCheckBox.class::cast).toList();
        assertEquals(3, boxes.size(), "every actor, not only the pair shown");
        button(dialog, "Continue").doClick();
        boxes.get(2).doClick();
        button(dialog, "Continue").doClick(); button(dialog, "Skip step").doClick(); button(dialog, "Stop").doClick();
        assertEquals(List.of(Set.of(), Set.of("c"), Set.of("c"), Set.of()), decisions.stream().map(Decision::stopped).toList());
        boxes.get(0).doClick(); boxes.get(1).doClick();
        assertFalse(button(dialog, "Continue").isEnabled()); assertFalse(button(dialog, "Skip step").isEnabled());
        assertTrue(button(dialog, "Stop").isEnabled());
        boxes.get(1).doClick();
        assertTrue(button(dialog, "Continue").isEnabled());
        var single = new ManualSwapDialog(model("solo"), "Paused", id -> "Actor " + id, id -> null, d -> { });
        assertTrue(all(single).noneMatch(c -> c instanceof JCheckBox b && b.getText().startsWith("Actor ")));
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
