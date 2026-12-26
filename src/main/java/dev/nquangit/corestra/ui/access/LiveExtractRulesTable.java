package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Auth Provider "Live extract" rules: run on linked users' Session Handler responses; each match is saved as
 * {@code auth.<key>} of that user.
 */
final class LiveExtractRulesTable extends JPanel {
    private static final int ID_COLUMN = 5;

    private final DefaultTableModel model;
    private final JTable table;
    private final Map<String, ExtractRule> originals = new LinkedHashMap<>();

    LiveExtractRulesTable(List<ExtractRule> rules) {
        super(new BorderLayout(6, 6));
        setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        model = new DefaultTableModel(new Object[]{"Enabled", "Side", "Type", "Selector", "Save to auth.", "Id"}, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : Object.class;
            }
        };
        table = AccessTables.table(model, null);
        table.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExtractRule.SourceSide.values())));
        table.getColumnModel().getColumn(2)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExtractRule.ExtractorType.values())));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
        UndoSlot removed = new UndoSlot();
        RowActions actions = RowActions.on(table)
                .add("Add rule", () -> addRow(ExtractRule.ExtractorType.COOKIE))
                .add("Add header rule", () -> addRow(ExtractRule.ExtractorType.HEADER))
                .add("Add JSON path rule", () -> addRow(ExtractRule.ExtractorType.JSON_PATH))
                .remove(() -> AccessTables.removeSelected(table, removed, "rule", 3)).undo(removed)
                .clearAll("live extract rules", () -> {
                    AccessTables.commit(table);
                    model.setRowCount(0);
                })
                .install();
        WrappedText intro = new WrappedText("Runs on every response the Session Handler handles for a user of this provider "
                + "(after failure rules). A match updates auth.<key> of that user; no match or an empty value "
                + "keeps the old value. Not used by Access Testing runs.");
        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(intro, BorderLayout.NORTH);
        north.add(actions.headerBar("Live extract rules"), BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);
        add(dev.nquangit.corestra.ui.component.EmptyHint.wrap(table, "No live extract rules. Example: response cookie session → auth.session",
                dev.nquangit.corestra.ui.component.EmptyHint.action("+ Cookie rule", () -> addRow(ExtractRule.ExtractorType.COOKIE)),
                dev.nquangit.corestra.ui.component.EmptyHint.action("+ Header rule", () -> addRow(ExtractRule.ExtractorType.HEADER))),
                BorderLayout.CENTER);
        if (rules != null) {
            for (ExtractRule rule : rules) {
                originals.put(rule.id(), rule);
                model.addRow(new Object[]{rule.enabled(), rule.sourceSide(), rule.extractorType(),
                        rule.sourceSelector(), rule.targetVariableName(), rule.id()});
            }
        }
    }

    /** Calls {@code listener} after every row edit, add or removal. */
    void addChangeListener(Runnable listener) {
        model.addTableModelListener(event -> listener.run());
    }

    /** Current rules, including a value still being typed. Rows without a target key are dropped. */
    List<ExtractRule> rules() {
        ArrayList<ExtractRule> rules = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            String key = text(row, 4);
            if (key.startsWith("auth.")) key = key.substring("auth.".length());
            if (key.isBlank()) continue;
            String id = text(row, ID_COLUMN);
            ExtractRule original = originals.get(id);
            ExtractRule.ExtractorType type = value(row, 2, ExtractRule.ExtractorType.class, ExtractRule.ExtractorType.COOKIE);
            // Transform chain and regex options are not editable here; keep whatever the stored rule had.
            rules.add(new ExtractRule(id.isBlank() ? "live-" + UUID.randomUUID() : id, "Live extract " + key,
                    Boolean.TRUE.equals(AccessTables.liveValue(table, row, 0)),
                    value(row, 1, ExtractRule.SourceSide.class, ExtractRule.SourceSide.RESPONSE), type, text(row, 3), key,
                    original == null ? List.of() : original.transformChain(),
                    original == null ? null : original.regexSource(),
                    original == null ? null : original.regexGroupIndex(),
                    dev.nquangit.corestra.flow.rule.RuleType.EXTRACT,
                    original == null ? null : original.jsonResultMode()));
        }
        return List.copyOf(rules);
    }

    private void addRow(ExtractRule.ExtractorType type) {
        AccessTables.commit(table);
        // A stable id now, so reading the rules twice (dirty check, save) gives the same rule.
        model.addRow(new Object[]{true, ExtractRule.SourceSide.RESPONSE, type, "", "", "live-" + UUID.randomUUID()});
    }

    private String text(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value == null ? "" : value.toString().strip();
    }

    private <T extends Enum<T>> T value(int row, int column, Class<T> type, T fallback) {
        Object value = AccessTables.liveValue(table, row, column);
        if (type.isInstance(value)) return type.cast(value);
        try {
            return value == null ? fallback : Enum.valueOf(type, value.toString());
        } catch (IllegalArgumentException unknown) {
            return fallback;
        }
    }
}
