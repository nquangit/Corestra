package dev.nquangit.corestra.ui.access;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.race.RaceRunConfig;
import dev.nquangit.corestra.access.race.RaceRunResult;
import dev.nquangit.corestra.access.race.RaceRunStatus;
import dev.nquangit.corestra.access.race.RaceRunner;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer;
import dev.nquangit.corestra.access.runner.ManualAuthApplier;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.VariableScope;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.access.runner.AccessPlanRunner;
import dev.nquangit.corestra.access.runner.SingleAccessTestRunner;
import dev.nquangit.corestra.ui.component.OverlayHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.AbstractButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@ResourceLock("CorestraPromptDialogs")
class AccessUiControllerRaceTest {
    @Test
    void raceOptionsPanelDefaultsToTwoTargetRequests() {
        MatrixPanel.RaceOptionsPanel panel = new MatrixPanel.RaceOptionsPanel(testCase());

        RaceRunConfig config = panel.toConfig("case-1");

        assertEquals(2, config.concurrency());
        assertEquals(1, config.iterations());
        assertEquals(2, config.totalTargetRequests());
        assertEquals(RaceRunConfig.NO_SUCCESS_LIMIT, config.maxSuccesses());
        assertEquals(dev.nquangit.corestra.access.race.RaceSendMode.SINGLE_PACKET, config.sendMode());
    }

    @Test
    void oneTimeUseTargetDefaultsToAtMostOneSuccess() {
        RaceRunConfig config = new MatrixPanel.RaceOptionsPanel(testCase(), true).toConfig("case-1");

        assertEquals(1, config.maxSuccesses());
    }

