package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.evaluate.OwnerDiff;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.retest.RetestBaseline;
import dev.nquangit.corestra.access.retest.RetestBaselineStore;
import dev.nquangit.corestra.access.retest.RetestComparison;
import dev.nquangit.corestra.access.retest.RetestEntry;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.variable.RenderMode;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Results › Retest: save the current results as a named baseline (append-only, project), rerun a baseline's rows and
 * list only the rows that moved (fixed / regressed / changed); "Retest this finding" for a finding draft.
 */
final class RetestActions {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final String HELP = "Save the results as a baseline, or rerun a baseline's rows and list what moved";

    private final AccessUiController controller;
    private final MontoyaApi api;
    private final Supplier<DiffIgnoreRules> rules;
    private final Runnable refresh;
    /** Baselines when there is no Burp project (tests). */
    private final List<RetestBaseline> unsaved = new ArrayList<>();
    private final JButton button = StyledButton.neutral("Retest ▾");
    /** Holds the one run slot; null in tests without a Matrix step. */
    private MatrixPanel matrix;

    RetestActions(AccessUiController controller, MontoyaApi api, Supplier<DiffIgnoreRules> rules, Runnable refresh) {
        this.controller = controller;
        this.api = api;
        this.rules = rules;
        this.refresh = refresh;
        button.setToolTipText(HELP);
        button.addActionListener(event -> menu().show(button, 0, button.getHeight()));
    }

    JButton button() { return button; }

    List<RetestBaseline> baselines() {
        return api == null ? List.copyOf(unsaved) : RetestBaselineStore.load(api.persistence().extensionData());
    }

    private javax.swing.JPopupMenu menu() {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        entries.add(new MenuGroup.Entry(MenuGroup.CREATE, item("Save results as baseline…", this::saveBaseline)));
        List<RetestBaseline> saved = new ArrayList<>(baselines());
        java.util.Collections.reverse(saved);
        for (RetestBaseline baseline : saved) {
            entries.add(new MenuGroup.Entry(MenuGroup.RUN, item("Retest “" + baseline.name() + "” · "
                    + TIME.format(Instant.ofEpochMilli(baseline.createdAtEpochMillis())) + " · "
                    + baseline.entries().size() + " rows", () -> retest(baseline))));
        }
        if (saved.isEmpty()) {
            JMenuItem none = new JMenuItem("No baseline saved yet");
            none.setEnabled(false);
            entries.add(new MenuGroup.Entry(MenuGroup.RUN, none));
        }
        return MenuGroup.popup(entries);
    }

    private static JMenuItem item(String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(event -> action.run());
        return item;
    }

