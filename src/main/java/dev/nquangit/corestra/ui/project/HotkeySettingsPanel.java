package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.AbstractCellEditor;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.EnumMap;
import java.util.EventObject;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Edits every Corestra command hotkey: Enter or double-click records the next key press, Delete disables one.
 * Valid changes save at once (format only, duplicates are allowed; a Toast offers Undo); invalid rows stay red and
 * unsaved, the rest of the page keeps saving.
 */
public final class HotkeySettingsPanel extends JPanel {
    static final int ACTION = 0, WHERE = 1, SHORTCUT = 2, DEFAULT = 3;
    private static final List<HotkeyAction> ACTIONS = List.of(HotkeyAction.values());

    private final Map<HotkeyAction, String> saved = new EnumMap<>(HotkeyAction.class);
    private final Map<HotkeyAction, String> edited = new EnumMap<>(HotkeyAction.class);
    private Map<HotkeyAction, String> errors = Map.of();
    private final Model model = new Model();
    final JTable table = new JTable(model);
    final FilterField filter = new FilterField("Filter shortcuts", this, text -> showMatches());
    private UiPalette.Tone statusTone = UiPalette.Tone.OK;
    private final JButton revert = StyledButton.neutral("Revert");
    private final JLabel status = new JLabel(" ") {
        @Override public Color getForeground() { return statusTone == null ? super.getForeground() : statusTone.foreground(); }
    };
    private final Consumer<Map<HotkeyAction, String>> onSave;

    /**
     * @param initial hotkeys shown at start
     * @param onSave  saves and applies validated (normalized) hotkeys
     */
    public HotkeySettingsPanel(Map<HotkeyAction, String> initial, Consumer<Map<HotkeyAction, String>> onSave) {
        super(new BorderLayout(0, 8));
        this.onSave = Objects.requireNonNull(onSave, "onSave");
        saved.putAll(Hotkeys.defaults());
        saved.putAll(Objects.requireNonNull(initial, "initial"));
        edited.putAll(saved);

        add(new WrappedText("Enter or double-click a shortcut, then press the keys (Esc cancels; Backspace disables). "
                + "Burp-wide keys need Ctrl, Alt or Meta plus a letter, digit or F1-F24. Keys inside Corestra tabs need "
                + "Ctrl, Alt or Meta unless they are F1-F24. A blank shortcut turns the action off.", 760), BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new Renderer());
        table.getColumnModel().getColumn(ACTION).setPreferredWidth(300);
        table.getColumnModel().getColumn(WHERE).setPreferredWidth(130);
        table.getColumnModel().getColumn(SHORTCUT).setPreferredWidth(170);
        table.getColumnModel().getColumn(DEFAULT).setPreferredWidth(150);
        table.getColumnModel().getColumn(SHORTCUT).setCellEditor(new CaptureEditor());
        javax.swing.table.TableRowSorter<Model> sorter = new javax.swing.table.TableRowSorter<>(model);
        for (int column = 0; column < model.getColumnCount(); column++) sorter.setSortable(column, false); // grouped by place
        table.setRowSorter(sorter);
        TableHeaderBar header = RowActions.on(table)
                .edit("Record shortcut…", () -> edit(table.getSelectedRow()))
                .item("Type shortcut…", this::typeSelected)
                .item("Reset to default", () -> set(selectedRow(), selected().defaultCombo()))
                .remove("Disable", () -> set(selectedRow(), ""))
                .install()
                .headerBar("Shortcuts")
                .addTrailing(filter);
        JPanel tablePanel = new JPanel(new BorderLayout());
        tablePanel.add(header, BorderLayout.NORTH);
        tablePanel.add(new JScrollPane(table), BorderLayout.CENTER);
        add(tablePanel, BorderLayout.CENTER);

        revert.addActionListener(event -> { stopEditing(); edited.putAll(saved); changed(); });
        JButton defaults = StyledButton.neutral("All defaults");
        defaults.addActionListener(event -> { stopEditing(); edited.putAll(Hotkeys.defaults()); changed(); });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(revert);
        buttons.add(defaults);
        buttons.add(status);
        add(buttons, BorderLayout.SOUTH);
        showState();
        if (errors.isEmpty()) showStatus("Changes save automatically", UiPalette.Tone.MUTED);
    }

