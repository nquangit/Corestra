package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Run results: verdict filter, Burp request/response editors for the evidence, post-check summary, finding drafts. */
final class ResultsPanel extends JPanel implements AccessTabPanel {
    private static final int VERDICT = 3;
    private static final int OWNER = 5;
    private static final int ID = 7;
    private static final DateTimeFormatter FINISHED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    /** Verdict filter segments; {@code null} verdict = all. */
    enum Filter {
        ALL(null, "All"), SUSPICIOUS(Verdict.SUSPICIOUS, "Suspicious"), REVIEW(Verdict.REVIEW, "Review"),
        ERROR(Verdict.ERROR, "Error"), OK(Verdict.OK, "OK");

        final Verdict verdict;
        final String label;

        Filter(Verdict verdict, String label) {
            this.verdict = verdict;
            this.label = label;
        }
    }

    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private final TableRowSorter<DefaultTableModel> sorter;
    private final SegmentedControl<Filter> filter = new SegmentedControl<>();
    private final JTextField search = new JTextField(16);
    private final RawMessageView request;
    private final RawMessageView response;
    private final JTextArea postChecks = new JTextArea();
    private final OwnerDiffView ownerDiff;
    private final RetestActions retest;
    /** Run after Retest stores results, so the Access stepper badges follow at once. */
    private Runnable onResultsChanged = () -> { };
    /** Kept runs of the selected row, newest first; the table lists only the latest run of each row. */
    private final JComboBox<RunChoice> run = new JComboBox<>();
    private boolean fillingRuns;
    private Map<String, String> names = Map.of();

    ResultsPanel(AccessUiController controller) {
        this(controller, null);
    }

