package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.access.validation.AccessValidationIssue;
import dev.nquangit.corestra.access.validation.AccessValidationReport;
import dev.nquangit.corestra.access.validation.AccessValidationSeverity;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.Timer;
import javax.swing.RowFilter;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.Map;
import java.util.Objects;

/**
 * Root panel for the Access Testing workspace.
 */
public final class AccessTestingPanel extends JPanel {
    private final JTabbedPane tabs;
    private final AccessUiController controller;
    private final Timer lockTimer;
    private Runnable authenticationNavigator = () -> { };

    /**
     * Creates the Access Testing panel.
     *
     * @param controller access UI controller
     */
    public AccessTestingPanel(AccessUiController controller) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");

        this.tabs = new JTabbedPane(JTabbedPane.TOP);
        addAccessTab("Data Profiles", new DataProfilesPanel(controller),
                "Manage object-owner data values used by templates and matrix rows.");
        addAccessTab("Templates", new TemplatesPanel(controller),
                "Manage reusable target requests and preview scoped-variable rendering.");
        addAccessTab("Flow Targets", new FlowTargetsPanel(controller),
                "Manage saved Flowise flow snapshots for Access Testing Matrix rows.");
        addAccessTab("Evaluation Profiles", new EvaluationProfilesPanel(controller),
                "Configure response indicators, masking checks, and sensitive-field rules.");
        addAccessTab("Matrix", new MatrixPanel(controller),
                "Prepare disabled-by-default rows, setup, post-checks, teardown, and dry-run settings.");
        addAccessTab("Results", new ResultsPanel(controller),
                "Review run outcomes, raw target request/response evidence, post-check summaries, and finding drafts.");
        addAccessTab("Guide", new AccessGuidePanel(),
                "Step-by-step setup checklist, auth flow model, and common injection recipes.");
        tabs.addChangeListener(event -> {
            if (tabs.getSelectedComponent() instanceof AccessTabPanel accessTabPanel) {
                accessTabPanel.refreshUi();
            }
            updateLockState();
        });
        lockTimer = new Timer(500, event -> updateLockState());
        lockTimer.start();
        add(toolbar(), BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);
        updateLockState();
    }

    /**
     * Refreshes all access workspace tabs from the controller.
     */
    public void refreshUi() {
        updateLockState();
        for (int index = 0; index < tabs.getTabCount(); index++) {
            if (tabs.getComponentAt(index) instanceof AccessTabPanel accessTabPanel) {
                accessTabPanel.refreshUi();
            }
        }
    }

    /** Sets the root-tab navigation action used by the Manage Authentication button. */
    public void setAuthenticationNavigator(Runnable authenticationNavigator) {
        this.authenticationNavigator = Objects.requireNonNullElse(authenticationNavigator, () -> { });
    }

    private void updateLockState() {
        boolean running = controller.isPlanRunning();
        for (int index = 0; index < tabs.getTabCount(); index++) {
            String title = tabs.getTitleAt(index);
            boolean editableConfigTab = switch (title) {
                case "Data Profiles", "Templates",
                        "Flow Targets", "Evaluation Profiles" -> true;
                default -> false;
            };
            tabs.setEnabledAt(index, !running || !editableConfigTab);
        }
        if (running && !tabs.isEnabledAt(tabs.getSelectedIndex())) {
            selectTab("Matrix");
        }
    }

    private void addAccessTab(String title, JPanel panel, String tooltip) {
        tabs.addTab(title, panel);
        tabs.setToolTipTextAt(tabs.getTabCount() - 1, tooltip);
    }

    private JPanel toolbar() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        JButton validate = StyledButton.neutral("Validate Project");
        validate.setToolTipText("Check references, placeholders, setup, post-checks, teardown and export safety"
                + " before dry-runs or live plans. Read-only; never sends HTTP.");
        validate.addActionListener(event -> showValidationReport());
        JButton authentication = StyledButton.neutral("Authentication…");
        authentication.setToolTipText("Open the shared Auth Providers and Auth Profiles workspace.");
        authentication.addActionListener(event -> authenticationNavigator.run());
        panel.add(validate);
        panel.add(authentication);
        return panel;
    }

    private void showValidationReport() {
        AccessValidationReport report = controller.validateAccessWorkspace();
        ValidationReportPanel panel = new ValidationReportPanel(report, AccessUi.namesById(controller));
        int messageType = report.hasBlockingErrors() ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE;
        MessageDialogs.showMessageDialog(this, panel, "Access Project Validation", messageType);
    }

    private void selectTab(String title) {
        for (int index = 0; index < tabs.getTabCount(); index++) {
            if (title.equals(tabs.getTitleAt(index))) {
                tabs.setSelectedIndex(index);
                return;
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
                        issue.category().name(),
                        AccessUi.humanize(issue.title(), names),
                        relatedObject(issue, names),
                        AccessUi.humanize(issue.message(), names),
                        AccessUi.humanize(issue.suggestedFix(), names)
                });
            }

            JTable table = new JTable(model);
            TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
            table.setRowSorter(sorter);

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

            add(EmptyHint.wrap(table, "No validation issues found."), BorderLayout.CENTER);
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
}
