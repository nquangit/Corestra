package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.session.SessionScheduledJob;
import dev.nquangit.corestra.session.SessionSchedulerSnapshot;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Shows runtime scheduler metadata; refreshes only while visible and never persists job history. */
public final class SchedulerJobsPanel extends JPanel implements AutoCloseable {
    private final Supplier<SessionSchedulerSnapshot> snapshots;
    private final Supplier<List<FlowDefinition>> flows;
    private final JobsTableModel model = new JobsTableModel();
    private final JTable table = new JTable(model) {
        @Override public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            return row < 0 || column < 0 ? null : Tooltips.text(getValueAt(row, column).toString());
        }
    };
    final JLabel summary = new JLabel(" ");
    private final Timer refreshTimer;
    private final AtomicBoolean closed = new AtomicBoolean();

    /** Creates a monitor backed by in-memory snapshots and the workspace's flow names. */
    public SchedulerJobsPanel(Supplier<SessionSchedulerSnapshot> snapshots, Supplier<List<FlowDefinition>> flows) {
        super(new BorderLayout(0, 4));
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.flows = Objects.requireNonNull(flows, "flows");
        setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0)); // the Project page title names the panel
        table.setAutoCreateRowSorter(true);
        table.setRowHeight(Math.max(24, table.getFont().getSize() + 10));
        table.setFillsViewportHeight(true);
        int[] widths = {130, 80, 190, 150, 60, 80, 80, 70, 130, 160};
        for (int column = 0; column < widths.length; column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(widths[column]);
        }
        StatusPill.Renderer state = StatusPill.renderer(value -> tone(String.valueOf(value)), String::valueOf);
        state.setAlignment(0f);
        table.getColumnModel().getColumn(3).setCellRenderer(state);
        javax.swing.table.DefaultTableCellRenderer number = new javax.swing.table.DefaultTableCellRenderer();
        number.setHorizontalAlignment(JLabel.RIGHT);
        table.getColumnModel().getColumn(4).setCellRenderer(number);
        table.getColumnModel().getColumn(7).setCellRenderer(number);
        table.moveColumn(8, 4); // when it runs next and how it ended, before the timings
        table.moveColumn(9, 5);
        table.setPreferredScrollableViewportSize(new Dimension(360, 120));
        summary.setToolTipText(Tooltips.text("Runtime only; timings include waiting for authentication. Next run is an estimate:"
                + " busy workers, manual and traffic-triggered auth can move it."));
        add(summary, BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No scheduled logins. Turn on the scheduler of a profile in Authentication › Session Handler."), BorderLayout.CENTER);
        refreshTimer = new Timer(1000, event -> refreshJobs());
        refreshTimer.setCoalesce(true);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) updateVisibility();
        });
    }

    /** Pill tone of a State cell: running = info, waiting/queued = ok, backoff or missing auth = warning, idle = muted. */
    static UiPalette.Tone tone(String state) {
        return switch (state) {
            case "Running" -> UiPalette.Tone.INFO;
            case "Waiting for schedule", "Queued", "Due / waiting for worker" -> UiPalette.Tone.OK;
            case "Retry / backoff", "No auth configured" -> UiPalette.Tone.WARN;
            default -> UiPalette.Tone.MUTED;
        };
    }

    private void updateVisibility() {
        if (closed.get() || !isShowing()) {
            refreshTimer.stop();
        } else {
            refreshJobs();
            refreshTimer.start();
        }
    }

    void refreshJobs() {
        if (closed.get() || !isShowing()) return;
        try {
            SessionSchedulerSnapshot snapshot = snapshots.get();
            String selected = table.getSelectedRow() < 0 ? null
                    : model.jobs.get(table.convertRowIndexToModel(table.getSelectedRow())).profileId();
            model.update(snapshot, flows.get());
            if (selected != null) {
                for (int row = 0; row < model.jobs.size(); row++) {
                    if (model.jobs.get(row).profileId().equals(selected)) {
                        int view = table.convertRowIndexToView(row);
                        if (view >= 0) table.setRowSelectionInterval(view, view);
                        break;
                    }
                }
            }
            String state = snapshot.closed() ? "Stopped" : snapshot.started() ? "Active" : "Not started";
            summary.setText(state + "  ·  Workers: " + snapshot.activeWorkers() + " / " + snapshot.workerLimit()
                    + "  ·  Queued: " + snapshot.queuedJobs() + "  ·  Handlers: " + snapshot.jobs().size());
        } catch (RuntimeException failed) {
            summary.setText("Scheduler status unavailable: " + failed.getMessage());
        }
    }

    /** Stops refresh when removed from the component tree. */
    @Override public void removeNotify() {
        refreshTimer.stop();
        super.removeNotify();
    }

    /** Stops UI refresh on extension unload, including callbacks already queued on the EDT. */
    @Override public void close() {
        closed.set(true);
        if (SwingUtilities.isEventDispatchThread()) refreshTimer.stop();
        else SwingUtilities.invokeLater(refreshTimer::stop);
    }

    static final class JobsTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Handler", "Actor", "Flow / Mode", "State", "Interval",
                "Started", "Finished", "Duration", "Next run (estimated)", "Last result"};
        private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("HH:mm:ss");
        private static final DateTimeFormatter OTHER_DAY = DateTimeFormatter.ofPattern("d MMM HH:mm", java.util.Locale.ENGLISH);
        private List<SessionScheduledJob> jobs = List.of();
        private Map<String, String> flowNames = Map.of();
        private long now;

        void update(SessionSchedulerSnapshot snapshot, List<FlowDefinition> definitions) {
            jobs = snapshot.jobs();
            now = snapshot.capturedAtEpochMillis();
            flowNames = definitions.stream().collect(Collectors.toMap(FlowDefinition::id, dev.nquangit.corestra.flow.FlowGroups::displayName,
                    (first, second) -> first));
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return jobs.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public Object getValueAt(int row, int column) {
            SessionScheduledJob job = jobs.get(row);
            return switch (column) {
                case 0 -> job.profileName();
                case 1 -> job.actorName();
                case 2 -> job.flowId().isBlank() ? job.mode()
                        : job.mode() + ": " + flowNames.getOrDefault(job.flowId(), "(deleted flow)");
                case 3 -> status(job.status());
                case 4 -> job.intervalSeconds() + " s";
                case 5 -> time(job.lastStartedAtEpochMillis());
                case 6 -> time(job.lastCompletedAtEpochMillis());
                case 7 -> job.status() == SessionScheduledJob.Status.RUNNING
                        ? Math.max(0L, now - job.lastStartedAtEpochMillis()) + " ms (running)"
                        : job.lastCompletedAtEpochMillis() == 0L ? "—" : job.lastDurationMillis() + " ms";
                case 8 -> nextRun(job.nextRunAtEpochMillis());
                case 9 -> job.lastOutcome().isBlank() ? "—" : job.lastOutcome();
                default -> "";
            };
        }

        private String nextRun(long timestamp) {
            if (timestamp == 0L) return "—";
            if (timestamp <= now) return "Due";
            long seconds = (timestamp - now) / 1000 + ((timestamp - now) % 1000 == 0 ? 0 : 1);
            return "In " + seconds + " s · " + time(timestamp);
        }

        private static String time(long timestamp) {
            if (timestamp == 0L) return "—";
            var at = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault());
            return at.format(at.toLocalDate().equals(java.time.LocalDate.now()) ? TODAY : OTHER_DAY);
        }

        private static String status(SessionScheduledJob.Status status) {
            return switch (status) {
                case NOT_STARTED -> "Not started";
                case STOPPED -> "Stopped";
                case DISABLED -> "Disabled";
                case NO_AUTH -> "No auth configured";
                case WAITING -> "Waiting for schedule";
                case WAITING_WORKER -> "Due / waiting for worker";
                case QUEUED -> "Queued";
                case RUNNING -> "Running";
                case BACKOFF -> "Retry / backoff";
            };
        }
    }
}
