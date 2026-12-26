package dev.nquangit.corestra.ui.flowise;

import javax.swing.table.DefaultTableCellRenderer;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.Tooltips;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Searchable flow execution timeline with native Burp request and response viewers. */
public final class FlowLogPanel extends JPanel {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
            .withZone(ZoneId.systemDefault());
    private static final String NO_REQUEST = "GET / HTTP/1.1\r\nHost: unavailable\r\n\r\n";
    private final FlowWorkspaceController controller;
    private final FlowExecutionLog log;
    private final FilterField filter = new FilterField("Filter requests", this, text -> refresh());
    private final DefaultTableModel model;
    private final JTable table;
    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;
    private final JCheckBox allFlows = new JCheckBox("All flows (incl. child flows)");
    private final JTextField details = new JTextField("Select an exchange to inspect its actual request and response.");
    private List<FlowExecutionLog.Entry> visibleEntries = List.of();
    private final java.util.concurrent.atomic.AtomicBoolean refreshQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean dirty = true;
    private boolean updatingRows;
    private boolean viewersInitialized;
    private FlowExecutionLog.Entry displayedEntry;
    private java.util.Map<String, String> stepNames = java.util.Map.of();
    private final JComboBox<LaneChoice> laneFilter = new JComboBox<>();
    private java.util.function.Function<String, String> laneOfRun = runId -> null;

    /** An actor lane offered by the lane filter; {@code laneId} empty = all lanes. */
    public record LaneChoice(String laneId, String label) { @Override public String toString() { return label; } }

    /**
     * Manual Testing actor lanes: shows a lane filter when there are two or more lanes. {@code laneOfRun} maps an entry's
     * run id to its lane id (null = unknown, hidden while a lane is chosen). Call on the EDT.
     */
    public void setLaneFilter(List<LaneChoice> lanes, java.util.function.Function<String, String> laneOfRun) {
        this.laneOfRun = Objects.requireNonNull(laneOfRun);
        String previous = laneFilter.getSelectedItem() instanceof LaneChoice c ? c.laneId() : "";
        var listeners = laneFilter.getActionListeners();
        for (var l : listeners) laneFilter.removeActionListener(l);
        laneFilter.removeAllItems(); laneFilter.addItem(new LaneChoice("", "All actors"));
        for (LaneChoice lane : lanes) { laneFilter.addItem(lane); if (lane.laneId().equals(previous)) laneFilter.setSelectedItem(lane); }
        for (var l : listeners) laneFilter.addActionListener(l);
        laneFilter.setVisible(lanes.size() > 1);
        requestRefresh();
    }

