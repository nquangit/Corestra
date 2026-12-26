package dev.nquangit.corestra.ui;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.Preferences;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.persistence.ProjectMetadataRepository;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.ui.access.AccessTestingPanel;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.flowise.FlowisePanel;
import dev.nquangit.corestra.ui.log.LogPanel;
import dev.nquangit.corestra.ui.project.ProjectPanel;
import dev.nquangit.corestra.ui.session.SessionHandlerPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock("MontoyaObjectFactory")
class CorestraRootPanelTest {
    private MontoyaObjectFactory previous;

    @BeforeEach
    void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = mock(MontoyaObjectFactory.class);
    }

    @AfterEach
    void tearDown() {
        ObjectFactoryLocator.FACTORY = previous;
    }

    @Test
    void sixRootTabsAndWatchRetryLogOnTheRail() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MontoyaApi api = mock(MontoyaApi.class);
            Persistence persistence = mock(Persistence.class);
            var flows = new FlowWorkspaceController(new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()));
            AtomicInteger ids = new AtomicInteger();
            var access = new AccessUiController(new InMemoryAccessRepository(), prefix -> prefix + "-" + ids.incrementAndGet(),
                    new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                    new AccessScopedVariableStoreFactory());
            ExtractionService extraction = new ExtractionService();
            var sessions = new SessionManager(new SessionProfileRepository(), List::of,
                    new FlowEngine(extraction, new InjectionService(), mock(HttpClient.class)), extraction, Clock.systemUTC());
            SessionHandlerPanel sessionPanel = new SessionHandlerPanel(sessions, List::of);
            var root = new CorestraRootPanel(new FlowisePanel(flows, api),
                    new ProjectPanel(flows, new ProjectMetadataRepository(persistence), new ProjectSerializer(new FlowSerializer())),
                    new dev.nquangit.corestra.ui.access.AuthenticationPanel(access),
                    sessionPanel, new AccessTestingPanel(access), api);
            root.installManualTesting(new JPanel(), api);
            JPanel watch = new JPanel();
            root.installWatch(watch, api);
            root.installGlobalRetry(new JPanel(), api);
            LogPanel log = new LogPanel(new CorestraLog(), level -> { });
            root.installLog(log, api);

            assertEquals(List.of("Flowise", "Manual Testing", "Authentication", "Access Testing", "Project"),
                    root.tabTitles());
            assertSame(sessionPanel, root.showTab("Session Handler")); // a sub-tab of Authentication
            assertSame(sessionPanel.getParent(), ((java.awt.Container) root.selectedTab()).getComponent(1));
            assertSame(log, root.showTab("Log"));
            assertTrue(root.viewRail().shown("Log"));
            assertSame(watch, root.showTab("Watch"));
            assertTrue(root.viewRail().shown("Watch"));
            assertTrue(root.showTab("Global Retry") != null);
            assertTrue(root.showTab("Nope") == null);

            // A failed save stays visible above every tab until a later one works; one Retry for all of them.
            var retried = new java.util.ArrayList<String>();
            root.showSaveProblem("Flowise flows", "project file busy", () -> retried.add("flows"));
            root.showSaveProblem("Authentication and Access Testing", "disk full", () -> retried.add("access"));
            var message = find(root, dev.nquangit.corestra.ui.component.InlineMessage.class);
            assertTrue(message.message().startsWith("Not saved: Flowise flows (project file busy), Authentication and Access Testing (disk full)."),
                    message.message());
            root.showUpdateNotice("1", "2", "https://example.test");
            find(message, javax.swing.JButton.class).doClick();
            assertEquals(List.of("flows", "access"), retried);
            assertTrue(message.message().startsWith("Saving "), message.message());
            root.showSaveProblem("Flowise flows", null, () -> { });
            assertTrue(find(root, dev.nquangit.corestra.ui.component.InlineMessage.class).message().startsWith(
                    "Not saved: Authentication and Access Testing (disk full)."));
            root.showSaveProblem("Authentication and Access Testing", null, () -> { });
            assertTrue(find(root, dev.nquangit.corestra.ui.component.InlineMessage.class) == null, "gone once saved");
        });
    }

    private static <C> C find(java.awt.Container root, Class<C> type) {
        for (java.awt.Component child : root.getComponents()) {
            // An empty message box is one that has nothing to say (Session Handler keeps such a one).
            if (type.isInstance(child) && !(child instanceof dev.nquangit.corestra.ui.component.InlineMessage box && box.message().isBlank())) return type.cast(child);
            if (child instanceof java.awt.Container container) {
                C found = find(container, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object value(Method m) {
        Class<?> c = m.getReturnType();
        if (c == void.class) return null;
        if (c == boolean.class) return false;
        if (c == int.class) return 0;
        if (c == long.class) return 0L;
        if (c == String.class) return "";
        if (c == Optional.class) return Optional.empty();
        if (c == List.class) return List.of();
        if (c == Set.class) return Set.of();
        if (c.isInterface()) return mock(c);
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T mock(Class<T> c) {
        return (T) Proxy.newProxyInstance(c.getClassLoader(), new Class<?>[] {c}, (p, m, a) -> switch (m.getName()) {
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "getString" -> c == PersistedObject.class || c == Preferences.class ? null : value(m);
            default -> value(m);
        });
    }
}