    private void saveBaseline() {
        List<RetestEntry> entries = controller.retestEntries(rules.get());
        if (entries.isEmpty()) {
            Toast.info(button, "No results yet: run Matrix rows first.");
            return;
        }
        JTextField field = new JTextField("Before fix " + TIME.format(Instant.now()), 30);
        String[] options = {"Save baseline", "Cancel"};
        if (MessageDialogs.showOptionDialog(button, new Object[]{"Baseline name (" + entries.size() + " rows with results)", field},
                "Save results as baseline", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]) != 0) return;
        String name = field.getText();
        if (name.isBlank()) {
            Toast.warn(button, "Baseline not saved: it needs a name");
            return;
        }
        RetestBaseline baseline = new RetestBaseline(UUID.randomUUID().toString(), name.strip(), System.currentTimeMillis(), entries);
        try {
            if (api == null) unsaved.add(baseline);
            else RetestBaselineStore.append(api.persistence().extensionData(), baseline);
        } catch (RuntimeException failed) {
            Toast.error(button, failed.getMessage());
            return;
        }
        CorestraLog.info(CorestraLog.Area.ACCESS, "Retest", "Saved baseline " + baseline.name() + " (" + entries.size() + " rows)", null);
        Toast.success(button, "Baseline “" + baseline.name() + "” saved");
    }

    void setMatrix(MatrixPanel matrix) {
        this.matrix = matrix;
    }

    /** Takes the run slot, or says what holds it. */
    private boolean claim() {
        String busy = matrix == null ? "" : matrix.claim("A retest is running.");
        if (!busy.isEmpty()) {
            Toast.info(button, busy);
            return false;
        }
        button.setEnabled(false);
        button.setToolTipText("A retest is running. Wait until it finishes.");
        return true;
    }

    private void release() {
        if (matrix != null) matrix.release();
        button.setEnabled(true);
        button.setToolTipText(HELP);
    }

    private void retest(RetestBaseline baseline) {
        DiffIgnoreRules current = rules.get();
        if (!claim()) return;
        Toast.info(button, "Retesting " + baseline.entries().size() + " rows of “" + baseline.name() + "”…");
        new SwingWorker<List<RetestEntry>, Void>() {
            @Override
            protected List<RetestEntry> doInBackground() {
                Map<String, AccessTestResult> results = new LinkedHashMap<>();
                for (RetestEntry entry : baseline.entries()) {
                    if (controller.testCases().stream().noneMatch(row -> row.id().equals(entry.testCaseId()))) continue;
                    results.put(entry.testCaseId(), controller.runTestCase(entry.testCaseId(), Map.of(), Map.of(), Map.of(), RenderMode.STRICT));
                }
                results.putAll(controller.reconcileBaselines(results));
                List<RetestEntry> after = new ArrayList<>();
                results.values().forEach(result -> after.add(controller.retestEntry(result, current)));
                return after;
            }

            @Override
            protected void done() {
                release();
                refresh.run();
                try {
                    List<RetestEntry> after = get();
                    List<RetestComparison.Change> changes = RetestComparison.compare(baseline.entries(), after);
                    String summary = summary(baseline, after.size(), changes);
                    CorestraLog.info(CorestraLog.Area.ACCESS, "Retest", "Retested “" + baseline.name() + "”: " + summary, null);
                    showChanges(baseline, summary, changes);
                } catch (Exception failed) {
                    Toast.error(button, "Retest failed: " + failed.getMessage());
                    CorestraLog.warn(CorestraLog.Area.ACCESS, "Retest", "Retest of " + baseline.name() + " failed", CorestraLog.describe(failed));
                }
            }
        }.execute();
    }

    static String summary(RetestBaseline baseline, int rerun, List<RetestComparison.Change> changes) {
        long fixed = changes.stream().filter(c -> c.kind() == RetestComparison.Kind.FIXED).count();
        long regressed = changes.stream().filter(c -> c.kind() == RetestComparison.Kind.REGRESSED).count();
        long changed = changes.size() - fixed - regressed;
        int missing = baseline.entries().size() - rerun;
        return rerun + " rows rerun · " + fixed + " fixed · " + regressed + " regressed · " + changed + " changed · "
                + (rerun - changes.size()) + " unchanged" + (missing > 0 ? " · " + missing + " deleted rows skipped" : "");
    }

    private void showChanges(RetestBaseline baseline, String summary, List<RetestComparison.Change> changes) {
        DefaultTableModel model = new DefaultTableModel(new Object[]{"Row", "Outcome", "Baseline", "Now"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (RetestComparison.Change change : changes) {
            model.addRow(new Object[]{change.after().rowName().isBlank() ? change.before().rowName() : change.after().rowName(),
                    change.kind(), RetestComparison.describe(change.before()), RetestComparison.describe(change.after())});
        }
        JTable table = AccessTables.table(model, null);
        table.getColumnModel().getColumn(1).setCellRenderer(StatusPill.renderer(RetestActions::tone,
                kind -> RetestComparison.label((RetestComparison.Kind) kind)));
        table.getColumnModel().getColumn(1).setMaxWidth(110);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        body.add(new javax.swing.JLabel(summary), BorderLayout.NORTH);
        JComponent list = EmptyHint.wrap(table, "Nothing moved: every rerun row has the same verdict, status class and Vs owner summary.");
        body.add(list, BorderLayout.CENTER);
        Drawer.open(button, new Drawer.Spec("Retest · " + baseline.name()).body(body)
                .footerText("Only rows whose verdict, status class or Vs owner summary moved are listed"));
    }

    static Tone tone(Object kind) {
        if (!(kind instanceof RetestComparison.Kind value)) return Tone.MUTED;
        return switch (value) {
            case FIXED -> Tone.OK;
            case REGRESSED -> Tone.BAD;
            case CHANGED -> Tone.INFO;
        };
    }

    /** Footer button of a finding draft: reruns the draft's row and appends the outcome to the draft, then saves it. */
    JButton retestFinding(String resultId, JTextArea draft) {
        JButton retest = StyledButton.neutral("Retest this finding");
        retest.setToolTipText("Rerun this result's row (after its owner row, so a broken owner keeps it in Review) and append the outcome to the draft (saved)");
        retest.addActionListener(event -> {
            AccessTestResult original = controller.results().stream().filter(r -> r.id().equals(resultId)).findFirst()
                    .orElseGet(() -> controller.testCases().stream().flatMap(row -> controller.resultHistory(row.id()).stream())
                            .filter(r -> r.id().equals(resultId)).findFirst().orElse(null));
            if (original == null) { Toast.error(retest, "The result of this draft is gone."); return; }
            DiffIgnoreRules current = rules.get();
            RetestEntry before = controller.retestEntry(original, current);
            if (!claim()) return;
            retest.setEnabled(false);
            new SwingWorker<RetestEntry, Void>() {
                @Override
                protected RetestEntry doInBackground() {
                    // The owner (ALLOW) row runs first: a DENY "fixed" only counts while the owner still gets through.
                    Map<String, AccessTestResult> results = new LinkedHashMap<>();
                    controller.testCases().stream().filter(row -> row.id().equals(original.testCaseId())).findFirst()
                            .flatMap(row -> OwnerDiff.ownerRow(row, controller.testCases()))
                            .ifPresent(owner -> results.put(owner.id(),
                                    controller.runTestCase(owner.id(), Map.of(), Map.of(), Map.of(), RenderMode.STRICT)));
                    results.put(original.testCaseId(), controller.runTestCase(original.testCaseId(), Map.of(), Map.of(),
                            Map.of(), RenderMode.STRICT));
                    results.putAll(controller.reconcileBaselines(results));
                    return controller.retestEntry(results.get(original.testCaseId()), current);
                }

                @Override
                protected void done() {
                    release();
                    retest.setEnabled(true);
                    refresh.run();
                    try {
                        RetestEntry after = get();
                        draft.append(RetestComparison.outcomeMarkdown(before, after, TIME.format(Instant.now())));
                        controller.saveFindingDraft(resultId, draft.getText());
                        String outcome = RetestComparison.label(RetestComparison.kind(before, after));
                        CorestraLog.info(CorestraLog.Area.ACCESS, "Retest", "Retested finding " + before.rowName() + ": " + outcome, null);
                        Toast.success(retest, "Retest: " + outcome + " · appended to the draft");
                    } catch (Exception failed) {
                        Toast.error(retest, "Retest failed: " + failed.getMessage());
                    }
                }
            }.execute();
        });
        return retest;
    }
}
