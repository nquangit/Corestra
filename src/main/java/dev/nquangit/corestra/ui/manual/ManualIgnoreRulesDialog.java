package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Compare › Ignore rules: built-ins (read-only) and project rules, with hit counts from the current flow. */
public final class ManualIgnoreRulesDialog {
    private ManualIgnoreRulesDialog() { }

    /** Returns the edited user rules, or empty when cancelled. */
    static Optional<List<ManualIgnoreRules.Rule>> show(Component parent, List<ManualIgnoreRules.Rule> rules, int[] hits) {
        return show(parent, rules, hits, "Compare · Ignore rules (project)", "Ignored fields stay visible (struck through) in the diff; "
                + "they only stop counting for grouping. Hits count this flow's retained responses.");
    }

    /** Same editor for another feature's rules (Access owner diff), with its own title and note. */
    public static Optional<List<ManualIgnoreRules.Rule>> show(Component parent, List<ManualIgnoreRules.Rule> rules, int[] hits,
                                                             String title, String note) {
        Model model = new Model(rules, hits);
        JTable table = EmptyHint.table(model, "No rules.");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        UndoSlot undo = new UndoSlot();
        RowActions.on(table)
                .add("Add rule…", () -> edit(table, null).ifPresent(model::add))
                .edit("Edit…", () -> {
                    int row = table.getSelectedRow();
                    if (row < 0 || model.rows.get(row).builtIn()) return;
                    edit(table, model.rows.get(row)).ifPresent(r -> model.replace(row, r));
                })
                .item("Duplicate", () -> {
                    int row = table.getSelectedRow();
                    if (row >= 0) model.add(new ManualIgnoreRules.Rule(model.rows.get(row).where(), model.rows.get(row).pattern(), false));
                })
                .remove(() -> {
                    int row = table.getSelectedRow();
                    if (row < 0 || model.rows.get(row).builtIn()) return;
                    var rule = model.rows.get(row); var count = model.hits.get(row);
                    model.remove(row);
                    undo.offer(table, "Removed ignore rule " + rule.pattern(), () -> model.insert(Math.min(row, model.rows.size()), rule, count));
                })
                .undo(undo)
                .install();
        JPanel content = new JPanel(new BorderLayout(0, 4));
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(760, 220));
        content.add(scroll, BorderLayout.CENTER);
        content.add(new WrappedText("Right-click to add, duplicate or remove; double-click to edit. Built-in rules cannot be changed. " + note), BorderLayout.SOUTH);
        if (!FormDialogs.showForm(parent, content, title)) return Optional.empty();
        return Optional.of(model.rows.stream().filter(r -> !r.builtIn()).toList());
    }

    private static Optional<ManualIgnoreRules.Rule> edit(Component parent, ManualIgnoreRules.Rule current) {
        JComboBox<ManualIgnoreRules.Where> where = new JComboBox<>(ManualIgnoreRules.Where.values());
        JTextField pattern = new JTextField(40);
        if (current != null) { where.setSelectedItem(current.where()); pattern.setText(current.pattern()); }
        else { where.setSelectedItem(ManualIgnoreRules.Where.JSON_PATH); pattern.setText("$."); }
        JPanel form = new JPanel(new BorderLayout(4, 4));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        row.add(new JLabel("Where")); row.add(where); row.add(new JLabel("Pattern")); row.add(pattern);
        form.add(row, BorderLayout.NORTH);
        form.add(new WrappedText("JSON key and Body regex are regular expressions; JSON path is exact ($.a.b, [*] for any element); "
                + "Header is a comma-separated list of names."), BorderLayout.CENTER);
        while (FormDialogs.showForm(parent, form, current == null ? "Add ignore rule" : "Edit ignore rule")) {
            try {
                return Optional.of(new ManualIgnoreRules.Rule((ManualIgnoreRules.Where) where.getSelectedItem(), pattern.getText(), false).validated());
            } catch (RuntimeException invalid) {
                MessageDialogs.showMessageDialog(parent, invalid.getMessage(), "Ignore rule", JOptionPane.ERROR_MESSAGE);
            }
        }
        return Optional.empty();
    }

    private static final class Model extends AbstractTableModel {
        final List<ManualIgnoreRules.Rule> rows;
        final List<Integer> hits = new ArrayList<>();

        Model(List<ManualIgnoreRules.Rule> rules, int[] counts) {
            rows = new ArrayList<>(rules);
            for (int i = 0; i < rules.size(); i++) hits.add(i < counts.length ? counts[i] : null);
        }
        void add(ManualIgnoreRules.Rule rule) { insert(rows.size(), rule, null); }
        void insert(int row, ManualIgnoreRules.Rule rule, Integer count) { rows.add(row, rule); hits.add(row, count); fireTableDataChanged(); }
        void replace(int row, ManualIgnoreRules.Rule rule) { rows.set(row, rule); hits.set(row, null); fireTableRowsUpdated(row, row); }
        void remove(int row) { rows.remove(row); hits.remove(row); fireTableDataChanged(); }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 4; }
        @Override public String getColumnName(int column) { return new String[]{"Where", "Pattern", "Scope", "Hits in this flow"}[column]; }
        @Override public Object getValueAt(int row, int column) {
            var rule = rows.get(row);
            return switch (column) {
                case 0 -> rule.where().toString();
                case 1 -> rule.pattern();
                case 2 -> rule.builtIn() ? "Built-in" : "Project";
                default -> hits.get(row) == null ? "after save" : hits.get(row);
            };
        }
    }
}
