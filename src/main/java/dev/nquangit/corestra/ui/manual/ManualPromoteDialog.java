package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.manual.ManualPromotionPlanner;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Lane;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Mapping;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Plan;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Request;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.Component;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * "Promote to Access Testing…": the tester picks the expected result per actor and maps manual-only
 * variables; Create saves one disabled flow target (inline templates on) and one disabled matrix row per
 * actor with an Auth Profile. Nothing is sent.
 */
public final class ManualPromoteDialog {
    static final String DATA_KEY = "Data Profile key", STATIC = "Static value";

    private ManualPromoteDialog() { }

    /** What Create saved. */
    public record Result(AccessFlowTarget flowTarget, List<AccessTestCase> rows) { }

    /** Saves the plan through the existing Access controller. Refuses a plan that cannot be created. */
    public static Result apply(Plan plan, AccessUiController controller) {
        if (!plan.canCreate()) throw new IllegalArgumentException(plan.rows().isEmpty()
                ? "No actor has an Auth Profile; nothing to promote"
                : "Map the manual-only variables first: " + String.join(", ", plan.unmapped()));
        AccessFlowTarget target = controller.saveFlowTarget(controller
                .createFlowTargetFromFlow(plan.flow(), plan.targetStepId(), plan.overrides()).withInlineTemplates(true));
        List<AccessTestCase> rows = new ArrayList<>();
        for (ManualPromotionPlanner.Row row : plan.rows())
            rows.add(controller.addFlowTargetAsMatrixTarget(target, row.authProfileId(), row.dataProfileId(), row.expected(), row.name()));
        return new Result(target, List.copyOf(rows));
    }

    /**
     * Shows the dialog for {@code request} (its lanes' expected results and mappings are the defaults) and
     * applies the plan when the tester presses OK with every manual-only variable mapped.
     *
     * @return what was created, or empty when cancelled
     */
    public static Optional<Result> show(Component parent, Request request, AccessUiController controller) {
        Request current = request;
        while (true) {
            Plan plan = ManualPromotionPlanner.plan(current);
            DefaultTableModel lanes = new DefaultTableModel(new Object[]{"Actor", "Matrix row", "Expected"}, 0) {
                @Override public boolean isCellEditable(int row, int column) { return column == 2 && "Yes".equals(getValueAt(row, 1)); }
            };
            for (Lane lane : current.lanes())
                lanes.addRow(new Object[]{lane.name(), lane.authProfileId().isEmpty() ? "Excluded" : "Yes", lane.expected()});
            JTable laneTable = new JTable(lanes);
            laneTable.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(new JComboBox<>(ExpectedResult.values())));
            laneTable.setPreferredScrollableViewportSize(new Dimension(560, Math.max(60, laneTable.getRowHeight() * (lanes.getRowCount() + 1))));

            DefaultTableModel vars = new DefaultTableModel(new Object[]{"Variable", "Missing for", "Source", "Value"}, 0) {
                @Override public boolean isCellEditable(int row, int column) { return column >= 2; }
            };
            for (var variable : plan.manualOnly()) {
                Mapping m = current.mappings().get(variable.key());
                vars.addRow(new Object[]{variable.key(), String.join(", ", variable.laneNames()),
                        m == null || m.dataKey() ? DATA_KEY : STATIC, m == null ? "" : m.value()});
            }
            JTable varTable = EmptyHint.table(vars, "Every variable is known to Access Testing.");
            varTable.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(new JComboBox<>(new String[]{DATA_KEY, STATIC})));
            varTable.setPreferredScrollableViewportSize(new Dimension(560, Math.max(60, varTable.getRowHeight() * (vars.getRowCount() + 1))));

            JPanel form = new JPanel();
            form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
            form.add(new WrappedText("Creates a disabled Flow Target (inline {{var}} templates rendered at send time) and one disabled "
                    + "matrix row per actor. Nothing is sent. Expected results are yours: Corestra does not judge the manual run."));
            if (!plan.overrides().isEmpty())
                form.add(new WrappedText("Overrides: " + String.join(", ", plan.overrides().stream()
                        .map(o -> o.targetKey() + " = " + o.valueTemplate()).toList())));
            plan.excluded().forEach(e -> form.add(new JLabel(e.laneName() + ": " + e.reason())));
            form.add(section("Actors", laneTable));
            form.add(section("Manual-only variables (map each to a Data Profile key or a static value)", varTable));
            if (!FormDialogs.showForm(parent, form, "Promote to Access Testing")) return Optional.empty();

            List<Lane> edited = new ArrayList<>();
            for (int i = 0; i < current.lanes().size(); i++) {
                Lane l = current.lanes().get(i);
                edited.add(new Lane(l.laneId(), l.name(), l.authProfileId(), l.dataProfileId(), l.knownVariables(),
                        (ExpectedResult) lanes.getValueAt(i, 2)));
            }
            Map<String, Mapping> mappings = new LinkedHashMap<>(current.mappings());
            for (int i = 0; i < vars.getRowCount(); i++) {
                String key = (String) vars.getValueAt(i, 0), value = String.valueOf(vars.getValueAt(i, 3)).strip();
                boolean dataKey = DATA_KEY.equals(vars.getValueAt(i, 2));
                if (value.isEmpty() && dataKey) mappings.remove(key); // a blank static value is a deliberate empty string
                else mappings.put(key, dataKey ? Mapping.toDataKey(value) : Mapping.staticValue(value));
            }
            current = new Request(current.flow(), current.targetStepId(), edited, current.swaps(), current.marks(), mappings);
            Plan next = ManualPromotionPlanner.plan(current);
            if (!next.canCreate()) {
                MessageDialogs.showMessageDialog(parent, next.rows().isEmpty() ? "No actor has an Auth Profile; nothing to promote."
                        : "Map these variables first: " + String.join(", ", next.unmapped()), "Promote to Access Testing", JOptionPane.WARNING_MESSAGE);
                if (next.rows().isEmpty()) return Optional.empty();
                continue;
            }
            try {
                return Optional.of(apply(next, controller));
            } catch (RuntimeException e) {
                MessageDialogs.showMessageDialog(parent, e.getMessage(), "Promote to Access Testing", JOptionPane.ERROR_MESSAGE);
                return Optional.empty();
            }
        }
    }

    private static JPanel section(String title, JTable table) {
        JPanel panel = new JPanel(new java.awt.BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        panel.add(new javax.swing.JScrollPane(table));
        return panel;
    }
}
