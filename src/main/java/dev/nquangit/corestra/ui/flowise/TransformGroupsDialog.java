package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.http.transform.TransformGroup;
import dev.nquangit.corestra.http.transform.TransformGroups;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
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

    /** Opens the manager. */
    public static void show(Component parent) {
        Model model = new Model();
        JTable table = EmptyHint.table(model, "No transform groups yet. Right-click > New group, or use Groups > "
                + "Save these lines as group in a rule's transform editor.");
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(460);
        RowActions.on(table)
                .add("New group…", () -> {
                    TransformGroup created = edit(table, "", List.of(), model.groups, -1);
                    if (created != null) model.save(table, append(model.groups, created));
                })
                .edit(() -> {
                    int row = table.getSelectedRow();
                    if (row < 0) return;
                    TransformGroup edited = edit(table, model.groups.get(row).name(), model.groups.get(row).transforms(), model.groups, row);
                    if (edited != null) model.save(table, replace(model.groups, row, edited));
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
                    if (MessageDialogs.showConfirmDialog(table, "Delete group " + name + "? Rules that use group:" + name
                                    + " will fail until you recreate it.", "Delete transform group",
                            JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION) {
                        List<TransformGroup> updated = new ArrayList<>(model.groups);
                        updated.remove(row);
                        model.save(table, updated);
                    }
                })
                .install();
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new WrappedText("Saved in this Burp project (and in Project export). Use a group in any transform "
                + "chain with one line group:NAME; editing the group changes every rule that uses it.", 640), BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(660, 260));
        panel.add(scroll, BorderLayout.CENTER);
        MessageDialogs.showMessageDialog(parent, panel, "Transform groups", JOptionPane.PLAIN_MESSAGE);
    }

    /**
     * Asks for a group name and saves {@code transforms} as a new group.
     *
     * @return the saved group, or null when cancelled
     */
    public static TransformGroup saveAs(Component parent, List<String> transforms) {
        List<TransformGroup> groups = TransformGroups.all();
        TransformGroup created = edit(parent, "", transforms, groups, -1);
        if (created == null) return null;
        TransformGroups.save(append(groups, created));
        return created;
    }

    /** Name + chain form with validation; null when cancelled. {@code index} is the edited row, or -1. */
    private static TransformGroup edit(Component parent, String initialName, List<String> initialTransforms,
                                       List<TransformGroup> groups, int index) {
        JTextField name = new JTextField(initialName, 24);
        JTextArea transforms = new JTextArea(String.join("\n", initialTransforms), 8, 48);
        JPanel form = new JPanel(new BorderLayout(0, 6));
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.add(new JLabel("Name:"), BorderLayout.WEST);
        top.add(name, BorderLayout.CENTER);
        form.add(top, BorderLayout.NORTH);
        form.add(new JScrollPane(transforms), BorderLayout.CENTER);
        form.add(ValueTransformHelp.controls(transforms), BorderLayout.SOUTH);
        String title = index < 0 ? "New transform group" : "Edit group " + initialName;
        while (FormDialogs.showForm(parent, form, title)) {
            String error = validate(name.getText().strip(), RuleEditorDialog.transformLines(transforms.getText()), groups, index);
            if (error == null) {
                String chosen = name.getText().strip();
                if (index >= 0 && !groups.get(index).name().equalsIgnoreCase(chosen)
                        && MessageDialogs.showConfirmDialog(parent, "Rules refer to groups by name. Rules using group:"
                                + groups.get(index).name() + " will fail until you update them. Rename anyway?",
                        "Rename group", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
                    continue;
                }
                return new TransformGroup(chosen, RuleEditorDialog.transformLines(transforms.getText()));
            }
            MessageDialogs.showMessageDialog(parent, error, title, JOptionPane.ERROR_MESSAGE);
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

    private static List<TransformGroup> append(List<TransformGroup> groups, TransformGroup group) {
        List<TransformGroup> updated = new ArrayList<>(groups);
        updated.add(group);
        return updated;
    }

    private static List<TransformGroup> replace(List<TransformGroup> groups, int index, TransformGroup group) {
        List<TransformGroup> updated = new ArrayList<>(groups);
        updated.set(index, group);
        return updated;
    }

    private static final class Model extends AbstractTableModel {
        private List<TransformGroup> groups = TransformGroups.all();

        void save(Component anchor, List<TransformGroup> updated) {
            try {
                TransformGroups.save(updated);
            } catch (IllegalArgumentException exception) {
                MessageDialogs.showMessageDialog(anchor, exception.getMessage(), "Transform groups", JOptionPane.ERROR_MESSAGE);
                return;
            }
            groups = TransformGroups.all();
            fireTableDataChanged();
            Toast.show(anchor, "Saved transform groups");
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
