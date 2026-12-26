package dev.nquangit.corestra.ui.flowise;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.AbstractButton;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** The suggestion rows are painted ticks: closing the dialog must still ask before it drops them. */
@ResourceLock("CorestraPromptDialogs")
class SuggestionTicksTest {
    @Test
    void closingAfterATickAsksFirst() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        CompletableFuture<Void> closed = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            new RuleSummaryPanel(new FlowWorkspaceController(RuleSummaryPanelTest.repository())).showSuggestions("f", "s",
                    List.of(new RuleSummaryPanel.SuggestionEntry("csrf from step 1", "why", false, null, null)));
            closed.complete(null);
        });
        JList<?> list = await(() -> all().filter(JList.class::isInstance).map(c -> (JList<?>) c)
                .filter(l -> l.isShowing() && l.getHeight() > 0).findFirst().orElse(null));
        SwingUtilities.invokeAndWait(() -> {
            Rectangle cell = list.getCellBounds(0, 0);
            list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0, 0, cell.x + 5, cell.y + 5, 1, false, MouseEvent.BUTTON1));
        });
        SwingUtilities.invokeLater(() -> {
            Window form = SwingUtilities.getWindowAncestor(list);
            form.dispatchEvent(new WindowEvent(form, WindowEvent.WINDOW_CLOSING));
        });
        AbstractButton discard = await(() -> all().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
                .filter(b -> b.isShowing() && "Discard".equals(b.getText())).findFirst().orElse(null));
        SwingUtilities.invokeLater(discard::doClick);
        closed.get(5, TimeUnit.SECONDS);
    }

    private static <T> T await(Supplier<T> look) throws Exception {
        for (int i = 0; i < 500; i++) {
            CompletableFuture<T> seen = new CompletableFuture<>();
            SwingUtilities.invokeAndWait(() -> seen.complete(look.get()));
            if (seen.get() != null) return seen.get();
            Thread.sleep(10);
        }
        throw new AssertionError("not shown");
    }

    private static Stream<Component> all() {
        return Stream.of(Window.getWindows()).filter(w -> w instanceof JDialog && w.isShowing()).flatMap(SuggestionTicksTest::tree);
    }

    private static Stream<Component> tree(Component root) {
        return Stream.concat(Stream.of(root), root instanceof Container c ? Stream.of(c.getComponents()).flatMap(SuggestionTicksTest::tree) : Stream.empty());
    }
}
