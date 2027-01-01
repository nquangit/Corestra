package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChooserPopupTest {
    private static final ChooserPopup.Option LOGIN = new ChooserPopup.Option("Login", "3 steps", true, false, () -> { });
    private static final ChooserPopup.Option ORDERS = new ChooserPopup.Option("Orders API", "1 step", false, false, () -> { });
    private static final ChooserPopup.Option NEW = new ChooserPopup.Option("New Flowise flow…", "", false, true, () -> { });

    @Test
    void clipShortensLongTextWithAnEllipsis() {
        assertEquals("abc", ChooserPopup.clip("abc", 3));
        assertEquals("ab…", ChooserPopup.clip("abcd", 2));
        assertEquals("", ChooserPopup.clip(null, 5));
    }

    @Test
    void filtersByLabelOrDetailCaseInsensitivelyAndKeepsActionRows() {
        List<ChooserPopup.Option> all = List.of(LOGIN, ORDERS, NEW);

        assertEquals(all, ChooserPopup.filter(all, " "));
        assertEquals(List.of(ORDERS, NEW), ChooserPopup.filter(all, "orders"));
        assertEquals(List.of(LOGIN, NEW), ChooserPopup.filter(all, "3 STEPS"));
        assertEquals(List.of(NEW), ChooserPopup.filter(all, "zzz"));
        assertEquals(List.of(ORDERS, NEW), ChooserPopup.filter(all, "ord 1"), "every word must match, in any order");
    }

    @Test
    void accentsOfAVietnameseKeyboardDoNotHideRows() {
        ChooserPopup.Option password = option("password"), order = option("Đơn hàng");
        List<ChooserPopup.Option> all = List.of(password, order);

        assertEquals(List.of(password), ChooserPopup.filter(all, "pá"));
        assertEquals(List.of(order), ChooserPopup.filter(all, "don hang"));
        assertEquals(List.of(order), ChooserPopup.filter(all, "đơn"));
    }

    @Test
    void searchingEverywhereFindsOtherLevelsAndStartsOnTheRowNamedByTheWords() {
        ChooserPopup.Option alice = ChooserPopup.Option.folder("alice", "2", List.of(option("username"), option("password")));
        ChooserPopup.Option bob = ChooserPopup.Option.folder("bob", "2", List.of(
                new ChooserPopup.Option("username", "pascal", false, false, () -> { }), option("password")));

        assertEquals(List.of("# bob", "username", "password"), texts(ChooserPopup.everywhere(List.of(alice, bob), List.of("alice"), "bob pas")));
        assertEquals(List.of("# bob", "username", "password", "# alice", "password"),
                texts(ChooserPopup.everywhere(List.of(alice, bob), List.of("bob"), "pas")), "the open level comes first");
        assertEquals(2, ChooserPopup.best(ChooserPopup.everywhere(List.of(alice, bob), List.of("alice"), "bob pas"), "bob pas"));
        assertEquals(-1, ChooserPopup.best(List.of(), "x"));
    }

    @Test
    void groupedRowsGetAHeaderWhenTheGroupChanges() {
        ChooserPopup.Option a1 = option("a1").inGroup("A");
        ChooserPopup.Option a2 = option("a2").inGroup("A");
        ChooserPopup.Option b1 = option("b1").inGroup("B");

        assertEquals(List.of("# A", "a1", "a2", "# B", "b1"), texts(ChooserPopup.rows(List.of(a1, a2, b1), "")));
        assertEquals(List.of("# B", "b1"), texts(ChooserPopup.rows(List.of(a1, a2, b1), "b")));
    }

    @Test
    void filteringAtTheTopSearchesInsideDrillDownRows() {
        ChooserPopup.Option alice = ChooserPopup.Option.folder("alice (user)", "2", List.of(option("username"), option("password")));
        ChooserPopup.Option bob = ChooserPopup.Option.folder("bob (admin)", "1", List.of(option("username")));
        List<ChooserPopup.Option> top = List.of(alice, bob);

        assertEquals(List.of("alice (user)", "bob (admin)"), texts(ChooserPopup.rows(top, "")));
        assertEquals(List.of("# alice (user)", "password"), texts(ChooserPopup.rows(top, "pass")));
        assertEquals(List.of("# bob (admin)", "username"), texts(ChooserPopup.rows(top, "bob user")));
    }

    @Test
    void levelFollowsThePathAndFallsBackToTheTop() {
        ChooserPopup.Option alice = ChooserPopup.Option.folder("alice", "", List.of(option("username")));
        List<ChooserPopup.Option> top = List.of(alice, option("other"));

        assertEquals(List.of("username"), ChooserPopup.level(top, List.of("alice")).stream().map(ChooserPopup.Option::label).toList());
        assertEquals(top, ChooserPopup.level(top, List.of("gone")));
        assertEquals(1, ChooserPopup.validPath(top, List.of("alice", "nope")).size());
    }

    /** Rows added one by one each moved the selection and measured every row: 1.4-2 s per letter at 150 rows. */
    @Test
    void aFilterKeyNeitherMeasuresNorSelectsPerRow() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        List<ChooserPopup.Option> options = new ArrayList<>();
        for (int i = 0; i < 500; i++) options.add(new ChooserPopup.Option("Flow " + i, "x".repeat(80), i == 3, false, () -> { }));
        options.add(option("Flow in a group with a name far too long for the popup ".repeat(3)).inGroup("Group"));
        options.add(ChooserPopup.Option.folder("Folder", "", List.of(option("Flow inside"))));
        AtomicInteger rendered = new AtomicInteger(), selections = new AtomicInteger();
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                frame[0].setSize(900, 700);
                frame[0].setVisible(true);
                assertTrue(ChooserPopup.show(frame[0].getRootPane(), "Send to flow", "", options));
                JPopupMenu popup = (JPopupMenu) MenuSelectionManager.defaultManager().getSelectedPath()[0];
                JList<ChooserPopup.Row> list = find(popup, JList.class);
                JTextField search = find(popup, JTextField.class);
                assertEquals(503, list.getModel().getSize(), "500 rows, the header, the grouped row and the folder");
                ListCellRenderer<? super ChooserPopup.Row> original = list.getCellRenderer();
                list.setCellRenderer((l, row, index, selected, focus) -> {
                    rendered.incrementAndGet();
                    return original.getListCellRendererComponent(l, row, index, selected, focus);
                });
                list.addListSelectionListener(event -> selections.incrementAndGet());
                rendered.set(0);
                search.setText("f");
                popup.validate();
                list.getPreferredSize();
                assertEquals("Flow 0", list.getSelectedValue().option().label(), "the first row is selected");
                assertTrue(rendered.get() < 50, "renderer calls: " + rendered);
                assertTrue(selections.get() < 10, "selection events: " + selections);

                search.setText("");
                for (int i : new int[]{0, 3, 500, 501, 502}) {
                    Dimension needed = list.getCellRenderer().getListCellRendererComponent(list,
                            list.getModel().getElementAt(i), i, false, false).getPreferredSize();
                    assertTrue(needed.height <= list.getFixedCellHeight(), "row " + i + " fits: " + needed);
                }
                popup.validate();
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (frame[0] != null) frame[0].dispose();
            });
        }
    }

    @Test
    void keysTypedBeforeTheListIsThereGoToItsFilterAndALongRowHidesNoDetail() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        JFrame[] frame = new JFrame[1];
        JTextField[] editor = new JTextField[1];
        List<String> picked = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                frame[0].add(editor[0] = new JTextField("request"));
                frame[0].setSize(900, 700);
                frame[0].setVisible(true);
                editor[0].requestFocus();
            });
            for (int i = 0; i < 50 && !editor[0].isFocusOwner(); i++) Thread.sleep(20);
            Assumptions.assumeTrue(editor[0].isFocusOwner(), "no window has the focus here");
            SwingUtilities.invokeAndWait(() -> {
                ChooserPopup.holdKeys();
                var keyboard = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager();
                for (char c : "pas\n".toCharArray()) {
                    keyboard.dispatchEvent(new java.awt.event.KeyEvent(editor[0], java.awt.event.KeyEvent.KEY_PRESSED, 0, 0,
                            c == '\n' ? java.awt.event.KeyEvent.VK_ENTER : Character.toUpperCase(c), c));
                    keyboard.dispatchEvent(new java.awt.event.KeyEvent(editor[0], java.awt.event.KeyEvent.KEY_TYPED, 0, 0, 0, c));
                }
                List<ChooserPopup.Option> options = new ArrayList<>();
                for (String name : List.of("username", "password", "very long ".repeat(30))) {
                    options.add(new ChooserPopup.Option(name, "detail", false, false, () -> picked.add(name)));
                }
                assertTrue(ChooserPopup.show(editor[0], "Quick list", "", () -> options, 0, List.of(), true));
                JPopupMenu popup = (JPopupMenu) MenuSelectionManager.defaultManager().getSelectedPath()[0];
                JList<ChooserPopup.Row> list = find(popup, JList.class);
                assertTrue(list.getPreferredSize().width <= popup.getPreferredSize().width, "details stay in view");
            });
            for (int i = 0; i < 100 && picked.isEmpty(); i++) Thread.sleep(20);
            assertEquals(List.of("password"), picked);
            assertEquals("request", editor[0].getText());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (frame[0] != null) frame[0].dispose();
            });
        }
    }

    private static boolean altStaysIn(java.awt.Component filter) {
        var alt = new java.awt.event.KeyEvent(filter, java.awt.event.KeyEvent.KEY_PRESSED, 0, java.awt.event.InputEvent.ALT_DOWN_MASK,
                java.awt.event.KeyEvent.VK_ALT, java.awt.event.KeyEvent.CHAR_UNDEFINED);
        for (var listener : filter.getKeyListeners()) listener.keyPressed(alt);
        return alt.isConsumed();
    }

    private static boolean focusIn(JPopupMenu list) {
        var owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        return list != null && owner != null && SwingUtilities.isDescendingFrom(owner, list);
    }

    /** A key pressed inside a list opens the next one on what the first was opened on: the first one's filter is gone by then. */
    @Test
    void aListOpenedFromInsideAnotherGetsTheKeys() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var keyboard = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager();
        JFrame[] frame = new JFrame[1];
        JTextField[] editor = new JTextField[1];
        List<ChooserPopup.Option> options = List.of(new ChooserPopup.Option("password", "", false, false, () -> { }));
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                frame[0].add(editor[0] = new JTextField("request"));
                frame[0].setSize(900, 700);
                frame[0].setVisible(true);
                ChooserPopup.show(editor[0], "First", "", options);
            });
            for (int i = 0; i < 100 && !focusIn(ChooserPopup.keyed()); i++) Thread.sleep(20);
            Assumptions.assumeTrue(focusIn(ChooserPopup.keyed()), "no window has the focus here");
            JPopupMenu[] second = new JPopupMenu[1];
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(editor[0], ChooserPopup.behind(keyboard.getFocusOwner()));
                assertTrue(ChooserPopup.show(ChooserPopup.behind(keyboard.getFocusOwner()), "Second", "", options));
                second[0] = ChooserPopup.keyed();
            });
            Thread.sleep(300);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(second[0].isVisible());
                assertTrue(focusIn(second[0]), String.valueOf(keyboard.getFocusOwner()));
                assertTrue(altStaysIn(keyboard.getFocusOwner()), "its key closes it");
                assertTrue(ChooserPopup.show(ChooserPopup.behind(keyboard.getFocusOwner()), "Third", "", options));
            });
            Thread.sleep(300);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(keyboard.getFocusOwner() instanceof JTextField filter && filter != editor[0] && !focusIn(second[0]));
                assertTrue(!altStaysIn(keyboard.getFocusOwner()), "Alt closes it, so that Burp sees its editor for the letter");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (frame[0] != null) frame[0].dispose();
            });
        }
    }

    @Test
    void typingANameStartsOnThatRowNotOnOneWhoseDetailHasTheNumber() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                frame[0].setSize(900, 700);
                frame[0].setVisible(true);
                assertTrue(ChooserPopup.show(frame[0].getRootPane(), "Flow", "", List.of(new ChooserPopup.Option("Order 0", "1 step", false, false, () -> { }), new ChooserPopup.Option("Order 1", "2 steps", false, false, () -> { }))));
                JPopupMenu popup = (JPopupMenu) MenuSelectionManager.defaultManager().getSelectedPath()[0];
                find(popup, JTextField.class).setText("order 1");
                assertEquals("Order 1", ((ChooserPopup.Row) find(popup, JList.class).getSelectedValue()).option().label());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (frame[0] != null) frame[0].dispose();
            });
        }
    }

    @Test
    void aLongDetailNeverCutsTheName() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                frame[0].setSize(900, 700);
                frame[0].setVisible(true);
                String name = "{{credentials.refresh_token_of_the_admin}}";
                assertTrue(ChooserPopup.show(frame[0].getRootPane(), "Insert variable", "",
                        List.of(new ChooserPopup.Option(name, "W".repeat(60), false, false, () -> { }))));
                JPopupMenu popup = (JPopupMenu) MenuSelectionManager.defaultManager().getSelectedPath()[0];
                popup.validate();
                JList<ChooserPopup.Row> list = find(popup, JList.class);
                Container row = (Container) list.getCellRenderer().getListCellRendererComponent(list,
                        list.getModel().getElementAt(0), 0, false, false);
                row.setSize(list.getCellBounds(0, 0).getSize());
                row.doLayout();
                javax.swing.JLabel shown = find(row, javax.swing.JLabel.class);
                assertTrue(shown.getText().endsWith(name), shown.getText());
                assertTrue(shown.getWidth() >= shown.getPreferredSize().width, shown.getWidth() + " of " + shown.getPreferredSize());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (frame[0] != null) frame[0].dispose();
            });
        }
    }

    private static <T> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            T nested = child instanceof Container container ? find(container, type) : null;
            if (nested != null) return nested;
        }
        return null;
    }

    private static ChooserPopup.Option option(String label) {
        return new ChooserPopup.Option(label, "", false, false, () -> { });
    }

    private static List<String> texts(List<ChooserPopup.Row> rows) {
        return rows.stream().map(r -> r.header() != null ? "# " + r.header() : r.option().label()).toList();
    }

    @Test
    void twoLevelsOfOneLabelOpenAndAreFoundByTheirPath() {
        ChooserPopup.Option acme = ChooserPopup.Option.folder("maker", "", List.of(option("a-pass"))).inGroup("ACME").known("maker · ACME");
        ChooserPopup.Option globex = ChooserPopup.Option.folder("maker", "", List.of(option("g-pass"))).known("maker · GLOBEX").inGroup("GLOBEX");
        List<ChooserPopup.Option> top = List.of(acme, globex);
        assertEquals("g-pass", ChooserPopup.level(top, List.of("maker · GLOBEX")).getFirst().label());
        assertEquals(List.of(), ChooserPopup.validPath(top, List.of("maker")));
        List<ChooserPopup.Row> found = ChooserPopup.everywhere(top, List.of(), "globex maker pass").stream().filter(r -> r.option() != null).toList();
        assertEquals(List.of("g-pass"), found.stream().map(r -> r.option().label()).toList());
    }
}