    /** Creates a log panel for the active flow. */
    public FlowLogPanel(FlowWorkspaceController controller, FlowExecutionLog log, MontoyaApi api) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.log = Objects.requireNonNull(log, "log");
        Objects.requireNonNull(api, "api");
        requestEditor = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        responseEditor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        model = new DefaultTableModel(new String[]{"Time", "Flow", "Request", "Step", "Status", "Code", "ms"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        int[] widths = {95, 130, 300, 150, 110, 50, 60};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        StatusPill.Renderer status = StatusPill.renderer(value -> String.valueOf(value).startsWith("PASS") ? UiPalette.Tone.OK
                : String.valueOf(value).startsWith("FAIL") ? UiPalette.Tone.BAD : UiPalette.Tone.MUTED, String::valueOf);
        status.setAlignment(0f);
        table.getColumnModel().getColumn(4).setCellRenderer(status);
        DefaultTableCellRenderer number = new DefaultTableCellRenderer();
        number.setHorizontalAlignment(JLabel.RIGHT);
        table.getColumnModel().getColumn(5).setCellRenderer(number);
        table.getColumnModel().getColumn(6).setCellRenderer(number);
        table.getSelectionModel().addListSelectionListener(event -> { if (!event.getValueIsAdjusting() && !updatingRows) showSelected(); });

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        controls.add(filter);
        StyledButton clear = StyledButton.danger("Clear log");
        clear.addActionListener(event -> {
            if (!log.snapshot().isEmpty() && MessageDialogs.confirm(this, "Clear the requests and responses of every flow from this log? They cannot be brought back.",
                    "Clear log", "Clear log", "Keep")) log.clear();
        });
        controls.add(clear);
        clear.setToolTipText("Retains up to 1,000 steps / 32 MiB; older entries are evicted. Clearing the log does not reset runtime variables.");
        controls.add(allFlows); allFlows.addActionListener(e -> refresh());
        laneFilter.setVisible(false); laneFilter.setName("flowLogLaneFilter");
        laneFilter.setToolTipText("Show the exchanges of one actor lane only");
        laneFilter.addActionListener(e -> refresh());
        controls.add(laneFilter);
        JComboBox<String> arrangement = new JComboBox<>(new String[]{"Side by side", "Stacked"});
        controls.add(arrangement);

        JSplitPane viewers = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                labeled("Actual request sent", requestEditor.uiComponent()), labeled("Response received", responseEditor.uiComponent()));
        viewers.setResizeWeight(0.5);
        viewers.setBorder(BorderFactory.createEmptyBorder());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, EmptyHint.wrap(table, "Nothing to show: a run is listed here when it ends. Run a step, or show every flow without the filter.",
                EmptyHint.action("Show all", () -> { allFlows.setSelected(true); if (laneFilter.getItemCount() > 0) laneFilter.setSelectedIndex(0); filter.setText(""); refresh(); })), viewers);
        split.setResizeWeight(0.0);
        split.setOneTouchExpandable(true);
        split.setDividerLocation(155);
        split.getTopComponent().setMinimumSize(new java.awt.Dimension(0, 60));
        viewers.setMinimumSize(new java.awt.Dimension(0, 100));
        arrangement.addActionListener(e -> {
            viewers.setOrientation(arrangement.getSelectedIndex() == 0 ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT);
            viewers.setDividerLocation(0.5);
        });
        split.setBorder(BorderFactory.createEmptyBorder());
        add(controls, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        details.setEditable(false); add(details, BorderLayout.SOUTH);

        controller.addFlowChangeListener(this::requestRefresh);
        log.addListener(this::requestRefresh);
        addHierarchyListener(event -> {
            if (isShowing() && dirty) requestRefresh();
        });
    }

