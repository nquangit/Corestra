package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.Test;

import javax.swing.JSplitPane;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class RuleSummaryPanelTest {

    @Test
    void sigV4RuleSummaryShowsItsCompleteConfigText() throws Exception {
        FlowWorkspaceController controller = new FlowWorkspaceController(repository());
        RuleSummaryPanel panel = new RuleSummaryPanel(controller);
        var rule = new dev.nquangit.corestra.flow.rule.InjectRule("sig", "Sign", true,
                dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_AWS_SIGV4, "",
                dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.STATIC, "",
                "accessKey=AKIA\nsecretKey=literal-secret\nregion=eu-west-1\nservice=s3",
                dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE);
        var step = new dev.nquangit.corestra.flow.FlowStep("s", "Step", true, "",
                new dev.nquangit.corestra.flow.StoredRequestTemplate("GET", "https", "h", 443, "/", java.util.List.of(), ""),
                java.util.List.of(), java.util.List.of(rule), java.util.List.of(),
                dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy.FAIL_FLOW);
        var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "Flow", "", true, java.util.List.of(step), null, null, null);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
        });
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        var field = RuleSummaryPanel.class.getDeclaredField("injectModel");
        field.setAccessible(true);
        javax.swing.table.TableModel model = (javax.swing.table.TableModel) field.get(panel);
        assertEquals(1, model.getRowCount());
        assertEquals("accessKey=AKIA\nsecretKey=literal-secret\nregion=eu-west-1\nservice=s3",
                model.getValueAt(0, 3));
    }

    private static FlowRepository repository() {
        Map<String, String> store = new HashMap<>();
        PersistedObject extensionData = (PersistedObject) Proxy.newProxyInstance(
                PersistedObject.class.getClassLoader(),
                new Class<?>[]{PersistedObject.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> store.get((String) args[0]);
                    case "setString" -> {
                        store.put((String) args[0], (String) args[1]);
                        yield null;
                    }
                    case "deleteString" -> {
                        store.remove((String) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                });
        Persistence persistence = (Persistence) Proxy.newProxyInstance(
                Persistence.class.getClassLoader(),
                new Class<?>[]{Persistence.class},
                (proxy, method, args) -> method.getName().equals("extensionData")
                        ? extensionData
                        : defaultValue(method.getReturnType()));
        return new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService());
    }

    @Test
    void keepsExtractAndInjectVisibleSideBySide() {
        Map<String, String> store = new HashMap<>();
        PersistedObject extensionData = (PersistedObject) Proxy.newProxyInstance(
                PersistedObject.class.getClassLoader(),
                new Class<?>[]{PersistedObject.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> store.get((String) args[0]);
                    case "setString" -> {
                        store.put((String) args[0], (String) args[1]);
                        yield null;
                    }
                    case "deleteString" -> {
                        store.remove((String) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                });
        Persistence persistence = (Persistence) Proxy.newProxyInstance(
                Persistence.class.getClassLoader(),
                new Class<?>[]{Persistence.class},
                (proxy, method, args) -> method.getName().equals("extensionData")
                        ? extensionData
                        : defaultValue(method.getReturnType()));
        FlowRepository repository = new FlowRepository(
                persistence, new FlowSerializer(), new PersistenceMigrationService());

        RuleSummaryPanel panel = new RuleSummaryPanel(new FlowWorkspaceController(repository));

        JSplitPane split = findHorizontalSplit(panel);
        assertNotNull(split);
        assertEquals(JSplitPane.HORIZONTAL_SPLIT, split.getOrientation());
    }

    @Test
    void reservesACompactDefaultHeightForStepDetails() {
        assertEquals(592, FlowWorkspacePanel.defaultDetailDividerLocation(800));
        assertEquals(370, FlowWorkspacePanel.defaultDetailDividerLocation(500));
    }

    private static JSplitPane findHorizontalSplit(Component component) {
        if (component instanceof JSplitPane split
                && split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT) {
            return split;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                JSplitPane found = findHorizontalSplit(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0F;
        if (returnType == double.class) return 0D;
        if (returnType == char.class) return '\0';
        return null;
    }
}
