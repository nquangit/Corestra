package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.RuleClipboard;
import dev.nquangit.corestra.flow.rule.RuleType;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.component.MenuGroup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock("MontoyaObjectFactory")
class RuleTransferTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;

    private static final ExtractRule CODE = new ExtractRule("e1", "code", true, ExtractRule.SourceSide.RESPONSE,
            ExtractRule.ExtractorType.STATUS_CODE, null, "status", List.of(), null, null, RuleType.EXTRACT);
    private static final InjectRule KEY = new InjectRule("i1", "api key", true, InjectRule.Target.REQUEST_HEADER, "X-Key",
            InjectRule.ValueSourceType.STATIC, null, "s3cret", InjectRule.WriteStrategy.OVERWRITE, List.of(), RuleType.INJECT);

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        FlowStep first = base.steps().getFirst().withExtractRules(List.of(CODE)).withInjectRules(List.of(KEY));
        FlowStep second = StepListPanel.copyOf(base.steps().getFirst(), "step-2").withName("Second");
        controller.addFlow(new FlowDefinition(base.id(), base.name(), base.description(), base.enabled(), List.of(first, second),
                base.rules(), base.aggregation(), base.triggerConfig()));
        controller.setActiveFlow(controller.flows().getFirst());
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    private FlowStep step(int index) {
        return controller.activeFlow().steps().get(index);
    }

    @Test void extractTablePastesOnlyExtractRulesAndReportsTheRest() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(step(1));
            RuleSummaryPanel panel = new RuleSummaryPanel(controller);
            List<String> problems = new ArrayList<>();
            panel.transfer.problems = (parent, message) -> problems.add(message);
            panel.transfer.clipboardReader = () -> RuleClipboard.write(List.of(CODE), List.of(KEY));

            panel.pasteRules(true);

            assertEquals(List.of("code"), step(1).extractRules().stream().map(ExtractRule::name).toList());
            assertTrue(step(1).injectRules().isEmpty());
            assertTrue(problems.getFirst().contains("1 inject rule(s) ignored"), problems.toString());
            assertEquals("Pasted 1 rule", panel.transfer.lastFeedback);
        });
    }

    @Test void malformedClipboardAddsNothingAndExplains() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(step(1));
            RuleSummaryPanel panel = new RuleSummaryPanel(controller);
            List<String> problems = new ArrayList<>();
            panel.transfer.problems = (parent, message) -> problems.add(message);
            panel.transfer.clipboardReader = () -> "{“corestra”: 1}";

            panel.pasteRules(false);

            assertTrue(step(1).injectRules().isEmpty());
            assertTrue(problems.getFirst().contains("line 1"), problems.toString());
        });
    }

    @Test void copyingSecretsAsksFirst() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(step(0));
            RuleSummaryPanel panel = new RuleSummaryPanel(controller);
            List<String> clipboard = new ArrayList<>();
            List<Component> asked = new ArrayList<>();
            panel.transfer.clipboardWriter = clipboard::add;
            panel.transfer.confirmSecrets = parent -> asked.add(parent) && false;
            panel.selectRows(false, 0, 0);

            panel.copySelectedRules(false);
            assertEquals(1, asked.size());
            assertTrue(clipboard.isEmpty(), "declined: nothing copied");

            panel.transfer.confirmSecrets = parent -> true;
            panel.copySelectedRules(false);
            assertTrue(clipboard.getFirst().contains("\"staticValue\" : \"s3cret\""), "raw value copied after consent");

            panel.selectRows(true, 0, 0);
            panel.transfer.confirmSecrets = parent -> { throw new AssertionError("extract rules carry no secrets"); };
            panel.copySelectedRules(true);
            assertEquals(2, clipboard.size());
        });
    }

    @Test void stepMenuIsGroupedAndPasteAddsBothKinds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel panel = new StepListPanel(controller);
            try {
                Method menuFor = StepListPanel.class.getDeclaredMethod("rowMenu", FlowStep.class);
                menuFor.setAccessible(true);
                JPopupMenu menu = (JPopupMenu) menuFor.invoke(panel, step(0));
                JMenuItem copy = item(menu, "Copy all rules of step");
                assertEquals(MenuGroup.CLIPBOARD, MenuGroup.of(copy));
                assertEquals(dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES), copy.getAccelerator());
                JMenuItem last = (JMenuItem) menu.getComponent(menu.getComponentCount() - 1);
                assertEquals("Delete", last.getText());
                assertEquals(MenuGroup.DELETE, MenuGroup.of(last));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            assertEquals("corestra.steps.pasteRules",
                    panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES)));
            assertEquals(null, panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES)));

            List<String> clipboard = new ArrayList<>();
            panel.transfer.clipboardWriter = clipboard::add;
            panel.transfer.confirmSecrets = parent -> true;
            panel.copyStepRules(step(0));
            panel.transfer.clipboardReader = clipboard::getFirst;
            panel.pasteStepRules(step(1).id());

            assertEquals(1, step(1).extractRules().size());
            assertEquals(1, step(1).injectRules().size());
            assertEquals(true, step(1).injectRules().getFirst().enabled());
        });
    }

    @Test void copyDialogPreviewNamesSkippedStepsAndHonorsTheChecklist() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition flow = controller.activeFlow();
            FlowStep target = step(1).withInjectRules(List.of(KEY.copyAs("other", "existing", true)));
            FlowDefinition withConflict = new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                    List.of(step(0), target), flow.rules(), flow.aggregation(), flow.triggerConfig());
            RuleTransfer.CopyForm form = new RuleTransfer.CopyForm(withConflict, List.of(target), List.of(CODE), List.of(KEY));

            assertEquals("Preview: Adds to 1 step, skips 1 on 1 step (Second).", form.preview.getText());
            form.policies.get(dev.nquangit.corestra.flow.rule.RuleCopy.Conflict.REPLACE).doClick();
            assertEquals("Preview: Adds to 1 step, replaces 1.", form.preview.getText());
            form.all.doClick();
            assertTrue(form.targets().isEmpty());
            assertEquals("Preview: Adds nothing.", form.preview.getText());
        });
    }

    private static JMenuItem item(JPopupMenu menu, String label) {
        for (Component component : menu.getComponents())
            if (component instanceof JMenuItem item && label.equals(item.getText())) return item;
        throw new AssertionError("missing " + label);
    }
}
