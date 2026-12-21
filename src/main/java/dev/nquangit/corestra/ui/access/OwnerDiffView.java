package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.evaluate.OwnerDiff;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.manual.ManualIgnoreRulesDialog;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import dev.nquangit.corestra.ui.component.UiPalette;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.font.TextAttribute;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Results detail "Vs owner": the shown result's response against the latest response of its owner row (the ALLOW
 * row of the same target and data). DENY rows that got 2xx are compared unasked, any other row on Compare. Facts
 * only: verdicts never change.
 */
final class OwnerDiffView extends JPanel {
    /** Responses sent by Learn noisy fields, on top of the owner's kept one. */
    static final int LEARN_SENDS = 3;

    /** One comparison; {@code ownerResultId} names the owner run it was made against. */
    record Compared(String ownerName, String ownerResultId, ResponseDiff.Result diff) { }

    private final AccessUiController controller;
    private final MontoyaApi api;
    private final Runnable onSummaries;
    private final Map<String, Compared> compared = new ConcurrentHashMap<>();
    private final Set<String> requested = ConcurrentHashMap.newKeySet();
    private List<DiffIgnoreRules.Rule> userRules;
    private volatile DiffIgnoreRules rules;
    private int generation;
    private String shown = "";

    private final JLabel summary = new JLabel(" ");
    private final JButton compare = StyledButton.neutral("Compare with owner");
    private final JButton ignore = StyledButton.neutral("Ignore rules…");
    private final JButton learn = StyledButton.neutral("Learn noisy fields");
    private final LineModel model = new LineModel();

