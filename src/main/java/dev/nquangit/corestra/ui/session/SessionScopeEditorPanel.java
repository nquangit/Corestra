package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionToolSources;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.UIManager;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.util.List;
import java.util.function.Consumer;

/**
 * Presents alternative scope rules separately while editing their original condition rows.
 * All row actions live in right-click menus on the group list and the condition table.
 */
final class SessionScopeEditorPanel extends JPanel {
    private static final String REGEX_TIP = "Java regex: ^…$ matches the whole value; otherwise it matches anywhere."
            + " (?!) matches nothing.";

    private final SessionScopeTableModel model;
    private final JTable table;
    private final Consumer<Runnable> mutate;
    private final UndoSlot undo;
    private final DefaultListModel<String> groups = new DefaultListModel<>();
    private final JList<String> ruleList = new JList<>(groups);
    private final TableRowSorter<SessionScopeTableModel> sorter;
    private final JLabel heading = new JLabel();
    private final JLabel example = new JLabel(" ");
    private final JTextArea summary = new JTextArea(3, 30);
    private boolean rebuilding;
    private boolean custom;
    private SessionToolSources sources = SessionToolSources.DEFAULT;

    SessionScopeEditorPanel(SessionScopeTableModel model, JTable table, Consumer<Runnable> mutate) {
        this(model, table, mutate, null);
    }

