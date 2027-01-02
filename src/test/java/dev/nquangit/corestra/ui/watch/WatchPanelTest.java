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

    @Test
    void accountsStandUnderTheirCompany() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1").withActors(List.of())));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            panel.setAccounts(() -> List.of(new WatchPanel.Account("g", "maker · GLOBEX", false, "GLOBEX"),
                    new WatchPanel.Account("a", "maker · ACME", false, "ACME"), new WatchPanel.Account("n", "walk-in")));
            panel.selectWatch("w1");
            List<String> names = findAll(panel, javax.swing.JComponent.class).stream()
                    .map(c -> c instanceof javax.swing.JCheckBox b ? b.getText() : c instanceof javax.swing.JLabel l ? l.getText() : null)
                    .filter(text -> text != null && List.of("maker", "walk-in", "ACME", "GLOBEX", "No group").contains(text)).toList();
            assertEquals(List.of("ACME", "maker", "GLOBEX", "maker", "No group", "walk-in"), names);
            panel.close();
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
            var read = new dev.nquangit.corestra.watch.WatchSnapshot(1, 200, java.util.Map.of(), List.of(), "");
            var contexts = new dev.nquangit.corestra.watch.WatchProbeContexts();
            p.setContextSources(contexts, null, lane -> lane);
            for (String path : List.of("/first", "/second", "/third")) {
                p.showResult(new dev.nquangit.corestra.watch.WatchResult("w1", "Transfer w1",
                                dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, read, read, List.of()),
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
                            dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, read, read, List.of()),
                    "Repeater", new WatchResultHistory.Trigger("POST https://bank.test/third", null, java.util.Map.of()));
            assertFalse(p.console().statusText().startsWith("No live request"), "seen in Burp: stayed after 5 matches");

            p.resultsTable().setRowSelectionInterval(3, 3); // the user picks the oldest
            assertEquals("POST https://bank.test/first", p.runViews().shownRun().trigger().summary());
            p.showResult(new dev.nquangit.corestra.watch.WatchResult("w1", "Transfer w1",
                            dev.nquangit.corestra.watch.WatchResult.Status.NO_CHANGE, List.of(), true, 0, read, read, List.of()),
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

    private static javax.swing.JTable table(WatchPanel panel, String column) {
        return findAll(panel, javax.swing.JTable.class).stream()
                .filter(t -> t.getColumnModel().getColumnCount() > 1 && column.equals(t.getColumnName(1))).findFirst().orElseThrow();
    }

    private static javax.swing.JTextField typeInCell(javax.swing.JTable table, int row, int column, String text) {
        assertTrue(table.editCellAt(row, column));
        var field = (javax.swing.JTextField) table.getEditorComponent();
        field.setText(text);
        return field;
    }

    private static javax.swing.JFormattedTextField numberField(WatchPanel panel, int value) {
        return ((javax.swing.JSpinner.DefaultEditor) findAll(panel, javax.swing.JSpinner.class).stream()
                .filter(s -> s.getValue().equals(value)).findFirst().orElseThrow().getEditor()).getTextField();
    }

    /** The drawer asks twice a second: asking must not end the edit, and typed text counts before Enter. */
    @Test
    void askingForUnsavedChangesLeavesTheOpenCellAndNumberAlone() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            javax.swing.JTable observations = table(panel, "Source");
            assertTrue(observations.editCellAt(0, 0));
            assertFalse(panel.hasUnsavedChanges(), "an open cell nobody typed in is no edit");
            assertTrue(observations.isEditing(), "asking ends no edit");
            var cell = typeInCell(observations, 0, 0, "bal");
            assertTrue(panel.hasUnsavedChanges(), "a half-typed cell");
            assertTrue(observations.isEditing());
            assertEquals("bal", cell.getText());
            assertEquals("balance", observations.getModel().getValueAt(0, 0), "nothing was committed");
            observations.getCellEditor().cancelCellEditing();
            assertFalse(panel.hasUnsavedChanges());

            var settleMax = numberField(panel, 9_000);
            settleMax.setText("12000");
            assertTrue(panel.hasUnsavedChanges(), "a half-typed number");
            assertEquals("12000", settleMax.getText());
            assertTrue(panel.saveChanges());
            assertEquals(12_000, repository.load().getFirst().timing().settleMaxMillis());

            settleMax.setText("-5");
            assertFalse(panel.saveChanges(), "out of range: said, not dropped");
            assertTrue(panel.messageText().contains("\"-5\" is not a number from 0 to 300000"), panel.messageText());
            panel.close();
        });
    }

    @Test
    void aCellTheTableRefusesIsNotReportedAsSaved() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            typeInCell(table(panel, "Source"), 0, 10, "two");
            assertFalse(panel.saveChanges());
            assertTrue(panel.messageText().contains("Minor-unit scale"), panel.messageText());
            assertTrue(panel.hasUnsavedChanges());
            panel.close();
        });
    }

    @Test
    void theSaveBarFollowsTheEditAndLeavingItOffersSaveDiscardOrKeepEditing() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1"), WatchConfigFixtures.fullWatch("w2")));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            assertEquals("Saved", panel.saveBar().stateText());
            String[] answer = {"Keep editing"};
            panel.setAsk((message, options) -> {
                assertEquals(List.of("Save", "Discard", "Keep editing"), List.of(options));
                return List.of(options).indexOf(answer[0]);
            });
            panel.nameField().setText("Renamed");
            assertFalse(panel.selectWatch("w2"));
            assertEquals("Renamed", panel.nameField().getText());
            assertFalse(panel.confirmLeave(), "the drawer stays open");
            answer[0] = "Save";
            assertTrue(panel.selectWatch("w2"));
            assertEquals("Renamed", repository.find("w1").orElseThrow().name());
            assertEquals("w2", panel.currentDefinition().id());

            var settleMax = numberField(panel, 9_000);
            settleMax.setText("-5");
            assertFalse(panel.saveChanges());
            assertTrue(panel.saveBar().stateText().contains("message above"), panel.saveBar().stateText());
            assertFalse(panel.confirmLeave(), "Save was refused: the edit stays on screen");
            answer[0] = "Discard";
            assertTrue(panel.confirmLeave());
            assertFalse(panel.hasUnsavedChanges());
            assertEquals("", panel.messageText());
            panel.close();
        });
    }

    @Test
    void anOpenCellIsNotWrittenIntoTheNextWatch() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1"), WatchConfigFixtures.fullWatch("w2")));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            panel.setAsk((message, options) -> List.of(options).indexOf("Discard"));
            javax.swing.JTable observations = table(panel, "Source");
            typeInCell(observations, 0, 0, "typed in w1");
            var settleMax = numberField(panel, 9_000);
            settleMax.setText("12000");
            assertTrue(panel.selectWatch("w2"));
            assertFalse(observations.isEditing());
            assertEquals("balance", observations.getValueAt(0, 0));
            assertFalse(panel.hasUnsavedChanges(), "w2 as stored, typed number included");
            panel.close();
        });
    }

    @Test
    void aFailedStoreKeepsTheEditUnsaved() throws Exception {
        var failing = new java.util.concurrent.atomic.AtomicBoolean();
        WatchRepository repository = new WatchRepository(persistence(failing));
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        onEdt(() -> {
            WatchPanel panel = new WatchPanel(repository, null, null);
            panel.nameField().setText("Renamed");
            failing.set(true);
            assertFalse(panel.saveChanges());
            assertTrue(panel.messageText().contains("Save failed: disk full"), panel.messageText());
            assertTrue(panel.hasUnsavedChanges());
            failing.set(false);
            assertTrue(panel.saveChanges());
            assertFalse(panel.hasUnsavedChanges());
            panel.close();
        });
        assertEquals("Renamed", repository.load().getFirst().name());
    }

    @Test
    void savingOverAWatchChangedElsewhereAsksFirst() throws Exception {
        WatchRepository repository = new WatchRepository();
        WatchDefinition opened = WatchConfigFixtures.fullWatch("w1");
        repository.save(List.of(opened));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        List<String> asked = new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicInteger answer = new java.util.concurrent.atomic.AtomicInteger(2);
        onEdt(() -> {
            panel.set(new WatchPanel(repository, null, null));
            panel.get().setAsk((message, options) -> {
                asked.add(message);
                return answer.get();
            });
            panel.get().nameField().setText("Mine");
        });
        repository.save(List.of(opened.withName("Imported").withEnabled(false)));
        onEdt(() -> { });
        onEdt(() -> {
            assertEquals("Mine", panel.get().nameField().getText(), "edits stay");
            assertFalse(panel.get().saveChanges(), "cancelled");
            assertEquals("Imported", repository.load().getFirst().name());
            assertEquals(1, asked.size());

            answer.set(0);
            assertTrue(panel.get().saveChanges());
            assertEquals("Mine", repository.load().getFirst().name());
            panel.get().nameField().setText("Mine 2");
        });
        repository.save(List.of(opened.withName("Imported again")));
        onEdt(() -> { });
        onEdt(() -> {
            answer.set(1);
            panel.get().saveChanges();
            assertEquals("Imported again", panel.get().nameField().getText());
            assertEquals("Imported again", repository.load().getFirst().name());
            assertFalse(panel.get().hasUnsavedChanges());
            panel.get().nameField().setText("Mine 3");
            assertTrue(panel.get().saveChanges(), "nothing changed elsewhere: no question");
            assertEquals(3, asked.size());
            panel.get().close();
        });
    }

    @Test
    void editsOfAWatchDeletedElsewhereStayAndCanBeAddedAgain() throws Exception {
        WatchRepository repository = new WatchRepository();
        repository.save(List.of(WatchConfigFixtures.fullWatch("w1")));
        AtomicReference<WatchPanel> panel = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger answer = new java.util.concurrent.atomic.AtomicInteger(0);
        onEdt(() -> {
            panel.set(new WatchPanel(repository, null, null));
            panel.get().setAsk((message, options) -> answer.get());
            panel.get().nameField().setText("Mine");
        });
        repository.save(List.of());
        onEdt(() -> { });
        onEdt(() -> {
            assertEquals(WatchPanel.CONFIGURE, panel.get().shownCard(), "the edits stay on screen");
            assertTrue(panel.get().messageText().contains("was deleted elsewhere"), panel.get().messageText());
            assertTrue(panel.get().hasUnsavedChanges());
            assertTrue(panel.get().saveChanges());
            assertEquals("Mine", repository.load().getFirst().name());
        });
        onEdt(() -> {
            assertEquals(0, panel.get().watchTabs().selectedIndex(), "its tab is back");
            panel.get().nameField().setText("Mine 2");
        });
        repository.save(List.of());
        onEdt(() -> { });
        onEdt(() -> {
            answer.set(1);
            panel.get().saveChanges();
            assertEquals(WatchPanel.EMPTY, panel.get().shownCard());
            assertEquals(List.of(), repository.load());
            assertFalse(panel.get().hasUnsavedChanges());
            panel.get().close();
        });
    }

    /** Project data in memory; writes fail while {@code failing} is set. */
    private static burp.api.montoya.persistence.Persistence persistence(java.util.concurrent.atomic.AtomicBoolean failing) {
        var data = new java.util.HashMap<String, String>();
        Object store = java.lang.reflect.Proxy.newProxyInstance(WatchPanelTest.class.getClassLoader(),
                new Class<?>[]{burp.api.montoya.persistence.PersistedObject.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> data.get((String) args[0]);
                    case "setString" -> {
                        if (failing.get()) throw new IllegalStateException("disk full");
                        yield data.put((String) args[0], (String) args[1]);
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (burp.api.montoya.persistence.Persistence) java.lang.reflect.Proxy.newProxyInstance(WatchPanelTest.class.getClassLoader(),
                new Class<?>[]{burp.api.montoya.persistence.Persistence.class}, (proxy, method, args) -> store);
    }
}
