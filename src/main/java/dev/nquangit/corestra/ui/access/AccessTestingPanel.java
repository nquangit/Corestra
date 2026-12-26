package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.ThemeBorder;
import dev.nquangit.corestra.ui.component.Tooltips;
import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.validation.AccessValidationIssue;
import dev.nquangit.corestra.access.validation.AccessValidationReport;
import dev.nquangit.corestra.access.validation.AccessValidationSeverity;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.DefaultListSelectionModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.Timer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Root panel for the Access Testing workspace: a vertical stepper (Data Profiles → … → Results → Guide) with a
 * badge and a one-line status per step, the selected step on the right. Configuration steps are locked while a
 * plan runs.
 */
public final class AccessTestingPanel extends JPanel {
    private static final int META_EVERY_TICKS = 4;

    private final AccessUiController controller;
    private final DefaultListModel<AccessSteps.Step> stepModel = new DefaultListModel<>();
    private final JList<AccessSteps.Step> steps = new JList<>(stepModel) {
        /** The empty space below the last step selects nothing (Swing would pick the last one). */
        @Override public int locationToIndex(java.awt.Point point) {
            int index = super.locationToIndex(point);
            return index >= 0 && getCellBounds(index, index).contains(point) ? index : -1;
        }
    };
    private final Map<AccessSteps.Step, JPanel> pages = new EnumMap<>(AccessSteps.Step.class);
    private final Map<AccessSteps.Step, AccessSteps.Meta> metas = new EnumMap<>(AccessSteps.Step.class);
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final Timer lockTimer;
    private final MatrixPanel matrix;
    private final ResultsPanel results;
    private boolean running;
    private int ticks;
    private List<AccessTestResult> shownResults = List.of();
    private Runnable authenticationNavigator = () -> { };

    /**
     * Creates the Access Testing panel.
     *
     * @param controller access UI controller
     */
    public AccessTestingPanel(AccessUiController controller) {
        this(controller, null);
    }

    /**
     * Creates the Access Testing panel.
     *
     * @param controller access UI controller
     * @param api Burp API for the HTTP message editors, or {@code null} (plain text views)
     */
    public AccessTestingPanel(AccessUiController controller, MontoyaApi api) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        addStep(AccessSteps.Step.DATA, new DataProfilesPanel(controller),
                "Object-owner data values used by templates and matrix rows.");
        addStep(AccessSteps.Step.TEMPLATES, new TemplatesPanel(controller, api),
                "Reusable target requests and scoped-variable preview.");
        addStep(AccessSteps.Step.FLOW_TARGETS, new FlowTargetsPanel(controller),
                "Saved Flowise flow snapshots for Matrix rows.");
        addStep(AccessSteps.Step.EVALUATION, new EvaluationProfilesPanel(controller),
                "Response indicators, masking checks and sensitive-field rules.");
        matrix = new MatrixPanel(controller, () -> select(AccessSteps.Step.RESULTS));
        addStep(AccessSteps.Step.MATRIX, matrix,
                "Rows, setup, post-checks, teardown; dry runs and live plans.");
        results = new ResultsPanel(controller, api);
        results.setMatrix(matrix);
        results.setOnResultsChanged(this::refreshMeta);
        results.setMatrixNavigator(() -> select(AccessSteps.Step.MATRIX));
        addStep(AccessSteps.Step.RESULTS, results,
                "Verdicts, raw request/response evidence, post-checks and finding drafts.");
        addStep(AccessSteps.Step.GUIDE, new AccessGuidePanel(),
                "Setup checklist, auth model and injection recipes.");

