package dev.nquangit.corestra.ui;

import burp.FakeBurpTheme;
import org.junit.jupiter.api.Test;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListCellRenderer;
import javax.swing.UIDefaults;
import javax.swing.UIManager;
import java.awt.Font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThemeCoordinatorTest {

    @Test
    void corestraSubclassesGetTheirUiThoughTheExtensionCannotLoadBurpsLookAndFeel() {
        UIDefaults defaults = UIManager.getDefaults();
        ClassLoader extension = new ClassLoader(null) { // like Burp's extension loader: no look and feel classes in it
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }

            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                return findClass(name);
            }
        };
        String uiClass = defaults.getString("OptionPaneUI");
        defaults.put(uiClass, null); // as before the first option pane of the session
        assertNull(defaults.getUIClass("OptionPaneUI", extension));

        ThemeCoordinator.loadUiClasses();

        assertNotNull(defaults.getUIClass("OptionPaneUI", extension));
        assertNotNull(defaults.getUIClass("ToolTipUI", extension));
    }

    @Test
    void burpThemingKeepsWhatCorestraSet() {
        JList<String> custom = new JList<>();
        ListCellRenderer<Object> own = new DefaultListCellRenderer();
        custom.setCellRenderer(own);
        JList<String> plain = new JList<>();
        JComboBox<String> combo = new JComboBox<>();
        DefaultListCellRenderer ownCombo = new DefaultListCellRenderer();
        combo.setRenderer(ownCombo);
        JTable table = new JTable();
        table.setRowHeight(28);
        JTextArea log = new JTextArea();
        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, 13);
        log.setFont(mono);
        JTextArea defaultArea = new JTextArea();
        JPanel root = new JPanel();
        root.add(new JScrollPane(custom));
        root.add(plain);
        root.add(combo);
        root.add(table);
        root.add(log);
        root.add(defaultArea);

        ThemeCoordinator.keepCorestraUi(root);
        ThemeCoordinator.keepCorestraUi(root); // guards install once
        FakeBurpTheme.apply(root);

        assertSame(own, custom.getCellRenderer());
        assertTrue(custom.isFocusable(), "keyboard row actions need a focusable list");
        assertTrue(plain.isFocusable());
        assertInstanceOf(FakeBurpTheme.Renderer.class, plain.getCellRenderer()); // default renderer: Burp's look wins
        assertSame(ownCombo, combo.getRenderer());
        assertTrue(combo.isFocusable(), "Tab and the arrow keys need a focusable combo");
        assertEquals(28, table.getRowHeight());
        assertSame(mono, log.getFont());
        assertEquals(Font.DIALOG, defaultArea.getFont().getFamily());
    }

    @Test
    void corestraMayStillChangeItsOwnComponents() {
        JList<String> list = new JList<>();
        JComboBox<String> combo = new JComboBox<>();
        JTable table = new JTable();
        table.setRowHeight(28);
        JPanel root = new JPanel();
        root.add(list);
        root.add(combo);
        root.add(table);
        ThemeCoordinator.keepCorestraUi(root);

        ListCellRenderer<Object> replaced = new DefaultListCellRenderer();
        list.setCellRenderer(replaced);
        list.setFocusable(false);
        combo.setFocusable(false);
        table.setRowHeight(18);

        assertSame(replaced, list.getCellRenderer());
        assertFalse(list.isFocusable());
        assertFalse(combo.isFocusable());

        FakeBurpTheme.apply(root);

        assertFalse(combo.isFocusable(), "unfocusable by Corestra's choice stays so after theming");
        assertEquals(18, table.getRowHeight());
    }

    @Test
    void componentsAddedAfterThemingAreGuardedForTheNextThemeChange() {
        JPanel root = new JPanel();
        ThemeCoordinator.keepCorestraUi(root);
        JPanel later = new JPanel();
        JList<String> list = new JList<>();
        ListCellRenderer<Object> own = new DefaultListCellRenderer();
        list.setCellRenderer(own);
        later.add(list);
        root.add(later);

        FakeBurpTheme.apply(root);

        assertSame(own, list.getCellRenderer());
        assertTrue(list.isFocusable());
    }
}
