package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.Toast;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.intel.access.AccessInsight;
import dev.nquangit.corestra.intel.access.IdentifierOccurrence;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Lists access-control insights for every template (risk, identifiers, inferred operation,
 * recommended strategies) and applies the safe, reviewable fixes: set the inferred operation type
 * and parameterize literal identifiers into a Data Profile. Opens in a drawer; the Parameterize step
 * replaces the details in the same drawer. Nothing here sends traffic.
 */
final class TemplateInsightsDialog extends JPanel {
    private final AccessUiController controller;
    private final Runnable onChange;
    private final DefaultTableModel model;
    private final JTable table;
    private final JTextArea details = new JTextArea();
    private final CardLayout cards = new CardLayout();
    private final JPanel lower = new JPanel(cards);
    private final JPanel parameterizePage = new JPanel(new BorderLayout(6, 6));
    private final JButton applyOperation = StyledButton.neutral("Apply inferred operation");
    private final JButton parameterize = StyledButton.primary("Parameterize identifiers…");
    private final JButton back = StyledButton.neutral("‹ Back");
    private final JLabel message = AccessDrawers.errorLabel();
    private Runnable confirmParameterize;
    private List<AccessInsight> insights = List.of();

    private TemplateInsightsDialog(AccessUiController controller, Runnable onChange) {
        super(new BorderLayout(6, 6));
        this.controller = controller;
        this.onChange = onChange;
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        model = new DefaultTableModel(new Object[]{"Risk", "Level", "Template", "Operation (inferred)",
                "Identifiers", "Recommended strategies", "Ready"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int column) {
                return column == 0 ? Integer.class : Object.class;
            }
        };
        table = AccessTables.table(model, null);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        AccessTables.widths(table, 45, 75, 160, 120, 85, 330, 60);
        table.getColumnModel().getColumn(0).setMaxWidth(50);
        table.getColumnModel().getColumn(1).setMaxWidth(80);
        table.getColumnModel().getColumn(1).setCellRenderer(StatusPill.renderer(level -> level == AccessInsight.RiskLevel.HIGH
                ? UiPalette.Tone.BAD : level == AccessInsight.RiskLevel.MEDIUM ? UiPalette.Tone.WARN : UiPalette.Tone.MUTED, EnumLabels::label));
        table.getColumnModel().getColumn(2).setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().getColumn(5).setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().getColumn(6).setMaxWidth(70);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showDetails();
            }
        });
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);

        applyOperation.setToolTipText("Store the inferred type (read only, state changing or consumable) on the template");
        applyOperation.addActionListener(event -> selected().ifPresent(this::applyOperation));
        parameterize.setToolTipText(Tooltips.text("Replace literal object ids with {{data.*}} placeholders and save the originals"
                + " in a Data Profile owned by the actor you choose"));
        parameterize.addActionListener(event -> {
            if (confirmParameterize != null) confirmParameterize.run();
            else selected().ifPresent(this::parameterize);
        });
        back.setVisible(false);
        back.addActionListener(event -> showDetailsCard());
        table.getTableHeader().setToolTipText(Tooltips.text("Scores are explainable heuristics from the request, its captured response and"
                + " the workspace. Review before applying; nothing is sent."));
        RowActions.on(table)
                .item("Apply inferred operation", () -> selected().ifPresent(this::applyOperation)).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .edit("Parameterize identifiers…", () -> selected().ifPresent(this::parameterize))
                .install();

        lower.add(new JScrollPane(details), "details");
        lower.add(parameterizePage, "parameterize");
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                EmptyHint.wrap(table, "No templates to analyze."), lower);
        split.setResizeWeight(0.5);
        split.setBorder(BorderFactory.createEmptyBorder());
        add(split, BorderLayout.CENTER);
        reload(null);
    }

    /**
     * Opens the insights drawer.
     *
     * @param owner parent component
     * @param controller access controller
     * @param onChange called after a template or data profile changes
     */
    static void open(Component owner, AccessUiController controller, Runnable onChange) {
        TemplateInsightsDialog panel = new TemplateInsightsDialog(controller, onChange);
        Drawer.open(owner, new Drawer.Spec("Template insights")
                .body(panel)
                .width(0.75, 520, 1200)
                .footerText("Heuristics only; nothing is sent")
                .footerButtons(panel.message, panel.back, panel.applyOperation, panel.parameterize));
    }

    private void showDetailsCard() {
        confirmParameterize = null;
        cards.show(lower, "details");
        back.setVisible(false);
        applyOperation.setVisible(true);
        parameterize.setText("Parameterize identifiers…");
        table.setEnabled(true);
    }

    private void reload(String selectTemplateId) {
        insights = controller.templateInsights();
        model.setRowCount(0);
        int selectRow = insights.isEmpty() ? -1 : 0;
        for (int index = 0; index < insights.size(); index++) {
            AccessInsight insight = insights.get(index);
            if (insight.templateId().equals(selectTemplateId)) {
                selectRow = index;
            }
            long ready = insight.strategies().stream().filter(AccessInsight.StrategyRecommendation::ready).count();
            model.addRow(new Object[]{
                    insight.score(),
                    insight.level(),
                    insight.templateName(),
                    EnumLabels.label(insight.operation().metadata().operationType()) + (insight.operationDiffers() ? " *" : ""),
                    insight.identifiers().size() + (insight.literalIdentifiers().isEmpty() ? "" :
                            " (" + insight.literalIdentifiers().size() + " literal)"),
                    insight.strategies().stream().map(r -> EnumLabels.label(r.strategy())).collect(Collectors.joining(", ")),
                    ready + "/" + insight.strategies().size()});
        }
        if (selectRow >= 0) {
            table.setRowSelectionInterval(selectRow, selectRow);
        }
        showDetails();
    }

    private Optional<AccessInsight> selected() {
        int row = table.getSelectedRow();
        return row < 0 || row >= insights.size() ? Optional.empty() : Optional.of(insights.get(row));
    }

    private void showDetails() {
        details.setText(selected().map(TemplateInsightsDialog::describe).orElse("No templates."));
        details.setCaretPosition(0);
    }

    static String describe(AccessInsight insight) {
        StringBuilder text = new StringBuilder();
        text.append(insight.templateName()).append(" — risk ").append(insight.score()).append(" (")
                .append(EnumLabels.label(insight.level())).append(")\n\nWhy:\n");
        insight.reasons().forEach(reason -> text.append("  ").append(reason).append('\n'));
        text.append("\nInferred operation: ").append(EnumLabels.label(insight.operation().metadata().operationType()))
                .append(insight.operationDiffers() ? " (differs from the template; Apply to store it)" : "")
                .append('\n');
        insight.operation().reasons().forEach(reason -> text.append("  - ").append(reason).append('\n'));
        text.append("\nObject identifiers:\n");
        if (insight.identifiers().isEmpty()) {
            text.append("  none found\n");
        }
        for (IdentifierOccurrence identifier : insight.identifiers()) {
            text.append("  - ").append(identifier.describe())
                    .append(identifier.parameterized() ? "  [parameterized]" : "  → {{data." + identifier.name() + "}}")
                    .append('\n');
        }
        text.append("\nRecommended strategies:\n");
        for (AccessInsight.StrategyRecommendation recommendation : insight.strategies()) {
            text.append("  - ").append(recommendation.strategy()).append(recommendation.ready() ? "  [ready]" : "")
                    .append(": ").append(recommendation.reason()).append('\n');
            recommendation.missingPrerequisites().forEach(missing -> text.append("      needs: ").append(missing).append('\n'));
        }
        if (!insight.sensitiveFieldPaths().isEmpty()) {
            text.append("\nSensitive fields in the captured response (use as Evaluation Profile sensitive fields):\n");
            insight.sensitiveFieldPaths().forEach(path -> text.append("  - ").append(path).append('\n'));
        }
        if (!insight.readinessIssues().isEmpty()) {
            text.append("\nBefore generating a matrix:\n");
            insight.readinessIssues().forEach(issue -> text.append("  - ").append(issue).append('\n'));
        }
        return text.toString();
    }

    private void applyOperation(AccessInsight insight) {
        try {
            controller.applyInferredOperation(insight.templateId());
            onChange.run();
            reload(insight.templateId());
            Toast.success(this, "Operation type stored on " + insight.templateName());
        } catch (RuntimeException exception) {
            error(exception);
        }
    }

    private void parameterize(AccessInsight insight) {
        message.setText("");
        if (insight.literalIdentifiers().isEmpty()) {
            Toast.info(this, "This template has no literal object identifiers.");
            return;
        }
        List<AuthProfile> profiles = controller.activeAuthProfiles().stream().filter(profile -> !profile.anonymous()).toList();
        if (profiles.isEmpty()) {
            Toast.info(this, "Create the owner's Auth Profile first (Authentication tab).");
            return;
        }
        JComboBox<AccessUi.Option> owner = AccessUi.combo(AccessUi.options(profiles, AuthProfile::id,
                profile -> profile.label() + (profile.role().isBlank() ? "" : " (" + profile.role() + ")")), null, "");
        owner.setToolTipText("The actor who captured these objects");
        JComboBox<AccessUi.Option> data = AccessUi.combo(AccessUi.dataProfileOptions(controller),
                "New Data Profile", "");
        JTextArea values = new JTextArea(insight.literalIdentifiers().stream()
                .map(identifier -> "{{data." + identifier.name() + "}} = " + identifier.value())
                .collect(Collectors.joining("\n")));
        values.setEditable(false);
        values.setToolTipText("A key already used in the Data Profile for another value gets a numeric suffix.");
        parameterizePage.removeAll();
        parameterizePage.add(Section.of("Parameterize " + insight.templateName(),
                "These literal ids become placeholders; their values are stored in the Data Profile.",
                new JScrollPane(values)), BorderLayout.CENTER);
        parameterizePage.add(AccessUi.grid(2, "Owner", owner, "Store in", data), BorderLayout.SOUTH);
        cards.show(lower, "parameterize");
        back.setVisible(true);
        applyOperation.setVisible(false);
        parameterize.setText("Parameterize");
        table.setEnabled(false);
        confirmParameterize = () -> {
            if (AccessUi.id(owner).isBlank()) {
                message.setText("Choose the owner.");
                return;
            }
            try {
                AccessUiController.TemplateParameterization result = controller.parameterizeTemplate(
                        insight.templateId(),
                        AccessUi.id(owner),
                        AccessUi.id(data));
                onChange.run();
                showDetailsCard();
                reload(insight.templateId());
                Toast.success(this, "Template now uses " + result.template().baseRequest().pathAndQuery()
                        + " · Data Profile " + result.dataProfile().name()
                        + (result.skipped().isEmpty() ? "" : " · not replaced: " + String.join(", ", result.skipped())));
            } catch (RuntimeException exception) {
                error(exception);
            }
        };
    }

    private void error(RuntimeException exception) {
        message.setText(exception.getMessage());
        message.setToolTipText(Tooltips.text(exception.getMessage()));
    }

}
