package dev.nquangit.corestra.ui;

import burp.api.montoya.MontoyaApi;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListCellRenderer;
import javax.swing.UIDefaults;
import javax.swing.UIManager;
import javax.swing.plaf.UIResource;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.beans.PropertyChangeEvent;
import java.util.Collections;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/**
 * Provides helper methods for applying the active Burp theme to Swing components.
 *
 * <p>Call {@link #applyTheme(Component, MontoyaApi)} on root panels and key child panels
 * to keep the extension UI visually aligned with Burp Suite's current look and feel.
 * Do not hardcode colors or fonts; instead obtain them from
 * {@link #currentFont(MontoyaApi)} or from {@code UIManager} defaults.</p>
 */
public final class ThemeCoordinator {

    private ThemeCoordinator() {
        // Utility class — not instantiable.
    }

    /**
     * Applies the active Burp theme to the supplied component and all of its descendants.
     *
     * <p>This delegates to {@code api.userInterface().applyThemeToComponent(component)},
     * which recursively applies Burp's current look-and-feel colours and fonts.</p>
     *
     * @param component the root Swing component to theme
     * @param api       the Montoya API instance for the running extension
     * @throws NullPointerException if either argument is {@code null}
     */
    public static void applyTheme(Component component, MontoyaApi api) {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(api, "api");
        keepCorestraUi(component);
        api.userInterface().applyThemeToComponent(component);
    }

    /**
     * Loads every UI class of the current look and feel with that look and feel's own class loader. Swing loads the UI of a
     * Corestra subclass (such as the form dialogs' option pane) with the extension's class loader, which cannot see Burp's look
     * and feel: unless Burp had already shown such a component, it stayed without a UI and the dialog opened empty.
     * Swing keeps loaded classes for the whole session, theme changes included. Call before the first component is built.
     */
    public static void loadUiClasses() {
        UIDefaults defaults = UIManager.getDefaults();
        ClassLoader loader = UIManager.getLookAndFeel().getClass().getClassLoader();
        for (Object key : Collections.list(UIManager.getLookAndFeelDefaults().keys())) {
            if (key instanceof String id && id.endsWith("UI") && defaults.get(id) instanceof String) defaults.getUIClass(id, loader);
        }
    }

    private static final String GUARDED = "corestra.themeGuard";
    private static final String GUARDED_CHILDREN = "corestra.themeGuardChildren";

    /**
     * Burp's theming (Burp 2025, {@code burp.zzzzZun_Customizer}) walks the tree now and on every theme change and,
     * besides colours, overwrites things Corestra relies on: list/combo renderers ({@code new burp.Zvh1()}), JList and
     * JComboBox focusability (false: Tab, arrows, Enter, Delete, Ctrl+C stop working), JTextArea fonts (monospace lost) and JTable
     * row heights. Each component below {@code root}, and any added later, gets a guard that undoes such a change when
     * Burp's own code made it and the old value was Corestra's. Everything else Burp themes is kept.
     */
    static void keepCorestraUi(Component root) {
        if (root instanceof JComponent component && component.getClientProperty(GUARDED) == null) {
            component.putClientProperty(GUARDED, Boolean.TRUE);
            if (component instanceof JList<?> list) {
                @SuppressWarnings("unchecked") JList<Object> l = (JList<Object>) list;
                undoBurp(l, "cellRenderer", (old, now) -> !(old instanceof UIResource),
                        old -> l.setCellRenderer((ListCellRenderer<Object>) old));
                undoBurp(l, "focusable", (old, now) -> Boolean.TRUE.equals(old), old -> l.setFocusable(true));
            } else if (component instanceof JComboBox<?> combo) {
                @SuppressWarnings("unchecked") JComboBox<Object> c = (JComboBox<Object>) combo;
                undoBurp(c, "renderer", (old, now) -> !(old instanceof UIResource),
                        old -> c.setRenderer((ListCellRenderer<Object>) old));
                undoBurp(c, "focusable", (old, now) -> Boolean.TRUE.equals(old), old -> c.setFocusable(true));
            } else if (component instanceof JTable table) {
                dev.nquangit.corestra.ui.component.SwitchCells.install(table);
                undoBurp(table, "rowHeight", (old, now) -> old instanceof Integer o && now instanceof Integer n && o > n,
                        old -> table.setRowHeight((Integer) old));
            } else if (component instanceof JTextArea area) {
                undoBurp(area, "font", (old, now) -> old instanceof Font && !(old instanceof UIResource),
                        old -> area.setFont((Font) old));
            }
        }
        if (root instanceof Container container) {
            if (root instanceof JComponent component && component.getClientProperty(GUARDED_CHILDREN) == null) {
                component.putClientProperty(GUARDED_CHILDREN, Boolean.TRUE);
                container.addContainerListener(new ContainerAdapter() {
                    @Override
                    public void componentAdded(ContainerEvent event) {
                        keepCorestraUi(event.getChild());
                    }
                });
            }
            for (Component child : container.getComponents()) keepCorestraUi(child);
        }
    }

    private static void undoBurp(JComponent component, String property, BiPredicate<Object, Object> wasCorestras,
            Consumer<Object> restore) {
        component.addPropertyChangeListener(property, (PropertyChangeEvent event) -> {
            Object old = event.getOldValue();
            if (restoring || old == null || !wasCorestras.test(old, event.getNewValue()) || !calledByBurp()) return;
            restoring = true; // the restore fires this listener again with Burp still on the stack
            try {
                restore.accept(old);
            } finally {
                restoring = false;
            }
        });
    }

    /** Swing work runs on one thread (the EDT); a plain flag is enough. */
    private static boolean restoring;

    /** True when the code that called the Swing setter is Burp's (package {@code burp}), not Corestra's or the JDK's. */
    static boolean calledByBurp() {
        return StackWalker.getInstance().walk(frames -> frames
                .map(StackWalker.StackFrame::getClassName)
                .filter(name -> !name.startsWith(ThemeCoordinator.class.getName()) && !name.startsWith("java.")
                        && !name.startsWith("javax.") && !name.startsWith("sun.") && !name.startsWith("jdk."))
                .findFirst()
                .map(name -> name.startsWith("burp."))
                .orElse(false));
    }

    /**
     * Returns the font currently in use by the Burp Suite user interface.
     *
     * <p>Use this font when constructing labels or text components that must match
     * the Burp display font rather than the platform default.</p>
     *
     * @param api the Montoya API instance for the running extension
     * @return the current Burp display font
     * @throws NullPointerException if {@code api} is {@code null}
     */
    public static Font currentFont(MontoyaApi api) {
        Objects.requireNonNull(api, "api");
        return api.userInterface().currentDisplayFont();
    }
}