    /**
     * What to save: {@code saved} with every valid edited row replaced by its normalized combo; invalid rows keep
     * their saved value.
     */
    static Map<HotkeyAction, String> mergeValid(Map<HotkeyAction, String> saved, Map<HotkeyAction, String> edited) {
        Map<HotkeyAction, String> merged = new EnumMap<>(HotkeyAction.class);
        merged.putAll(saved);
        merged.putAll(Hotkeys.validate(edited).normalized());
        return merged;
    }

    /** Saves every valid edited row (no-op when nothing valid changed); invalid rows stay edited and red. */
    private void autosave() {
        Map<HotkeyAction, String> merged = mergeValid(saved, edited);
        if (merged.equals(saved)) return;
        Map<HotkeyAction, String> previous = new EnumMap<>(saved);
        persist(merged);
        Toast.show(this, UiPalette.Tone.OK, "Hotkeys saved. New keys work now.", "Undo", () -> {
            stopEditing();
            edited.putAll(previous);
            persist(previous);
            changed();
        });
    }

    private void persist(Map<HotkeyAction, String> keys) {
        onSave.accept(new EnumMap<>(keys));
        saved.clear(); saved.putAll(keys);
        // Valid rows now show their normalized form; invalid ones keep what the user typed.
        Hotkeys.validate(edited).normalized().forEach(edited::put);
    }

    /** The shortcut being edited for {@code action} (unsaved). */
    String shortcut(HotkeyAction action) {
        return edited.get(action);
    }

    /** Sets the edited shortcut of {@code row}, as recorded or typed (normalized on save). */
    void set(int row, String combo) {
        if (row < 0) return;
        edited.put(ACTIONS.get(row), combo == null ? "" : combo.strip());
        changed();
    }

    /** The selected row of {@link #ACTIONS}, or -1. */
    private int selectedRow() {
        int row = table.getSelectedRow();
        return row < 0 ? -1 : table.convertRowIndexToModel(row);
    }

    private HotkeyAction selected() {
        return ACTIONS.get(Math.max(0, selectedRow()));
    }

    private void showMatches() {
        stopEditing();
        String text = filter.filter();
        ((javax.swing.table.TableRowSorter<?>) table.getRowSorter()).setRowFilter(text.isEmpty() ? null : new javax.swing.RowFilter<Object, Object>() {
            @Override public boolean include(Entry<?, ?> row) {
                for (int column = 0; column < DEFAULT; column++) {
                    if (row.getStringValue(column).toLowerCase(java.util.Locale.ROOT).contains(text)) return true;
                }
                return false;
            }
        });
        filter.setCount(table.getRowCount(), model.getRowCount());
    }

    private void edit(int row) {
        if (row >= 0) table.editCellAt(row, SHORTCUT);
        if (table.getEditorComponent() != null) table.getEditorComponent().requestFocusInWindow();
    }

    private void typeSelected() {
        int row = selectedRow();
        if (row < 0) return;
        HotkeyAction action = ACTIONS.get(row);
        String typed = MessageDialogs.showInputDialog(this, "Shortcut for " + action.label()
                + " (e.g. Ctrl+Alt+F; blank turns it off):", edited.get(action));
        if (typed != null) set(row, typed);
    }

    private void stopEditing() {
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
    }

    /** Saves valid changes, re-validates for the row colors and shows the save state. */
    private void changed() {
        autosave();
        showState();
    }

    private void showState() {
        errors = Hotkeys.validate(edited).errors();
        model.fireTableRowsUpdated(0, model.getRowCount() - 1); // keeps the selection
        revert.setEnabled(!errors.isEmpty());
        revert.setToolTipText(errors.isEmpty() ? "Nothing to revert: every shortcut shown is saved"
                : "Drop the shortcuts shown in red and show the saved ones");
        if (!errors.isEmpty()) {
            Map.Entry<HotkeyAction, String> first = errors.entrySet().iterator().next();
            showStatus(errors.size() + " invalid shortcut(s), shown in red and not saved. " + first.getKey().label() + ": "
                    + first.getValue(), UiPalette.Tone.BAD);
        } else {
            showStatus("✓ Saved", UiPalette.Tone.OK);
        }
    }

