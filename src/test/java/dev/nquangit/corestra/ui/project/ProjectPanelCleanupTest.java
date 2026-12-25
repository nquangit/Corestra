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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Danger Zone: the session cleanup waits for running logins, so it must not hold the EDT. */
class ProjectPanelCleanupTest {
    private final List<String> steps = Collections.synchronizedList(new ArrayList<>());
    private FlowWorkspaceController flows;
    private ProjectPanel panel;

    @BeforeEach
    void setUp() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Persistence persistence = empty(Persistence.class);
        SwingUtilities.invokeAndWait(() -> {
            flows = new FlowWorkspaceController(new FlowRepository(persistence, new FlowSerializer(),
                    new PersistenceMigrationService()));
            flows.replaceAll(List.of(new FlowDefinition("f1", "Login", "", true, List.of(), null, null, null)));
            panel = new ProjectPanel(flows, new ProjectMetadataRepository(persistence), new ProjectSerializer(new FlowSerializer()),
                    new ProjectSettingsRepository(), new InMemoryAccessRepository(), new SessionProfileRepository(),
                    () -> steps.add("refresh"), new ProjectDataMaintenanceService(), () -> step("check"));
        });
    }

    @Test
    void sessionsAreClearedOffTheEdtAndTheRestFollowsOnIt() throws Exception {
        CountDownLatch login = new CountDownLatch(1);
        panel.configureCleanup(() -> {
            step("sessions");
            await(login);
        }, () -> step("manual"));

        SwingUtilities.invokeAndWait(panel::cleanProjectData);
        SwingUtilities.invokeAndWait(() -> { // the EDT answers while the cleanup waits for a login
            assertFalse(button("Clean Burp Project Data").isEnabled(), "no second run");
            assertEquals(1, flows.flows().size());
        });
        login.countDown();

        assertEquals("Project Data Cleaned", closeDialog());
        assertEquals(List.of("check EDT", "sessions", "check EDT", "manual EDT", "refresh"), steps);
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(flows.flows().isEmpty());
            assertTrue(button("Clean Burp Project Data").isEnabled());
        });
    }

    @Test
    void aLoginThatDoesNotFinishIsReportedAndNothingElseIsDeleted() throws Exception {
        panel.configureCleanup(() -> {
            throw new IllegalStateException("A login is running for Session profile 'Owner'");
        }, () -> step("manual"));

        SwingUtilities.invokeAndWait(panel::cleanProjectData);

        assertEquals("Error", closeDialog());
        assertEquals(List.of("check EDT"), steps);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1, flows.flows().size());
            assertTrue(button("Clean Burp Project Data").isEnabled());
        });
    }

    /** Nothing stored; writes are ignored. */
    private static <T> T empty(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            Class<?> result = method.getReturnType();
            return result.isInterface() && result.getName().startsWith("burp.") ? empty(result) : null;
        }));
    }

    private void step(String name) {
        steps.add(name + (SwingUtilities.isEventDispatchThread() ? " EDT" : ""));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits for the closing message, closes it and returns its title. */
    private static String closeDialog() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing()) {
                    SwingUtilities.invokeAndWait(dialog::dispose);
                    return dialog.getTitle();
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no message shown");
    }

    private JButton button(String text) {
        return find(panel, text);
    }

    private static JButton find(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button && text.equals(button.getText())) return button;
            if (child instanceof Container container) {
                JButton found = find(container, text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
