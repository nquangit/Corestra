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

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.header;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleSummaryPanelTest {

    @Test
    void sigV4RowReadsAsOneLineAndItsTooltipKeepsTheCompleteConfig() throws Exception {
        FlowWorkspaceController controller = new FlowWorkspaceController(repository());
        RuleSummaryPanel panel = new RuleSummaryPanel(controller);
        var rule = new dev.nquangit.corestra.flow.rule.InjectRule("sig", "Sign", true,
                dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_AWS_SIGV4, "",
                dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.STATIC, "",
                "accessKey=AKIA\nsecretKey=literal-secret\nregion=eu-west-1\nservice=s3",
                dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE);
        var step = step(java.util.List.of(), java.util.List.of(rule));
        var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "Flow", "", true, java.util.List.of(step), null, null, null);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
            assertEquals("AWS SigV4 · s3 eu-west-1", panel.rowAt(false, 0).text());
            assertEquals("Inject · 1", panel.headerTitle(false));
            assertTrue(RuleRowText.tooltip(rule).contains("accessKey=AKIA\nsecretKey=literal-secret\nregion=eu-west-1\nservice=s3"));
        });
    }

    @Test
    void checkBoxToggleSavesTheRuleAndKeepsTheSelection() throws Exception {
        FlowWorkspaceController controller = new FlowWorkspaceController(repository());
        RuleSummaryPanel panel = new RuleSummaryPanel(controller);
        var first = RuleRowTextTest.extract("Token", dev.nquangit.corestra.flow.rule.ExtractRule.SourceSide.RESPONSE,
                dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.JSON_PATH, "$.token", "token", java.util.List.of(), null, null);
        var second = RuleRowTextTest.extract("Sid", dev.nquangit.corestra.flow.rule.ExtractRule.SourceSide.RESPONSE,
                dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.HEADER, "Set-Cookie", "sid", java.util.List.of(), null, null);
        var step = step(java.util.List.of(first, second), java.util.List.of());
        var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "Flow", "", true, java.util.List.of(step), null, null, null);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
        });
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            assertEquals("Extract · 2", panel.headerTitle(true));
            assertEquals("sid ← header Set-Cookie", panel.rowAt(true, 1).text());
            panel.selectRows(true, 1, 1);
            panel.toggleSelected(true);
            assertFalse(controller.selectedStep().extractRules().get(1).enabled());
            assertTrue(controller.selectedStep().extractRules().get(0).enabled());
            assertFalse(panel.rowAt(true, 1).enabled(), "the row shows the saved state");

            panel.toggle(true, new int[]{1});
            assertTrue(controller.selectedStep().extractRules().get(1).enabled());
        });
    }

    @Test
    void flowSettingsRulesAreListedUnderASubHeaderAndOverriddenOnesAreMarked() throws Exception {
        FlowWorkspaceController controller = new FlowWorkspaceController(repository());
        RuleSummaryPanel panel = new RuleSummaryPanel(controller);
        var shared = header("ua", "User-Agent", "A");
        var otherShared = header("lang", "Accept-Language", "en");
        var own = header("own", "User-Agent", "B");
        var step = step(java.util.List.of(), java.util.List.of(own));
        var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "Flow", "", true, java.util.List.of(step),
                new dev.nquangit.corestra.flow.FlowRuleSet(java.util.List.of(), java.util.List.of(shared, otherShared)), null, null);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
            assertEquals(4, panel.rowCount(false));
            assertTrue(panel.rowAt(false, 1).header());
            assertEquals("overridden", panel.rowAt(false, 2).pill());
            assertTrue(panel.rowAt(false, 2).overridden());
            assertEquals("flow", panel.rowAt(false, 3).pill());
            assertEquals("Inject · 1", panel.headerTitle(false), "the count is the step's own rules");
            assertEquals(0, panel.rowCount(true));
        });
    }

    @Test
    void runHintsShowTheLastExtractedValueNoMatchAndMissingVariables() throws Exception {
        FlowWorkspaceController controller = new FlowWorkspaceController(repository());
        RuleSummaryPanel panel = new RuleSummaryPanel(controller);
        panel.showRunHints(true);
        var token = RuleRowTextTest.extract("Token", dev.nquangit.corestra.flow.rule.ExtractRule.SourceSide.RESPONSE,
                dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.JSON_PATH, "$.token", "token", java.util.List.of(), null, null);
        var code = RuleRowTextTest.extract("Code", dev.nquangit.corestra.flow.rule.ExtractRule.SourceSide.RESPONSE,
                dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.HEADER, "Location", "code", java.util.List.of(), null, null);
        var inject = new dev.nquangit.corestra.flow.rule.InjectRule("i", "Auth", true,
                dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_HEADER, "Authorization",
                dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.TEMPLATE, "", "Bearer {{session}} {{auth.token}}",
                dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE);
        var step = step(java.util.List.of(token, code), java.util.List.of(inject));
        var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "Flow", "", true, java.util.List.of(step), null, null, null);
        var record = new dev.nquangit.corestra.flow.execution.StepExecutionRecord("s", "", "", 200, true, "", 1, 2,
                Map.of("token", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig"));
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
            assertEquals("missing session", panel.rowAt(false, 0).pill(), "auth.* comes from the Run Context");
            assertEquals(null, panel.rowAt(true, 0).pill(), "no run yet");
            controller.setLastExecutionResult(dev.nquangit.corestra.flow.execution.ExecutionResult.success("f", "Flow", java.util.List.of(record)));
            assertEquals("eyJhbGciOiJIUzI1NiJ9.ey…", panel.rowAt(true, 0).pill());
            assertEquals("no match", panel.rowAt(true, 1).pill());
        });
    }

    @Test
    void aThemeChangeWhileSmallAndHiddenKeepsInjectAndExtractEven() throws Exception {
        RuleSummaryPanel panel = new RuleSummaryPanel(new FlowWorkspaceController(repository()));
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            JSplitPane split = panel.splitPane;
            split.setOrientation(JSplitPane.VERTICAL_SPLIT);
            split.setSize(450, 400);
            split.doLayout();
            split.setDividerLocation(0.5);
            split.doLayout();
            split.paint(new java.awt.image.BufferedImage(450, 400, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics());
            for (int height : new int[]{400, 60}) { split.setSize(450, height); split.doLayout(); }
            javax.swing.SwingUtilities.updateComponentTreeUI(split); // not painted: its root tab is hidden
            for (int height : new int[]{60, 400}) { split.setSize(450, height); split.doLayout(); }
            assertEquals(split.getBottomComponent().getHeight(), split.getTopComponent().getHeight(), 4);
        });
    }

    @Test
    void stacksInjectOverExtractWhenNarrow() throws Exception {
        RuleSummaryPanel panel = new RuleSummaryPanel(new FlowWorkspaceController(repository()));
        javax.swing.SwingUtilities.invokeAndWait(() -> panel.splitPane.setSize(450, 400));
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            assertEquals(JSplitPane.VERTICAL_SPLIT, panel.splitPane.getOrientation());
            assertTrue(((Container) panel.splitPane.getTopComponent()).getComponent(0) instanceof dev.nquangit.corestra.ui.component.TableHeaderBar bar
                    && bar.getTitle().startsWith("Inject"), "inject on top");
            panel.splitPane.setSize(900, 400);
        });
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        javax.swing.SwingUtilities.invokeAndWait(() -> assertEquals(JSplitPane.HORIZONTAL_SPLIT, panel.splitPane.getOrientation()));
    }

    static dev.nquangit.corestra.flow.FlowStep step(java.util.List<dev.nquangit.corestra.flow.rule.ExtractRule> extract,
                                                            java.util.List<dev.nquangit.corestra.flow.rule.InjectRule> inject) {
        return new dev.nquangit.corestra.flow.FlowStep("s", "Step", true, "",
                new dev.nquangit.corestra.flow.StoredRequestTemplate("GET", "https", "h", 443, "/", java.util.List.of(), ""),
                extract, inject, java.util.List.of(), dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    static FlowRepository repository() {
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
    void leftColumnGivesTheStepsAbout45PercentOfItsHeight() {
        assertEquals(360, FlowWorkspacePanel.defaultDetailDividerLocation(800));
        assertEquals(225, FlowWorkspacePanel.defaultDetailDividerLocation(500));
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