    OwnerDiffView(AccessUiController controller, MontoyaApi api, Runnable onSummaries) {
        super(new BorderLayout(0, 4));
        this.controller = controller;
        this.api = api;
        this.onSummaries = onSummaries;
        userRules = api == null ? List.of() : DiffIgnoreRules.load(api.persistence().extensionData(),
                OwnerDiff.STORAGE_KEY, "Access owner diff ignore rules");
        rules = new DiffIgnoreRules(userRules);
        compare.setToolTipText("Compare this result's response with its owner row's latest response");
        ignore.setToolTipText("Fields and headers the owner diff does not count (project)");
        learn.setToolTipText("Send the owner's request " + LEARN_SENDS + " more times and ignore fields that change between them");
        compare.addActionListener(event -> { requested.add(shown); refresh(); });
        ignore.addActionListener(event -> editRules());
        learn.addActionListener(event -> learnNoise());
        JTable table = EmptyHint.table(model, "No differences.");
        table.setDefaultRenderer(Object.class, new LineRenderer());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(compare);
        bar.add(ignore);
        bar.add(learn);
        JPanel top = new JPanel(new BorderLayout());
        top.add(summary, BorderLayout.CENTER);
        top.add(bar, BorderLayout.EAST);
        top.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        add(top, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        show("");
    }

    /** Column text for a result: the summary once compared, else "". */
    String summaryOf(String resultId) {
        Compared c = compared.get(resultId);
        return c == null ? "" : OwnerDiff.summary(c.diff());
    }

    /** Recomputes, off the EDT, the comparisons that are due (automatic or asked for) and missing or stale. */
    void refresh() {
        int run = ++generation;
        DiffIgnoreRules current = rules;
        Set<String> asked = new HashSet<>(requested);
        new SwingWorker<Map<String, Compared>, Void>() {
            @Override
            protected Map<String, Compared> doInBackground() {
                List<AccessTestCase> rows = controller.testCases();
                Map<String, AccessTestCase> byId = rows.stream().collect(Collectors.toMap(AccessTestCase::id, r -> r, (a, b) -> a));
                Map<String, Compared> out = new java.util.HashMap<>();
                Map<String, AccessTestResult> latest = new java.util.LinkedHashMap<>();
                controller.results().forEach(result -> latest.put(result.id(), result));
                Set<String> ids = new java.util.LinkedHashSet<>(latest.keySet());
                ids.addAll(asked);
                for (String resultId : ids) {
                    AccessTestResult result = latest.containsKey(resultId) ? latest.get(resultId) : historyResult(resultId);
                    AccessTestCase row = result == null ? null : byId.get(result.testCaseId());
                    AccessEvidence evidence = row == null ? null : controller.evidenceByResultId(resultId).orElse(null);
                    if (evidence == null || evidence.responseRaw().isBlank()) continue;
                    if (!asked.contains(resultId) && !OwnerDiff.automatic(row, evidence.responseRaw())) continue;
                    Optional<AccessTestCase> owner = OwnerDiff.ownerRow(row, rows);
                    Optional<AccessEvidence> ownerEvidence = owner.flatMap(OwnerDiffView.this::latestEvidence);
                    if (ownerEvidence.isEmpty()) continue;
                    Compared known = compared.get(resultId);
                    if (known != null && known.ownerResultId().equals(ownerEvidence.get().resultId())) continue;
                    out.put(resultId, new Compared(owner.get().name(), ownerEvidence.get().resultId(),
                            OwnerDiff.diff(ownerEvidence.get().responseRaw(), evidence.responseRaw(), current)));
                }
                return out;
            }

            @Override
            protected void done() {
                if (run != generation || current != rules) return;
                try {
                    compared.putAll(get());
                } catch (Exception failed) {
                    CorestraLog.warn(CorestraLog.Area.ACCESS, "Owner diff", "Comparison failed", CorestraLog.describe(failed));
                }
                onSummaries.run();
                show(shown);
            }
        }.execute();
    }

    private AccessTestResult historyResult(String resultId) {
        for (AccessTestCase row : controller.testCases()) {
            for (AccessTestResult result : controller.resultHistory(row.id())) if (result.id().equals(resultId)) return result;
        }
        return null;
    }

    /** The owner's newest kept run that has a response. */
    private Optional<AccessEvidence> latestEvidence(AccessTestCase owner) {
        for (AccessTestResult result : controller.resultHistory(owner.id())) {
            Optional<AccessEvidence> evidence = controller.evidenceByResultId(result.id()).filter(e -> !e.responseRaw().isBlank());
            if (evidence.isPresent()) return evidence;
        }
        return Optional.empty();
    }

    /** Shows the comparison of one result (or why there is none). */
    void show(String resultId) {
        shown = resultId == null ? "" : resultId;
        Compared c = compared.get(shown);
        AccessTestCase row = rowOf(shown);
        Optional<AccessTestCase> owner = row == null ? Optional.empty() : OwnerDiff.ownerRow(row, controller.testCases());
        compare.setEnabled(owner.isPresent() && c == null);
        learn.setEnabled(owner.isPresent());
        if (c != null) {
            ResponseDiff.Result d = c.diff();
            summary.setText("Owner: " + c.ownerName() + " (latest run) · status " + d.refStatus() + " → " + d.otherStatus()
                    + " · length " + d.refSize() + " → " + d.otherSize() + " · " + OwnerDiff.summary(d)
                    + (d.ignoredCount() > 0 ? " · " + d.ignoredCount() + " ignored" : "")
                    + (d.truncated() ? " · first " + ResponseDiff.MAX_FIELDS + " fields" : ""));
            model.set(lines(d));
            return;
        }
        model.set(List.of());
        if (shown.isBlank()) summary.setText("Select a result.");
        else if (row == null) summary.setText("The row of this result was deleted.");
        else if (owner.isEmpty()) summary.setText(row.expected() == dev.nquangit.corestra.access.matrix.ExpectedResult.ALLOW
                ? "ALLOW rows are owners: select a DENY or REVIEW row of the same template and data."
                : "No owner row: add an ALLOW row with the same target and data profile.");
        else if (latestEvidence(owner.get()).isEmpty()) summary.setText("Owner row " + owner.get().name() + " has no response yet: run it first.");
        else summary.setText("Not compared yet. DENY rows that got 2xx are compared automatically.");
    }

    private AccessTestCase rowOf(String resultId) {
        if (resultId.isBlank()) return null;
        AccessTestResult result = controller.results().stream().filter(r -> r.id().equals(resultId)).findFirst()
                .orElseGet(() -> historyResult(resultId));
        return result == null ? null : controller.testCases().stream().filter(r -> r.id().equals(result.testCaseId())).findFirst().orElse(null);
    }

    /** Table lines: status, body (non-JSON), then changed JSON leaves and headers; unchanged ones are left out. */
    static List<Line> lines(ResponseDiff.Result d) {
        List<Line> out = new ArrayList<>();
        if (d.refStatus() != d.otherStatus()) out.add(new Line("Status", "", String.valueOf(d.refStatus()), String.valueOf(d.otherStatus()), "changed", false));
        if (!d.json() && !d.bodiesIdentical()) out.add(new Line("Body", "sha256 " + d.refHash() + " → " + d.otherHash(),
                d.refSize() + " bytes", d.otherSize() + " bytes", "changed", false));
        for (ResponseDiff.Field f : d.fields()) {
            if (f.change() != ResponseDiff.Change.SAME) out.add(new Line("JSON", f.path(), f.ref(), f.other(), change(f.change()), f.ignored()));
        }
        for (ResponseDiff.HeaderRow h : d.headers()) {
            if (h.change() != ResponseDiff.Change.SAME) out.add(new Line("Header", h.name(), h.ref(), h.other(), change(h.change()), h.ignored()));
        }
        return out;
    }

    private static String change(ResponseDiff.Change change) {
        return switch (change) {
            case ADDED -> "only here";
            case REMOVED -> "only owner";
            case CHANGED -> "changed";
            case SAME -> "same";
        };
    }

    private void editRules() {
        ManualIgnoreRulesDialog.show(this, rules.rules(), new int[0], "Access · Owner diff ignore rules (project)",
                "Ignored fields stay listed (struck through); they stop counting in the summary column.").ifPresent(this::applyRules);
    }

    private void applyRules(List<DiffIgnoreRules.Rule> edited) {
        if (api != null) DiffIgnoreRules.save(api.persistence().extensionData(), OwnerDiff.STORAGE_KEY, edited);
        userRules = List.copyOf(edited);
        rules = new DiffIgnoreRules(userRules);
        compared.clear();
        refresh();
    }

    private void learnNoise() {
        AccessTestCase row = rowOf(shown);
        AccessTestCase owner = row == null ? null : OwnerDiff.ownerRow(row, controller.testCases()).orElse(null);
        if (owner == null) return;
        Optional<AccessEvidence> kept = latestEvidence(owner);
        if (MessageDialogs.showConfirmDialog(this, "Send the request of " + owner.name() + " " + LEARN_SENDS
                        + " more times? Fields that change between these identical requests are added to the ignore rules. "
                        + "The row's setup, post-checks and teardown run too, if it has any; the runs are not kept as results.",
                "Learn noisy fields", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        learn.setEnabled(false);
        DiffIgnoreRules current = rules;
        new SwingWorker<OwnerDiff.Learned, Void>() {
            @Override
            protected OwnerDiff.Learned doInBackground() {
                List<String> samples = new ArrayList<>();
                kept.ifPresent(e -> samples.add(e.responseRaw()));
                samples.addAll(controller.sampleResponses(owner.id(), LEARN_SENDS));
                return OwnerDiff.noisyRules(samples, current);
            }

            @Override
            protected void done() {
                learn.setEnabled(true);
                try {
                    OwnerDiff.Learned learned = get();
                    if (learned.statusVaries()) Toast.warn(OwnerDiffView.this, "The status of " + owner.name() + " changed between identical requests");
                    if (learned.rules().isEmpty()) {
                        Toast.info(OwnerDiffView.this, "No field changed between identical requests of " + owner.name());
                        CorestraLog.info(CorestraLog.Area.ACCESS, "Owner diff", "Learn noisy fields: nothing changed for " + owner.name(), null);
                        return;
                    }
                    List<DiffIgnoreRules.Rule> merged = new ArrayList<>(userRules);
                    merged.addAll(learned.rules());
                    applyRules(merged);
                    String names = learned.rules().stream().map(DiffIgnoreRules.Rule::pattern).collect(Collectors.joining(", "));
                    CorestraLog.info(CorestraLog.Area.ACCESS, "Owner diff", "Learned " + learned.rules().size()
                            + " noisy rule(s) from " + owner.name(), names);
                    Toast.success(OwnerDiffView.this, "Now ignored: " + names);
                } catch (Exception failed) {
                    Toast.error(OwnerDiffView.this, "Learn noisy fields failed: " + failed.getMessage());
                    CorestraLog.warn(CorestraLog.Area.ACCESS, "Owner diff", "Learn noisy fields failed for " + owner.name(),
                            CorestraLog.describe(failed));
                }
            }
        }.execute();
    }

    /** One table line; {@code ignored} lines are struck through. */
    record Line(String where, String name, String owner, String shown, String change, boolean ignored) { }

    private static final class LineModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Where", "Field", "Owner", "This result", "Change"};
        private List<Line> lines = List.of();

        void set(List<Line> lines) { this.lines = lines; fireTableDataChanged(); }
        boolean ignored(int row) { return lines.get(row).ignored(); }
        @Override public int getRowCount() { return lines.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public Object getValueAt(int row, int column) {
            Line line = lines.get(row);
            return switch (column) {
                case 0 -> line.where();
                case 1 -> line.name();
                case 2 -> line.owner();
                case 3 -> line.shown();
                default -> line.ignored() ? line.change() + " (ignored)" : line.change();
            };
        }
    }

    private final class LineRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value == null ? "—" : value, selected, focus, row, column);
            boolean grey = model.ignored(table.convertRowIndexToModel(row));
            setFont(grey ? table.getFont().deriveFont(Map.of(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON)) : table.getFont());
            if (!selected) setForeground(grey ? UiPalette.muted() : table.getForeground());
            setToolTipText(Tooltips.text(value == null ? null : value.toString()));
            return this;
        }
    }
}