        steps.setSelectionModel(new LockingSelectionModel());
        steps.setCellRenderer(new StepRenderer());
        steps.setFixedCellHeight(46);
        steps.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        steps.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showSelected();
        });
        JScrollPane stepScroll = new JScrollPane(steps);
        stepScroll.setBorder(BorderFactory.createEmptyBorder());
        JPanel column = new JPanel(new BorderLayout());
        column.setBorder(ThemeBorder.hairline(0, 0, 0, 1));
        column.setPreferredSize(new Dimension(196, 10));
        column.add(stepScroll, BorderLayout.CENTER);
        column.add(workspaceButtons(), BorderLayout.SOUTH);

        lockTimer = new Timer(500, event -> tick());
        // Only while on screen: a running Swing timer also keeps an unloaded extension (and its credentials) in memory.
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) {
                tick();
                lockTimer.start();
            } else {
                lockTimer.stop();
            }
        });
        add(column, BorderLayout.WEST);
        add(content, BorderLayout.CENTER);
        refreshMeta();
        steps.setSelectedIndex(0);
        updateLockState();
    }

    /** Shows the Results step with this result selected (the "Test as other actors" drawer opens rows here). */
    public void showResult(String resultId) {
        refreshUi();
        select(AccessSteps.Step.RESULTS);
        results.select(resultId);
    }

    /** The step that knows what runs now ({@link MatrixPanel#claim}). */
    MatrixPanel matrix() {
        return matrix;
    }

    /**
     * Refreshes all access workspace steps from the controller.
     */
    public void refreshUi() {
        updateLockState();
        for (JPanel page : pages.values()) {
            if (page instanceof AccessTabPanel accessTabPanel) {
                accessTabPanel.refreshUi();
            }
        }
        refreshMeta();
    }

    /** Sets the root-tab navigation action used by the Manage Authentication button. */
    public void setAuthenticationNavigator(Runnable authenticationNavigator) {
        this.authenticationNavigator = Objects.requireNonNullElse(authenticationNavigator, () -> { });
    }

    /** Step titles in order (tests, docs). */
    List<String> stepTitles() {
        return java.util.Collections.list(stepModel.elements()).stream().map(step -> step.title).toList();
    }

    private void addStep(AccessSteps.Step step, JPanel panel, String tooltip) {
        stepModel.addElement(step);
        pages.put(step, panel);
        panel.putClientProperty("corestra.stepTooltip", tooltip);
        content.add(panel, step.name());
    }

    private JPanel workspaceButtons() {
        JButton validate = StyledButton.neutral("Validate Project");
        validate.setToolTipText(Tooltips.text("Check references, placeholders, setup, post-checks, teardown and export safety"
                + " before dry-runs or live plans. Read-only; never sends HTTP."));
        validate.addActionListener(event -> showValidationReport());
        JButton authentication = StyledButton.neutral("Authentication…");
        authentication.setToolTipText("Open the shared Auth Providers and Auth Profiles workspace.");
        authentication.addActionListener(event -> authenticationNavigator.run());
        JPanel buttons = new JPanel(new GridLayout(2, 1, 0, 6));
        buttons.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        buttons.add(validate);
        buttons.add(authentication);
        return buttons;
    }

    private void tick() {
        updateLockState();
        if (++ticks % META_EVERY_TICKS == 0) refreshMeta();
    }

    private void showSelected() {
        AccessSteps.Step step = steps.getSelectedValue();
        if (step == null) return;
        cards.show(content, step.name());
        if (pages.get(step) instanceof AccessTabPanel accessTabPanel) accessTabPanel.refreshUi();
        refreshMeta();
    }

    private void select(AccessSteps.Step step) {
        steps.setSelectedValue(step, true);
    }

    /** Recounts the stepper badges now (Retest and "Test as other actors" store results outside a plan run). */
    void resultsChanged() {
        refreshMeta();
    }

    /** The badge and meta line a step shows (tests). */
    AccessSteps.Meta meta(AccessSteps.Step step) {
        return metas.get(step);
    }

    private void refreshMeta() {
        AccessSteps.Counts counts;
        List<AccessTestResult> stored;
        try {
            stored = controller.results();
            counts = AccessSteps.counts(controller.dataProfiles(), controller.templates(),
                    controller.flowTargets().size(), controller.evaluationProfiles().size(), controller.testCases(),
                    stored);
        } catch (RuntimeException exception) {
            return; // the next tick tries again; a status line must never break the workspace
        }
        boolean changed = false;
        for (AccessSteps.Step step : AccessSteps.Step.values()) {
            AccessSteps.Meta meta = AccessSteps.meta(step, counts);
            if (!meta.equals(metas.put(step, meta))) changed = true;
        }
        if (changed) steps.repaint();
        boolean arrived = !stored.equals(shownResults);
        shownResults = stored;
        if (arrived && results.isShowing()) results.refreshUi(); // a plan goes on while its results are read
    }

    private void updateLockState() {
        boolean nowRunning = controller.isPlanRunning();
        if (nowRunning != running) {
            running = nowRunning;
            steps.repaint();
            if (!running) refreshMeta();
        }
        AccessSteps.Step selected = steps.getSelectedValue();
        if (running && selected != null && selected.config) {
            select(AccessSteps.Step.MATRIX);
        }
    }

    private boolean locked(AccessSteps.Step step) {
        return running && step.config;
    }

    private void showValidationReport() {
        AccessValidationReport report = controller.validateAccessWorkspace();
        ValidationReportPanel panel = new ValidationReportPanel(report, AccessUi.namesById(controller));
        int messageType = report.hasBlockingErrors() ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE;
        MessageDialogs.showMessageDialog(this, panel, "Access Project Validation", messageType);
    }

    /** Refuses selecting a step that is locked while a plan runs. */
    private final class LockingSelectionModel extends DefaultListSelectionModel {
        LockingSelectionModel() {
            setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        }

        @Override
        public void setSelectionInterval(int index0, int index1) {
            if (index1 >= 0 && index1 < stepModel.size() && locked(stepModel.get(index1))) return;
            super.setSelectionInterval(index0, index1);
        }
    }

    /** Stepper row: round badge (number, ✓, ! or ?), title, muted meta line; selection bar on the left. */
    private final class StepRenderer extends JPanel implements ListCellRenderer<AccessSteps.Step> {
        private final JLabel name = new JLabel();
        private final JLabel meta = new JLabel();
        private String badge = "";
        private boolean selected;
        private boolean disabled;

        StepRenderer() {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(4, 40, 4, 8));
            JPanel lines = new JPanel(new GridLayout(2, 1));
            lines.setOpaque(false);
            lines.add(name);
            lines.add(meta);
            add(lines, BorderLayout.CENTER);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends AccessSteps.Step> list, AccessSteps.Step step,
                                                      int index, boolean isSelected, boolean cellHasFocus) {
            AccessSteps.Meta value = metas.getOrDefault(step, new AccessSteps.Meta(String.valueOf(index + 1), "", false));
            selected = isSelected;
            disabled = locked(step);
            badge = value.badge();
            Font base = list.getFont();
            name.setFont(base.deriveFont(Font.PLAIN));
            name.setText(step.title);
            name.setForeground(disabled ? UiPalette.muted() : UiPalette.text());
            meta.setFont(base.deriveFont(Math.max(9f, base.getSize2D() - 1f)));
            meta.setText(disabled ? "locked while the plan runs" : value.text());
            meta.setForeground(disabled ? UiPalette.muted() : isSelected ? UiPalette.text()
                    : value.bad() ? UiPalette.Tone.WARN.foreground() : UiPalette.muted());
            setToolTipText(Tooltips.text((String) pages.get(step).getClientProperty("corestra.stepTooltip")));
            return this;
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (selected) {
                    g.setColor(UiPalette.selectionBackground());
                    g.fillRect(0, 0, getWidth(), getHeight());
                    g.setColor(UiPalette.selectionBar());
                    g.fillRect(0, 0, 3, getHeight());
                }
                int size = 20;
                int x = 12;
                int y = (getHeight() - size) / 2;
                boolean alert = "!".equals(badge) && !disabled;
                Color fill = alert ? UiPalette.Tone.WARN.background() : UiPalette.surface();
                Color ink = alert ? UiPalette.Tone.WARN.foreground() : disabled ? UiPalette.muted() : UiPalette.text();
                g.setColor(fill);
                g.fillOval(x, y, size, size);
                g.setColor(alert ? UiPalette.Tone.WARN.foreground() : UiPalette.line());
                g.setStroke(new BasicStroke(1f));
                g.drawOval(x, y, size - 1, size - 1);
                g.setColor(ink);
                g.setFont(getFont().deriveFont(Font.BOLD, Math.max(10f, getFont().getSize2D() - 1f)));
                FontMetrics metrics = g.getFontMetrics();
                g.drawString(badge, x + (size - metrics.stringWidth(badge)) / 2,
                        y + (size - metrics.getHeight()) / 2 + metrics.getAscent());
            } finally {
                g.dispose();
            }
        }
    }

    private static final class ValidationReportPanel extends JPanel {
        private ValidationReportPanel(AccessValidationReport report, Map<String, String> names) {
            super(new BorderLayout(8, 8));
            setPreferredSize(new Dimension(860, 360));

            DefaultTableModel model = new DefaultTableModel(
                    new Object[]{"Severity", "Category", "Title", "Object", "Message", "Suggested Fix"},
                    0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
            for (AccessValidationIssue issue : report.issues()) {
                model.addRow(new Object[]{
                        issue.severity().name(),
                        EnumLabels.label(issue.category()),
                        AccessUi.humanize(issue.title(), names),
                        relatedObject(issue, names),
                        AccessUi.humanize(issue.message(), names),
                        AccessUi.humanize(issue.suggestedFix(), names)
                });
            }

            JTable table = AccessTables.table(model, null);
            AccessTables.widths(table, 75, 90, 190, 150, 220, 190);
            for (int column = 2; column < 6; column++) table.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(false));
            TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
            table.setRowSorter(sorter);
            table.getColumnModel().getColumn(0).setCellRenderer(dev.nquangit.corestra.ui.component.StatusPill.renderer(
                    value -> AccessValidationSeverity.ERROR.name().equals(value) ? UiPalette.Tone.BAD
                            : AccessValidationSeverity.WARNING.name().equals(value) ? UiPalette.Tone.WARN
                            : UiPalette.Tone.INFO,
                    value -> value == null ? "" : EnumLabels.label(AccessValidationSeverity.valueOf(value.toString()))));

            JComboBox<String> severityFilter = new JComboBox<>(new String[]{"All", "Errors", "Warnings", "Info"});
            severityFilter.setToolTipText("Filter validation issues by severity.");
            severityFilter.addActionListener(event ->
                    sorter.setRowFilter(filterFor((String) severityFilter.getSelectedItem())));

            JLabel summary = new JLabel("Errors: " + report.errorCount()
                    + "   Warnings: " + report.warningCount()
                    + "   Info: " + report.infoCount());
            JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            header.add(summary);
            header.add(new JLabel("Severity"));
            header.add(severityFilter);
            add(header, BorderLayout.NORTH);

            JComponent view = EmptyHint.wrap(table, "No validation issues found.");
            add(view, BorderLayout.CENTER);
        }

        private static String relatedObject(AccessValidationIssue issue, Map<String, String> names) {
            String name = AccessUi.name(names, issue.relatedObjectId());
            return (issue.relatedObjectType() + " " + name).strip();
        }

        private static RowFilter<DefaultTableModel, Integer> filterFor(String selected) {
            if ("Errors".equals(selected)) {
                return RowFilter.regexFilter("^" + AccessValidationSeverity.ERROR.name() + "$", 0);
            }
            if ("Warnings".equals(selected)) {
                return RowFilter.regexFilter("^" + AccessValidationSeverity.WARNING.name() + "$", 0);
            }
            if ("Info".equals(selected)) {
                return RowFilter.regexFilter("^" + AccessValidationSeverity.INFO.name() + "$", 0);
            }
            return null;
        }
    }

    @Override
    public void removeNotify() {
        lockTimer.stop();
        super.removeNotify();
    }
}
