package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.util.UniqueLabels;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.List;

final class DataProfilesPanel extends JPanel implements AccessTabPanel {
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;

    DataProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(8, 4));
        this.controller = controller;
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        tableModel = new DefaultTableModel(new Object[]{"Name", "Owner Auth", "Enabled", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int column) {
                return column == 2 ? Boolean.class : Object.class;
            }
        };
        table = AccessTables.table(tableModel, null);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(3));
        var actions = RowActions.on(table)
                .add("Add data profile", () -> showEditor(null))
                .edit(() -> selectedProfile().ifPresent(this::showEditor))
                .item("Duplicate", () -> duplicate(false))
                .item("Duplicate as blank template", () -> duplicate(true))
                .remove("Delete", () -> selectedProfile().ifPresent(this::deleteProfile))
                .clearAll("data profiles", this::deleteAllProfiles)
                .install();

        EnabledToggle.install(table, 2, "Data Profile", () -> true, "",
                modelRow -> controller.dataProfile((String) tableModel.getValueAt(modelRow, 3)).map(profile ->
                        EnabledToggle.row(profile.name(), profile.enabled(),
                                () -> DisableConsequences.dataProfile(profile.id(), controller.testCases()),
                                enabled -> controller.saveDataProfile(profile.id(),
                                        DataProfileFormModel.from(profile).withEnabled(enabled)))),
                this::refresh);
        add(actions.headerBar("Data profiles"), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No data profiles. Each holds the object ids one actor owns ({{data.*}}).",
                EmptyHint.action("+ Add data profile", () -> showEditor(null))), BorderLayout.CENTER);
        refresh();
    }

    void showEditor(DataProfile existing) {
        DataProfileFormPanel form = new DataProfileFormPanel(controller, existing == null
                ? null
                : DataProfileFormModel.from(existing));
        AccessDrawers.editor(this, existing == null ? "Add Data Profile" : "Edit " + existing.name(), form, List.of(),
                () -> controller.dataProfile(existing == null ? "" : existing.id()),
                () -> controller.saveDataProfile(existing == null ? "" : existing.id(), form.toModel()), this::refresh);
    }

    private void deleteProfile(DataProfile profile) {
        int result = MessageDialogs.showConfirmDialog(
                this,
                "Delete data profile \"" + profile.name() + "\"?",
                "Delete Data Profile",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            controller.deleteDataProfile(profile.id());
            refresh();
        }
    }

    private void duplicate(boolean blankValues) {
        selectedProfile().ifPresent(profile -> AccessTables.duplicate(table, 3, "Data Profile",
                () -> controller.duplicateDataProfile(profile.id(), blankValues).id(), this::refresh));
    }

    /** Clear all: deletes every profile like Delete does, skipping refused ones. */
    void deleteAllProfiles() {
        BulkDelete.each(this, "Cannot delete Data Profile", controller.dataProfiles(), DataProfile::name,
                profile -> controller.deleteDataProfile(profile.id()));
        refresh();
    }

    private java.util.Optional<DataProfile> selectedProfile() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 3);
        return controller.dataProfile(id);
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    private void refresh() {
        tableModel.setRowCount(0);
        for (DataProfile profile : controller.dataProfiles()) {
            tableModel.addRow(new Object[]{
                    profile.name(),
                    ownerName(profile.ownerAuthProfileId()),
                    profile.enabled(),
                    profile.id()});
        }
    }

    private String ownerName(String id) {
        if (id == null || id.isBlank()) return "";
        return controller.authProfile(id).map(AuthProfile::name).orElse("Missing profile");
    }

    private static final class DataProfileFormPanel extends JPanel {
        private final JTextField name = new JTextField();
        private final JComboBox<ComboItem> owner = new JComboBox<>();
        private final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", true);
        private final KeyValueTablePanel values;

        DataProfileFormPanel(AccessUiController controller, DataProfileFormModel model) {
            super(new BorderLayout(8, 8));
            DataProfileFormModel initial = model == null
                    ? new DataProfileFormModel("New Data Profile", "", true, java.util.Map.of())
                    : model;
            name.setText(initial.name());
            enabled.setSelected(initial.enabled());
            owner.addItem(new ComboItem("", "None"));
            List<AuthProfile> profiles = controller.activeAuthProfiles(initial.ownerAuthProfileId()).stream() // Anonymous owns nothing; keep a stored one
                    .filter(profile -> !profile.anonymous() || profile.id().equals(initial.ownerAuthProfileId())).toList();
            List<String> labels = UniqueLabels.of(profiles.stream().map(controller::label).toList());
            for (int index = 0; index < profiles.size(); index++) {
                owner.addItem(new ComboItem(profiles.get(index).id(), labels.get(index)));
            }
            String ownerId = initial.ownerAuthProfileId();
            if (ownerId != null && !ownerId.isBlank() && profiles.stream().noneMatch(profile -> profile.id().equals(ownerId))) {
                owner.addItem(new ComboItem(ownerId, "Missing profile"));
            }
            select(owner, ownerId);
            values = new KeyValueTablePanel(initial.values(), "data.");

            owner.setToolTipText("The actor who owns these objects (owner-vs-others rows use it)");
            setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
            add(Section.of("General", null, AccessUi.grid(2, "Name", name, "", enabled,
                    "Owner auth profile", owner)), BorderLayout.NORTH);
            add(Section.of("Values", "Referenced as {{data.<key>}} in templates and flows.", values), BorderLayout.CENTER);
        }

        DataProfileFormModel toModel() {
            ComboItem selected = (ComboItem) owner.getSelectedItem();
            return new DataProfileFormModel(
                    name.getText(),
                    selected == null ? "" : selected.id(),
                    enabled.isSelected(),
                    values.values());
        }

        private static void select(JComboBox<ComboItem> combo, String id) {
            for (int index = 0; index < combo.getItemCount(); index++) {
                if (combo.getItemAt(index).id().equals(id)) {
                    combo.setSelectedIndex(index);
                    return;
                }
            }
        }
    }

    private record ComboItem(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}
