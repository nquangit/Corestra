package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FilterField, CheckList, SaveBar and PathText. */
class ListPartsTest {
    @Test
    void selectAllActsOnTheRowsShownAndKeepsHiddenTicks() {
        List<String> items = IntStream.range(0, 20).mapToObj(i -> "Item " + i).toList();
        List<List<String>> heard = new ArrayList<>();
        CheckList<String> list = new CheckList<>(items, List.of("Item 3"), item -> item, heard::add);
        JCheckBox all = find(list, JCheckBox.class);
        assertEquals("Select all 20", all.getText());

        list.filter().setText("item 1"); // 1, 10..19
        assertEquals("Select 11 shown", all.getText());
        all.doClick(0);
        assertEquals("Clear 11 shown", all.getText());
        assertEquals(12, list.ticked().size());
        assertTrue(list.ticked().contains("Item 3"), "a hidden tick stays");
        assertEquals("Item 1", list.ticked().getFirst(), "list order");
        assertEquals("11 of 20", list.filter().countText());
        all.doClick(0);
        assertEquals(List.of("Item 3"), list.ticked());
        assertEquals(List.of("Item 3"), heard.getLast());
    }

    @Test
    void aGroupHeadingTicksItsRowsShown() {
        List<String> items = new ArrayList<>(List.of("maker@GLOBEX", "walk-in@", "maker@ACME", "checker@GLOBEX"));
        for (int i = 0; i < 12; i++) items.add("user" + i + "@Personal");
        CheckList<String> list = new CheckList<>(items, List.of("maker@GLOBEX"), item -> item.split("@")[0],
                item -> item.endsWith("@") ? "" : item.split("@")[1], ticked -> { });
        javax.swing.JList<?> rows = find(list, javax.swing.JList.class);
        assertEquals(List.of("ACME", "maker", "GLOBEX", "maker", "checker"), texts(rows).subList(0, 5));
        assertEquals(List.of("No group", "walk-in"), texts(rows).subList(18, 20), "who is in no group comes last");
        assertEquals("indeterminate", cell(rows, 2).getClientProperty("JButton.selectedState"), "one of two is ticked");
        assertEquals("Select all 16", find(list, JCheckBox.class).getText(), "headings do not count");

        space(rows, 2);
        assertEquals(List.of("maker@GLOBEX", "checker@GLOBEX"), list.ticked());
        assertTrue(cell(rows, 2).isSelected());
        space(rows, 2);
        assertEquals(List.of(), list.ticked());

        assertEquals("maker #2", dev.nquangit.corestra.util.Groups.below("maker", "ACME", "maker · ACME #2"));
        assertEquals("maker · ACME", dev.nquangit.corestra.util.Groups.below("maker · ACME", "ACME", "maker · ACME"), "its own name stays whole");
        assertEquals("x · Admin", dev.nquangit.corestra.util.Groups.below("x · Admin", "A", "x · Admin · A"));

        list.filter().setText("globex");
        assertEquals(List.of("GLOBEX", "maker", "checker"), texts(rows), "the filter finds the company too");
        list.filter().setText("maker");
        space(rows, 2); // GLOBEX, with only its maker shown
        assertEquals(List.of("maker@GLOBEX"), list.ticked(), "a hidden row is left alone");
    }

    private static void space(javax.swing.JList<?> rows, int row) {
        rows.setSelectedIndex(row);
        Object name = rows.getInputMap().get(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_SPACE, 0));
        rows.getActionMap().get(name).actionPerformed(new java.awt.event.ActionEvent(rows, 0, ""));
    }

    @SuppressWarnings("unchecked")
    private static JCheckBox cell(javax.swing.JList<?> rows, int row) {
        return (JCheckBox) ((javax.swing.JList<Object>) rows).getCellRenderer().getListCellRendererComponent(
                (javax.swing.JList<Object>) rows, rows.getModel().getElementAt(row), row, false, false);
    }

    private static List<String> texts(javax.swing.JList<?> rows) {
        return IntStream.range(0, rows.getModel().getSize()).mapToObj(i -> cell(rows, i).getText()).toList();
    }

    @Test
    void aShortListHasNoFilter() {
        assertEquals(null, new CheckList<>(List.of("a", "b"), List.of(), item -> item, ticked -> { }).filter());
    }

    @Test
    void escapeClearsTheFilterFirst() {
        List<String> heard = new ArrayList<>();
        FilterField filter = new FilterField("Filter", new JPanel(), heard::add);
        filter.setText("  AbC ");
        assertEquals("abc", heard.getLast());
        filter.getActionMap().get("corestra.filterEscape").actionPerformed(null);
        assertEquals("", filter.getText());
        assertEquals("", heard.getLast());
    }

    @Test
    void saveWorksOnlyWhileSomethingIsUnsavedAlsoWhenInvalid() {
        JPanel form = new JPanel();
        AtomicInteger saves = new AtomicInteger();
        SaveBar bar = new SaveBar(form, () -> { }, saves::incrementAndGet);
        javax.swing.Action key = form.getActionMap().get("corestra.save");
        assertFalse(key.isEnabled());
        bar.edited("Not saved: Name");
        assertTrue(key.isEnabled());
        bar.invalid("Not saved: TTL is not a number");
        assertTrue(key.isEnabled());
        key.actionPerformed(null);
        assertEquals(1, saves.get());
        bar.saved("Saved");
        assertFalse(key.isEnabled());
        assertEquals("Saved", bar.stateText());
    }

    @Test
    void aLongPathLosesItsMiddle() {
        FontMetrics metrics = new JLabel().getFontMetrics(new java.awt.Font("Dialog", java.awt.Font.PLAIN, 12));
        String path = "/api/v2/accounts/4411/orders/88214/vouchers";
        assertEquals(path, PathText.middle(metrics, path, 2000));
        String cut = PathText.middle(metrics, path, 150);
        assertTrue(cut.startsWith("/a") && cut.contains("…") && cut.endsWith("/vouchers"), cut);
        assertTrue(metrics.stringWidth(cut) <= 150);
        assertEquals("…", PathText.middle(metrics, path, 3));
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) {
                T found = find(container, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
