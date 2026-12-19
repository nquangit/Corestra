package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecordTabsTest {

    private static RecordTabs tabs(List<String> events) {
        RecordTabs tabs = new RecordTabs("profile")
                .onSelect(i -> events.add("select " + i))
                .onAdd(() -> events.add("add"))
                .onRename((i, name) -> events.add("rename " + i + " " + name))
                .onDuplicate(i -> events.add("duplicate " + i))
                .onMove((from, to) -> events.add("move " + from + " " + to))
                .onDelete(i -> events.add("delete " + i))
                .onClearAll(() -> events.add("clear"));
        tabs.setTabs(List.of(new RecordTabs.Tab("A", UiPalette.Tone.OK, "first"),
                new RecordTabs.Tab("B", UiPalette.Tone.MUTED, null), new RecordTabs.Tab("C", null, null)));
        return tabs;
    }

    @Test
    void userActionsGoToCallbacksAndSelectionStaysWithTheOwner() throws Exception {
        List<String> events = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            RecordTabs tabs = tabs(events);
            tabs.select(1);
            assertEquals(-1, tabs.selectedIndex(), "the owner decides whether the selection changes");
            tabs.setSelectedIndex(1);
            assertEquals(1, tabs.selectedIndex());
            tabs.select(7);
            tabs.create();
            tabs.reorder(0, 2);
            tabs.reorder(2, 3);
            tabs.reorder(1, 1);
        });
        assertEquals(List.of("select 1", "add", "move 0 2"), events);
    }

    @Test
    void deleteAndClearAllAskFirst() throws Exception {
        List<String> events = new ArrayList<>();
        List<String> asked = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            RecordTabs tabs = tabs(events);
            tabs.confirm = message -> { asked.add(message); return asked.size() > 1; };
            tabs.delete(0);
            tabs.delete(2);
            tabs.clearAll();
        });
        assertEquals(List.of("delete 2", "clear"), events);
        assertEquals("Delete profile \"A\"?", asked.get(0));
        assertTrue(asked.get(2).startsWith("Delete all 3 profiles?"), asked.get(2));
    }

    @Test
    void inlineRenameCommitsThroughTheCallback() throws Exception {
        List<String> events = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            RecordTabs tabs = tabs(events);
            InlineEditor editor = tabs.startRename(1);
            editor.field().setText(" Renamed ");
            editor.commit();
            tabs.startRename(0).cancel();
        });
        assertEquals(List.of("rename 1 Renamed"), events);
    }

    @Test
    void menuOffersTheRecordActionsAndMovesWithinBounds() throws Exception {
        List<String> events = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            RecordTabs tabs = tabs(events);
            tabs.confirm = message -> true;
            JPopupMenu menu = tabs.menu(0);
            List<JMenuItem> items = Arrays.stream(menu.getComponents()).filter(JMenuItem.class::isInstance)
                    .map(JMenuItem.class::cast).toList();
            assertEquals(List.of("Duplicate", "Rename", "Move left", "Move right", "Delete…", "Clear all…"),
                    items.stream().map(JMenuItem::getText).toList());
            assertFalse(items.get(2).isEnabled(), "first tab cannot move left");
            items.get(0).doClick();
            items.get(3).doClick();
            items.get(4).doClick();
        });
        assertEquals(List.of("duplicate 0", "move 0 1", "delete 0"), events);
    }

    @Test
    void setTabsRebuildsOnlyWhenChanged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RecordTabs tabs = tabs(new ArrayList<>());
            tabs.setSelectedIndex(2);
            tabs.setTabs(List.of(new RecordTabs.Tab("A", null, null)));
            assertEquals(-1, tabs.selectedIndex(), "selection past the end is dropped");
            assertEquals(1, tabs.tabs().size());
        });
    }
}
