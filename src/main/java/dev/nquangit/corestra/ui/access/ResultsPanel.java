package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.ProportionalSplitPane;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.ui.component.WrapLayout;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Run results: one row per Matrix row (its latest run) over the evidence of the selected one, in one row of tabs
 * (Request + Response | Vs owner | Checks). Results that arrive while they are read change cells and add rows; the
 * selection, the scroll position, the filter and the run on show stay.
 */
final class ResultsPanel extends JPanel implements AccessTabPanel {
    private static final int EXPECTED = 2, VERDICT = 3, REASON = 4, OWNER = 5, FINISHED = 6, ID = 7, STATUS = 8, ROW = 9;
    /** Narrower than this, request and response are two tabs instead of two halves. */
    private static final int SIDE_BY_SIDE_FROM = 700;
    private static final DateTimeFormatter FULL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter OLDER = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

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
    private final FilterField search = new FilterField("Filter rows", this, text -> userFilter());
    private final MontoyaApi api;
    /** Burp's editors are heavy: created with the first evidence shown, then only moved between split and tabs. */
    private RawMessageView request;
    private RawMessageView response;
    private final JPanel requestPage = new JPanel(new BorderLayout());
    private final JPanel responsePage = new JPanel(new BorderLayout());
    private final ProportionalSplitPane messages = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, requestPage, responsePage, 0.5);
    private final JTabbedPane details = new JTabbedPane();
    private final JTextArea postChecks = new JTextArea();
    private final JScrollPane checksPage = new JScrollPane(postChecks);
    private final OwnerDiffView ownerDiff;
    private final RetestActions retest;
    /** Run after Retest stores results, so the Access stepper badges follow at once. */
    private Runnable onResultsChanged = () -> { };
    /** Kept runs of the selected row, newest first; the table lists only the latest run of each row. */
    private final JComboBox<RunChoice> run = new JComboBox<>();
    private boolean fillingRuns;
    private final JButton latestRun = StyledButton.ghost("Show latest");
    private Map<String, String> names = Map.of();
    private final Map<String, Integer> statuses = new HashMap<>();
    private final TableColumn ownerColumn;
    private boolean ownerColumnShown;
    private final CardLayout tableCards = new CardLayout();
    private final JPanel tableArea = new JPanel(tableCards);
    private final JScrollPane tableScroll;
    private final JLabel hidden = new JLabel();
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private Runnable openMatrix = () -> { };
    /** Row kept in the table although the filter leaves it out: the one being read, until the user filters again. */
    private String pinned = "";
    private boolean refreshing;
    /** Hidden since the last refresh: the view may follow the newest run of the row again. */
    private boolean away;
    private AccessEvidence shownEvidence;

    ResultsPanel(AccessUiController controller) {
        this(controller, null);
    }

    ResultsPanel(AccessUiController controller, MontoyaApi api) {
        super(new BorderLayout(8, 6));
        this.controller = controller;
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        this.api = api;
        ownerDiff = new OwnerDiffView(controller, api, this::fillOwnerSummaries);
        retest = new RetestActions(controller, api, ownerDiff::rules, () -> {
            refreshUi();
            onResultsChanged.run();
        });
        tableModel = new DefaultTableModel(
                new Object[]{"Test case", "Actor", "Expected", "Verdict", "Reason", "Vs owner", "Finished", "Id", "Status", "Row"}, 0) {
            @Override
            public Class<?> getColumnClass(int column) {
                return column == STATUS ? Integer.class : column == FINISHED ? Long.class : Object.class;
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = EnumLabels.install(new JTable(tableModel));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        TableColumnModel columns = table.getColumnModel();
        columns.getColumn(0).setCellRenderer(AccessTables.cutText(true));
        columns.getColumn(1).setCellRenderer(AccessTables.cutText(false));
        columns.getColumn(VERDICT).setCellRenderer(StatusPill.renderer(ResultsPanel::tone, EnumLabels::label));
        columns.getColumn(STATUS).setCellRenderer(new StatusRenderer());
        columns.getColumn(REASON).setCellRenderer(AccessTables.cutText(false));
        columns.getColumn(OWNER).setCellRenderer(AccessTables.cutText(false));
        columns.getColumn(FINISHED).setCellRenderer(new FinishedRenderer());
        sorter = new TableRowSorter<>(tableModel);
        table.setRowSorter(sorter);
        ownerColumn = columns.getColumn(OWNER);
        columns.removeColumn(columns.getColumn(ROW));
        columns.moveColumn(STATUS, VERDICT); // the view only: Status reads best right before the verdict
        columns.removeColumn(columns.getColumn(table.convertColumnIndexToView(ID)));
        columns.removeColumn(ownerColumn);
        sizeColumns();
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
            if (!event.getValueIsAdjusting() && !refreshing) {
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
        filter.addChangeListener(value -> userFilter());
        search.setToolTipText("Filter by test case, actor, status or reason");
        JButton draft = StyledButton.neutral("Finding draft…");
        draft.setToolTipText("Markdown finding draft for the selected result (double-click a row)");
        draft.addActionListener(event -> showFindingDraft());
        JPanel bar = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        bar.add(filter);
        bar.add(search);
        JPanel runs = new JPanel(new BorderLayout(6, 0)); // label and list fold together
        runs.add(new JLabel("Run"), BorderLayout.WEST);
        runs.add(run);
        bar.add(runs);
        bar.add(latestRun);
        bar.add(draft);
        bar.add(retest.button());
        run.setToolTipText("Earlier runs of the selected row, newest first; the finding draft follows the run shown");
        run.setEnabled(false); // until a row is selected
        run.setPrototypeDisplayValue(new RunChoice("", "#5 · 25 Dec 10:14 · Suspicious (latest)"));
        run.addActionListener(event -> {
            if (!fillingRuns) showEvidence();
        });
        latestRun.setToolTipText("The run shown is not the newest one of this row");
        latestRun.setVisible(false);
        latestRun.addActionListener(event -> run.setSelectedIndex(0));

        requestPage.add(new JLabel("Select a result to see its request and response.", JLabel.CENTER));
        for (JPanel page : List.of(requestPage, responsePage)) page.setMinimumSize(new Dimension(80, 60));
        messages.setBorder(BorderFactory.createEmptyBorder());
        details.addTab("Request + Response", messages);
        details.addTab("Vs owner", null, ownerDiff, "This response against the owner row's (ALLOW, same target and data)");
        details.addTab("Checks (0)", null, checksPage, "Post-checks, flow steps and teardown");
        details.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent event) {
                arrangeMessages(details.getWidth() < SIDE_BY_SIDE_FROM);
            }
        });

        table.setFillsViewportHeight(true);
        tableScroll = new JScrollPane(table);
        JButton showAll = StyledButton.neutral("Show all");
        showAll.addActionListener(event -> showAll());
        JPanel filteredOut = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 12));
        filteredOut.add(hidden);
        filteredOut.add(showAll);
        tableArea.add(tableScroll, "rows");
        tableArea.add(filteredOut, "filteredOut");
        ProportionalSplitPane split = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, tableArea, details, 0.4).secondAtLeast(220);
        split.setBorder(BorderFactory.createEmptyBorder());
        JButton toMatrix = StyledButton.neutral("Go to Matrix");
        toMatrix.addActionListener(event -> openMatrix.run());
        content.add(EmptyStateCard.create("No results yet", "Every Matrix row that ran is listed here with its verdict and"
                + " the request and response behind it. Run rows in the Matrix step.", toMatrix), "empty");
        content.add(split, "results");
        add(bar, BorderLayout.NORTH);
        add(content, BorderLayout.CENTER);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) away = true;
        });
        refreshUi();
    }

    @Override
    public void addNotify() {
        super.addNotify();
        sizeColumns(); // Burp's font is known now
    }

    /** Key facts get the width their widest text needs; Test case and Reason share the rest. */
    private void sizeColumns() {
        FontMetrics metrics = table.getFontMetrics(table.getFont());
        int verdict = 0;
        for (Verdict value : Verdict.values()) {
            verdict = Math.max(verdict, new StatusPill(EnumLabels.label(value), Tone.MUTED).getPreferredSize().width);
        }
        fix(STATUS, metrics.stringWidth("Status") + 24);
        fix(VERDICT, verdict + 14);
        fix(EXPECTED, metrics.stringWidth("Expected") + 20);
        fix(FINISHED, metrics.stringWidth("25 Dec 10:14") + RowMore.ROOM + 12);
        column(0).setPreferredWidth(260);
        column(1).setPreferredWidth(90);
        column(1).setMaxWidth(200);
        column(REASON).setPreferredWidth(260);
        ownerColumn.setPreferredWidth(metrics.stringWidth("differs in 88 fields") + 14);
        ownerColumn.setMaxWidth(ownerColumn.getPreferredWidth() + 60);
    }

    private void fix(int column, int width) {
        column(column).setMinWidth(width);
        column(column).setPreferredWidth(width);
        column(column).setMaxWidth(width + 30);
    }

    private TableColumn column(int modelColumn) {
        return table.getColumnModel().getColumn(table.convertColumnIndexToView(modelColumn));
    }

    /** One row of tabs: request and response side by side in the first, or as two tabs of their own when narrow. */
    private void arrangeMessages(boolean narrow) {
        if (narrow == (details.indexOfComponent(messages) < 0)) return;
        Component chosen = details.getSelectedComponent();
        if (narrow) {
            details.removeTabAt(0);
            details.insertTab("Request", null, requestPage, null, 0);
            details.insertTab("Response", null, responsePage, null, 1);
            details.setSelectedComponent(chosen == messages ? requestPage : chosen);
        } else {
            details.removeTabAt(1);
            details.removeTabAt(0);
            messages.setLeftComponent(requestPage);
            messages.setRightComponent(responsePage);
            requestPage.setVisible(true); // the tabs hid the one not selected
            responsePage.setVisible(true);
            details.insertTab("Request + Response", null, messages, null, 0);
            details.setSelectedComponent(chosen == requestPage || chosen == responsePage ? messages : chosen);
        }
    }

    /** Retests take the Matrix step's run slot, so nothing else runs meanwhile. */
    void setMatrix(MatrixPanel matrix) {
        retest.setMatrix(matrix);
    }

    /** Opens the Matrix step from the empty state. */
    void setMatrixNavigator(Runnable openMatrix) {
        this.openMatrix = openMatrix;
    }

    void setOnResultsChanged(Runnable onResultsChanged) {
        this.onResultsChanged = java.util.Objects.requireNonNullElse(onResultsChanged, () -> { });
    }

    /** Writes the owner diff summaries into the Vs owner column (they arrive from a worker). */
    private void fillOwnerSummaries() {
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String summary = ownerDiff.summaryOf((String) tableModel.getValueAt(row, ID));
            if (!summary.equals(tableModel.getValueAt(row, OWNER))) tableModel.setValueAt(summary, row, OWNER);
        }
        showOwnerColumn();
    }

    /** "Vs owner" is a column only while a row has something in it. */
    private void showOwnerColumn() {
        boolean any = false;
        for (int row = 0; row < tableModel.getRowCount() && !any; row++) any = !"".equals(tableModel.getValueAt(row, OWNER));
        if (any == ownerColumnShown) return;
        ownerColumnShown = any;
        TableColumnModel columns = table.getColumnModel();
        if (!any) {
            columns.removeColumn(ownerColumn);
            return;
        }
        columns.addColumn(ownerColumn);
        columns.moveColumn(columns.getColumnCount() - 1, table.convertColumnIndexToView(FINISHED));
    }

    /** "10:14:32" today, "25 Dec 10:14" before; "" when it never finished. */
    static String finished(long millis, LocalDate today) {
        if (millis == 0) return "";
        ZonedDateTime at = at(millis);
        return at.format(at.toLocalDate().equals(today) ? TODAY : OLDER);
    }

    private static ZonedDateTime at(long millis) {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault());
    }

    /** Right-aligned like every number, with air before the verdict pill. */
    private static final class StatusRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focused, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focused, row, column);
            setHorizontalAlignment(RIGHT);
            setBorder(BorderFactory.createEmptyBorder(0, 3, 0, 10));
            return this;
        }
    }

    private static final class FinishedRenderer extends DefaultTableCellRenderer {
        @Override
        protected void setValue(Object value) {
            long millis = value instanceof Long finished ? finished : 0;
            setText(finished(millis, LocalDate.now()));
            setToolTipText(millis == 0 ? null : at(millis).format(FULL_TIME));
        }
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
                .findFirst().map(result -> " · " + at(result.finishedAtEpochMillis()).format(FULL_TIME)).orElse("");
        Drawer.open(this, new Drawer.Spec("Finding draft · " + names.getOrDefault(selectedRowId(), "result") + finished)
                .body(body)
                .draft("access.finding", () -> !area.getText().equals(markdown) && controller.savedFindingDraft(resultId)
                        .filter(saved -> saved.markdown().equals(area.getText())).isEmpty(), "Discard the edits not saved to this draft?")
                .footerText("Markdown; Save draft keeps the edits with the result")
                .footerButtons(error, retest.retestFinding(resultId, area), saveDraft, saveFile, copy));
    }

    @Override
    public void refreshUi() {
        String reading = selectedRowId();
        names = AccessUi.namesById(controller);
        Map<String, AccessTestCase> cases = controller.testCases().stream()
                .collect(Collectors.toMap(AccessTestCase::id, Function.identity(), (a, b) -> a));
        List<AccessTestResult> results = controller.results();
        // Listed rows keep their place (the repository moves a rerun row to the end); new ones go last.
        Map<String, Object[]> rows = new LinkedHashMap<>();
        for (int row = 0; row < tableModel.getRowCount(); row++) rows.put((String) tableModel.getValueAt(row, ROW), null);
        for (AccessTestResult result : results) {
            AccessTestCase testCase = cases.get(result.testCaseId());
            rows.put(result.testCaseId(), new Object[]{
                    names.getOrDefault(result.testCaseId(), "(deleted row)"),
                    testCase == null ? "" : AccessUi.name(names, testCase.target().targetAuthProfileId()),
                    testCase == null ? "" : testCase.expected(),
                    result.verdict(),
                    AccessUi.humanize(result.reason(), names),
                    ownerDiff.summaryOf(result.id()),
                    result.finishedAtEpochMillis() == 0 ? null : result.finishedAtEpochMillis(),
                    result.id(),
                    status(result.id()),
                    result.testCaseId()});
        }
        rows.values().removeIf(java.util.Objects::isNull);

        Point corner = tableScroll.getViewport().getViewPosition();
        int top = table.rowAtPoint(corner);
        String topRow = top < 0 ? "" : rowId(top);
        int offset = top < 0 ? 0 : corner.y - table.getCellRect(top, 0, true).y;
        refreshing = true;
        try {
            pinned = reading;
            AccessTables.sync(tableModel, ROW, List.copyOf(rows.values()));
            applyFilter();
            int again = viewRow(reading);
            if (again >= 0 && again != table.getSelectedRow()) table.setRowSelectionInterval(again, again);
        } finally {
            refreshing = false;
        }
        showOwnerColumn();
        int moved = viewRow(topRow);
        if (moved >= 0 && table.getCellRect(moved, 0, true).y + offset != corner.y) {
            tableScroll.validate();
            tableScroll.getViewport().setViewPosition(new Point(corner.x, table.getCellRect(moved, 0, true).y + offset));
        }

        int index = 0;
        for (Filter value : Filter.values()) {
            long count = value.verdict == null ? results.size()
                    : results.stream().filter(result -> result.verdict() == value.verdict).count();
            if (filter.getComponent(index) instanceof AbstractButton segment) segment.setText(value.label + " " + count);
            index++;
        }
        filter.revalidate();
        cards.show(content, results.isEmpty() ? "empty" : "results");
        refreshRuns();
        away = false;
        showEvidence();
        ownerDiff.refresh();
    }

    /** HTTP status of a result's response, or null when there was none (Reason says why). */
    private Integer status(String resultId) {
        return statuses.computeIfAbsent(resultId, id -> controller.evidenceByResultId(id).map(AccessEvidence::responseRaw)
                .filter(raw -> !raw.isBlank())
                .map(raw -> RawHttpMessage.parse((raw.lines().findFirst().orElse("") + "\r\n\r\n").getBytes(StandardCharsets.UTF_8)).status())
                .filter(status -> status > 0).orElse(null));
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
        boolean follow = away && run.getSelectedIndex() == 0;
        String testCaseId = selectedRowId();
        List<AccessTestResult> history = testCaseId.isBlank() ? List.of() : controller.resultHistory(testCaseId);
        fillingRuns = true;
        try {
            run.removeAllItems();
            for (int index = 0; index < history.size(); index++) {
                AccessTestResult result = history.get(index);
                run.addItem(new RunChoice(result.id(), "#" + (history.size() - index) + " · "
                        + (result.finishedAtEpochMillis() == 0 ? "not finished"
                        : finished(result.finishedAtEpochMillis(), LocalDate.now()))
                        + " · " + EnumLabels.label(result.verdict()) + (index == 0 ? " (latest)" : "")));
                if (!follow && result.id().equals(shown)) run.setSelectedIndex(index);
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

    private void userFilter() {
        pinned = "";
        applyFilter();
    }

    private void showAll() {
        search.setText("");
        filter.setSelected(Filter.ALL);
        userFilter();
    }

    private void applyFilter() {
        Filter selected = filter.getSelected();
        String text = search.filter();
        sorter.setRowFilter(new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                if (!pinned.isEmpty() && pinned.equals(entry.getValue(ROW))) return true;
                if (selected != null && selected.verdict != null && entry.getValue(VERDICT) != selected.verdict) return false;
                if (text.isEmpty()) return true;
                for (int column : new int[]{0, 1, REASON, STATUS}) {
                    if (entry.getStringValue(column).toLowerCase(Locale.ROOT).contains(text)) return true;
                }
                return false;
            }
        });
        int total = tableModel.getRowCount();
        search.setCount(table.getRowCount(), total);
        hidden.setText(total + " hidden by the filter");
        tableCards.show(tableArea, total > 0 && table.getRowCount() == 0 ? "filteredOut" : "rows");
    }

    private void showEvidence() {
        String resultId = shownResultId();
        latestRun.setVisible(run.getSelectedIndex() > 0);
        ownerDiff.show(resultId);
        AccessEvidence evidence = resultId.isBlank() ? null : controller.evidenceByResultId(resultId).orElse(null);
        if (evidence == shownEvidence) return; // a refresh leaves the editors where the user scrolled them
        shownEvidence = evidence;
        if (request == null) {
            request = RawMessageView.request(api, false);
            response = RawMessageView.response(api);
            requestPage.removeAll();
            requestPage.add(request.component());
            responsePage.add(response.component());
        }
        request.setText(evidence == null ? "" : evidence.renderedRequestRaw());
        response.setText(evidence == null ? "" : evidence.responseRaw());
        postChecks.setText(evidence == null ? "" : flowStepSummary(evidence) + postCheckSummary(evidence) + teardownSummary(evidence));
        postChecks.setCaretPosition(0);
        details.setTitleAt(details.indexOfComponent(checksPage), "Checks (" + (evidence == null ? 0 : evidence.flowStepEvidence().size()
                + evidence.postCheckEvidence().size() + evidence.teardownEvidence().size()) + ")");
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
        return row < 0 ? "" : (String) tableModel.getValueAt(table.convertRowIndexToModel(row), ID);
    }

    /** Matrix row id of the selected result, or "". */
    private String selectedRowId() {
        int row = table.getSelectedRow();
        return row < 0 ? "" : rowId(row);
    }

    private String rowId(int viewRow) {
        return (String) tableModel.getValueAt(table.convertRowIndexToModel(viewRow), ROW);
    }

    private int viewRow(String rowId) {
        for (int row = 0; row < table.getRowCount(); row++) if (rowId(row).equals(rowId)) return row;
        return -1;
    }

    /** Selects the row of a result, also when the filter hides it, and shows that run of it. */
    void select(String resultId) {
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String rowId = (String) tableModel.getValueAt(row, ROW);
            List<AccessTestResult> history = controller.resultHistory(rowId);
            for (int index = 0; index < history.size(); index++) {
                if (!history.get(index).id().equals(resultId)) continue;
                pinned = rowId;
                applyFilter();
                int view = viewRow(rowId);
                table.setRowSelectionInterval(view, view);
                table.scrollRectToVisible(table.getCellRect(view, 0, true));
                if (index < run.getItemCount()) run.setSelectedIndex(index);
                return;
            }
        }
    }
}
