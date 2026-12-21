package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.watch.WatchConfigFixtures;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchRepository;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchPanelTest {

    @BeforeEach
    void requireDisplay() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
    }

    private static void onEdt(Runnable runnable) throws Exception {
        SwingUtilities.invokeAndWait(runnable);
    }

    @Test
    void editsAreSavedThroughTheModelAndInvalidEditsAreRejected() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, definition -> null)));

        onEdt(() -> {
            assertEquals("w1", panel.get().currentDefinition().id());
            panel.get().nameField().setText("Renamed");
            panel.get().expectationsModel().add(new WatchExpectation("e2", true, "", WatchExpectation.Type.DELTA_EQUALS, "(", "", ""));
            invokeSave(panel.get());
            assertTrue(panel.get().messageText().contains("Not saved"), panel.get().messageText());
            assertEquals("Transfer w1", repository.load().getFirst().name());

            panel.get().expectationsModel().remove(1);
            invokeSave(panel.get());
            assertEquals("Renamed", repository.load().getFirst().name());
            assertEquals(WatchConfigFixtures.fullWatch("w1").observations(), repository.load().getFirst().observations());
        });
        onEdt(() -> panel.get().close());
    }

    @Test
    void showResultFromBackgroundThreadAppearsInRecentResults() throws Exception {
        WatchRepository repository = new WatchRepository();
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, null)));
        WatchSnapshot snapshot = new WatchSnapshot(1, 200, Map.of(), List.of());
        WatchResult result = new WatchResult("w", "Transfer", WatchResult.Status.PASS,
                List.of(new WatchResult.Row("balance[1]", "10", "5", new BigDecimal("-5"), true, WatchResult.Verdict.OK, "")),
                true, 0, snapshot, snapshot, List.of());

        Thread worker = new Thread(() -> panel.get().showResult(result));
        worker.start();
        worker.join();
        onEdt(() -> { });

        onEdt(() -> {
            assertEquals(1, panel.get().resultsTable().getRowCount());
            assertEquals(1, panel.get().detailModel().getRowCount());
            assertEquals("-5", panel.get().detailModel().getValueAt(0, 3));
            assertFalse(panel.get().testProbeButton().isEnabled());
            panel.get().close();
        });
    }

    @Test
    void emptyStateCreatesAWatchAndOpensConfigure() throws Exception {
        WatchRepository repository = new WatchRepository();
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, null)));
        onEdt(() -> {
            assertEquals(WatchPanel.EMPTY, panel.get().shownCard());
            javax.swing.JButton create = find(panel.get(), javax.swing.JButton.class, "watchNew");
            create.doClick();
            assertEquals(1, repository.load().size());
            assertEquals(WatchPanel.CONFIGURE, panel.get().shownCard());
            assertEquals(1, panel.get().watchTabs().tabs().size());
            assertEquals(0, panel.get().watchTabs().selectedIndex());
            panel.get().close();
        });
    }

    @Test
    void boardIsTheDefaultAndListsEnabledWatchesInTabOrder() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1"), WatchDefinition.empty("draft", "Draft"),
                WatchConfigFixtures.fullWatch("w2")));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, null)));
        onEdt(() -> {
            assertEquals(WatchPanel.BOARD, panel.get().shownCard());
            assertEquals(List.of("w1", "w2"), panel.get().board().rows().stream().map(WatchBoardModel.Row::watchId).toList());
            assertEquals("not run yet", panel.get().board().rows().getFirst().status());
            assertEquals(List.of("Transfer w1", "Draft", "Transfer w2"),
                    panel.get().watchTabs().tabs().stream().map(dev.nquangit.corestra.ui.component.RecordTabs.Tab::name).toList());
            assertEquals(dev.nquangit.corestra.ui.component.UiPalette.Tone.MUTED, panel.get().watchTabs().tabs().get(1).tone());

            assertTrue(panel.get().selectWatch("w2"));
            assertEquals("w2", panel.get().currentDefinition().id());
            panel.get().board().toggle("w1");
            assertEquals("w1", panel.get().board().expanded());
            assertEquals("w1", panel.get().currentDefinition().id(), "expanding a row shows that watch in the console");
            panel.get().close();
        });
    }

    @Test
    void accountsAreSavedWithTheWatch() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1").withActors(List.of())));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, null)));
        onEdt(() -> {
            panel.get().setAccounts(() -> List.of(new WatchPanel.Account("ap1", "alice"), new WatchPanel.Account("ap2", "bob")));
            panel.get().selectWatch("w1");
            javax.swing.JCheckBox bob = findAll(panel.get(), javax.swing.JCheckBox.class).stream()
                    .filter(b -> b.getText().equals("bob")).findFirst().orElseThrow();
            bob.doClick();
            invokeSave(panel.get());
            assertEquals(List.of("ap2"), repository.load().getFirst().actors());
            panel.get().close();
        });
    }

    private static <T extends java.awt.Component> T find(java.awt.Container root, Class<T> type, String name) {
        return findAll(root, type).stream().filter(c -> name.equals(c.getName())).findFirst().orElseThrow();
    }

    private static <T extends java.awt.Component> List<T> findAll(java.awt.Container root, Class<T> type) {
        List<T> found = new java.util.ArrayList<>();
        for (java.awt.Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof java.awt.Container container) found.addAll(findAll(container, type));
        }
        return found;
    }

    private static void invokeSave(WatchPanel panel) {
        try {
            var method = WatchPanel.class.getDeclaredMethod("save");
            method.setAccessible(true);
            method.invoke(panel);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    /** Seen in Burp: Run stayed on the first request (History auto-selects a row) and Run was titled "History 5". */
    @Test
    void runFollowsTheNewestRequestUntilARowIsPickedAndHistoryKeepsItsOwnTitle() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        var engine = (dev.nquangit.corestra.watch.WatchEngine) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {dev.nquangit.corestra.watch.WatchEngine.class}, (proxy, method, args) -> null); // never probes here
        onEdt(() -> panel.set(new WatchPanel(repository, null, null, engine)));
        onEdt(() -> {
            WatchPanel p = panel.get();
            var contexts = new dev.nquangit.corestra.watch.WatchProbeContexts();
            p.setContextSources(contexts, null, lane -> lane);
            for (String path : List.of("/first", "/second", "/third")) {
                p.showResult(new dev.nquangit.corestra.watch.WatchResult("w1", "Transfer w1",
                                dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, null, null, List.of()),
                        "Repeater", new WatchResultHistory.Trigger("POST https://bank.test" + path, null, java.util.Map.of()));
            }
            assertEquals("POST https://bank.test/third", p.runViews().shownRun().trigger().summary(), "newest request");
            assertTrue(p.console().statusText().startsWith("No live request"), p.console().statusText());
            javax.swing.JTabbedPane sections = (javax.swing.JTabbedPane) javax.swing.SwingUtilities.getAncestorOfClass(
                    javax.swing.JTabbedPane.class, p.runViews().runPanel());
            assertEquals(List.of("Console", "Run", "Transfers", "History 3"),
                    java.util.stream.IntStream.range(0, sections.getTabCount()).mapToObj(sections::getTitleAt).toList());

            contexts.remember("w1", java.util.Map.of(), List.of(), "Repeater"); // as the Repeater handler does before the result
            p.showResult(new dev.nquangit.corestra.watch.WatchResult("w1", "Transfer w1",
                            dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, null, null, List.of()),
                    "Repeater", new WatchResultHistory.Trigger("POST https://bank.test/third", null, java.util.Map.of()));
            assertFalse(p.console().statusText().startsWith("No live request"), "seen in Burp: stayed after 5 matches");

            p.resultsTable().setRowSelectionInterval(3, 3); // the user picks the oldest
            assertEquals("POST https://bank.test/first", p.runViews().shownRun().trigger().summary());
            p.showResult(new dev.nquangit.corestra.watch.WatchResult("w1", "Transfer w1",
                            dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, null, null, List.of()),
                    "Repeater", new WatchResultHistory.Trigger("POST https://bank.test/fourth", null, java.util.Map.of()));
            assertEquals("POST https://bank.test/first", p.runViews().shownRun().trigger().summary(), "a pick stays put");
            p.close();
        });
    }

    @Test
    void unsavedEditsKeepTheDrawerAndPollingRaisesARailNote() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        var engine = (dev.nquangit.corestra.watch.WatchEngine) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {dev.nquangit.corestra.watch.WatchEngine.class}, (proxy, method, args) -> null);
        List<String> notes = new java.util.ArrayList<>();
        onEdt(() -> panel.set(new WatchPanel(repository, null, null, engine)));
        onEdt(() -> {
            WatchPanel p = panel.get();
            assertTrue(p.selectWatch("w1"));
            assertFalse(p.hasUnsavedChanges());
            p.nameField().setText("Renamed");
            assertTrue(p.hasUnsavedChanges(), "the drawer stashes instead of dropping the edit");
            p.setPollingListener(notes::add);
            p.console().setAutoRefresh(30_000);
            p.console().setAutoRefresh(0);
            p.close();
        });
        assertTrue(notes.contains("polling 'Transfer w1' every 30 s"), notes.toString());
        assertEquals(null, notes.getLast(), "cleared when polling stops");
    }
}
