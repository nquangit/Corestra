package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.http.transform.TransformGroup;
import dev.nquangit.corestra.http.transform.TransformGroups;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.ThemeChanges;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Project transform groups: named transform chains that any extract/inject chain reuses with one
 * {@code group:NAME} line. Changes are saved to the Burp project immediately.
 */
public final class TransformGroupsDialog {
    private static final String NAME_RULE = "letters, digits, '.', '_' or '-'";

    private TransformGroupsDialog() {
    }

    /** Opens the groups in a dialog, for a rule's transform editor. */
    public static void show(Component parent) {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new WrappedText("Saved in this Burp project (and in Project export). Use a group in any transform "
                + "chain with one line group:NAME; editing the group changes every rule that uses it.", 640), BorderLayout.NORTH);
        JPanel groups = panel();
        groups.setPreferredSize(new Dimension(660, 300));
        panel.add(groups, BorderLayout.CENTER);
        MessageDialogs.showMessageDialog(parent, panel, "Transform groups", JOptionPane.PLAIN_MESSAGE);
    }

    /** The project's groups as an editable table (Project > Transform groups and {@link #show}); read again whenever it is shown. */
    public static JPanel panel() {
        Model model = new Model();
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(460);
        Runnable create = () -> model.show(edit(table, "", List.of(), -1));
        var header = RowActions.on(table)
                .add("New group…", create)
                .edit(() -> {
                    int row = table.getSelectedRow();
                    if (row >= 0) model.show(edit(table, model.groups.get(row).name(), model.groups.get(row).transforms(), row));
                })
                .item("Duplicate", () -> {
                    int row = table.getSelectedRow();
                    if (row < 0) return;
                    TransformGroup source = model.groups.get(row);
                    List<TransformGroup> updated = new ArrayList<>(model.groups);
                    updated.add(row + 1, new TransformGroup(copyName(source.name(), model.groups), source.transforms()));
                    model.save(table, updated);
                })
                .copy("Copy reference", row -> TransformGroups.reference(model.groups.get(row).name()))
                .remove(() -> {
                    int row = table.getSelectedRow();
                    if (row < 0) return;
                    String name = model.groups.get(row).name();
                    if (!MessageDialogs.confirm(table, "Delete group " + name + "? Rules that use group:" + name
                            + " will fail until you create it again.", "Delete transform group", "Delete group", "Keep")) return;
                    List<TransformGroup> updated = new ArrayList<>(model.groups);
                    updated.remove(row);
                    model.save(table, updated);
                })
                .install()
                .headerBar("Groups");
        table.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && table.isShowing()) model.reload();
        });
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(header, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(table, "No transform groups yet. A group is a chain of transforms that any rule reuses with one line.",
                EmptyHint.action("+ New group", create)), BorderLayout.CENTER);
        return panel;
    }

    /**
     * Asks for a group name and saves {@code transforms} as a new group.
     *
     * @return the saved group, or null when cancelled
     */
    public static TransformGroup saveAs(Component parent, List<String> transforms) {
        return edit(parent, "", transforms, -1);
    }

    /** Name + chain form that saves the group; null when cancelled. {@code index} is the edited group, or -1. */
    private static TransformGroup edit(Component parent, String initialName, List<String> initialTransforms, int index) {
        JTextField name = new JTextField(initialName, 24);
        JTextArea transforms = new JTextArea(String.join("\n", initialTransforms), 8, 48);
        WrappedText problem = new WrappedText("", 440);
        ThemeChanges.foreground(problem, () -> UiPalette.Tone.BAD.foreground());
        problem.setVisible(false);
        JPanel form = new JPanel(new BorderLayout(0, 6));
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.add(new JLabel("Name"), BorderLayout.WEST);
        top.add(name, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.add(ValueTransformHelp.controls(transforms), BorderLayout.NORTH);
        bottom.add(problem, BorderLayout.CENTER);
        form.add(top, BorderLayout.NORTH);
        form.add(new JScrollPane(transforms), BorderLayout.CENTER);
        form.add(bottom, BorderLayout.SOUTH);
        String title = index < 0 ? "New transform group" : "Edit group " + initialName;
        while (FormDialogs.showForm(parent, form, title, "flowise.transformGroup")) {
            String chosen = name.getText().strip();
            List<String> lines = RuleEditorDialog.transformLines(transforms.getText());
            List<TransformGroup> groups = new ArrayList<>(TransformGroups.all());
            // Found again by name: "Groups ▾ › Manage groups…" in this form may have changed the list. Deleted there = added as new.
            int at = index < 0 ? -1 : java.util.stream.IntStream.range(0, groups.size())
                    .filter(i -> groups.get(i).name().equalsIgnoreCase(initialName)).findFirst().orElse(-1);
            String error = validate(chosen, lines, groups, at);
            if (error == null) {
                if (at >= 0 && !initialName.equalsIgnoreCase(chosen) && !MessageDialogs.confirm(parent,
                        "Rules refer to groups by name. Rules using group:" + initialName + " will fail until you update them.",
                        "Rename group", "Rename to " + chosen, "Keep editing")) continue;
                TransformGroup group = new TransformGroup(chosen, lines);
                if (at < 0) groups.add(group); else groups.set(at, group);
                try {
                    TransformGroups.save(groups);
                    return group;
                } catch (RuntimeException refused) {
                    error = "Not saved: " + refused.getMessage();
                }
            }
            problem.setText(error); // the form opens again with what was typed
            problem.setVisible(true);
        }
        return null;
    }

    /** Validation message, or null when the group can be saved. */
    static String validate(String name, List<String> transforms, List<TransformGroup> groups, int index) {
        if (name.isEmpty() || !name.matches("[A-Za-z0-9_.-]+")) return "Group name: use " + NAME_RULE + ".";
        for (int i = 0; i < groups.size(); i++) {
            if (i != index && groups.get(i).name().equalsIgnoreCase(name)) return "A group named " + name + " already exists.";
        }
        if (transforms.isEmpty()) return "Add at least one transform.";
        for (String line : transforms) {
            if (TransformGroups.isReference(line) && TransformGroups.referenceName(line).equalsIgnoreCase(name)) {
                return "A group cannot use itself.";
            }
        }
        return null;
    }

    /** {@code name-copy}, {@code name-copy2}, … not taken yet (group names allow no spaces). */
    static String copyName(String name, List<TransformGroup> groups) {
        List<String> taken = groups.stream().map(g -> g.name().toLowerCase(Locale.ROOT)).toList();
        String candidate = name + "-copy";
        for (int n = 2; taken.contains(candidate.toLowerCase(Locale.ROOT)); n++) candidate = name + "-copy" + n;
        return candidate;
    }

    /** One-line chain preview: {@code a → b → c}. */
    static String summary(List<String> transforms) {
        return String.join("  →  ", transforms);
    }

    private static final class Model extends AbstractTableModel {
        private List<TransformGroup> groups = TransformGroups.all();

        void reload() {
            groups = TransformGroups.all();
            fireTableDataChanged();
        }

        /** Shows the groups again when the form saved one. */
        void show(TransformGroup saved) {
            if (saved != null) reload();
        }

        void save(Component anchor, List<TransformGroup> updated) {
            try {
                TransformGroups.save(updated);
            } catch (RuntimeException refused) {
                MessageDialogs.showMessageDialog(anchor, "Not saved: " + refused.getMessage(), "Transform groups", JOptionPane.ERROR_MESSAGE);
            }
            reload();
        }

        @Override public int getRowCount() { return groups.size(); }
        @Override public int getColumnCount() { return 2; }
        @Override public String getColumnName(int column) { return column == 0 ? "Name" : "Transforms"; }
        @Override public Object getValueAt(int row, int column) {
            TransformGroup group = groups.get(row);
            return column == 0 ? group.name() : summary(group.transforms());
        }
    }
}
