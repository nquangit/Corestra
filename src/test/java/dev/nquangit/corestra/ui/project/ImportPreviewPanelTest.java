package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.ProjectDocument;
import dev.nquangit.corestra.persistence.ProjectImportService;
import dev.nquangit.corestra.persistence.ProjectImportService.Mode;
import dev.nquangit.corestra.persistence.ProjectMetadata;
import dev.nquangit.corestra.persistence.ProjectSection;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImportPreviewPanelTest {
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
    private final ProjectImportService service = new ProjectImportService(serializer);
    private final ProjectSerializer.ParsedProject parsed = serializer.readProject(serializer.serializeFlows(
            List.of(new FlowDefinition("f1", "Login", "", true, List.of(), null, null, null))));
    private final ProjectDocument local = new ProjectDocument(1, ProjectMetadata.createNew(), List.of());

    @Test
    void sectionsInTheFileMergeByDefaultAndTheOthersAreKept() {
        ImportPreviewPanel panel = new ImportPreviewPanel("flows.json", parsed, modes -> service.plan(parsed, local, modes),
                service.plan(parsed, local, Map.of()), null);

        assertEquals(Mode.MERGE, panel.modes().get(ProjectSection.FLOWS));
        assertEquals(Mode.KEEP, panel.modes().get(ProjectSection.ACCESS));
        assertEquals(1, panel.plan().merged().flows().size());
        assertTrue(texts(panel).contains("1 new"), texts(panel));
    }

    @Test
    void aNewChoiceIsComputedOffTheEdtAndTheOlderAnswerIsDropped() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        List<Mode> computed = Collections.synchronizedList(new ArrayList<>());
        ImportPreviewPanel[] panel = {null};
        SwingUtilities.invokeAndWait(() -> panel[0] = new ImportPreviewPanel("flows.json", parsed, modes -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            computed.add(modes.get(ProjectSection.FLOWS));
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                throw new IllegalStateException(stopped);
            }
            return service.plan(parsed, local, modes);
        }, service.plan(parsed, local, Map.of()), null));

        SwingUtilities.invokeAndWait(() -> flowsChoice(panel[0]).setSelectedItem(Mode.REPLACE));
        assertTrue(started.await(10, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            assertNull(panel[0].plan(), "the plan shown before is not the one for this choice");
            assertTrue(texts(panel[0]).contains("Updating…"), texts(panel[0]));
            flowsChoice(panel[0]).setSelectedItem(Mode.KEEP);
        });
        release.countDown();

        await(() -> panel[0].plan() != null);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(Mode.KEEP, panel[0].plan().modes().get(ProjectSection.FLOWS));
            assertEquals(List.of(Mode.REPLACE, Mode.KEEP), computed);
        });
    }

    @Test
    void aPlanThatCannotBeComputedSaysWhy() throws Exception {
        ImportPreviewPanel[] panel = {null};
        SwingUtilities.invokeAndWait(() -> panel[0] = new ImportPreviewPanel("flows.json", parsed, modes -> {
            throw new IllegalStateException("The merged project could not be read");
        }, null, null));

        await(() -> texts(panel[0]).contains("This import cannot be applied: The merged project could not be read"));
        SwingUtilities.invokeAndWait(() -> {
            assertNull(panel[0].plan());
            assertFalse(texts(panel[0]).contains("Updating…"));
        });
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean[] met = {false};
        while (!met[0] && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            Thread.sleep(10);
        }
        assertTrue(met[0]);
    }

    private static JComboBox<?> flowsChoice(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JComboBox<?> combo && combo.isEnabled()) return combo; // the file holds only flows
            if (child instanceof Container container && flowsChoice(container) instanceof JComboBox<?> found) return found;
        }
        return null;
    }

    private static String texts(Container root) {
        StringBuilder out = new StringBuilder();
        for (Component child : root.getComponents()) {
            if (child instanceof JTextComponent text) out.append(text.getText()).append('\n');
            else if (child instanceof Container container) out.append(texts(container));
        }
        return out.toString();
    }
}
