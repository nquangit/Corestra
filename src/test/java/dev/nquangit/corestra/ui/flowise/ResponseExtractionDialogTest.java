package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class ResponseExtractionDialogTest {
    @Test void selectedRowsBecomeRulesAndCancelLeavesConfigurationUntouched() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var response = new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of("Set-Cookie: token=abc; HttpOnly", "Content-Type: application/json"), "{\"id\":7}");
        AtomicReference<List<ExtractRule>> saved = new AtomicReference<>();
        JDialog[] active = new JDialog[1];
        try {
            SwingUtilities.invokeLater(() -> ResponseExtractionDialog.open(new JPanel(), () -> {
                assertFalse(SwingUtilities.isEventDispatchThread()); return response;
            }, List.of(), saved::set));
            await(() -> {
                active[0] = dialog(); return active[0] != null && find(active[0], JTable.class).getRowCount() > 0;
            });
            SwingUtilities.invokeAndWait(() -> {
                JTable table = find(active[0], JTable.class); var model = table.getModel();
                int cookie = -1;
                for (int row = 0; row < model.getRowCount(); row++) if (dev.nquangit.corestra.ui.component.EnumLabels.label(dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.COOKIE).equals(model.getValueAt(row, 1))) cookie = row;
                assertTrue(cookie >= 0); assertEquals("abc", model.getValueAt(cookie, 3));
                assertNull(saved.get());
                model.setValueAt(true, cookie, 0); model.setValueAt("cookieToken", cookie, 4);
                button(active[0], "Apply selected").doClick();
            });
            assertEquals(1, saved.get().size()); var rule = saved.get().getFirst();
            assertEquals("cookieToken", rule.targetVariableName()); assertEquals(ExtractRule.SourceSide.RESPONSE, rule.sourceSide());
            assertEquals("abc", new ExtractionService().extract(rule, null, response).value());
            saved.set(null);
            SwingUtilities.invokeLater(() -> ResponseExtractionDialog.open(new JPanel(), response, List.of(rule), saved::set));
            await(() -> { active[0] = dialog(); return active[0] != null; });
            SwingUtilities.invokeAndWait(() -> button(active[0], "Cancel").doClick());
            assertNull(saved.get());
        } finally { SwingUtilities.invokeAndWait(() -> { JDialog dialog = dialog(); if (dialog != null) dialog.dispose(); }); }
    }

    @Test void closingAsksOnceSomethingWasPickedAndSaysWhatIsMissing() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var response = new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of("Content-Type: application/json"), "{\"id\":7}");
        JDialog[] active = new JDialog[1];
        try {
            SwingUtilities.invokeLater(() -> ResponseExtractionDialog.open(new JPanel(), response, List.of(), rules -> { }));
            await(() -> { active[0] = dialog(); return active[0] != null && find(active[0], JTable.class).getRowCount() > 0; });
            SwingUtilities.invokeAndWait(() -> {
                button(active[0], "Apply selected").doClick(); // nothing ticked: said in the dialog, which stays
                assertTrue(active[0].isShowing());
                find(active[0], JTable.class).setValueAt(true, 0, 0);
            });
            for (String answer : List.of("Keep editing", "Discard")) {
                SwingUtilities.invokeLater(() -> active[0].dispatchEvent(new java.awt.event.WindowEvent(active[0], java.awt.event.WindowEvent.WINDOW_CLOSING)));
                await(() -> question(active[0]) != null);
                SwingUtilities.invokeAndWait(() -> button(question(active[0]), answer).doClick());
                await(() -> question(active[0]) == null);
                boolean[] open = {false};
                SwingUtilities.invokeAndWait(() -> open[0] = active[0].isShowing());
                assertEquals(answer.equals("Keep editing"), open[0], answer);
            }
        } finally { SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) if (w instanceof JDialog) w.dispose(); }); }
    }

    @Test void selectAllTicksOnlyTheFieldsTheFilterShows() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        StringBuilder body = new StringBuilder("{\"id\":7");
        for (int i = 0; i < 20; i++) body.append(",\"field").append(i).append("\":\"v").append(i).append('"');
        var response = new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of("Content-Type: application/json"), body.append('}').toString());
        AtomicReference<List<ExtractRule>> saved = new AtomicReference<>();
        JDialog[] active = new JDialog[1];
        try {
            SwingUtilities.invokeLater(() -> ResponseExtractionDialog.open(new JPanel(), response, List.of(), saved::set));
            await(() -> { active[0] = dialog(); return active[0] != null && find(active[0], JTable.class).getRowCount() > 0; });
            SwingUtilities.invokeAndWait(() -> {
                var filter = find(active[0], dev.nquangit.corestra.ui.component.FilterField.class);
                assertTrue(filter.isVisible());
                filter.setText("/field7");
                button(active[0], "Select all").doClick();
                button(active[0], "Apply selected").doClick();
            });
            assertEquals(List.of("field7"), saved.get().stream().map(ExtractRule::targetVariableName).toList());
        } finally { SwingUtilities.invokeAndWait(() -> { JDialog dialog = dialog(); if (dialog != null) dialog.dispose(); }); }
    }

    private static JDialog question(JDialog asked) {
        for (Window w : Window.getWindows()) if (w instanceof JDialog d && d.isShowing() && d != asked) return d;
        return null;
    }

    private static JDialog dialog() {
        for (Window w : Window.getWindows()) if (w instanceof JDialog d && d.isShowing() && d.getTitle().equals("Auto extract — response only")) return d;
        return null;
    }
    private static <T> T find(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container c) for (Component child : c.getComponents()) { T found = find(child, type); if (found != null) return found; }
        return null;
    }
    private static JButton button(Component root, String name) {
        if (root instanceof JButton b && b.getText().equals(name)) return b;
        if (root instanceof Container c) for (Component child : c.getComponents()) { JButton found = button(child, name); if (found != null) return found; }
        return null;
    }
    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            var result = new java.util.concurrent.atomic.AtomicBoolean(); SwingUtilities.invokeAndWait(() -> result.set(condition.getAsBoolean()));
            if (result.get()) return; Thread.sleep(20);
        }
        fail("Timed out waiting for extraction dialog");
    }
}
