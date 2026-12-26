package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.manual.ManualCompareSummary;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.manual.ManualLaneMatrix;
import dev.nquangit.corestra.manual.ManualMark;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.manual.ManualRequestIdentity;
import dev.nquangit.corestra.manual.ManualSeenValues;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.util.UniqueLabels;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.TextAttribute;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Compare tab: a steps × actors matrix (status · size · equality group, ⚑ reference values seen), the tester's own
 * marks, and a lazily computed pair detail (reference ↔ selected actor) below. Facts only: there is no automatic
 * verdict anywhere. Matrix and pair detail are computed on a worker thread, never on the EDT.
 */
public final class ManualCompareView extends JPanel implements AutoCloseable {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Consumer<List<byte[]>> comparer;
    private final Consumer<String> promote;
    private java.util.function.BiConsumer<String, String> testAsOthers;
    private final PersistedObject projectData;
    private final ExecutorService ownWorker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "corestra-manual-compare"); t.setDaemon(true); return t; });
    /** Runs matrix/pair/export work; replaced in tests. */
    Executor worker = ownWorker;
    /** Delivers results to the UI; replaced in tests. */
    Executor edt = SwingUtilities::invokeLater;
    private final ManualLaneMatrix.Cache cache = new ManualLaneMatrix.Cache();
    private ManualIgnoreRules rules;
    private int rulesVersion;

    // Declared before the tables: their models read these during construction.
    private String flowName = "";
    private List<FlowStep> steps = List.of();
    private List<ManualLaneMatrix.Lane> lanes = List.of();
    private Map<String, ManualMark> marks = new HashMap<>();
    private final JComboBox<LaneItem> reference = new JComboBox<>();
    private final JButton ignoreButton = StyledButton.neutral("Ignore rules…");
    private final JCheckBox hideEqual = new JCheckBox("Hide all-equal steps");
    private final JMenuItem sendStep = new JMenuItem("Send step to Comparer");
    private final MatrixModel matrixModel = new MatrixModel();
    private final JTable matrix = new JTable(matrixModel);
    /** "# · Step" beside the matrix: stays in view while the actors scroll sideways. */
    private final JTable stepNames = new JTable(new AbstractTableModel() {
        @Override public int getRowCount() { return matrixModel.getRowCount(); }
        @Override public int getColumnCount() { return 1; }
        @Override public String getColumnName(int column) { return "Step"; }
        @Override public Object getValueAt(int row, int column) { return matrixModel.getValueAt(row, 0) + " · " + matrixModel.getValueAt(row, 1); }
    });
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards), empty = new JPanel(new BorderLayout());
    private final JComponent solo;
    private Runnable newFlow = () -> { }, addActor = () -> { }, runAll = () -> { };
    private boolean running;
    private String emptyTitle = "";
    private final JLabel status = new JLabel(" ");

    private final JLabel pairTitle = new JLabel("Select a cell to compare with the reference.");
    /** Pair facts and request-identity facts as small wrapping pills. */
    private final JPanel facts = pillRow(), identity = pillRow();
    private final WrappedText seenHint = new WrappedText("");
    private final JComboBox<String> fieldFilter = new JComboBox<>(new String[]{"Changed", "Same", "Ignored", "All"});
    private final FieldModel fieldModel = new FieldModel();
    private final HeaderModel headerModel = new HeaderModel();
    private final SeenModel seenModel = new SeenModel();
    private final JTable fieldTable = new JTable(fieldModel), headerTable = new JTable(headerModel), seenTable = new JTable(seenModel);
    private final JTabbedPane pairTabs = new JTabbedPane();

    private Runnable marksChanged = () -> { };
    private boolean allBecauseSame;
    private String signature = "";
    private long matrixGeneration, pairGeneration;
    private ManualLaneMatrix.Result result;
    /** Pair being shown: left (reference or chosen actor), right (selected cell's actor), step. */
    private String pairLeft, pairRight, pairStep;
    private PairDetail detail;
    private boolean updating;
    /** Work counters, for tests. */
    int matrixBuilds, pairComputations;

    /** Pair detail facts for one step and two actors. */
    record PairDetail(String step, String left, String right, ResponseDiff.Result diff, List<ManualRequestIdentity.Fact> identity,
                      ManualSeenValues.Result seen) { }

    private record LaneItem(String id, String label) {
        @Override public String toString() { return label; }
    }

    /**
     * @param comparer    receives responses to send to Burp Comparer (two or more, in actor order)
     * @param promote     opens "Promote to Access Testing…" for a step id (null = the selected request)
     * @param projectData project extension data for ignore rules; null keeps rules in memory only
     */
    public ManualCompareView(Consumer<List<byte[]>> comparer, Consumer<String> promote, PersistedObject projectData) {
        super(new BorderLayout(0, 2));
        this.comparer = Objects.requireNonNull(comparer, "comparer");
        this.promote = Objects.requireNonNull(promote, "promote");
        this.projectData = projectData;
        rules = new ManualIgnoreRules(projectData == null ? List.of() : ManualIgnoreRules.load(projectData));

        JPanel top = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 6, 2)); // wraps in the ~450 px column
        top.add(new JLabel("Reference")); top.add(reference);
        reference.setToolTipText("Actor every other actor is compared with; it gets group A");
        reference.addActionListener(e -> { if (!updating) { pairLeft = null; scheduleMatrix(true); } });
        ignoreButton.setToolTipText("Volatile fields left out when grouping equal responses (they stay visible in the diff)");
        ignoreButton.addActionListener(e -> editIgnoreRules());
        top.add(ignoreButton);
        hideEqual.setName("manualCompareHideEqual");
        hideEqual.addActionListener(e -> showMatrix());
        top.add(hideEqual);
        sendStep.setToolTipText("Send the selected step's responses of all actors to Burp Comparer");
        sendStep.addActionListener(e -> sendStep(selectedStepId()));
        JMenuItem export = new JMenuItem("Export summary…");
        export.setToolTipText("Markdown summary: matrix, your marks and notes, seen values (raw values, no redaction)");
        export.addActionListener(e -> exportSummary());
        JMenuItem promoteItem = new JMenuItem("Promote to Access Testing…");
        promoteItem.setToolTipText("Create a disabled Access Testing flow target and matrix rows from the selected step; nothing is sent");
        promoteItem.addActionListener(e -> promote.accept(selectedStepId()));
        StyledButton more = StyledButton.icon("⋯", "Send step to Comparer, Export summary, Promote to Access Testing");
        more.setName("manualCompareMore");
        more.addActionListener(e -> MenuGroup.popup(List.of(new MenuGroup.Entry(MenuGroup.CLIPBOARD, sendStep),
                new MenuGroup.Entry(MenuGroup.EDIT, export), new MenuGroup.Entry(MenuGroup.SUGGEST, promoteItem)))
                .show(more, 0, more.getHeight()));
        top.add(more);
        add(top, BorderLayout.NORTH);

        matrix.setName("manualCompareMatrix");
        matrix.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        matrix.setCellSelectionEnabled(true);
        matrix.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        matrix.setDefaultRenderer(Object.class, new MatrixRenderer());
        matrix.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) cellSelected(); });
        matrix.getColumnModel().getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) cellSelected(); });
        installCellMenu();
        // AUTO_RESIZE_OFF: many actors scroll sideways; the step names stay.
        matrix.setFillsViewportHeight(true);
        JScrollPane matrixScroll = new JScrollPane(matrix);
        matrixScroll.setRowHeaderView(stepNames);
        matrixScroll.setCorner(ScrollPaneConstants.UPPER_LEFT_CORNER, stepNames.getTableHeader());
        installStepNames();
        JPanel matrixArea = new JPanel(new BorderLayout());
        solo = new dev.nquangit.corestra.ui.component.InlineMessage(UiPalette.Tone.INFO, "Only one actor: there is nothing to compare its answers with.",
                "Add actor", () -> addActor.run());
        solo.setVisible(false);
        matrixArea.add(solo, BorderLayout.NORTH); matrixArea.add(matrixScroll, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, matrixArea, pairPanel());
        split.setResizeWeight(.45); split.setBorder(null);
        body.add(split, "split"); body.add(empty, "empty");
        add(body, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        // One-line labels in the ~450 px column are clipped: the full text is in the tooltip.
        for (JLabel label : List.of(status, pairTitle))
            label.addPropertyChangeListener("text", e -> label.setToolTipText(Tooltips.text(label.getText().isBlank() ? null : label.getText())));
        status.setMinimumSize(new java.awt.Dimension(0, 0));
    }

    /** What the empty view offers: a manual flow, another actor, a run. */
    void setEmptyActions(Runnable newFlow, Runnable addActor, Runnable runAll) { this.newFlow = newFlow; this.addActor = addActor; this.runAll = runAll; }

    /** While a run is active the empty view waits for it instead of offering one. */
    void setRunning(boolean value) { if (running != value) { running = value; showEmptyOrMatrix(); } }

    /** Nothing to compare: says why, with the one action that changes it. */
    private void showEmptyOrMatrix() {
        boolean none = lanes.stream().allMatch(lane -> lane.exchanges().isEmpty());
        int equal = result == null ? 0 : result.rows().size();
        solo.setVisible(!none && lanes.size() == 1);
        if (none && lanes.isEmpty()) showEmpty("No manual flow", "Compare shows what each actor got for every request of a flow.", "New flow…", newFlow);
        else if (none && running) showEmpty("Waiting for answers", "They appear here when the run ends.", null, null);
        else if (none && lanes.size() == 1) showEmpty("Only one actor", "Compare needs a second actor that sends the same requests.", "Add actor", addActor);
        else if (none) showEmpty("Not run yet", "No actor has an answer to compare. The run sends every request of this flow for each actor.", "Run all requests", runAll);
        else if (matrixModel.rows.isEmpty() && equal > 0) showEmpty(equal == 1 ? "The step is equal" : "All " + equal + " steps are equal",
                "Every actor got the same answer, after the ignore rules. Hide all-equal steps hides them.", "Show all", hideEqual::doClick);
        else { emptyTitle = ""; cards.show(body, "split"); }
    }

    private void showEmpty(String title, String why, String action, Runnable run) {
        cards.show(body, "empty");
        if (title.equals(emptyTitle)) return;
        emptyTitle = title;
        empty.removeAll();
        if (action == null) empty.add(dev.nquangit.corestra.ui.component.EmptyStateCard.create(title, why));
        else {
            JButton button = StyledButton.neutral(action);
            button.setName("manualCompareEmptyAction");
            button.addActionListener(e -> run.run());
            empty.add(dev.nquangit.corestra.ui.component.EmptyStateCard.create(title, why, button));
        }
        empty.revalidate(); empty.repaint();
    }

    /** The step column shares rows, selection and menu with the matrix. */
    private void installStepNames() {
        stepNames.setName("manualCompareSteps");
        stepNames.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        stepNames.setSelectionModel(matrix.getSelectionModel());
        stepNames.setFocusable(false);
        stepNames.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, false, row, column);
                setToolTipText(Tooltips.text(Objects.toString(value, "")));
                return this;
            }
        });
        matrix.addPropertyChangeListener("rowHeight", e -> stepNames.setRowHeight(matrix.getRowHeight()));
        stepNames.setRowHeight(matrix.getRowHeight());
        MouseAdapter toMatrix = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { forward(e); }
            @Override public void mouseReleased(MouseEvent e) { forward(e); }
            private void forward(MouseEvent e) { if (e.isPopupTrigger()) matrix.dispatchEvent(SwingUtilities.convertMouseEvent(stepNames, e, matrix)); }
        };
        stepNames.addMouseListener(toMatrix);
    }

    private JComponent pairPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 2));
        JPanel head = new JPanel(); head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        pairTitle.setFont(pairTitle.getFont().deriveFont(Font.BOLD));
        for (JComponent c : List.of(pairTitle, facts, identity)) { c.setAlignmentX(LEFT_ALIGNMENT); head.add(c); }
        facts.setName("manualCompareFacts"); identity.setName("manualCompareIdentity");
        panel.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout());
        JPanel bodyBar = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 4, 1));
        bodyBar.add(new JLabel("Show")); bodyBar.add(fieldFilter);
        fieldFilter.addActionListener(e -> fieldModel.refilter());
        JButton sendPair = StyledButton.neutral("Send pair to Comparer");
        sendPair.addActionListener(e -> sendPair());
        bodyBar.add(sendPair);
        body.add(bodyBar, BorderLayout.NORTH);
        fieldTable.setDefaultRenderer(Object.class, new IgnoredRenderer(row -> fieldModel.rows.get(row).ignored()));
        headerTable.setDefaultRenderer(Object.class, new IgnoredRenderer(row -> headerModel.rows.get(row).ignored()));
        seenTable.setDefaultRenderer(Object.class, new IgnoredRenderer(row -> seenModel.rows.get(row).echo()));
        RowActions.on(fieldTable).item("Ignore this JSON path…", () -> {
            int row = fieldTable.getSelectedRow();
            if (row >= 0) ignoreJsonPath(fieldModel.rows.get(fieldTable.convertRowIndexToModel(row)).path());
        }).install();
        body.add(EmptyHint.wrap(fieldTable, "No JSON fields to show (pick another filter, or the bodies are not JSON)."), BorderLayout.CENTER);
        pairTabs.addTab("Body", body);
        pairTabs.addTab("Headers", EmptyHint.wrap(headerTable, "No non-noise headers."));
        JPanel seen = new JPanel(new BorderLayout());
        seen.add(EmptyHint.wrap(seenTable, "No reference values found in this response."), BorderLayout.CENTER);
        seen.add(seenHint, BorderLayout.SOUTH);
        pairTabs.addTab("Reference values seen", seen);
        panel.add(pairTabs, BorderLayout.CENTER);
        return panel;
    }

    // ── data ────────────────────────────────────────────────────────────────

    /**
     * Shows a flow. Cheap on the EDT: the matrix is rebuilt on the worker only when the data changed.
     *
     * @param marks        live step id → mark map owned by the caller (persisted by it); edited in place
     * @param marksChanged called after the tester edits a mark or note
     */
    public void setData(String flowName, List<FlowStep> steps, List<ManualLaneMatrix.Lane> lanes, Map<String, ManualMark> marks, Runnable marksChanged) {
        this.flowName = Objects.requireNonNullElse(flowName, "");
        this.steps = List.copyOf(steps);
        this.lanes = List.copyOf(lanes);
        this.marks = Objects.requireNonNull(marks, "marks");
        this.marksChanged = Objects.requireNonNull(marksChanged, "marksChanged");
        updating = true;
        try {
            Object previous = reference.getSelectedItem();
            reference.removeAllItems();
            var labels = UniqueLabels.of(lanes.stream().map(ManualLaneMatrix.Lane::name).toList());
            for (int i = 0; i < lanes.size(); i++) reference.addItem(new LaneItem(lanes.get(i).id(), labels.get(i)));
            for (int i = 0; i < reference.getItemCount(); i++)
                if (previous instanceof LaneItem p && reference.getItemAt(i).id().equals(p.id())) reference.setSelectedIndex(i);
        } finally { updating = false; }
        scheduleMatrix(false);
    }

    private Consumer<Boolean> onResult;

    /** Called on the EDT after each new matrix build with "some step differs between actors". */
    public void setOnResult(Consumer<Boolean> onResult) { this.onResult = onResult; }

    /** The current mark map (same instance the caller passed). */
    public Map<String, ManualMark> marks() { return marks; }

    /** Matrix currently shown (null until the first build finishes). */
    ManualLaneMatrix.Result result() { return result; }

    /** Pair detail currently shown, or null. */
    PairDetail detail() { return detail; }

    private String referenceId() {
        return reference.getSelectedItem() instanceof LaneItem item ? item.id() : null;
    }

    private String signature() {
        StringBuilder s = new StringBuilder().append(referenceId()).append('#').append(rulesVersion);
        steps.forEach(st -> s.append('|').append(st.id()).append(':').append(st.name()));
        for (var lane : lanes) {
            s.append("||").append(lane.id()).append(':').append(lane.name()).append(':').append(lane.variables().hashCode());
            new TreeMap<>(lane.exchanges()).forEach((step, ex) -> s.append(';').append(step).append('=').append(ex.completedAt()).append('/').append(ex.response().length()));
        }
        return s.toString();
    }

    private void scheduleMatrix(boolean force) {
        String next = signature();
        if (!force && next.equals(signature)) { matrix.repaint(); return; }
        signature = next;
        long generation = ++matrixGeneration;
        var stepsNow = steps; var lanesNow = lanes; String ref = referenceId(); var rulesNow = rules;
        if (lanesNow.isEmpty()) { result = null; showMatrix(); clearPair(); return; }
        status.setText("Comparing…");
        worker.execute(() -> {
            matrixBuilds++;
            var built = ManualLaneMatrix.build(stepsNow, lanesNow, ref, rulesNow, cache);
            edt.execute(() -> {
                if (generation != matrixGeneration) return;
                result = built;
                showMatrix();
                if (onResult != null) onResult.accept(built.rows().stream().anyMatch(r -> !r.allEqual()));
                status.setText("Same letter = same answer · * after ignore rules · ⚑ reference values seen");
                status.setToolTipText(Tooltips.text("Facts only, no verdict. Same letter = equal status and body after the ignore rules; * = equal only because of them. ⚑ = values of the reference seen."));
                if (pairStep != null) schedulePair(); // refresh the open pair with the new exchanges
            });
        });
    }

    private void showMatrix() {
        int row = matrix.getSelectedRow(), column = matrix.getSelectedColumn();
        String step = selectedStepId();
        matrixModel.rows = result == null ? List.of() : result.rows().stream().filter(r -> !hideEqual.isSelected() || !r.allEqual()).toList();
        matrixModel.fireTableStructureChanged();
        var columns = matrix.getColumnModel();
        for (int i = 0; i < columns.getColumnCount(); i++)
            if (i < 2) { columns.getColumn(i).setMinWidth(0); columns.getColumn(i).setMaxWidth(0); } // shown by stepNames
            else columns.getColumn(i).setPreferredWidth(i < 2 + lanes.size() ? laneWidth(i) : i == 2 + lanes.size() ? 95 : 260);
        ((AbstractTableModel) stepNames.getModel()).fireTableDataChanged();
        var names = stepNames.getFontMetrics(stepNames.getFont());
        int widest = 0;
        for (int i = 0; i < matrixModel.rows.size(); i++) widest = Math.max(widest, names.stringWidth(Objects.toString(stepNames.getValueAt(i, 0))));
        stepNames.setPreferredScrollableViewportSize(new Dimension(Math.clamp(widest + 14, 90, 190), 0));
        showEmptyOrMatrix();
        columns.getColumn(matrixModel.markColumn()).setCellEditor(new DefaultCellEditor(new JComboBox<>(ManualMark.Kind.values())));
        int count = ignoreHits();
        ignoreButton.setText("Ignore rules (" + rules.rules().size() + ")…");
        ignoreButton.setToolTipText(Tooltips.text("Volatile fields left out when grouping (" + count + " hits in this flow); they stay visible in the diff"));
        // Keep the selected cell on the same step after a rebuild.
        for (int i = 0; i < matrixModel.rows.size(); i++)
            if (matrixModel.rows.get(i).stepId().equals(step) && column >= 0 && column < matrix.getColumnCount()) { matrix.changeSelection(i, column, false, false); return; }
        if (row >= 0 && row < matrix.getRowCount() && column >= 0 && column < matrix.getColumnCount()) matrix.changeSelection(row, column, false, false);
    }

    /** The actor's name, run time and answers in full, within reason. */
    private int laneWidth(int column) {
        int widest = matrix.getFontMetrics(matrix.getTableHeader().getFont()).stringWidth(matrixModel.getColumnName(column));
        var metrics = matrix.getFontMetrics(matrix.getFont());
        for (int row = 0; row < matrixModel.rows.size(); row++)
            if (matrixModel.getValueAt(row, column) instanceof ManualLaneMatrix.Cell cell) widest = Math.max(widest, metrics.stringWidth(cellText(cell)));
        return Math.clamp(widest + 18, 110, 200);
    }

    private int ignoreHits() {
        return result == null ? 0 : Arrays.stream(result.hits()).sum();
    }

    // ── selection and pair detail ───────────────────────────────────────────

    private String selectedStepId() {
        int row = matrix.getSelectedRow();
        return row < 0 || row >= matrixModel.rows.size() ? null : matrixModel.rows.get(row).stepId();
    }

    private String selectedLaneId() {
        int column = matrix.getSelectedColumn() - 2;
        return column < 0 || column >= lanes.size() ? null : lanes.get(column).id();
    }

    private void cellSelected() {
        String step = selectedStepId(), lane = selectedLaneId();
        sendStep.setText("Send step to Comparer" + (step == null ? "" : " (" + responses(step).size() + ")"));
        if (step == null || lane == null) return;
        if (Objects.equals(step, pairStep) && Objects.equals(lane, pairRight)) return; // same cell (row + column listeners)
        showPair(referenceId(), lane, step);
    }

    /** Opens the pair detail for two actors on one step; the diff itself is computed on the worker. */
    void showPair(String left, String right, String step) {
        pairStep = step; pairRight = right; pairLeft = Objects.equals(left, referenceId()) ? null : left;
        schedulePair();
    }

    private void schedulePair() {
        String left = pairLeft != null ? pairLeft : referenceId(), right = pairRight, step = pairStep;
        var a = lane(left); var b = lane(right);
        long generation = ++pairGeneration;
        if (a == null || b == null || step == null) { clearPair(); return; }
        String title = position(step) + " — " + name(left) + " ↔ " + name(right);
        if (left.equals(right)) { clearPair(); pairTitle.setText(title + ": this is the reference actor; select another actor's cell."); return; }
        var ea = a.exchanges().get(step); var eb = b.exchanges().get(step);
        var none = ea == null || ea.response().isEmpty() ? ea : eb;
        if (none == null || none.response().isEmpty()) {
            clearPair();
            pairTitle.setText(title + ": " + (none == ea ? name(left) : name(right)) + " has no response for this step"
                    + (none == null || none.whyNone().isEmpty() ? "." : " (" + none.whyNone() + ")."));
            return;
        }
        pairTitle.setText(title + " (computing…)");
        var stepsNow = steps; var rulesNow = rules;
        worker.execute(() -> {
            pairComputations++;
            var ra = RawHttpMessage.parse(ea.responseBytes()); var rb = RawHttpMessage.parse(eb.responseBytes());
            var computed = new PairDetail(step, left, right, ResponseDiff.diff(ra, rb, rulesNow), ManualRequestIdentity.compare(ea.request(), eb.request()),
                    ManualSeenValues.find(ManualSeenValues.candidates(a.variables(), stepsNow, a.exchanges()), rb, eb.request(), b.variables()));
            edt.execute(() -> { if (generation == pairGeneration) showDetail(computed, title, ea, eb); });
        });
    }

    private void showDetail(PairDetail d, String title, ManualLaneMatrix.Exchange ea, ManualLaneMatrix.Exchange eb) {
        detail = d;
        var diff = d.diff();
        boolean same = diff.refStatus() == diff.otherStatus() && (diff.json() ? diff.fields().stream()
                .noneMatch(field -> !field.ignored() && field.change() != ResponseDiff.Change.SAME) && !diff.truncated() : diff.bodiesIdentical());
        long ignoredChanges = diff.fields().stream().filter(field -> field.ignored() && field.change() != ResponseDiff.Change.SAME).count();
        pairTitle.setText(title + (!same ? "" : ignoredChanges == 0 ? ": identical status and body"
                : ": equal only after the ignore rules (" + ignoredChanges + " ignored field(s) differ)"));
        // Nothing changed: list the fields instead of an empty "Changed" page; back to Changed on the next difference.
        if (same && diff.json() && "Changed".equals(fieldFilter.getSelectedItem())) { fieldFilter.setSelectedItem("All"); allBecauseSame = true; }
        else if (!same && allBecauseSame) { if ("All".equals(fieldFilter.getSelectedItem())) fieldFilter.setSelectedItem("Changed"); allBecauseSame = false; }
        var cellA = cell(d.step(), d.left()); var cellB = cell(d.step(), d.right());
        List<String> f = new ArrayList<>(List.of(
                "Status " + diff.refStatus() + " / " + diff.otherStatus(),
                "Size " + diff.refSize() + " / " + diff.otherSize() + " (" + signed(diff.otherSize() - diff.refSize()) + ")",
                "Body groups " + (cellA == null ? "—" : cellA.groupLabel()) + " / " + (cellB == null ? "—" : cellB.groupLabel()),
                "Time " + ea.durationMillis() + " / " + eb.durationMillis() + " ms"));
        if (diff.json()) f.addAll(List.of("JSON " + diff.count(ResponseDiff.Change.CHANGED) + " changed",
                diff.count(ResponseDiff.Change.ADDED) + " added", diff.count(ResponseDiff.Change.REMOVED) + " removed",
                diff.count(ResponseDiff.Change.SAME) + " same", diff.ignoredCount() + " ignored"
                        + (diff.truncated() ? " (first " + ResponseDiff.MAX_FIELDS + " fields)" : "")));
        else f.add("Body not JSON or over 1 MiB: SHA-256 " + diff.refHash() + " / " + diff.otherHash()
                + (diff.bodiesIdentical() ? " (identical bytes)" : " (different bytes); use Send pair to Comparer"));
        setPills(facts, null, f.stream().map(text -> Map.entry(text, UiPalette.Tone.MUTED)).toList());
        setPills(identity, "Request identity", d.identity().isEmpty()
                ? List.of(Map.entry("no Authorization, session cookie or token parameter in either request", UiPalette.Tone.MUTED))
                : d.identity().stream().map(fact -> Map.entry(fact.toString(), fact.state() == ManualRequestIdentity.State.IDENTICAL
                        ? UiPalette.Tone.MUTED : UiPalette.Tone.WARN)).toList());
        fieldModel.set(diff.fields());
        headerModel.rows = diff.headers(); headerModel.fireTableDataChanged();
        seenModel.rows = d.seen().seen(); seenModel.fireTableDataChanged();
        seenModel.other = name(d.right());
        seenModel.fireTableStructureChanged();
        long echo = d.seen().seen().stream().filter(ManualSeenValues.Seen::echo).count();
        seenHint.setText(name(d.left()) + "'s variables and identifiers from " + name(d.left()) + "'s own responses, minus values "
                + name(d.right()) + " also has. " + d.seen().seen().size() + " seen (" + echo + " also in " + name(d.right())
                + "'s request, greyed). Skipped: " + d.seen().skipped() + " short, common or shared values. Facts only.");
        pairTabs.setTitleAt(1, "Headers (" + diff.headers().size() + ")");
        pairTabs.setTitleAt(2, "Reference values seen (" + d.seen().seen().size() + ")");
        fieldModel.columns = new String[]{"JSON path", name(d.left()), name(d.right()), "Change"};
        headerModel.columns = new String[]{"Header", name(d.left()), name(d.right()), "Change"};
        fieldModel.fireTableStructureChanged(); headerModel.fireTableStructureChanged();
    }

    private static JPanel pillRow() {
        return new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 4, 2));
    }

    /** Replaces {@code row}'s pills: an optional muted caption, then one pill per fact (text, tone). */
    private static void setPills(JPanel row, String caption, List<Map.Entry<String, UiPalette.Tone>> pills) {
        row.removeAll();
        if (caption != null && !pills.isEmpty()) {
            JLabel label = new JLabel(caption) {
                @Override public Color getForeground() { return UiPalette.muted(); }
            };
            row.add(label);
        }
        for (var pill : pills) row.add(new StatusPill(pill.getKey(), pill.getValue()));
        row.revalidate(); row.repaint();
    }

    private void clearPair() {
        detail = null;
        pairTitle.setText("Select a cell to compare with the reference.");
        setPills(facts, null, List.of()); setPills(identity, null, List.of()); seenHint.setText("");
        fieldModel.set(List.of());
        headerModel.rows = List.of(); headerModel.fireTableDataChanged();
        seenModel.rows = List.of(); seenModel.fireTableDataChanged();
    }

    // ── actions ─────────────────────────────────────────────────────────────

    private List<byte[]> responses(String step) {
        List<byte[]> out = new ArrayList<>();
        for (var lane : lanes) { var ex = lane.exchanges().get(step); if (ex != null) out.add(ex.responseBytes()); }
        return out;
    }

    /** Sends every actor's response of a step to Comparer (actor order). */
    void sendStep(String step) {
        if (step == null) { status.setText("Select a step first."); return; }
        var list = responses(step);
        if (list.size() < 2) { status.setText("At least two actors need a response for this step."); return; }
        comparer.accept(list);
        status.setText("Sent " + list.size() + " responses of " + position(step) + " to Comparer.");
    }

    private void sendPair() {
        if (detail == null) { status.setText("Select an actor's cell first."); return; }
        var a = lane(detail.left()).exchanges().get(detail.step()); var b = lane(detail.right()).exchanges().get(detail.step());
        comparer.accept(List.of(a.responseBytes(), b.responseBytes()));
        status.setText("Sent both responses to Comparer.");
    }

    private void installCellMenu() {
        // Right-click selects the cell (row and column) before the row menu opens.
        matrix.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { select(e); }
            @Override public void mouseReleased(MouseEvent e) { select(e); }
            private void select(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = matrix.rowAtPoint(e.getPoint()), column = matrix.columnAtPoint(e.getPoint());
                if (row >= 0 && column >= 0) matrix.changeSelection(row, column, false, false);
            }
        });
        RowActions.on(matrix)
                .item("Compare with reference", () -> { if (selectedLaneId() != null) showPair(referenceId(), selectedLaneId(), selectedStepId()); })
                .item("Compare with…", this::compareWith)
                .item("Send this step's responses (all actors) to Comparer", () -> sendStep(selectedStepId())).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .item("Ignore a JSON path from this response…", () -> ignoreJsonPath(null))
                .item("Promote to Access Testing…", () -> promote.accept(selectedStepId())).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .item("Test this step as the other actors", () -> {
                    if (testAsOthers != null && selectedStepId() != null)
                        testAsOthers.accept(selectedStepId(), selectedLaneId() == null ? referenceId() : selectedLaneId());
                }).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .install();
    }

    /** "Test this step as the other actors" from a cell: (step id, the cell's actor = the reference whose variables are copied). */
    public void setTestAsOthers(java.util.function.BiConsumer<String, String> action) { testAsOthers = action; }

    private void compareWith() {
        String step = selectedStepId(), right = selectedLaneId();
        if (step == null || right == null) { status.setText("Select an actor's cell first."); return; }
        var choices = lanes.stream().filter(l -> !l.id().equals(right)).map(l -> new LaneItem(l.id(), l.name())).toArray(LaneItem[]::new);
        if (choices.length == 0) return;
        Object picked = MessageDialogs.showInputDialog(this, "Compare " + name(right) + " with", "Compare with", JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
        if (picked instanceof LaneItem item) showPair(item.id(), right, step);
    }

    private void ignoreJsonPath(String path) {
        JComboBox<String> paths = new JComboBox<>();
        paths.setEditable(true);
        if (path != null) paths.addItem(path);
        else if (detail != null && Objects.equals(detail.step(), selectedStepId()))
            detail.diff().fields().stream().map(ResponseDiff.Field::path).distinct().limit(500).forEach(paths::addItem);
        if (paths.getItemCount() == 0) paths.addItem("$.");
        int answer = MessageDialogs.showOptionDialog(this, paths, "Ignore a JSON path (project rule)", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                null, new Object[]{"Ignore path", "Cancel"}, "Ignore path");
        if (answer != 0) return;
        String chosen = Objects.toString(paths.getEditor().getItem(), "").strip();
        List<ManualIgnoreRules.Rule> next = new ArrayList<>(rules.userRules());
        next.add(new ManualIgnoreRules.Rule(ManualIgnoreRules.Where.JSON_PATH, chosen, false));
        try { applyRules(next); }
        catch (RuntimeException invalid) { MessageDialogs.showMessageDialog(this, invalid.getMessage(), "Ignore rules", JOptionPane.ERROR_MESSAGE); }
    }

    private void editIgnoreRules() {
        int[] hits = result == null ? new int[0] : result.hits();
        ManualIgnoreRulesDialog.show(this, rules.rules(), hits).ifPresent(next -> {
            try { applyRules(next); }
            catch (RuntimeException invalid) { MessageDialogs.showMessageDialog(this, invalid.getMessage(), "Ignore rules", JOptionPane.ERROR_MESSAGE); }
        });
    }

    /** Validates, persists and applies user rules; the cache is cleared on the worker before the next build. */
    void applyRules(List<ManualIgnoreRules.Rule> userRules) {
        userRules.forEach(ManualIgnoreRules.Rule::validated);
        if (projectData != null) ManualIgnoreRules.save(projectData, userRules);
        rules = new ManualIgnoreRules(userRules);
        rulesVersion++;
        worker.execute(cache::clear);
        scheduleMatrix(true);
    }

    private void exportSummary() {
        if (result == null) { status.setText("Nothing to export yet."); return; }
        var matrixNow = result; var lanesNow = lanes; var stepsNow = steps; var marksNow = Map.copyOf(marks); String flow = flowName;
        status.setText("Preparing summary…");
        worker.execute(() -> {
            var reference = lanesNow.stream().filter(l -> l.id().equals(matrixNow.referenceLaneId())).findFirst().orElse(null);
            Map<String, Map<String, List<ManualSeenValues.Seen>>> seen = new HashMap<>();
            if (reference != null) {
                var candidates = ManualSeenValues.candidates(reference.variables(), stepsNow, reference.exchanges());
                for (var row : matrixNow.rows()) for (var lane : lanesNow) {
                    var ex = lane.exchanges().get(row.stepId());
                    if (lane == reference || ex == null) continue;
                    var found = ManualSeenValues.find(candidates, RawHttpMessage.parse(ex.responseBytes()), ex.request(), lane.variables()).seen();
                    if (!found.isEmpty()) seen.computeIfAbsent(row.stepId(), k -> new HashMap<>()).put(lane.id(), found);
                }
            }
            edt.execute(() -> {
                status.setText(" ");
                ExportDialog.show(this, onlyMarked -> ManualCompareSummary.markdown(flow, lanesNow, matrixNow, marksNow, seen, onlyMarked));
            });
        });
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private ManualLaneMatrix.Lane lane(String id) {
        return lanes.stream().filter(l -> l.id().equals(id)).findFirst().orElse(null);
    }

    private String name(String laneId) {
        for (int i = 0; i < reference.getItemCount(); i++) if (reference.getItemAt(i).id().equals(laneId)) return reference.getItemAt(i).label();
        var lane = lane(laneId); return lane == null ? "?" : lane.name();
    }

    private String position(String stepId) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).id().equals(stepId)) return "Step " + (i + 1) + " · " + steps.get(i).name();
        return "Step";
    }

    private ManualLaneMatrix.Cell cell(String step, String lane) {
        if (result == null) return null;
        return result.rows().stream().filter(r -> r.stepId().equals(step)).findFirst().map(r -> r.cells().get(lane)).orElse(null);
    }

    private static String signed(int value) { return value > 0 ? "+" + value : String.valueOf(value); }

    static String size(int bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }

    /** Compact cell text: "200 · 1.3 KB  A  ⚑5", "302 → /login  E", "—". */
    static String cellText(ManualLaneMatrix.Cell cell) {
        if (cell == null || cell.missing()) return cell == null || cell.problem().isEmpty() ? "—" : cell.problem();
        String text = cell.status() + (cell.redirect().isEmpty() ? " · " + size(cell.size()) : " → " + cell.redirect())
                + (cell.binary() ? " binary" : "") + "  " + cell.groupLabel();
        return cell.seenNew() > 0 ? text + "  ⚑" + cell.seenNew() : text;
    }

    @Override public void close() { ownWorker.shutdownNow(); }

    // ── models and renderers ────────────────────────────────────────────────

    private final class MatrixModel extends AbstractTableModel {
        List<ManualLaneMatrix.Row> rows = List.of();
        int markColumn() { return 2 + lanes.size(); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 4 + lanes.size(); }
        @Override public String getColumnName(int column) {
            if (column == 0) return "#";
            if (column == 1) return "Step";
            if (column == markColumn()) return "Your mark";
            if (column == markColumn() + 1) return "Note";
            var lane = lanes.get(column - 2);
            long run = lane.lastRun();
            return name(lane.id()) + (lane.id().equals(referenceId()) ? " (ref)" : "") + (run == 0 ? "" : " · " + CLOCK.format(Instant.ofEpochMilli(run)));
        }
        @Override public boolean isCellEditable(int row, int column) { return column >= markColumn(); }
        @Override public Object getValueAt(int row, int column) {
            var r = rows.get(row);
            ManualMark mark = marks.getOrDefault(r.stepId(), ManualMark.NONE);
            if (column == 0) return r.position();
            if (column == 1) return r.stepName();
            if (column == markColumn()) return mark.kind();
            if (column == markColumn() + 1) return mark.note();
            return r.cells().get(lanes.get(column - 2).id());
        }
        @Override public void setValueAt(Object value, int row, int column) {
            String stepId = rows.get(row).stepId();
            ManualMark old = marks.getOrDefault(stepId, ManualMark.NONE);
            ManualMark updated = column == markColumn() ? new ManualMark((ManualMark.Kind) value, old.note()) : new ManualMark(old.kind(), Objects.toString(value, ""));
            if (updated.isEmpty()) marks.remove(stepId); else marks.put(stepId, updated);
            marksChanged.run();
            fireTableRowsUpdated(row, row);
        }
    }

    private static final Color[] GROUP_LIGHT = {new Color(0xdce9fb), new Color(0xf6dff8), new Color(0xdcf3ea), new Color(0xfbecd2), new Color(0xe9e9e9)};
    private static final Color[] GROUP_DARK = {new Color(0x2a3b55), new Color(0x4a2f50), new Color(0x264a3e), new Color(0x4d3c1e), new Color(0x3c3c3c)};

    private final class MatrixRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            boolean laneCell = column >= 2 && column < matrixModel.markColumn();
            ManualLaneMatrix.Cell cell = value instanceof ManualLaneMatrix.Cell c ? c : null;
            super.getTableCellRendererComponent(table, laneCell ? cellText(cell) : value, selected, focus, row, column);
            setToolTipText(null);
            if (!laneCell) { // one renderer paints every cell: the colours of the last one must not stay
                if (!selected) { setBackground(table.getBackground()); setForeground(table.getForeground()); }
                return this;
            }
            var lane = lanes.get(column - 2);
            if (cell != null && !cell.missing()) {
                int index = cell.group().isEmpty() ? 0 : Math.min(cell.group().charAt(0) - 'A', GROUP_LIGHT.length - 1);
                if (!selected) setBackground(UiTheme.pick(GROUP_LIGHT[Math.max(0, index)], GROUP_DARK[Math.max(0, index)]));
                if (!selected) setForeground(cell.status() >= 400 ? UiTheme.pick(new Color(0xa32525), new Color(0xff8a8a))
                        : cell.status() >= 300 ? UiTheme.pick(new Color(0x7a5800), new Color(0xffd27a)) : table.getForeground());
                setToolTipText(Tooltips.text(name(lane.id()) + " · " + matrixModel.rows.get(row).stepName() + ": HTTP " + cell.status() + ", " + cell.size() + " bytes"
                        + (cell.redirect().isEmpty() ? "" : ", Location " + cell.redirect()) + ", body group " + cell.group() + (cell.afterRules() ? " (equal only after the ignore rules)" : "")
                        + ", " + cell.durationMillis() + " ms" + (cell.seen() > 0 ? ", " + cell.seen() + " reference value(s) seen ("
                        + cell.seenEcho() + " also in its request)" : "") + ". Facts only."));
            } else if (!selected) {
                setBackground(table.getBackground()); setForeground(table.getForeground());
                if (cell != null && !cell.problem().isEmpty()) setForeground(UiPalette.Tone.WARN.foreground());
                setToolTipText(Tooltips.text(name(lane.id()) + " has no retained response for this step"
                        + (cell == null || cell.problem().isEmpty() ? "." : ": " + cell.problem())));
            }
            return this;
        }
    }

    /** Greys out (and strikes through) rows the predicate flags: ignored fields, echoed values. */
    private static final class IgnoredRenderer extends DefaultTableCellRenderer {
        private final java.util.function.IntPredicate flagged;
        IgnoredRenderer(java.util.function.IntPredicate flagged) { this.flagged = flagged; }
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value == null ? "—" : value, selected, focus, row, column);
            boolean grey = flagged.test(table.convertRowIndexToModel(row));
            setFont(grey ? table.getFont().deriveFont(Map.of(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON)) : table.getFont());
            if (!selected) setForeground(grey ? Color.GRAY : table.getForeground());
            setToolTipText(Tooltips.text(value == null ? null : value.toString()));
            return this;
        }
    }

    private final class FieldModel extends AbstractTableModel {
        String[] columns = {"JSON path", "Reference", "Other", "Change"};
        List<ResponseDiff.Field> all = List.of(), rows = List.of();
        void set(List<ResponseDiff.Field> fields) { all = fields; refilter(); }
        void refilter() {
            String filter = Objects.toString(fieldFilter.getSelectedItem(), "All");
            rows = all.stream().filter(f -> switch (filter) {
                case "Changed" -> !f.ignored() && f.change() != ResponseDiff.Change.SAME;
                case "Same" -> !f.ignored() && f.change() == ResponseDiff.Change.SAME;
                case "Ignored" -> f.ignored();
                default -> true;
            }).toList();
            fireTableDataChanged();
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 4; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            var f = rows.get(row);
            return switch (column) {
                case 0 -> f.path(); case 1 -> f.ref(); case 2 -> f.other();
                default -> f.ignored() ? f.change().name().toLowerCase(Locale.ROOT) + " (ignored)" : f.change().name().toLowerCase(Locale.ROOT);
            };
        }
    }

    private static final class HeaderModel extends AbstractTableModel {
        String[] columns = {"Header", "Reference", "Other", "Change"};
        List<ResponseDiff.HeaderRow> rows = List.of();
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 4; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            var h = rows.get(row);
            return switch (column) {
                case 0 -> h.name(); case 1 -> h.ref(); case 2 -> h.other();
                default -> h.ignored() ? h.change().name().toLowerCase(Locale.ROOT) + " (ignored)" : h.change().name().toLowerCase(Locale.ROOT);
            };
        }
    }

    private static final class SeenModel extends AbstractTableModel {
        List<ManualSeenValues.Seen> rows = List.of();
        String other = "other";
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int column) { return switch (column) { case 0 -> "Reference value"; case 1 -> "Source"; default -> "Where in " + other + "'s response"; }; }
        @Override public Object getValueAt(int row, int column) {
            var s = rows.get(row);
            return switch (column) {
                case 0 -> s.value(); case 1 -> s.source();
                default -> String.join(", ", s.where()) + (s.echo() ? " (also in " + other + "'s request)" : "");
            };
        }
    }

    /** Markdown export: text area, "Only marked steps", Copy and Save…. */
    static final class ExportDialog {
        private ExportDialog() { }
        static void show(Component parent, java.util.function.Function<Boolean, String> render) {
            JTextArea text = new JTextArea(render.apply(false), 24, 100);
            text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, text.getFont().getSize()));
            JCheckBox onlyMarked = new JCheckBox("Only marked steps");
            onlyMarked.addActionListener(e -> { text.setText(render.apply(onlyMarked.isSelected())); text.setCaretPosition(0); });
            JButton copy = StyledButton.neutral("Copy");
            copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(text.getText()), null));
            JButton save = StyledButton.neutral("Save…");
            save.addActionListener(e -> {
                JFileChooser chooser = new JFileChooser();
                chooser.setSelectedFile(new java.io.File("compare-summary.md"));
                if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return;
                try { java.nio.file.Files.writeString(chooser.getSelectedFile().toPath(), text.getText(), StandardCharsets.UTF_8); }
                catch (java.io.IOException ex) { MessageDialogs.showMessageDialog(parent, "Could not save: " + ex.getMessage(), "Export summary", JOptionPane.ERROR_MESSAGE); }
            });
            JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
            bar.add(onlyMarked); bar.add(new JLabel("Contains raw request/response values (no redaction).")); bar.add(copy); bar.add(save);
            JPanel content = new JPanel(new BorderLayout(0, 4));
            content.add(bar, BorderLayout.NORTH);
            content.add(new JScrollPane(text), BorderLayout.CENTER);
            text.setCaretPosition(0);
            MessageDialogs.showMessageDialog(parent, content, "Export compare summary · Markdown", JOptionPane.PLAIN_MESSAGE);
        }
    }
}
