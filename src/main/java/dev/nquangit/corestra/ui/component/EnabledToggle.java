package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Clickable "Enabled" checkbox cells in read-only record tables (click or Space on the selected row): turning on
 * saves at once, turning off first asks, listing what stops working.
 */
public final class EnabledToggle {
    /** Table client property: the model column whose clicks toggle (RowActions then skips double-click edit there). */
    public static final String COLUMN_KEY = "corestra.enabledToggleColumn";
    /** List client property: hit test whose clicks toggle (RowActions skips double-click edit there). */
    static final String LIST_HIT_KEY = "corestra.enabledToggleHit";
    private static final int MAX_NAMES = 5;

    /** Asks before disabling; true = go ahead. Replaced in tests (headless). */
    static BiPredicate<Component, String> confirm = (anchor, message) -> MessageDialogs.showOptionDialog(anchor, message,
            "Disable", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null,
            new Object[]{"Disable", "Cancel"}, "Cancel") == 0;

    /** The record behind one table row, read when it is toggled. */
    public interface Row {
        String name();

        boolean enabled();

        /** What stops working when it is disabled (read only then); empty = nothing to list. */
        List<String> consequences();

        /** Saves the record with {@code enabled}; throws IllegalArgumentException/IllegalStateException when refused. */
        void save(boolean enabled);
    }

    private EnabledToggle() {
    }

    /** A {@link Row} from its parts. */
    public static Row row(String name, boolean enabled, Supplier<List<String>> consequences,
                          java.util.function.Consumer<Boolean> save) {
        return new Row() {
            @Override public String name() { return name; }
            @Override public boolean enabled() { return enabled; }
            @Override public List<String> consequences() { return consequences.get(); }
            @Override public void save(boolean value) { save.accept(value); }
        };
    }

    /**
     * Makes {@code modelColumn} of {@code table} toggle its row. {@code what} names the record kind ("Auth Provider");
     * while {@code editable} is false a click only shows {@code lockedText}.
     */
    public static void install(JTable table, int modelColumn, String what, BooleanSupplier editable, String lockedText,
                               IntFunction<Optional<Row>> rowAt, Runnable refresh) {
        table.putClientProperty(COLUMN_KEY, modelColumn);
        IntFunction<Runnable> forView = viewRow -> () -> {
            if (viewRow < 0) return;
            if (!editable.getAsBoolean()) {
                Toast.show(table, lockedText);
                return;
            }
            rowAt.apply(table.convertRowIndexToModel(viewRow)).ifPresent(row -> toggle(table, what, row, refresh));
        };
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 1 || !SwingUtilities.isLeftMouseButton(event)) return;
                int column = table.columnAtPoint(event.getPoint());
                if (column < 0 || table.convertColumnIndexToModel(column) != modelColumn) return;
                forView.apply(table.rowAtPoint(event.getPoint())).run();
            }
        });
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "corestra.toggleEnabled");
        table.getActionMap().put("corestra.toggleEnabled", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (table.isEnabled()) forView.apply(table.getSelectedRow()).run();
            }
        });
    }

    /**
     * Makes the painted switch in each list cell toggle its row. {@code inToggle} receives the row index and a point
     * relative to that cell; Space toggles the selected row.
     */
    public static void install(JList<?> list, String what, BooleanSupplier editable, String lockedText,
                               IntFunction<Optional<Row>> rowAt, BiPredicate<Integer, Point> inToggle,
                               Runnable refresh) {
        list.putClientProperty(LIST_HIT_KEY, inToggle);
        IntFunction<Runnable> forIndex = index -> () -> {
            if (index < 0) return;
            if (!editable.getAsBoolean()) {
                Toast.show(list, lockedText);
                return;
            }
            rowAt.apply(index).ifPresent(row -> toggle(list, what, row, refresh));
        };
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 1 || !SwingUtilities.isLeftMouseButton(event)) return;
                int index = list.locationToIndex(event.getPoint());
                Rectangle cell = index < 0 ? null : list.getCellBounds(index, index);
                if (cell == null || !cell.contains(event.getPoint())) return;
                Point relative = new Point(event.getX() - cell.x, event.getY() - cell.y);
                if (inToggle.test(index, relative)) forIndex.apply(index).run();
            }
        });
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0),
                "corestra.toggleEnabled");
        list.getActionMap().put("corestra.toggleEnabled", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (list.isEnabled()) forIndex.apply(list.getSelectedIndex()).run();
            }
        });
    }

    /** Flips {@code row}: on saves at once, off asks first. Returns true when it was saved; refresh runs either way. */
    public static boolean toggle(Component anchor, String what, Row row, Runnable refresh) {
        boolean enable = !row.enabled();
        if (!enable && !confirm.test(anchor, disableMessage(what, row.name(), row.consequences()))) return false;
        try {
            row.save(enable);
            Toast.success(anchor, (enable ? "Enabled " : "Disabled ") + ChooserPopup.clip(row.name(), 80));
            return true;
        } catch (IllegalArgumentException | IllegalStateException refused) {
            Toast.error(anchor, "Cannot " + (enable ? "enable " : "disable ") + ChooserPopup.clip(row.name(), 60)
                    + ": " + refused.getMessage());
            return false;
        } finally {
            if (refresh != null) refresh.run(); // shows the stored value again (reverts the cell on failure)
        }
    }

    /**
     * Drawer header checkbox: unticking asks like the table does while {@code message} returns text (null = no ask,
     * e.g. a new or already-disabled record); Cancel ticks it again.
     */
    public static void confirmUntick(JCheckBox box, Supplier<String> message) {
        box.addActionListener(event -> {
            if (box.isSelected()) return;
            String text = message.get();
            if (text != null && !confirm.test(box, text)) box.setSelected(true);
        });
    }

    /** The confirmation text: what is disabled, then one "• " line per consequence. */
    public static String disableMessage(String what, String name, List<String> consequences) {
        StringBuilder text = new StringBuilder("Disable ").append(what).append(" \"").append(name).append("\"?");
        List<String> lines = consequences == null ? List.of() : consequences;
        if (!lines.isEmpty()) {
            text.append("\n");
            for (String line : lines) text.append("\n• ").append(line);
        }
        return text.toString();
    }

    /** At most five names, then "+N more". */
    public static String names(Collection<String> names) {
        List<String> all = new ArrayList<>(names);
        String shown = String.join(", ", all.subList(0, Math.min(MAX_NAMES, all.size())));
        return all.size() > MAX_NAMES ? shown + " +" + (all.size() - MAX_NAMES) + " more" : shown;
    }
}
