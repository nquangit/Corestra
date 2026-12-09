package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;

final class EvaluationProfilesPanel extends JPanel implements AccessTabPanel {
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;

    EvaluationProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(8, 8));
        this.controller = controller;
        this.tableModel = new DefaultTableModel(
                new Object[]{"Name", "Allow", "Deny", "Sensitive", "Masked", "Enabled", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int column) {
                return column == 5 ? Boolean.class : column >= 1 && column <= 4 ? Integer.class : Object.class;
            }
        };
        this.table = AccessTables.table(tableModel, "Right-click to add an evaluation profile");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(6));
        RowActions.on(table)
                .add("Add evaluation profile", () -> showEditor(null))
                .edit(() -> selectedProfile().ifPresent(this::showEditor))
                .item("Duplicate", () -> selectedProfile().ifPresent(profile -> AccessTables.duplicate(
                        table, 6, "Evaluation Profile",
                        () -> controller.duplicateEvaluationProfile(profile.id()).id(), this::refresh)))
                .separator()
                .remove("Delete", () -> selectedProfile().ifPresent(this::deleteProfile))
                .clearAll("evaluation profiles", this::deleteAllProfiles)
                .install();

        add(new JScrollPane(table), BorderLayout.CENTER);
        refresh();
    }

    private void showEditor(EvaluationProfile existing) {
        EvaluationProfileFormPanel form = new EvaluationProfileFormPanel(existing == null
                ? null
                : EvaluationProfileFormModel.from(existing));
        while (FormDialogs.showForm(this, form, existing == null ? "Add Evaluation Profile" : "Edit Evaluation Profile")) {
            try {
                controller.saveEvaluationProfile(existing == null ? "" : existing.id(), form.toModel());
                refresh();
                return;
            } catch (IllegalArgumentException exception) {
                MessageDialogs.showMessageDialog(this, exception.getMessage(),
                        "Invalid Evaluation Profile", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void deleteProfile(EvaluationProfile profile) {
        int result = MessageDialogs.showConfirmDialog(
                this,
                "Delete evaluation profile \"" + profile.name() + "\"?",
                "Delete Evaluation Profile",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            controller.deleteEvaluationProfile(profile.id());
            refresh();
        }
    }

    /** Clear all: deletes every profile like Delete does, skipping refused ones. */
    void deleteAllProfiles() {
        BulkDelete.each(this, "Cannot delete Evaluation Profile", controller.evaluationProfiles(), EvaluationProfile::name,
                profile -> controller.deleteEvaluationProfile(profile.id()));
        refresh();
    }

    private java.util.Optional<EvaluationProfile> selectedProfile() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 6);
        return controller.evaluationProfile(id);
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    private void refresh() {
        tableModel.setRowCount(0);
        for (EvaluationProfile profile : controller.evaluationProfiles()) {
            tableModel.addRow(new Object[]{
                    profile.name(),
                    profile.allowIndicators().size(),
                    profile.denyIndicators().size(),
                    profile.sensitiveFieldRules().size(),
                    profile.maskedFieldRules().size(),
                    profile.enabled(),
                    profile.id()});
        }
    }

    private static final class EvaluationProfileFormPanel extends JPanel {
        private final JTextField name = new JTextField();
        private final JCheckBox enabled = new JCheckBox("Enabled", true);
        private final JTextArea allowIndicators = textArea();
        private final JTextArea denyIndicators = textArea();
        private final JTextArea sensitiveRules = textArea();
        private final JTextArea maskingRules = textArea();

        EvaluationProfileFormPanel(EvaluationProfileFormModel model) {
            super(new BorderLayout(8, 8));
            EvaluationProfileFormModel initial = model == null
                    ? new EvaluationProfileFormModel("New Evaluation Profile", true,
                    java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of())
                    : model;
            name.setText(initial.name());
            enabled.setSelected(initial.enabled());
            allowIndicators.setText(EvaluationProfileFormModel.indicatorsText(initial.allowIndicators()));
            denyIndicators.setText(EvaluationProfileFormModel.indicatorsText(initial.denyIndicators()));
            sensitiveRules.setText(EvaluationProfileFormModel.sensitiveRulesText(initial.sensitiveFieldRules()));
            maskingRules.setText(EvaluationProfileFormModel.maskingRulesText(initial.maskedFieldRules()));

            JPanel fields = new JPanel(new BorderLayout(6, 0));
            fields.add(new JLabel("Name"), BorderLayout.WEST);
            fields.add(name, BorderLayout.CENTER);
            fields.add(enabled, BorderLayout.EAST);

            allowIndicators.setToolTipText("One per line: TYPE|selector|expected value|name");
            denyIndicators.setToolTipText(allowIndicators.getToolTipText());
            sensitiveRules.setToolTipText("One per line: $.json.path|name");
            maskingRules.setToolTipText("One per line: $.json.path|masked value pattern|name");
            JPanel rules = new JPanel(new GridLayout(2, 2, 6, 6));
            rules.add(labelled("Allow Indicators", allowIndicators));
            rules.add(labelled("Deny Indicators", denyIndicators));
            rules.add(labelled("Sensitive Fields", sensitiveRules));
            rules.add(labelled("Masking Rules", maskingRules));

            add(fields, BorderLayout.NORTH);
            add(rules, BorderLayout.CENTER);
            setPreferredSize(new Dimension(820, 460));
        }

        EvaluationProfileFormModel toModel() {
            return new EvaluationProfileFormModel(
                    name.getText(),
                    enabled.isSelected(),
                    EvaluationProfileFormModel.parseIndicators(allowIndicators.getText(), "allow"),
                    EvaluationProfileFormModel.parseIndicators(denyIndicators.getText(), "deny"),
                    EvaluationProfileFormModel.parseSensitiveRules(sensitiveRules.getText()),
                    EvaluationProfileFormModel.parseMaskingRules(maskingRules.getText()));
        }

        private static JTextArea textArea() {
            JTextArea area = new JTextArea(6, 30);
            area.setLineWrap(false);
            return area;
        }

        private static JPanel labelled(String title, JTextArea area) {
            JPanel panel = new JPanel(new BorderLayout());
            panel.setBorder(BorderFactory.createTitledBorder(title));
            panel.add(new JScrollPane(area), BorderLayout.CENTER);
            return panel;
        }
    }
}
