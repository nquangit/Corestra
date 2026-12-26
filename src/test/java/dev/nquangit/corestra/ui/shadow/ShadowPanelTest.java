package dev.nquangit.corestra.ui.shadow;

import dev.nquangit.corestra.shadow.ShadowConfig;
import dev.nquangit.corestra.shadow.ShadowEngine;
import dev.nquangit.corestra.shadow.ShadowRequest;
import dev.nquangit.corestra.shadow.ShadowStore;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JTextField;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import javax.swing.JToggleButton;
import java.awt.Component;
import java.awt.Container;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ShadowPanelTest {
    private final ShadowStore store = new ShadowStore();
    private final AtomicReference<ShadowConfig> config = new AtomicReference<>(new ShadowConfig(true, List.of("a", "b"),
            null, null, null, null, null, null, List.of(), 60, 200, 2, 0));
    private final ShadowEngine engine = new ShadowEngine(config::get, (actor, original) -> original, request -> null, store,
            id -> id, Clock.systemUTC(), millis -> { });
    private final List<String> sentToRepeater = new ArrayList<>();

    private ShadowPanel panel() throws Exception {
        List<ShadowSettingsForm.Actor> actors = List.of(
                new ShadowSettingsForm.Actor("a", "Alice", "Admin", true, false),
                new ShadowSettingsForm.Actor("b", "Anonymous - App", "Guest", true, true),
                new ShadowSettingsForm.Actor("c", "Carol", "Editor", false, false));
        AtomicReference<ShadowPanel> panel = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panel.set(new ShadowPanel(store, engine, config::get, config::set, () -> actors,
                null, new ShadowPanel.Destinations() {
                    @Override public void repeater(ShadowStore.Row row, byte[] request, String tabName) { sentToRepeater.add(tabName); }
                    @Override public void manualTesting(ShadowStore.Row row, Component anchor) { }
                })));
        return panel.get();
    }

    private static byte[] response(int status, String body) {
        return ("HTTP/1.1 " + status + " X\r\n\r\n" + body).getBytes(StandardCharsets.ISO_8859_1);
    }

    private void row(String host, ShadowStore.Marker alice) {
        ShadowRequest request = ShadowRequest.parse(true, host, 443, ("GET /x HTTP/1.1\r\nHost: " + host + "\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        ShadowStore.Row row = store.add(1, request, response(200, "ok"), List.of("a", "b"), List.of("Alice", "Anonymous - App"));
        store.update(row.id(), new ShadowStore.Result("a", "Alice", alice, ShadowStore.Message.of(request.raw(), response(200, "ok")), null));
        store.update(row.id(), new ShadowStore.Result("b", "Anonymous - App", ShadowStore.Marker.FAILED, null, "login failed: x"));
    }

    @Test
    void rowsShowEachActorNewestFirstAndFilter() throws Exception {
        ShadowPanel panel = panel();
        row("one.test", ShadowStore.Marker.SAME);
        row("two.test", ShadowStore.Marker.DIFFERENT);
        SwingUtilities.invokeAndWait(panel::refresh);
        assertEquals(2, panel.rowCount());
        assertEquals("https://two.test/x", panel.cell(0, 2), "newest first");
        assertEquals("200 · 2", panel.cell(1, 3));
        SwingUtilities.invokeAndWait(() -> resultFilter(panel).setSelected(ShadowPanel.FILTER_SAME));
        assertEquals(1, panel.rowCount());
        assertEquals("https://one.test/x", panel.cell(0, 2));
    }

    @Test
    void actorSwitchSavesImmediatelyWithoutMakingFormDirty() throws Exception {
        ShadowPanel panel = panel();
        assertFalse(panel.hasUnsavedChanges());
        SwingUtilities.invokeAndWait(() -> find(panel, "Carol", JCheckBox.class).doClick());
        assertEquals(List.of("a", "b", "c"), config.get().actors());
        assertTrue(config.get().enabled(), "the switch state is kept");
        assertFalse(panel.hasUnsavedChanges());
        panel.close();
    }

    @Test
    void toolAndSafeMethodChipsSaveImmediatelyWithoutMakingFormDirty() throws Exception {
        ShadowPanel panel = panel();
        SwingUtilities.invokeAndWait(() -> {
            find(panel, "Repeater", JToggleButton.class).doClick();
            find(panel, "GET", JToggleButton.class).doClick();
        });
        assertEquals(List.of("PROXY", "REPEATER"), config.get().tools());
        assertEquals(List.of("HEAD", "OPTIONS"), config.get().methods());
        assertFalse(panel.hasUnsavedChanges());
        panel.close();
    }

    @Test
    void movingActorSavesTheDisplayedOrderImmediately() throws Exception {
        ShadowPanel panel = panel();
        JCheckBox alice = find(panel, "Alice", JCheckBox.class);
        SwingUtilities.invokeAndWait(() -> find(alice.getParent(), "↓", JButton.class).doClick());
        assertEquals(List.of("b", "a"), config.get().actors());
        assertFalse(panel.hasUnsavedChanges());
        panel.close();
    }

    @Test
    void thirteenthActorIsRejectedAndSwitchedBackOff() throws Exception {
        List<ShadowSettingsForm.Actor> actors = java.util.stream.IntStream.rangeClosed(1, 13)
                .mapToObj(i -> new ShadowSettingsForm.Actor("a" + i, "Actor " + i, "Role", true, false)).toList();
        List<String> selected = actors.stream().limit(ShadowConfig.MAX_ACTORS).map(ShadowSettingsForm.Actor::id).toList();
        AtomicReference<ShadowConfig> settings = new AtomicReference<>(new ShadowConfig(false, selected,
                null, null, null, null, null, null, List.of(), 60, 200, 2, 0));
        AtomicReference<ShadowSettingsForm> form = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> form.set(new ShadowSettingsForm(settings::get, settings::set, () -> actors)));

        JCheckBox thirteenth = find(form.get(), "Actor 13", JCheckBox.class);
        SwingUtilities.invokeAndWait(thirteenth::doClick);

        assertFalse(thirteenth.isSelected());
        assertEquals(selected, settings.get().actors());
        assertFalse(form.get().dirty());
    }

    @Test
    void hostsAreEditedAsChips() throws Exception {
        ShadowPanel panel = panel();
        ChipField hosts = findChip(panel, "host");
        SegmentedControl<ShadowConfig.Scope> scope = scope(panel);
        SwingUtilities.invokeAndWait(() -> {
            scope.setSelected(ShadowConfig.Scope.HOSTS);
            hosts.setValues(List.of("api.example.com", "*.internal.test"));
        });
        assertTrue(panel.hasUnsavedChanges());
        assertTrue(panel.saveChanges());
        assertEquals(List.of("api.example.com", "*.internal.test"), config.get().hosts());
        panel.close();
    }

    @Test
    void aHalfTypedNumberIsUnsavedAndSaveNamesWhatIsWrong() throws Exception {
        ShadowPanel panel = panel();
        SwingUtilities.invokeAndWait(() -> {
            JTextField queue = findAll(panel, javax.swing.JSpinner.class).stream()
                    .filter(spinner -> Integer.valueOf(config.get().queueSize()).equals(spinner.getValue()))
                    .map(spinner -> ((javax.swing.JSpinner.DefaultEditor) spinner.getEditor()).getTextField()).findFirst().orElseThrow();
            queue.setText("-5");
            assertTrue(panel.hasUnsavedChanges(), "typed, not entered");
            assertFalse(panel.saveChanges());
            var message = findAll(panel, dev.nquangit.corestra.ui.component.InlineMessage.class).getFirst();
            assertTrue(message.isVisible() && message.message().contains("\"-5\" is not a number from 1"), message.message());
            queue.setText("50");
            assertTrue(panel.saveChanges());
            assertFalse(message.isVisible());
            assertFalse(panel.hasUnsavedChanges());
        });
        assertEquals(50, config.get().queueSize());
        panel.close();
    }

    @Test
    void switchingOnWithoutActorsSaysWhyItStaysOff() throws Exception {
        config.set(new ShadowConfig(false, List.of(), null, null, null, null, null, null, List.of(), 60, 200, 2, 0));
        ShadowPanel panel = panel();
        SwingUtilities.invokeAndWait(() -> find(panel, "Shadow replay", JCheckBox.class).doClick());
        assertFalse(config.get().enabled());
        assertTrue(findAll(panel, dev.nquangit.corestra.ui.component.InlineMessage.class).stream()
                .anyMatch(message -> message.isVisible() && message.message().contains("at least one actor")));
        panel.close();
    }

    @Test
    void differentFilterExcludesSameAndPendingRows() throws Exception {
        ShadowPanel panel = panel();
        row("same.test", ShadowStore.Marker.SAME);
        row("different.test", ShadowStore.Marker.DIFFERENT);
        row("pending.test", ShadowStore.Marker.PENDING);
        SwingUtilities.invokeAndWait(() -> {
            panel.refresh();
            actorFilter(panel).setSelectedItem("Alice");
            resultFilter(panel).setSelected(ShadowPanel.FILTER_DIFFERENT);
        });
        assertEquals(1, panel.rowCount(), "DIFFERENT excludes SAME and PENDING for the chosen actor");
        assertEquals("https://different.test/x", panel.cell(0, 2));
        panel.close();
    }

    @Test
    void hiddenRowsAreCountedAndShowAllBringsThemBack() throws Exception {
        ShadowPanel panel = panel();
        row("same.test", ShadowStore.Marker.SAME);
        SwingUtilities.invokeAndWait(() -> {
            panel.refresh();
            actorFilter(panel).setSelectedItem("Alice");
            resultFilter(panel).setSelected(ShadowPanel.FILTER_DIFFERENT);
        });
        assertEquals(0, panel.rowCount());
        assertTrue(findAll(panel, javax.swing.JLabel.class).stream().anyMatch(l -> "1 row hidden by the filter".equals(l.getText())));
        SwingUtilities.invokeAndWait(() -> find(panel, "Show all", JButton.class).doClick());
        assertEquals(1, panel.rowCount());
        panel.close();
    }

    private static JComboBox<?> actorFilter(Container root) {
        return findAll(root, JComboBox.class).stream().filter(combo -> {
            for (int i = 0; i < combo.getItemCount(); i++) if ("Alice".equals(combo.getItemAt(i))) return true;
            return false;
        }).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static SegmentedControl<String> resultFilter(Container root) {
        for (SegmentedControl<?> control : findAll(root, SegmentedControl.class)) {
            if (control.values().contains(ShadowPanel.FILTER_DIFFERENT)) return (SegmentedControl<String>) control;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static SegmentedControl<ShadowConfig.Scope> scope(Container root) {
        for (SegmentedControl<?> control : findAll(root, SegmentedControl.class)) {
            if (control.values().contains(ShadowConfig.Scope.HOSTS)) return (SegmentedControl<ShadowConfig.Scope>) control;
        }
        return null;
    }

    private static ChipField findChip(Container root, String tooltipPart) {
        return findAll(root, ChipField.class).stream()
                .filter(field -> field.input() != null && field.input().getToolTipText().toLowerCase().contains(tooltipPart))
                .findFirst().orElseThrow();
    }

    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof Container container) found.addAll(findAll(container, type));
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Component> T find(Container root, String text, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && child instanceof javax.swing.AbstractButton button && (text.equals(button.getText()) || text.equals(button.getName()))) {
                return (T) child;
            }
            if (child instanceof Container container) {
                T found = find(container, text, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