    private void requestRefresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(() -> {
                refreshQueued.set(false);
                dirty = true;
                refresh();
            });
        }
    }

    private void refresh() {
        if (!isShowing()) { dirty = true; return; }
        dirty = false;
        var names = new java.util.HashMap<String, String>();
        controller.flows().forEach(f -> f.steps().forEach(s -> names.put(f.id() + ":" + s.id(), FlowLabels.stepLabel(f, s.id()))));
        boolean namesChanged = !names.equals(stepNames); stepNames = names;
        FlowDefinition active = controller.activeFlow();
        String query = filter.filter();
        List<FlowExecutionLog.Entry> filtered = new ArrayList<>();
        int inScope = 0;
        for (FlowExecutionLog.Entry entry : log.snapshot()) {
            if (!allFlows.isSelected() && active != null && !active.id().equals(entry.flowId())) continue;
            if (laneFilter.isVisible() && laneFilter.getSelectedItem() instanceof LaneChoice lane && !lane.laneId().isEmpty()
                    && !lane.laneId().equals(laneOfRun.apply(entry.runId()))) continue;
            inScope++;
            String searchable = entry.flowName() + " " + stepName(entry) + " " + requestLine(entry) + " " + entry.statusCode()
                    + " " + entry.errorMessage();
            if (!query.isEmpty() && !searchable.toLowerCase(Locale.ROOT).contains(query)) continue;
            filtered.add(entry);
        }
        filter.setCount(filtered.size(), inScope);
        if (visibleEntries.equals(filtered) && viewersInitialized && !namesChanged) return;
        FlowExecutionLog.Entry selected = displayedEntry;
        updatingRows = true;
        visibleEntries = List.copyOf(filtered);
        model.setRowCount(0);
        for (FlowExecutionLog.Entry entry : visibleEntries) {
            model.addRow(new Object[]{
                    entry.startedAtEpochMillis() == 0 ? "" : TIME.format(Instant.ofEpochMilli(entry.startedAtEpochMillis())),
                    entry.flowName(), requestLine(entry), stepName(entry), outcome(entry)
                            + (entry.errorMessage().contains("Raw HTTP omitted from Flow Log:") ? " (payload omitted)" : ""),
                    entry.statusCode() == 0 ? "" : entry.statusCode(), entry.durationMillis()});
        }
        if (!visibleEntries.isEmpty()) {
            int row = selected == null ? -1 : visibleEntries.indexOf(selected);
            table.setRowSelectionInterval(Math.max(0, row), Math.max(0, row));
        }
        updatingRows = false;
        if (!visibleEntries.isEmpty()) showSelected();
        else clearViewers();
    }

    private void showSelected() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= visibleEntries.size()) return;
        FlowExecutionLog.Entry entry = visibleEntries.get(row);
        if (viewersInitialized && entry.equals(displayedEntry)) return;
        displayedEntry = entry;
        viewersInitialized = true;
        String unreadable = entry.request().isBlank() ? " | No request was recorded" : "";
        try {
            requestEditor.setRequest(HttpRequest.httpRequest(entry.request().isBlank() ? NO_REQUEST : entry.request()));
        } catch (RuntimeException exception) {
            requestEditor.setRequest(HttpRequest.httpRequest(NO_REQUEST));
            unreadable = " | The request cannot be shown: " + exception.getMessage();
        }
        try {
            responseEditor.setResponse(HttpResponse.httpResponse(entry.response()));
        } catch (RuntimeException exception) {
            responseEditor.setResponse(HttpResponse.httpResponse(""));
            unreadable += " | The response cannot be shown: " + exception.getMessage();
        }
        String summary = entry.flowName() + " | " + stepName(entry) + " | " + entry.durationMillis() + " ms"
                + (entry.target() == null ? "" : " | Target " + entry.target())
                + (entry.errorMessage().isBlank() ? "" : " | " + entry.errorMessage()) + unreadable;
        details.setText(summary); details.setCaretPosition(0); details.setToolTipText(Tooltips.text(summary));
    }

    private void clearViewers() {
        if (viewersInitialized && displayedEntry == null) return;
        displayedEntry = null;
        viewersInitialized = true;
        details.setText("No matching exchanges. Run a request, change the filter, or enable All flows to include child flows.");
        details.setToolTipText(null);
        requestEditor.setRequest(HttpRequest.httpRequest(NO_REQUEST));
        responseEditor.setResponse(HttpResponse.httpResponse(""));
    }

    private String stepName(FlowExecutionLog.Entry entry) {
        return stepNames.getOrDefault(entry.flowId() + ":" + entry.stepId(), "(deleted step)");
    }

    static String requestLine(FlowExecutionLog.Entry entry) {
        String request = entry.request();
        int newline = request.indexOf('\n');
        return request.substring(0, newline < 0 ? request.length() : newline).strip();
    }

    private static JPanel labeled(String title, java.awt.Component editor) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JLabel(title), BorderLayout.NORTH); panel.add(editor, BorderLayout.CENTER);
        panel.setMinimumSize(new java.awt.Dimension(0, 0)); panel.setPreferredSize(new java.awt.Dimension(100, 100));
        return panel;
    }

    /** PASS, FAIL, or RENDERED for a Render (prepared and deliberately not sent: never a failed run). */
    static String outcome(FlowExecutionLog.Entry entry) {
        if (entry.success()) return "PASS";
        return entry.errorMessage().startsWith(dev.nquangit.corestra.flow.execution.StepExecutor.RENDERED_MESSAGE)
                ? "RENDERED (not sent)" : "FAIL";
    }
}