    /** {@code undo}: filled by {@code mutate} when a change removed rows; null = removals cannot be undone. */
    SessionScopeEditorPanel(SessionScopeTableModel model, JTable table, Consumer<Runnable> mutate, UndoSlot undo) {
        super(new BorderLayout(0, 6));
        this.model = model;
        this.table = table;
        this.mutate = mutate;
        this.undo = undo;
        sorter = new TableRowSorter<>(model);
        for (int column = 0; column < model.getColumnCount(); column++) sorter.setSortable(column, false);
        table.setRowSorter(sorter);
        table.removeColumn(table.getColumnModel().getColumn(SessionScopeTableModel.RULE_COLUMN));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.getColumnModel().getColumn(1).setHeaderValue("Header name");
        ConditionalCells.install(table, 1, model::usesSelector, null, row -> "Request header whose value the pattern must match");
        table.getColumnModel().getColumn(0).setPreferredWidth(90);
        table.getColumnModel().getColumn(1).setPreferredWidth(160);
        table.getColumnModel().getColumn(2).setPreferredWidth(320);
        ruleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ruleList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected, focused);
                setText(groupLabel(value));
                setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                return this;
            }
        });
        ruleList.getAccessibleContext().setAccessibleDescription("Shared conditions always apply; a request must also match any one scope rule."
                + " Right-click to add, rename or remove rules.");
        ruleList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !rebuilding) {
                stopEditing();
                showSelectedGroup();
            }
        });
        table.getSelectionModel().addListSelectionListener(event -> updateExample());
        RowActions ruleActions = RowActions.on(ruleList)
                .add("Add scope rule", this::addRuleAction)
                .edit("Rename rule…", this::renameSelectedRule)
                .remove("Remove rule", this::removeRuleAction);
        RowActions conditionActions = RowActions.on(table)
                .add("Add condition", this::addConditionAction)
                .add("Add scope rule", this::addRuleAction)
                .item("Move condition to…", this::moveSelectedCondition)
                .remove("Remove condition", this::removeConditionAction);
        if (undo == null) {
            ruleActions.clearAll("scope rules", this::clearRulesAction);
            conditionActions.clearAll("conditions", this::clearConditionsAction);
        } else { // no question: it can be taken back
            ruleActions.add("Clear all scope rules", this::clearRulesAction).group(MenuGroup.DELETE)
                    .hiddenWhen(() -> groups.size() < 2).undo(undo);
            conditionActions.add("Clear all conditions", this::clearConditionsAction).group(MenuGroup.DELETE)
                    .hiddenWhen(() -> table.getRowCount() == 0).undo(undo);
        }
        ruleActions.install();
        conditionActions.install();

        JPanel left = new JPanel(new BorderLayout(0, 4));
        left.add(new JLabel("Scope groups"), BorderLayout.NORTH);
        left.add(new JScrollPane(ruleList), BorderLayout.CENTER);
        JPanel right = new JPanel(new BorderLayout(0, 4));
        right.add(heading, BorderLayout.NORTH);
        right.add(EmptyHint.wrap(table,"No conditions. Right-click to add one."), BorderLayout.CENTER);
        example.setToolTipText(Tooltips.text(REGEX_TIP));
        right.add(example, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.2);
        split.setDividerLocation(190);
        left.setMinimumSize(new Dimension(140, 80));
        right.setMinimumSize(new Dimension(260, 80));
        add(split, BorderLayout.CENTER);
        summary.setEditable(false);
        summary.setLineWrap(true);
        summary.setWrapStyleWord(true);
        summary.setOpaque(false);
        summary.setFont(UIManager.getFont("Label.font"));
        JScrollPane summaryScroll = new JScrollPane(summary);
        summaryScroll.setBorder(BorderFactory.createEmptyBorder());
        summaryScroll.setToolTipText("What the scope above means. Check it before you save.");
        JPanel preview = new JPanel(new BorderLayout(0, 2));
        preview.add(dev.nquangit.corestra.ui.component.Section.header("Preview", null), BorderLayout.NORTH);
        preview.add(summaryScroll, BorderLayout.CENTER);
        add(preview, BorderLayout.SOUTH);
        refresh();
    }

    void refresh() {
        String selected = selectedGroup();
        List<String> names = model.ruleNames();
        rebuilding = true;
        try {
            groups.clear();
            groups.addAll(names);
            ruleList.setSelectedValue(names.contains(selected) ? selected : SessionScopeTableModel.COMMON, true);
        } finally {
            rebuilding = false;
        }
        showSelectedGroup();
        showSummary();
    }

    void selectGroup(String name) {
        ruleList.setSelectedValue(name, true);
    }

    String selectedGroup() {
        String value = ruleList.getSelectedValue();
        return value == null ? SessionScopeTableModel.COMMON : value;
    }

    void selectFirstRule() {
        selectGroup(groups.size() > 1 ? groups.get(1) : SessionScopeTableModel.COMMON);
    }

    /** Adds a scope rule (custom scope only) and selects it. */
    void addRuleAction() {
        if (custom) mutate.accept(this::addRule);
    }

    /** Adds a condition to the selected group (custom scope only). */
    void addConditionAction() {
        if (custom) mutate.accept(this::addCondition);
    }

    /** Removes the selected condition (custom scope only). */
    void removeConditionAction() {
        if (custom) mutate.accept(this::removeCondition);
    }

    /** Removes the selected named rule; shared conditions cannot be removed. */
    void removeRuleAction() {
        String group = selectedGroup();
        if (custom && !SessionScopeTableModel.COMMON.equals(group)) mutate.accept(() -> model.removeRule(group));
    }

    /** Clear all: removes every named rule; shared conditions stay, as with Remove rule. */
    void clearRulesAction() {
        if (custom) mutate.accept(() -> model.ruleNames().stream()
                .filter(name -> !SessionScopeTableModel.COMMON.equals(name)).forEach(model::removeRule));
    }

    /** Clear all: removes every condition shown for the selected group, one by one like Remove condition. */
    void clearConditionsAction() {
        if (custom) mutate.accept(() -> {
            for (int view = table.getRowCount() - 1; view >= 0; view--) {
                model.removeCondition(table.convertRowIndexToModel(view));
            }
        });
    }

    /** Shows the profile's request sources as the Preview's first line (they apply in every scope mode). */
    void setSources(SessionToolSources sources) {
        this.sources = sources;
        showSummary();
    }

    private void showSummary() {
        String from = sources.matchesNothing() ? "Requests from: none selected, so this profile matches no request."
                : "Requests from: " + sources.describe() + ".";
        summary.setText(from + "\n" + model.description());
        summary.setCaretPosition(0);
    }

    void setCustomEnabled(boolean enabled) {
        custom = enabled;
        ruleList.setEnabled(enabled);
        summary.setEnabled(enabled);
    }

    /** Rules are told apart by name: after a rename, a move or a new rule, Undo could put a condition into the wrong one. */
    private void forgetUndo() {
        if (undo != null) undo.clear();
    }

    private void addRule() {
        forgetUndo();
        int row = model.addRule();
        refresh();
        selectGroup(model.ruleAt(row));
        selectModelRow(row);
    }

    private void addCondition() {
        model.addCriterion(selectedGroup());
        selectModelRow(model.getRowCount() - 1);
    }

    private void removeCondition() {
        int row = table.getSelectedRow();
        if (row >= 0) model.removeCondition(table.convertRowIndexToModel(row));
    }

    private void showSelectedGroup() {
        String group = selectedGroup();
        sorter.setRowFilter(new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends SessionScopeTableModel, ? extends Integer> entry) {
                return model.ruleAt(entry.getIdentifier()).equals(group);
            }
        });
        boolean common = SessionScopeTableModel.COMMON.equals(group);
        heading.setText(common ? "Shared conditions (all must match)" : "Rule " + group + " (all must match)");
        updateExample();
    }

    private void updateExample() {
        int selected = table.getSelectedRow();
        SessionCriterionType type = selected < 0 ? SessionCriterionType.HOST
                : (SessionCriterionType) table.getValueAt(selected, 0);
        example.setText(switch (type) {
            case HOST -> "HOST: domain/IP without scheme, e.g. ^api\\.example\\.test$";
            case PORT -> "PORT: destination port, e.g. ^(443|8443)$";
            case PROTOCOL -> "PROTOCOL: http or https, e.g. ^https$";
            case PATH -> "PATH: without query string, e.g. ^/api(?:/|$)";
            case METHOD -> "METHOD: e.g. ^(GET|POST)$";
            case HEADER -> "HEADER: header name + value regex, e.g. X-User / ^Alice$ (header must exist)";
            case BODY -> "BODY: request body text, e.g. operation=read";
            case JSON_PATH -> "JSON_PATH: JSONPath in Selector + value regex, e.g. $.user.role / ^admin$ (path must exist)";
            case GRAPHQL_OPERATION -> "GraphQL operation: regex over \"type name\", e.g. ^mutation UpdateUser$ (empty = any GraphQL request)";
        });
    }

    private void renameSelectedRule() {
        String original = selectedGroup();
        if (!custom || SessionScopeTableModel.COMMON.equals(original)) return;
        String replacement = MessageDialogs.showInputDialog(this, "Rule name:", original);
        if (replacement == null) return;
        try {
            model.validateRuleName(original, replacement);
            mutate.accept(() -> {
                forgetUndo();
                model.renameRule(original, replacement.strip());
                refresh();
                selectGroup(replacement.strip());
            });
        } catch (IllegalArgumentException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid rule name", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void moveSelectedCondition() {
        if (!custom) return;
        stopEditing();
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) return;
        int modelRow = table.convertRowIndexToModel(viewRow);
        JComboBox<String> destination = new JComboBox<>(model.ruleNames().stream()
                .filter(name -> !name.equals(selectedGroup())).toArray(String[]::new));
        destination.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected, focused);
                setText(groupLabel(value));
                return this;
            }
        });
        if (destination.getItemCount() == 0) {
            MessageDialogs.showMessageDialog(this, "Add a scope rule first, then move the condition into it.");
            return;
        }
        JPanel form = new JPanel(new BorderLayout(6, 0));
        form.add(new JLabel("Move to"), BorderLayout.WEST);
        form.add(destination, BorderLayout.CENTER);
        if (!FormDialogs.showForm(this, FormDialogs.pickOnly(form), "Move condition")) return;
        String target = (String) destination.getSelectedItem();
        mutate.accept(() -> {
            forgetUndo();
            model.moveCondition(modelRow, target);
            refresh();
            selectGroup(target);
        });
    }

    private static String groupLabel(Object value) {
        return SessionScopeTableModel.COMMON.equals(value) ? "Shared conditions" : "Rule: " + value;
    }

    private void selectModelRow(int row) {
        int view = table.convertRowIndexToView(row);
        if (view >= 0) table.setRowSelectionInterval(view, view);
    }

    private void stopEditing() {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
    }
}
