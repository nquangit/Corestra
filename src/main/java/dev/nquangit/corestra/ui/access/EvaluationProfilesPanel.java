package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.evaluate.IndicatorType;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.List;

final class EvaluationProfilesPanel extends JPanel implements AccessTabPanel {
    static final PipeRows.Format INDICATORS = PipeRows.Format.lines(
            PipeRows.Column.choice("Type", IndicatorType.class, "what the indicator checks"),
            PipeRows.Column.text("Selector", "JSON path or header name; blank for body/status checks"),
            PipeRows.Column.text("Expected", "expected value (status codes: comma list)"),
            PipeRows.Column.text("Name", "blank = the type"));
    static final PipeRows.Format SENSITIVE = PipeRows.Format.lines(
            PipeRows.Column.text("JSON path", "field that must not be returned to the wrong actor"),
            PipeRows.Column.text("Name", "blank = the path"));
    static final PipeRows.Format MASKING = PipeRows.Format.lines(
            PipeRows.Column.text("JSON path", "field that must be masked"),
            PipeRows.Column.text("Masked pattern", "regex a masked value matches; blank = \\*+"),
            PipeRows.Column.text("Name", "blank = the path"));

    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;

    EvaluationProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(8, 4));
        this.controller = controller;
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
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
        this.table = AccessTables.table(tableModel, null);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(6));
        var actions = RowActions.on(table)
                .add("Add evaluation profile", () -> showEditor(null))
                .edit(() -> selectedProfile().ifPresent(this::showEditor))
                .item("Duplicate", () -> selectedProfile().ifPresent(profile -> AccessTables.duplicate(
                        table, 6, "Evaluation Profile",
                        () -> controller.duplicateEvaluationProfile(profile.id()).id(), this::refresh)))
                .remove("Delete", () -> selectedProfile().ifPresent(this::deleteProfile))
                .clearAll("evaluation profiles", this::deleteAllProfiles)
                .install();

        add(actions.headerBar("Evaluation profiles"), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No evaluation profiles. They add allow/deny indicators and sensitive-field checks"
                        + " to verdicts.", EmptyHint.action("+ Add evaluation profile", () -> showEditor(null))),
                BorderLayout.CENTER);
        refresh();
    }

    private void showEditor(EvaluationProfile existing) {
        EvaluationProfileForm form = new EvaluationProfileForm(existing == null
                ? null
                : EvaluationProfileFormModel.from(existing));
        AccessDrawers.editor(this, existing == null ? "Add Evaluation Profile" : "Edit " + existing.name(),
                null, form.sections(), () -> controller.evaluationProfile(existing == null ? "" : existing.id()),
                () -> controller.saveEvaluationProfile(existing == null ? "" : existing.id(), form.toModel()),
                this::refresh);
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

    /** The drawer form: General plus one structured rule table per list. */
    static final class EvaluationProfileForm {
        private final JTextField name = new JTextField(24);
        private final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", true);
        private final PipeRowsEditor allowIndicators = new PipeRowsEditor(INDICATORS, "No allow indicators.");
        private final PipeRowsEditor denyIndicators = new PipeRowsEditor(INDICATORS, "No deny indicators.");
        private final PipeRowsEditor sensitiveRules = new PipeRowsEditor(SENSITIVE, "No sensitive fields.");
        private final PipeRowsEditor maskingRules = new PipeRowsEditor(MASKING, "No masking rules.");

        EvaluationProfileForm(EvaluationProfileFormModel model) {
            EvaluationProfileFormModel initial = model == null
                    ? new EvaluationProfileFormModel("New Evaluation Profile", true,
                    List.of(), List.of(), List.of(), List.of())
                    : model;
            name.setText(initial.name());
            enabled.setSelected(initial.enabled());
            allowIndicators.setText(EvaluationProfileFormModel.indicatorsText(initial.allowIndicators()));
            denyIndicators.setText(EvaluationProfileFormModel.indicatorsText(initial.denyIndicators()));
            sensitiveRules.setText(EvaluationProfileFormModel.sensitiveRulesText(initial.sensitiveFieldRules()));
            maskingRules.setText(EvaluationProfileFormModel.maskingRulesText(initial.maskedFieldRules()));
        }

        List<Drawer.Section> sections() {
            JPanel enabledBox = new JPanel(new BorderLayout());
            enabledBox.add(enabled, BorderLayout.WEST);
            return List.of(
                    new Drawer.Section("General", null, page(Section.of("General", null,
                            AccessUi.grid(1, "Name", name, "", enabledBox)))),
                    new Drawer.Section("Indicators", "Allow", () -> count(allowIndicators), page(Section.of(
                            "Allow indicators", "A response matching these looks like access was granted.", allowIndicators))),
                    new Drawer.Section("Indicators", "Deny", () -> count(denyIndicators), page(Section.of(
                            "Deny indicators", "A response matching these looks like access was refused.", denyIndicators))),
                    new Drawer.Section("Data exposure", "Sensitive fields", () -> count(sensitiveRules), page(Section.of(
                            "Sensitive fields", "Fields that must not reach another actor.", sensitiveRules))),
                    new Drawer.Section("Data exposure", "Masking", () -> count(maskingRules), page(Section.of(
                            "Masking rules", "Fields that may appear only masked.", maskingRules))));
        }

        EvaluationProfileFormModel toModel() {
            return new EvaluationProfileFormModel(
                    name.getText(),
                    enabled.isSelected(),
                    EvaluationProfileFormModel.parseIndicators(rules("Allow indicators", allowIndicators), "allow"),
                    EvaluationProfileFormModel.parseIndicators(rules("Deny indicators", denyIndicators), "deny"),
                    EvaluationProfileFormModel.parseSensitiveRules(rules("Sensitive fields", sensitiveRules)),
                    EvaluationProfileFormModel.parseMaskingRules(rules("Masking rules", maskingRules)));
        }

        private static String rules(String what, PipeRowsEditor editor) {
            try {
                return editor.text();
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(what + ": " + exception.getMessage(), exception);
            }
        }

        private static String count(PipeRowsEditor editor) {
            int count = editor.ruleCount();
            return count == 0 ? null : String.valueOf(count);
        }

        private static JComponent page(JComponent content) {
            JPanel page = new JPanel(new BorderLayout());
            page.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
            page.add(content, BorderLayout.CENTER);
            return page;
        }
    }
}