    private void showStatus(String text, UiPalette.Tone tone) {
        statusTone = tone;
        status.setText(text);
    }

    private final class Model extends AbstractTableModel {
        private static final String[] COLUMNS = {"Action", "Where", "Shortcut", "Default"};

        @Override public int getRowCount() { return ACTIONS.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public boolean isCellEditable(int row, int column) { return column == SHORTCUT; }

        @Override public Object getValueAt(int row, int column) {
            HotkeyAction action = ACTIONS.get(row);
            return switch (column) {
                case ACTION -> action.label();
                case WHERE -> action.group();
                case SHORTCUT -> edited.get(action);
                default -> action.defaultCombo();
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            if (column == SHORTCUT) set(row, (String) value);
        }
    }

    /** Shows each group name once, invalid (unsaved) shortcuts in red with the reason as tooltip. */
    private final class Renderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean focus, int row, int column) {
            HotkeyAction action = ACTIONS.get(t.convertRowIndexToModel(row));
            Object shown = value;
            if (column == WHERE && row > 0 && value.equals(t.getValueAt(row - 1, WHERE))) shown = "";
            if (column == SHORTCUT && "".equals(value)) shown = "(off)";
            JLabel label = (JLabel) super.getTableCellRendererComponent(t, shown, isSelected, focus, row, column);
            String error = errors.get(action);
            label.setToolTipText(Tooltips.text(column == SHORTCUT && error != null ? error : null));
            if (column == SHORTCUT && error != null) {
                label.setForeground(UiPalette.Tone.BAD.foreground());
            } else if (!isSelected) {
                label.setForeground(column == DEFAULT || "(off)".equals(shown)
                        ? UiPalette.muted() : t.getForeground());
            }
            return label;
        }
    }

    /** Records the next key press as the shortcut; Esc cancels, Backspace (no modifier) disables. */
    private final class CaptureEditor extends AbstractCellEditor implements TableCellEditor {
        private final JTextField field = new JTextField();
        private String value = "";

        private CaptureEditor() {
            field.setEditable(false);
            field.setFocusTraversalKeysEnabled(false); // Tab and Shift+Tab may be recorded too
            field.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent event) {
                    event.consume();
                    int code = event.getKeyCode();
                    int modifiers = event.getModifiersEx() & (KeyEvent.CTRL_DOWN_MASK | KeyEvent.ALT_DOWN_MASK
                            | KeyEvent.SHIFT_DOWN_MASK | KeyEvent.META_DOWN_MASK);
                    if (modifiers == 0 && code == KeyEvent.VK_ESCAPE) { cancelCellEditing(); return; }
                    if (modifiers == 0 && code == KeyEvent.VK_BACK_SPACE) { value = ""; stopCellEditing(); return; }
                    String combo = Hotkeys.fromKeyEvent(modifiers, code);
                    if (combo == null) {
                        String held = Hotkeys.fromKeyEvent(modifiers, KeyEvent.VK_A);
                        field.setText(isModifier(code) && held != null
                                ? held.substring(0, held.length() - 1) + "…" : "Unsupported key — try another");
                        return;
                    }
                    value = combo;
                    stopCellEditing();
                }
                @Override public void keyTyped(KeyEvent event) { event.consume(); }
                @Override public void keyReleased(KeyEvent event) { event.consume(); }
            });
        }

        private static boolean isModifier(int code) {
            return code == KeyEvent.VK_CONTROL || code == KeyEvent.VK_ALT || code == KeyEvent.VK_SHIFT
                    || code == KeyEvent.VK_META || code == KeyEvent.VK_ALT_GRAPH;
        }

        @Override public Component getTableCellEditorComponent(JTable t, Object current, boolean isSelected, int row, int column) {
            value = Objects.toString(current, "");
            field.setText("Press keys…");
            return field;
        }

        @Override public Object getCellEditorValue() { return value; }

        @Override public boolean isCellEditable(EventObject event) {
            // Double-click or Enter (RowActions edit); a single click only selects the row.
            return !(event instanceof java.awt.event.MouseEvent mouse) || mouse.getClickCount() >= 2;
        }
    }
}