    @Test
    void controllerRunRaceDryRunSendsZeroHttpRequests() {
        InMemoryAccessRepository repository = repository();
        CountingHttpClient httpClient = new CountingHttpClient();
        ExecutorService executor = Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY);
        try {
            AccessUiController controller = controller(repository, httpClient, executor);

            RaceRunResult result = controller.runRace(RaceRunConfig.defaults("case-1").withDryRun(true));

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(0, httpClient.count());
        } finally {
            executor.shutdownNow();
        }
    }

    /** A race drawer left open could start a race during a plan: Stop went off and the toolbar unlocked at its end. */
    @Test
    void aPlanKeepsStopAndRefusesARaceStartedFromAnOpenDrawer() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Run run = new Run();
        try {
            run.openRaceDrawer();
            run.click("▶ Start plan");
            run.confirmPlan();
            assertTrue(run.sending.tryAcquire(5, TimeUnit.SECONDS), "the plan sends its row");

            run.click("Run race"); // to the confirmation, or refused
            assertTrue(run.enabled("Stop"), "Stop stays available while the plan runs");
            assertFalse(run.enabled("▶ Start plan"));
            assertTrue(run.shows("A plan is running. Press Stop or wait until it finishes."), "the drawer says why");
            assertEquals(1, run.requests.get(), "no race request");

            run.click("Stop");
            assertFalse(run.enabled("Stop"), "stop was requested");
            run.release.release(100);
            run.awaitIdle();
            assertFalse(run.enabled("Stop"));

            run.click("Run race");
            run.click("Send 2 requests"); // the same drawer works once the plan is over
            assertTrue(run.sending.tryAcquire(5, TimeUnit.SECONDS));
        } finally {
            run.close();
        }
    }

    @Test
    void aRaceBlocksPlansWithTheReasonAndOffersNoStop() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Run run = new Run();
        try {
            run.openRaceDrawer();
            run.click("Run race");
            run.click("Send 2 requests");
            assertTrue(run.sending.tryAcquire(5, TimeUnit.SECONDS), "the race sends");
            assertFalse(run.enabled("▶ Start plan"));
            assertEquals("A race is running. Wait until it finishes.", run.button("▶ Start plan").getToolTipText());
            assertFalse(run.enabled("Stop"), "a race cannot be stopped");
            run.release.release(100);
            run.awaitIdle();
            assertEquals("Run all enabled rows sequentially; a summary is confirmed first.",
                    run.button("▶ Start plan").getToolTipText());
        } finally {
            run.close();
        }
    }

    /** Retest took no notice of a plan's rows, and a plan none of a retest: both sent at once. */
    @Test
    void aRetestAndAPlanNeverRunTogether() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Run run = new Run();
        try {
            run.release.release();
            String result = run.controller.runTestCase("case-1", Map.of(), Map.of(), Map.of(),
                    dev.nquangit.corestra.variable.RenderMode.STRICT).id();
            run.sending.acquire();
            RetestActions retests = new RetestActions(run.controller, null, dev.nquangit.corestra.http.diff.DiffIgnoreRules::builtIn, () -> { });
            retests.setMatrix(run.panel);
            AbstractButton retest = retests.retestFinding(result, new javax.swing.JTextArea());

            run.click("▶ Start plan");
            run.confirmPlan();
            assertTrue(run.sending.tryAcquire(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(retest::doClick);
            assertTrue(retest.isEnabled(), "refused");
            assertEquals(2, run.requests.get());
            run.release.release();
            run.awaitIdle();

            SwingUtilities.invokeAndWait(retest::doClick);
            assertTrue(run.sending.tryAcquire(5, TimeUnit.SECONDS), "the retest sends");
            assertFalse(run.enabled("▶ Start plan"));
            assertEquals("A retest is running. Wait until it finishes.", run.button("▶ Start plan").getToolTipText());
            run.release.release(100);
            run.awaitIdle();
        } finally {
            run.close();
        }
    }

    @Test
    void aHalfTypedNumberStopsTheRaceInsteadOfRunningWithTheOldOne() {
        MatrixPanel.RaceOptionsPanel panel = new MatrixPanel.RaceOptionsPanel(testCase());
        javax.swing.JSpinner concurrency = Run.all(panel, javax.swing.JSpinner.class).getFirst();
        ((javax.swing.JSpinner.DefaultEditor) concurrency.getEditor()).getTextField().setText("5x");
        IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> panel.toConfig("case-1"));
        assertTrue(refused.getMessage().contains("5x"), refused.getMessage());
    }

    /** The Matrix step in a frame, over a client whose sends wait for {@link #release}. */
    private static final class Run {
        final Semaphore sending = new Semaphore(0), release = new Semaphore(0);
        final AtomicInteger requests = new AtomicInteger();
        final ExecutorService executor = Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY);
        AccessUiController controller;
        MatrixPanel panel;
        JFrame frame;
        JTable table;

        Run() throws Exception {
            HttpClient client = request -> {
                requests.incrementAndGet();
                sending.release();
                release.acquireUninterruptibly();
                return response();
            };
            SwingUtilities.invokeAndWait(() -> {
                controller = controller(repository(), client, executor);
                panel = new MatrixPanel(controller);
                OverlayHost host = new OverlayHost(panel);
                frame = new JFrame();
                frame.add(host);
                frame.setSize(1200, 700);
                frame.setVisible(true);
                table = all(panel, JTable.class).getFirst();
                table.setRowSelectionInterval(0, 0);
            });
        }

        void openRaceDrawer() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                Rectangle cell = table.getCellRect(0, 0, true);
                table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_PRESSED, 0, 0, cell.x + 2, cell.y + 2, 1, true,
                        MouseEvent.BUTTON3));
                JPopupMenu menu = (JPopupMenu) MenuSelectionManager.defaultManager().getSelectedPath()[0];
                all(menu, JMenuItem.class).stream().filter(item -> "Run race…".equals(item.getText())).findFirst()
                        .orElseThrow().doClick();
                MenuSelectionManager.defaultManager().clearSelectedPath();
            });
        }

        /** Presses "Run 1 row" in the plan confirmation. */
        void confirmPlan() throws Exception {
            for (int i = 0; i < 500; i++) {
                AtomicBoolean pressed = new AtomicBoolean();
                SwingUtilities.invokeAndWait(() -> {
                    for (Window window : Window.getWindows()) {
                        if (window.isShowing() && window instanceof JDialog d && "Confirm Access Plan".equals(d.getTitle())) {
                            JOptionPane pane = all(d, JOptionPane.class).getFirst();
                            pane.setValue(pane.getOptions()[0]);
                            pressed.set(true);
                        }
                    }
                });
                if (pressed.get()) return;
                Thread.sleep(10);
            }
            throw new AssertionError("no plan confirmation");
        }

        /** Posted, not waited for: a click may open a modal dialog. */
        void click(String text) throws Exception {
            AbstractButton button = button(text);
            SwingUtilities.invokeLater(button::doClick);
            Thread.sleep(50);
        }

        /** Waits for the button: an earlier click may not have renamed it yet. */
        AbstractButton button(String text) throws Exception {
            AtomicReference<AbstractButton> found = new AtomicReference<>();
            for (int i = 0; i < 500 && found.get() == null; i++) {
                SwingUtilities.invokeAndWait(() -> all(frame.getContentPane(), AbstractButton.class).stream()
                        .filter(b -> text.equals(b.getText())).findFirst().ifPresent(found::set));
                if (found.get() == null) Thread.sleep(10);
            }
            if (found.get() == null) throw new AssertionError("no button " + text);
            return found.get();
        }

        boolean enabled(String text) throws Exception {
            AtomicBoolean enabled = new AtomicBoolean();
            AbstractButton button = button(text);
            SwingUtilities.invokeAndWait(() -> enabled.set(button.isEnabled()));
            return enabled.get();
        }

        boolean shows(String text) {
            return all(frame.getContentPane(), JLabel.class).stream().anyMatch(label -> text.equals(label.getText()));
        }

        void awaitIdle() throws Exception {
            for (int i = 0; i < 500 && !enabled("▶ Start plan"); i++) Thread.sleep(10);
            assertTrue(enabled("▶ Start plan"), "idle again");
        }

        void close() throws Exception {
            release.release(1000);
            executor.shutdown();
            SwingUtilities.invokeAndWait(() -> frame.dispose());
        }

        private static <T> List<T> all(Container root, Class<T> type) {
            List<T> out = new ArrayList<>();
            for (Component child : root.getComponents()) {
                if (type.isInstance(child)) out.add(type.cast(child));
                if (child instanceof Container container) out.addAll(all(container, type));
            }
            return out;
        }
    }

    private static AccessUiController controller(
            InMemoryAccessRepository repository,
            HttpClient httpClient,
            ExecutorService executor) {
        TemplateRenderer templateRenderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
        AccessRequestTemplateRenderer requestRenderer = new AccessRequestTemplateRenderer(templateRenderer);
        AccessScopedVariableStoreFactory storeFactory = new AccessScopedVariableStoreFactory();
        StoredRequestHttpRequestAdapter adapter = new FakeRequestAdapter();
        AccessIdGenerator ids = new AccessIdGenerator() {
            private final AtomicInteger counter = new AtomicInteger();

            @Override
            public String newId(String prefix) {
                return prefix + "-" + counter.incrementAndGet();
            }
        };
        RaceRunner raceRunner = new RaceRunner(
                repository,
                new AccessTargetRequestPreparer(
                        requestRenderer,
                        storeFactory,
                        new ManualAuthApplier(templateRenderer),
                        adapter),
                adapter,
                httpClient,
                new BasicResultEvaluator(),
                new RedactionService(),
                ids,
                null,
                null,
                null,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC),
                executor);
        SingleAccessTestRunner single = new SingleAccessTestRunner(requestRenderer, storeFactory, httpClient,
                new BasicResultEvaluator(), new RedactionService(), new ManualAuthApplier(templateRenderer), adapter, ids);
        return new AccessUiController(
                repository,
                ids,
                requestRenderer,
                storeFactory,
                single,
                new AccessPlanRunner(repository, single),
                List::of,
                raceRunner);
    }

    private static InMemoryAccessRepository repository() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProfile(new AuthProfile(
                "auth-1",
                "Owner",
                "user",
                AuthProfile.MANUAL_PROVIDER_ID,
                Map.of(),
                new AuthState(Map.of("accessToken", "token-1"), Map.of(), Map.of(), 0L, 0L),
                true));
        repository.saveDataProfile(new DataProfile("data-1", "Owner data", "auth-1",
                Map.of("accountId", "acct-1"), true));
        repository.saveTemplate(new AccessRequestTemplate(
                "template-1",
                "Target",
                new StoredRequestTemplate("GET", "https", "example.test", 443,
                        "/accounts/{{data.accountId}}", List.of(), ""),
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId")),
                OperationMetadata.unknown(),
                "flow-1",
                "step-1",
                "hash-1",
                true));
        repository.saveTestCase(testCase());
        return repository;
    }

    private static AccessTestCase testCase() {
        return new AccessTestCase(
                "case-1",
                "Race row",
                "template-1",
                "flow-1",
                "step-1",
                SetupConfig.none(),
                new TargetBinding("auth-1", "data-1", "", ""),
                ExpectedResult.ALLOW,
                "",
                List.of(),
                List.of(),
                true,
                RunStatus.PENDING,
                0L);
    }

    private static final class CountingHttpClient implements HttpClient {
        private int count;

        @Override
        public HttpResponse send(HttpRequest request) {
            count++;
            return response();
        }

        private int count() {
            return count;
        }
    }

    private static HttpResponse response() {
        return (HttpResponse) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(),
                new Class<?>[]{HttpResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> (short) 200;
                    case "reasonPhrase" -> "OK";
                    case "httpVersion" -> "HTTP/1.1";
                    case "headers" -> List.of();
                    case "bodyToString" -> "{}";
                    case "toString" -> "HTTP/1.1 200\n\n{}";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class FakeRequestAdapter extends StoredRequestHttpRequestAdapter {
        @Override
        public HttpRequest toHttpRequest(StoredRequestTemplate request) {
            return (HttpRequest) Proxy.newProxyInstance(
                    HttpRequest.class.getClassLoader(),
                    new Class<?>[]{HttpRequest.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "toString" -> rawRequest(request);
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
