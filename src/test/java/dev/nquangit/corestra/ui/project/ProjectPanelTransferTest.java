package dev.nquangit.corestra.ui.project;

import burp.api.montoya.persistence.Persistence;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.persistence.ProjectDataMaintenanceService;
import dev.nquangit.corestra.persistence.ProjectMetadataRepository;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Import and export read, compute and write off the EDT, one at a time, and always say how they ended. */
class ProjectPanelTransferTest {
    @TempDir Path folder;
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
    private FlowWorkspaceController flows;
    private ProjectPanel panel;
    private volatile String running;

    @BeforeEach
    void setUp() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Persistence persistence = empty(Persistence.class);
        SwingUtilities.invokeAndWait(() -> {
            flows = new FlowWorkspaceController(new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()));
            flows.replaceAll(List.of(flow("local", "Local")));
            panel = new ProjectPanel(flows, new ProjectMetadataRepository(persistence), serializer, new ProjectSettingsRepository(),
                    new InMemoryAccessRepository(), new SessionProfileRepository(), () -> { }, new ProjectDataMaintenanceService(), () -> { });
            panel.configureManualWorkspace(new FlowWorkspaceController(new FlowRepository(persistence, new FlowSerializer(),
                    new PersistenceMigrationService(), "manual")), () -> {
                if (running != null) throw new IllegalStateException(running);
            }, unchanged -> { });
        });
    }

    @AfterEach
    void close() throws Exception {
        if (panel != null) SwingUtilities.invokeAndWait(panel::close);
    }

    @Test
    void anImportIsPreviewedThenWritten() throws Exception {
        Path file = Files.writeString(folder.resolve("shop.json"), serializer.serializeFlows(List.of(flow("new", "From file"))));

        SwingUtilities.invokeAndWait(() -> panel.importFrom("Import Project", file.toFile()));
        assertFalse(enabled("Export Project"), "one transfer at a time");
        JDialog preview = dialog();
        assertEquals("Import Project", preview.getTitle());
        SwingUtilities.invokeLater(() -> find(preview, "Import").doClick());

        await(() -> flows.flows().size() == 2);
        await(() -> enabled("Export Project"));
    }

    @Test
    void aRunStartedWhileThePreviewWasOpenStopsTheImportBeforeAnythingIsWritten() throws Exception {
        Path file = Files.writeString(folder.resolve("shop.json"), serializer.serializeFlows(List.of(flow("new", "From file"))));
        SwingUtilities.invokeAndWait(() -> panel.importFrom("Import Project", file.toFile()));
        JDialog preview = dialog();
        running = "Stop the active Access Testing plan before importing project data";
        SwingUtilities.invokeLater(() -> find(preview, "Import").doClick());

        assertTrue(closeError().contains(running));
        assertEquals(List.of("local"), flows.flows().stream().map(FlowDefinition::id).toList());
    }

    @Test
    void anUnreadableFileSaysWhyAndTheButtonsWorkAgain() throws Exception {
        Path file = Files.writeString(folder.resolve("shop.json"), "{\"schemaVersion\":99}");
        SwingUtilities.invokeAndWait(() -> panel.importFrom("Import Project", file.toFile()));

        assertEquals("Nothing was imported from shop.json. Unsupported schema version: 99", closeError());
        await(() -> enabled("Import Project"));
    }

    @Test
    void anExportIsBuiltOffTheEdtAndAFailedOneSaysWhy() throws Exception {
        CountDownLatch building = new CountDownLatch(1), release = new CountDownLatch(1);
        Path file = folder.resolve("out.json");
        SwingUtilities.invokeAndWait(() -> panel.exportTo(file.toFile(), () -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            building.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return "content";
        }, "Exported."));
        assertTrue(building.await(10, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> assertFalse(find(panel, "Import Project").isEnabled())); // the EDT answers
        release.countDown();
        JDialog done = dialog();
        assertEquals("content", Files.readString(file));
        SwingUtilities.invokeAndWait(done::dispose);

        SwingUtilities.invokeAndWait(() -> panel.exportTo(folder.resolve("gone").resolve("out.json").toFile(), () -> "content", "Exported."));
        assertTrue(closeError().startsWith("Export failed: NoSuchFileException: "));
    }

    @Test
    void anInvalidProxyPortKeepsItsTextAndSaysWhyWhileTheRestIsSaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.proxyPortField.setText("80800");
            panel.proxyHostField.setText("10.0.0.5");
            panel.proxyPortField.postActionEvent();
            assertEquals("80800", panel.proxyPortField.getText());
            assertTrue(panel.proxyProblem.isVisible());
            assertEquals("Port must be a whole number from 1 to 65535. Requests still use 8080.", panel.proxyProblem.getText());
            assertEquals("10.0.0.5", panel.proxyHostField.getText());
            panel.proxyPortField.setText("8081");
            panel.proxyPortField.postActionEvent();
            assertFalse(panel.proxyProblem.isVisible());
        });
    }

    private boolean enabled(String button) throws Exception {
        boolean[] enabled = {false};
        SwingUtilities.invokeAndWait(() -> enabled[0] = find(panel, button).isEnabled());
        return enabled[0];
    }

    private static FlowDefinition flow(String id, String name) {
        return new FlowDefinition(id, name, "", true, List.of(), null, null, null);
    }

    private interface Condition { boolean met() throws Exception; }

    private static void await(Condition condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.met()) {
            assertTrue(System.nanoTime() < deadline, "timed out");
            Thread.sleep(20);
        }
    }

    private static JDialog dialog() throws Exception {
        JDialog[] found = {null};
        await(() -> {
            for (Window window : Window.getWindows()) if (window instanceof JDialog dialog && dialog.isShowing()) found[0] = dialog;
            return found[0] != null;
        });
        return found[0];
    }

    /** Closes the error shown (after the form before it went away) and returns its text. */
    private static String closeError() throws Exception {
        await(() -> "Error".equals(dialog().getTitle()));
        JDialog error = dialog();
        String[] text = {""};
        SwingUtilities.invokeAndWait(() -> {
            text[0] = text(error);
            error.dispose();
        });
        return text[0];
    }

    private static String text(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTextComponent text) return text.getText();
            if (child instanceof javax.swing.JLabel label && label.getText() != null && !label.getText().isBlank()) return label.getText();
            if (child instanceof Container container && !text(container).isEmpty()) return text(container);
        }
        return "";
    }

    private static JButton find(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button && text.equals(button.getText())) return button;
            if (child instanceof Container container && find(container, text) instanceof JButton found) return found;
        }
        return null;
    }

    /** Nothing stored; writes are ignored. */
    private static <T> T empty(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            Class<?> result = method.getReturnType();
            return result.isInterface() && result.getName().startsWith("burp.") ? empty(result) : null;
        }));
    }

    @Test
    void aTokenStoredWhileTheImportWritesIsKept() throws Exception {
        var f = ProjectPanel.class.getDeclaredField("sessionRepository");
        f.setAccessible(true);
        SessionProfileRepository sessions = (SessionProfileRepository) f.get(panel);
        sessions.saveProfile(session("alice"));
        sessions.updateState("alice", s -> s.withExtractedValues(java.util.Map.of("token", "old"), 1L));
        var other = new dev.nquangit.corestra.persistence.ProjectDocument(1, dev.nquangit.corestra.persistence.ProjectMetadata.createNew(),
                dev.nquangit.corestra.persistence.ProjectSettings.defaults(), List.of(flow("new", "From file")),
                dev.nquangit.corestra.access.workspace.AccessWorkspace.empty(), List.of(), null, java.util.Map.of(), List.of(session("bob")));
        Path file = Files.writeString(folder.resolve("shop.json"), serializer.serializeProject(other));
        SwingUtilities.invokeAndWait(() -> panel.importFrom("Import Project", file.toFile()));
        JDialog preview = dialog();
        boolean[] once = {false};
        flows.addFlowChangeListener(() -> { // flow views rebuild; meanwhile a proxy response brings a new token
            if (once[0]) return;
            once[0] = true;
            Thread proxy = new Thread(() -> sessions.updateState("alice", s -> s.withExtractedValues(java.util.Map.of("token", "newest"), 2L)));
            proxy.start();
            try { proxy.join(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        });
        SwingUtilities.invokeLater(() -> find(preview, "Import").doClick());
        await(() -> flows.flows().size() == 2 && enabled("Export Project"));
        assertEquals("newest", sessions.profile("alice").orElseThrow().state().values().get("token"));
    }

    private static dev.nquangit.corestra.session.SessionProfile session(String id) {
        return new dev.nquangit.corestra.session.SessionProfile(id, id, true, false,
                dev.nquangit.corestra.session.SessionScope.burpTargetScope(), dev.nquangit.corestra.session.SessionAuthConfig.defaults(),
                dev.nquangit.corestra.session.SessionSchedulerConfig.disabled(), dev.nquangit.corestra.session.SessionState.empty(),
                List.of(), List.of());
    }
}