    ResultsPanel(AccessUiController controller, MontoyaApi api) {
        super(new BorderLayout(8, 4));
        this.controller = controller;
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        request = RawMessageView.request(api, false);
        response = RawMessageView.response(api);
        ownerDiff = new OwnerDiffView(controller, api, this::fillOwnerSummaries);
        retest = new RetestActions(controller, api, ownerDiff::rules, () -> {
            refreshUi();
            onResultsChanged.run();
        });
        tableModel = new DefaultTableModel(
                new Object[]{"Test case", "Actor", "Expected", "Verdict", "Reason", "Vs owner", "Finished", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = EnumLabels.install(new JTable(tableModel));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(VERDICT).setCellRenderer(StatusPill.renderer(ResultsPanel::tone, EnumLabels::label));
        table.getColumnModel().getColumn(VERDICT).setPreferredWidth(90);
        table.getColumnModel().getColumn(VERDICT).setMaxWidth(120);
        table.getColumnModel().getColumn(2).setMaxWidth(90);
        table.getColumnModel().getColumn(4).setPreferredWidth(320);
        table.setPreferredScrollableViewportSize(new java.awt.Dimension(640, 170));
        sorter = new TableRowSorter<>(tableModel);
        table.setRowSorter(sorter);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID));
        ResultBurpActions burp = new ResultBurpActions(controller, api, this);
        RowActions.on(table).edit("Finding draft…", this::showFindingDraft)
                .item("Send to Repeater as…", () -> burp.sendToRepeater(shownResultId())).hiddenWhen(() -> api == null)
                .item("Add to Organizer", () -> burp.addToOrganizer(shownResultId())).hiddenWhen(() -> api == null)
                .item("Create Burp issue…", () -> burp.createIssue(shownResultId()))
                .hiddenWhen(() -> api == null || table.getSelectedRow() < 0
                        || !dev.nquangit.corestra.access.report.AccessBurpExport.issueAllowed((Verdict) tableModel
                        .getValueAt(table.convertRowIndexToModel(table.getSelectedRow()), VERDICT)))
                .install();
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                refreshRuns();
                showEvidence();
            }
        });
        postChecks.setEditable(false);
        postChecks.setLineWrap(true);
        postChecks.setWrapStyleWord(true);
        postChecks.setFont(new Font(Font.MONOSPACED, Font.PLAIN, postChecks.getFont().getSize()));

        for (Filter value : Filter.values()) {
            filter.addSegment(value, value.label, value.verdict == null ? "Every result"
                    : "Results with verdict " + value.label);
        }
        filter.addChangeListener(value -> applyFilter());
        search.setToolTipText("Filter by test case, actor or reason");
        search.putClientProperty("JTextField.placeholderText", "Filter…");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
        });
        JButton draft = StyledButton.neutral("Finding draft…");
        draft.setToolTipText("Markdown finding draft for the selected result (double-click a row)");
        draft.addActionListener(event -> showFindingDraft());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(filter);
        bar.add(search);
        bar.add(new JLabel("Run"));
        bar.add(run);
        bar.add(draft);
        bar.add(retest.button());
        run.setToolTipText("Earlier runs of the selected row, newest first; the finding draft follows the run shown");
        run.addActionListener(event -> {
            if (!fillingRuns) showEvidence();
        });

        JSplitPane evidenceSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                Section.of("Request", null, request.panel()),
                Section.of("Response", null, response.panel()));
        evidenceSplit.setResizeWeight(0.5);
        evidenceSplit.setBorder(BorderFactory.createEmptyBorder());
        java.awt.CardLayout cards = new java.awt.CardLayout();
        JPanel details = new JPanel(cards);
        details.add(scrolled(postChecks, 90), Detail.CHECKS.name());
        details.add(ownerDiff, Detail.OWNER.name());
        SegmentedControl<Detail> detail = new SegmentedControl<>();
        detail.addSegment(Detail.CHECKS, "Post-checks, flow steps and teardown", null);
        detail.addSegment(Detail.OWNER, "Vs owner", "This response against the owner row's (ALLOW, same target and data)");
        detail.addChangeListener(value -> cards.show(details, value.name()));
        JPanel lower = new JPanel(new BorderLayout(0, 4));
        JPanel detailBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        detailBar.add(detail);
        lower.add(detailBar, BorderLayout.NORTH);
        lower.add(details, BorderLayout.CENTER);
        JSplitPane lowerSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, evidenceSplit, lower);
        lowerSplit.setResizeWeight(0.7);
        evidenceSplit.setPreferredSize(new java.awt.Dimension(640, 260));
        lowerSplit.setBorder(BorderFactory.createEmptyBorder());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, EmptyHint.wrap(table,
                "No results yet. Run Matrix rows; double-click a result for its finding draft."), lowerSplit);
        split.setResizeWeight(0.4);
        split.setBorder(BorderFactory.createEmptyBorder());
        add(bar, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        refreshUi();
    }

    void setOnResultsChanged(Runnable onResultsChanged) {
        this.onResultsChanged = java.util.Objects.requireNonNullElse(onResultsChanged, () -> { });
    }

    /** What the area under the request/response editors shows. */
    private enum Detail { CHECKS, OWNER }

    /** Writes the owner diff summaries into the Vs owner column (they arrive from a worker). */
    private void fillOwnerSummaries() {
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String summary = ownerDiff.summaryOf((String) tableModel.getValueAt(row, ID));
            if (!summary.equals(tableModel.getValueAt(row, OWNER))) tableModel.setValueAt(summary, row, OWNER);
        }
    }

    private static JScrollPane scrolled(JTextArea area, int height) {
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new java.awt.Dimension(640, height));
        return scroll;
    }

    static Tone tone(Object verdict) {
        if (!(verdict instanceof Verdict value)) return Tone.MUTED;
        return switch (value) {
            case OK -> Tone.OK;
            case SUSPICIOUS -> Tone.BAD;
            case ERROR -> Tone.WARN;
            case REVIEW -> Tone.INFO;
            case NOT_RUN -> Tone.MUTED;
        };
    }

    private void showFindingDraft() {
        String resultId = shownResultId();
        if (resultId.isBlank()) {
            Toast.info(this, "Select a result first.");
            return;
        }
        final String markdown;
        try {
            markdown = controller.savedFindingDraft(resultId)
                    .map(dev.nquangit.corestra.access.report.SavedFindingDraft::markdown)
                    .orElseGet(() -> new dev.nquangit.corestra.access.report.MarkdownFindingExporter()
                            .export(controller.createFindingDraft(resultId)));
        } catch (IllegalArgumentException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Create Finding Draft", JOptionPane.ERROR_MESSAGE);
            return;
        }
        JTextArea area = new JTextArea(markdown, 24, 80);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setCaretPosition(0);
        JLabel error = AccessDrawers.errorLabel();
        JButton copy = StyledButton.primary("Copy Markdown");
        JButton saveDraft = StyledButton.neutral("Save draft");
        JButton saveFile = StyledButton.neutral("Save to file…");
        copy.addActionListener(event -> {
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(area.getText()), null);
                Toast.success(this, "Finding draft copied");
            } catch (IllegalStateException busy) {
                Toast.warn(this, "Clipboard is busy, try again");
            }
        });
        saveDraft.addActionListener(event -> {
            try {
                controller.saveFindingDraft(resultId, area.getText());
                error.setText("");
                Toast.success(this, "Finding draft saved");
            } catch (IllegalArgumentException exception) {
                error.setText(exception.getMessage());
            }
        });
        saveFile.addActionListener(event -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File("corestra-finding-draft.md"));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            try {
                Files.writeString(chooser.getSelectedFile().toPath(), area.getText());
                Toast.success(this, "Saved " + chooser.getSelectedFile().getName());
            } catch (IOException exception) {
                error.setText(exception.getMessage());
            }
        });
        JPanel body = new JPanel(new BorderLayout());
        body.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        body.add(new JScrollPane(area), BorderLayout.CENTER);
        String finished = controller.results().stream().filter(result -> result.id().equals(resultId) && result.finishedAtEpochMillis() != 0)
                .findFirst().map(result -> " · " + FINISHED.format(Instant.ofEpochMilli(result.finishedAtEpochMillis()))).orElse("");
        Drawer.open(this, new Drawer.Spec("Finding draft · " + names.getOrDefault(selectedTestCaseId(), "result") + finished)
                .body(body)
                .draft("access.finding", () -> !area.getText().equals(markdown) && controller.savedFindingDraft(resultId)
                        .filter(saved -> saved.markdown().equals(area.getText())).isEmpty(), "Discard the edits not saved to this draft?")
                .footerText("Markdown; Save draft keeps the edits with the result")
                .footerButtons(error, retest.retestFinding(resultId, area), saveDraft, saveFile, copy));
    }

    @Override
    public void refreshUi() {
        String selected = selectedResultId();
        tableModel.setRowCount(0);
        names = AccessUi.namesById(controller);
        Map<String, AccessTestCase> cases = controller.testCases().stream()
                .collect(Collectors.toMap(AccessTestCase::id, Function.identity(), (a, b) -> a));
        List<AccessTestResult> results = controller.results();
        for (AccessTestResult result : results) {
            AccessTestCase testCase = cases.get(result.testCaseId());
            tableModel.addRow(new Object[]{
                    names.getOrDefault(result.testCaseId(), "(deleted row)"),
                    testCase == null ? "" : AccessUi.name(names, testCase.target().targetAuthProfileId()),
                    testCase == null ? "" : testCase.expected(),
                    result.verdict(),
                    AccessUi.humanize(result.reason(), names),
                    ownerDiff.summaryOf(result.id()),
                    result.finishedAtEpochMillis() == 0 ? ""
                            : FINISHED.format(Instant.ofEpochMilli(result.finishedAtEpochMillis())),
                    result.id()});
        }
        int index = 0;
        for (Filter value : Filter.values()) {
            long count = value.verdict == null ? results.size()
                    : results.stream().filter(result -> result.verdict() == value.verdict).count();
            if (filter.getComponent(index) instanceof AbstractButton segment) segment.setText(value.label + " " + count);
            index++;
        }
        filter.revalidate();
        select(selected);
        refreshRuns();
        showEvidence();
        ownerDiff.refresh();
    }

    /** One kept run of the selected row in the Run picker. */
    private record RunChoice(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private void refreshRuns() {
        String shown = run.getSelectedItem() instanceof RunChoice choice ? choice.id() : "";
        String testCaseId = selectedTestCaseId();
        List<AccessTestResult> history = testCaseId.isBlank() ? List.of() : controller.resultHistory(testCaseId);
        fillingRuns = true;
        try {
            run.removeAllItems();
            for (int index = 0; index < history.size(); index++) {
                AccessTestResult result = history.get(index);
                run.addItem(new RunChoice(result.id(), "#" + (history.size() - index) + " · "
                        + (result.finishedAtEpochMillis() == 0 ? "not finished"
                        : FINISHED.format(Instant.ofEpochMilli(result.finishedAtEpochMillis())))
                        + " · " + EnumLabels.label(result.verdict()) + (index == 0 ? " (latest)" : "")));
                if (result.id().equals(shown)) run.setSelectedIndex(index);
            }
            run.setEnabled(history.size() > 1);
        } finally {
            fillingRuns = false;
        }
    }

    /** The run whose evidence is shown: the one picked in Run, else the selected row's latest. */
    private String shownResultId() {
        return run.getSelectedItem() instanceof RunChoice choice ? choice.id() : selectedResultId();
    }

    private void applyFilter() {
        Filter selected = filter.getSelected();
        String text = search.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                if (selected != null && selected.verdict != null && entry.getValue(VERDICT) != selected.verdict) return false;
                if (text.isEmpty()) return true;
                for (int column : new int[]{0, 1, 4}) {
                    if (entry.getStringValue(column).toLowerCase(Locale.ROOT).contains(text)) return true;
                }
                return false;
            }
        });
    }

    private void showEvidence() {
        String resultId = shownResultId();
        ownerDiff.show(resultId);
        AccessEvidence evidence = resultId.isBlank() ? null : controller.evidenceByResultId(resultId).orElse(null);
        if (evidence == null) {
            request.setText("");
            response.setText("");
            postChecks.setText("");
            return;
        }
        request.setText(evidence.renderedRequestRaw());
        response.setText(evidence.responseRaw());
        postChecks.setText(flowStepSummary(evidence) + postCheckSummary(evidence) + teardownSummary(evidence));
        postChecks.setCaretPosition(0);
    }

    private String flowStepSummary(AccessEvidence evidence) {
        if (evidence.flowStepEvidence().isEmpty()) {
            return "";
        }
        // Race results keep one evidence part per worker (ids "race-<iteration>-<worker>").
        boolean race = evidence.flowStepEvidence().stream().allMatch(step -> step.stepId().startsWith("race-"));
        StringBuilder summary = new StringBuilder(race ? "Race workers\n" : "Flow steps\n");
        for (dev.nquangit.corestra.access.result.FlowStepEvidence step : evidence.flowStepEvidence()) {
            summary.append(step.targetStep() && !race ? "[target] " : "")
                    .append(step.stepName())
                    .append(" - ")
                    .append(step.success() ? "PASS" : "FAIL");
            if (step.responseStatusCode() > 0) {
                summary.append(" HTTP ").append(step.responseStatusCode());
            }
            if (!step.reason().isBlank()) {
                summary.append(" - ").append(step.reason());
            }
            summary.append('\n');
            appendMessages(summary,
                    rawOrRedacted(step.renderedRequestRaw(), step.redactedRequestRaw()),
                    rawOrRedacted(step.responseRaw(), step.redactedResponseRaw()));
            summary.append('\n');
        }
        return summary.toString();
    }

    private String postCheckSummary(AccessEvidence evidence) {
        if (evidence.postCheckEvidence().isEmpty()) {
            return "";
        }
        StringBuilder summary = new StringBuilder();
        for (dev.nquangit.corestra.access.postcheck.PostCheckEvidence entry : evidence.postCheckEvidence()) {
            summary.append(entry.name()).append(" - ").append(entry.verdict());
            if (!entry.reason().isBlank()) {
                summary.append(" - ").append(entry.reason());
            }
            summary.append('\n');
            for (dev.nquangit.corestra.access.postcheck.PostCheckAssertionResult assertion : entry.assertionResults()) {
                summary.append("  ")
                        .append(assertion.passed() ? "PASS" : "FAIL")
                        .append(" ")
                        .append(assertion.name())
                        .append(": ")
                        .append(assertion.reason())
                        .append('\n');
            }
            appendMessages(summary,
                    rawOrRedacted(entry.renderedRequestRaw(), entry.redactedRequestRaw()),
                    rawOrRedacted(entry.responseRaw(), entry.redactedResponseRaw()));
            summary.append('\n');
        }
        return summary.toString();
    }

    private String teardownSummary(AccessEvidence evidence) {
        if (evidence.teardownEvidence().isEmpty()) {
            return "";
        }
        StringBuilder summary = new StringBuilder();
        if (!evidence.postCheckEvidence().isEmpty()) {
            summary.append('\n');
        }
        summary.append("Teardown").append('\n');
        for (dev.nquangit.corestra.access.teardown.TeardownEvidence entry : evidence.teardownEvidence()) {
            summary.append(entry.flowName().isBlank() ? AccessUi.name(names, entry.flowId()) : entry.flowName())
                    .append(" - ")
                    .append(entry.success() ? "OK" : "FAILED");
            if (!entry.reason().isBlank()) {
                summary.append(" - ").append(entry.reason());
            }
            summary.append('\n');
            for (dev.nquangit.corestra.access.teardown.TeardownStepEvidence step : entry.steps()) {
                summary.append("  ")
                        .append(step.success() ? "PASS" : "FAIL")
                        .append(" ")
                        .append(AccessUi.name(names, step.stepId()));
                if (step.responseStatusCode() > 0) {
                    summary.append(" HTTP ").append(step.responseStatusCode());
                }
                if (!step.reason().isBlank()) {
                    summary.append(": ").append(step.reason());
                }
                summary.append('\n');
                appendMessages(summary,
                        rawOrRedacted(step.renderedRequestRaw(), step.redactedRequestRaw()),
                        rawOrRedacted(step.responseRaw(), step.redactedResponseRaw()));
            }
            summary.append('\n');
        }
        return summary.toString();
    }

    private static void appendMessages(StringBuilder summary, String request, String response) {
        if (!request.isBlank()) {
            summary.append("\nRequest:\n").append(request).append('\n');
        }
        if (!response.isBlank()) {
            summary.append("\nResponse:\n").append(response).append('\n');
        }
    }

    private static String rawOrRedacted(String raw, String redacted) {
        return raw == null || raw.isBlank() ? redacted : raw;
    }

    private String selectedResultId() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return "";
        }
        return (String) tableModel.getValueAt(table.convertRowIndexToModel(row), ID);
    }

    private String selectedTestCaseId() {
        String id = selectedResultId();
        return controller.results().stream().filter(result -> result.id().equals(id))
                .map(AccessTestResult::testCaseId).findFirst().orElse("");
    }

    void select(String id) {
        if (id == null || id.isBlank()) {
            return;
        }
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (id.equals(tableModel.getValueAt(row, ID))) {
                int view = table.convertRowIndexToView(row);
                if (view >= 0) table.setRowSelectionInterval(view, view);
                return;
            }
        }
    }
}
