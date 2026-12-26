package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.Tooltips;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.manual.ManualWatchHook;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchEngine;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchProbeContexts;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Watch "Console" sub-tab: capture the probe on demand with a chosen context (baseline, check now, polling), a
 * timeline of every observation of the selected watch (passive Repeater / Manual sends included), the observed
 * keys of two compared observations and the full probe body diff. Captures run on one background thread, so they
 * never overlap; the engine compares snapshots without sending anything.
 */
final class WatchConsole extends JPanel implements AutoCloseable {
    private enum ContextKind { LIVE, LANE, NONE }

    private record ContextChoice(ContextKind kind, String laneKey, String label) {
        @Override public String toString() { return label; }
    }

    /** What one capture is sent with, resolved on the EDT. */
    private record CaptureInput(WatchDefinition definition, Map<String, String> variables, List<String> headers, String label) { }

    private record Choice(String key, String label) {
        @Override public String toString() { return label; }
    }

    private static final long[] POLL_MILLIS = {0, 5_000, 30_000, 60_000};

    private final WatchEngine engine;
    private final WatchResultHistory history;
    private final Supplier<WatchDefinition> definition;
    private final Runnable historyChanged;
    private Consumer<String> pollingListener = note -> { };
    private final Consumer<WatchObservation> addObservation;
    private final MontoyaApi api;
    private final Map<String, WatchResultHistory.Entry> baselines = new HashMap<>();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Corestra Watch console");
        thread.setDaemon(true);
        return thread;
    });
    private final WatchPoller poller = new WatchPoller(WatchPoller.Scheduler.of(executor), System::currentTimeMillis);
    private WatchProbeContexts contexts;
    private ManualWatchHook hook;
    private Function<String, String> laneLabel = key -> key;

    private final JComboBox<ContextChoice> context = new JComboBox<>();
    private final JCheckBox manualRun = new dev.nquangit.corestra.ui.component.SwitchBox("Run on manual sends");
    private final JComboBox<Choice> probeAs = new JComboBox<>();
    private final JPanel manualControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final StyledButton snapshotButton = StyledButton.neutral("Snapshot baseline");
    private final StyledButton checkButton = StyledButton.primary("⟳ Check now");
    private final SegmentedControl<Long> poll = new SegmentedControl<>();
    private final SegmentedControl<WatchCompare.Mode> mode = new SegmentedControl<>();
    private final WrappedText status = new WrappedText("", 700) {
        @Override public java.awt.Color getForeground() { return UiPalette.muted(); }
    };
    private final WatchTimeline timeline = new WatchTimeline();
    private final JLabel caption = new JLabel(" ");
    private final StyledButton openInRepeater = StyledButton.ghost("Open in Repeater");
    private final SegmentedControl<Boolean> keysFilter = new SegmentedControl<>();
    private final KeysModel keysModel = new KeysModel();
    private final JTable keysTable = new JTable(keysModel);
    private final JLabel diffTitle = new JLabel("Probe response diff");
    private final SegmentedControl<Boolean> diffMode = new SegmentedControl<>();
    private final StyledButton toComparer = StyledButton.neutral("Send both to Comparer");
    private final StyledButton watchPath = StyledButton.neutral("Watch this JSON path");
    private final JsonDiffModel jsonModel = new JsonDiffModel();
    private final JTable jsonTable = new JTable(jsonModel);
    /** Whose probe body the diff shows (watches with accounts). */
    private final javax.swing.JComboBox<DiffAccount> diffAccount = new javax.swing.JComboBox<>();
    private String pickedAccount;
    private boolean fillingAccounts;
    private final RawDiffModel rawModel = new RawDiffModel();
    private final JTable rawTable = new JTable(rawModel);
    private final CardLayout diffCards = new CardLayout();
    private final JPanel diffBody = new JPanel(diffCards);

    private WatchDefinition watch;
    private List<WatchResultHistory.Entry> points = List.of();
    private List<WatchResultHistory.Entry> picks = List.of();
    private long selectedSeq = -1;
    private boolean followNewest = true;
    private int busy;
    private boolean adjusting;
    private WatchCompare.Pair shownPair;
    private SwingWorker<Object[], Void> diffWorker;
    private volatile String pollFailureLogged;

    WatchConsole(WatchEngine engine, WatchResultHistory history, Supplier<WatchDefinition> definition, MontoyaApi api,
                 Runnable historyChanged, Consumer<WatchObservation> addObservation) {
        super(new BorderLayout(0, 6));
        this.engine = engine;
        this.history = history;
        this.definition = definition;
        this.api = api;
        this.historyChanged = historyChanged;
        this.addObservation = addObservation;
        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        add(controls(), BorderLayout.NORTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, keysPanel(), diffPanel());
        split.setResizeWeight(0.45);
        split.setBorder(null);
        add(split, BorderLayout.CENTER);
        refreshContexts();
        setWatch(null);
    }

    // ── public surface (WatchPanel) ─────────────────────────────────────────

    /** Wires the remembered live requests and, when Manual Testing is present, its Watch hook (EDT). */
    void setContextSources(WatchProbeContexts contexts, ManualWatchHook hook, Function<String, String> laneLabel) {
        this.contexts = contexts;
        this.hook = hook;
        this.laneLabel = laneLabel == null ? key -> key : laneLabel;
        manualControls.setVisible(hook != null);
        if (hook != null) {
            hook.addSettingsListener(() -> SwingUtilities.invokeLater(this::syncManual));
            syncManual();
        }
        refreshContexts();
    }

    /** Shows {@code selected} (null = none): stops polling and clears the selection and picks. */
    void setWatch(WatchDefinition selected) {
        boolean same = selected != null && watch != null && selected.id().equals(watch.id());
        watch = selected;
        if (same) { // the same watch saved again: its probe or scope may have changed
            refreshContexts();
            updateStatus();
            refresh();
            return;
        }
        stopPolling();
        picks = List.of();
        selectedSeq = -1;
        followNewest = true;
        boolean present = selected != null;
        snapshotButton.setEnabled(present && engine != null);
        checkButton.setEnabled(present && engine != null);
        poll.setEnabled(present && engine != null);
        context.setEnabled(present);
        refreshContexts();
        refresh();
    }

    /** History or the definition changed: redraw the timeline and the comparison (EDT). */
    void refresh() {
        String id = watch == null ? null : watch.id();
        points = id == null ? List.of() : WatchCompare.timeline(baselines.get(id), history.forWatch(id));
        if (followNewest && !points.isEmpty()) selectedSeq = points.getLast().seq();
        if (context.isPopupVisible()) updateStatus(); // a new model would close the open list
        else refreshContexts(); // a matched request is the new "last live request"
        timeline.setPoints(points, picks, selectedSeq);
        updateCaption();
        updateComparison();
    }

    /** Compares two History rows ("pick 2"). */
    void compare(WatchResultHistory.Entry a, WatchResultHistory.Entry b) {
        picks = List.of(a, b);
        followNewest = false;
        selectedSeq = Math.max(a.seq(), b.seq());
        mode.setSelected(WatchCompare.Mode.PICK);
        refresh();
    }

    /** History was cleared: baselines go too. */
    void historyCleared() {
        baselines.clear();
        picks = List.of();
        selectedSeq = -1;
        followNewest = true;
        refresh();
    }

    @Override
    public void close() {
        poller.close();
        executor.shutdownNow();
        if (diffWorker != null) diffWorker.cancel(true);
    }

    // package-private for tests
    WatchPoller poller() { return poller; }

    /** Board ▶: Check now for the shown watch (a baseline first when it has none). */
    void checkNow() {
        if (checkButton.isEnabled()) captureNow(WatchResultHistory.Kind.CHECK);
    }

    /** Told "polling '<watch>' every …" when polling starts and null when it stops (rail alert: polls keep sending unseen). EDT. */
    void setPollingListener(Consumer<String> listener) { pollingListener = listener == null ? note -> { } : listener; }

    /** Board ⟳: polling interval of the shown watch (0 = off). */
    long autoRefreshMillis() {
        return poller.running() && poll.getSelected() != null ? poll.getSelected() : 0L;
    }

    /** Board ⟳: polls the shown watch every {@code millis} (0 = off). */
    void setAutoRefresh(long millis) {
        poll.setSelected(millis);
    }

    /** Id of the watch the console shows, or null. */
    String watchId() {
        return watch == null ? null : watch.id();
    }

    // ── layout ──────────────────────────────────────────────────────────────

    private JComponent controls() {
        context.setToolTipText(Tooltips.text("What the probe is sent with: request variables and inherited headers (Cookie, Authorization…)"
                + " from the last live request this watch matched, or the last request of a Manual Testing lane."));
        context.addPopupMenuListener(onOpen(this::refreshContexts));
        context.addActionListener(e -> { if (!adjusting) updateStatus(); });
        manualRun.setToolTipText(Tooltips.text("Runs the first enabled Watch whose scope matches around each manual send (BEFORE probe, send,"
                + " AFTER probe). Slows matching sends; runtime only."));
        manualRun.addActionListener(e -> { if (hook != null && !adjusting) hook.setEnabled(manualRun.isSelected()); });
        probeAs.setToolTipText(Tooltips.text("Headers the probe of a manual send inherits: the sending lane itself, or the last request an owner"
                + " lane sent to the same origin."));
        probeAs.addPopupMenuListener(onOpen(this::reloadProbeAs));
        probeAs.addActionListener(e -> {
            if (hook != null && !adjusting && probeAs.getSelectedItem() instanceof Choice choice) hook.setProbeAs(choice.key);
        });
        manualControls.setOpaque(false);
        manualControls.add(manualRun);
        manualControls.add(new JLabel("Probe as"));
        manualControls.add(probeAs);
        manualControls.setVisible(false);

        JPanel contextRow = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        contextRow.add(new JLabel("Context"));
        contextRow.add(context);
        contextRow.add(manualControls);

        snapshotButton.setToolTipText("Capture the probe now and keep it as the baseline of this watch.");
        snapshotButton.addActionListener(e -> captureNow(WatchResultHistory.Kind.BASELINE));
        checkButton.setToolTipText(Tooltips.text("Capture again and compare with the baseline (sends only the probe)" + Hotkeys.hint(HotkeyAction.WATCH_CHECK_NOW)));
        checkButton.addActionListener(e -> captureNow(WatchResultHistory.Kind.CHECK));
        HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.WATCH_CHECK_NOW, "watchCheckNow");
        getActionMap().put("watchCheckNow", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { if (checkButton.isEnabled()) captureNow(WatchResultHistory.Kind.CHECK); }
        });
        poll.addSegment(0L, "Off", "No polling")
                .addSegment(5_000L, "5 s", "Check every 5 seconds")
                .addSegment(30_000L, "30 s", "Check every 30 seconds")
                .addSegment(60_000L, "1 min", "Check every minute");
        poll.setSelected(0L);
        poll.addChangeListener(this::pollChanged);
        mode.addSegment(WatchCompare.Mode.BASELINE, "vs baseline", "Baseline ↔ selected point")
                .addSegment(WatchCompare.Mode.PREVIOUS, "vs previous", "The point before ↔ selected point")
                .addSegment(WatchCompare.Mode.PICK, "pick 2", "Ctrl+click two timeline points, or select two History rows");
        mode.setSelected(WatchCompare.Mode.BASELINE);
        mode.addChangeListener(m -> refresh());

        JPanel actions = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        actions.add(snapshotButton);
        actions.add(checkButton);
        actions.add(gap());
        actions.add(labelled("Poll", poll));
        actions.add(gap());
        actions.add(labelled("Compare", mode));

        timeline.setOnSelect(entry -> {
            selectedSeq = entry.seq();
            followNewest = !points.isEmpty() && points.getLast().seq() == entry.seq();
            updateCaption();
            updateComparison();
        });
        timeline.setOnPick(entry -> {
            picks = WatchCompare.togglePick(picks, entry);
            if (mode.getSelected() != WatchCompare.Mode.PICK) mode.setSelected(WatchCompare.Mode.PICK);
            refresh();
        });
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        legend.setOpaque(false);
        legend.add(new JLabel("Timeline (click a point, Ctrl+click to pick)"));
        for (WatchCompare.State state : WatchCompare.State.values()) legend.add(legendDot(state));
        openInRepeater.setToolTipText("Send the request that triggered this observation to Repeater");
        openInRepeater.addActionListener(e -> openInRepeater());
        openInRepeater.setVisible(false);
        JPanel captionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        captionRow.setOpaque(false);
        captionRow.add(caption);
        captionRow.add(openInRepeater);

        JPanel timelinePanel = new JPanel(new BorderLayout(0, 2));
        timelinePanel.add(legend, BorderLayout.NORTH);
        timelinePanel.add(timeline, BorderLayout.CENTER);
        timelinePanel.add(captionRow, BorderLayout.SOUTH);

        JPanel top = new JPanel();
        top.setLayout(new javax.swing.BoxLayout(top, javax.swing.BoxLayout.Y_AXIS));
        for (JComponent part : List.of(contextRow, actions, status, timelinePanel)) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            top.add(part);
        }
        return top;
    }

    private JComponent keysPanel() {
        keysFilter.addSegment(Boolean.TRUE, "Changed", "Only keys that changed or have a verdict")
                .addSegment(Boolean.FALSE, "All", "Every observed key");
        keysFilter.setSelected(Boolean.TRUE);
        keysFilter.addChangeListener(v -> keysModel.filter(Boolean.TRUE.equals(v)));
        keysTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        keysTable.setAutoCreateRowSorter(true);
        keysTable.getColumnModel().getColumn(5).setCellRenderer(StatusPill.renderer(v -> switch (String.valueOf(v)) {
            case "PASS" -> UiPalette.Tone.OK;
            case "FAIL", "ERROR" -> UiPalette.Tone.BAD;
            case "CHANGED" -> UiPalette.Tone.WARN;
            default -> UiPalette.Tone.MUTED;
        }, String::valueOf));
        keysTable.getColumnModel().getColumn(5).setMinWidth(84);
        keysTable.getColumnModel().getColumn(5).setMaxWidth(100);
        keysTable.getColumnModel().getColumn(3).setMaxWidth(110);
        keysTable.getColumnModel().getColumn(0).setPreferredWidth(130);
        keysTable.getColumnModel().getColumn(4).setPreferredWidth(140);
        RowActions.on(keysTable)
                .copy("Copy key", row -> keysModel.row(row).key())
                .copyValue("Copy value (B)", row -> Objects.toString(keysModel.row(row).afterRaw(), ""))
                .install();
        JPanel header = new JPanel(new BorderLayout());
        header.add(new JLabel("Observed keys"), BorderLayout.WEST);
        header.add(keysFilter, BorderLayout.EAST);
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(header, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(keysTable, "No observed keys to compare: add observations in Configure › Observations, or pick a JSON path in the diff."),
                BorderLayout.CENTER);
        panel.add(new WrappedText("Tip: select a row in the diff and click \"Watch this JSON path\" to add it as an observation.", 360) {
            @Override public java.awt.Color getForeground() { return UiPalette.muted(); }
        }, BorderLayout.SOUTH);
        return panel;
    }

    private JComponent diffPanel() {
        diffMode.addSegment(Boolean.TRUE, "JSON", "Changed fields by JSON path")
                .addSegment(Boolean.FALSE, "Raw", "Line diff (JSON pretty-printed)");
        diffMode.setSelected(Boolean.TRUE);
        diffMode.addChangeListener(json -> diffCards.show(diffBody, Boolean.TRUE.equals(json) ? "json" : "raw"));
        toComparer.setVisible(api != null);
        toComparer.addActionListener(e -> sendToComparer());
        watchPath.setEnabled(false);
        watchPath.setToolTipText("Add the selected JSON path to this watch's observations (Configure › Observations; Save to keep it)");
        watchPath.addActionListener(e -> watchSelectedPath());

        jsonTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        jsonTable.getSelectionModel().addListSelectionListener(e -> watchPath.setEnabled(selectedField() != null));
        jsonTable.getColumnModel().getColumn(3).setCellRenderer(StatusPill.renderer(v -> switch (String.valueOf(v)) {
            case "Added" -> UiPalette.Tone.OK;
            case "Removed" -> UiPalette.Tone.BAD;
            default -> UiPalette.Tone.WARN;
        }, String::valueOf));
        jsonTable.getColumnModel().getColumn(3).setMinWidth(80);
        jsonTable.getColumnModel().getColumn(3).setMaxWidth(100);
        RowActions.on(jsonTable)
                .item("Watch this JSON path", this::watchSelectedPath).group(MenuGroup.CREATE)
                .copy("Copy JSON path", row -> WatchBodyDiff.selector(jsonModel.rows.get(row).path()))
                .copyValue("Copy value (B)", row -> Objects.toString(jsonModel.rows.get(row).other(), ""))
                .install();
        rawTable.setTableHeader(null);
        rawTable.setShowGrid(false);
        rawTable.getColumnModel().getColumn(0).setMaxWidth(22);
        rawTable.setDefaultRenderer(Object.class, new RawRenderer());
        rawTable.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, rawTable.getFont().getSize()));
        diffBody.add(EmptyHint.wrap(jsonTable, "No JSON differences between the two observations."), "json");
        diffBody.add(EmptyHint.wrap(rawTable, "No body to compare."), "raw");

        JPanel tools = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 0));
        diffAccount.setName("watchDiffAccount");
        diffAccount.setVisible(false);
        diffAccount.setToolTipText("The account whose probe response is compared");
        diffAccount.addActionListener(e -> {
            if (fillingAccounts || shownPair == null || !(diffAccount.getSelectedItem() instanceof DiffAccount account)) return;
            pickedAccount = account.id();
            computeDiff(shownPair);
        });
        tools.add(diffAccount);
        tools.add(diffMode);
        tools.add(watchPath);
        tools.add(toComparer);
        JPanel header = new JPanel(new BorderLayout(0, 4)); // a long title above the buttons, never under them
        header.add(diffTitle, BorderLayout.NORTH);
        header.add(tools, BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(header, BorderLayout.NORTH);
        panel.add(diffBody, BorderLayout.CENTER);
        return panel;
    }

    /** A label that wraps to the next line together with its control. */
    private static JComponent labelled(String label, JComponent control) {
        JPanel pair = new JPanel(new BorderLayout(6, 0));
        pair.setOpaque(false);
        pair.add(new JLabel(label), BorderLayout.WEST);
        pair.add(control, BorderLayout.CENTER);
        return pair;
    }

    private static JComponent gap() {
        return (JComponent) javax.swing.Box.createHorizontalStrut(10);
    }

    private static JComponent legendDot(WatchCompare.State state) {
        JLabel label = new JLabel(state.name().toLowerCase(Locale.ROOT));
        label.setIcon(new javax.swing.Icon() {
            @Override public void paintIcon(Component c, java.awt.Graphics g, int x, int y) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(WatchTimeline.color(state));
                g2.fillOval(x, y + 1, 8, 8);
                g2.dispose();
            }
            @Override public int getIconWidth() { return 10; }
            @Override public int getIconHeight() { return 10; }
        });
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(label, () -> UiPalette.muted());
        return label;
    }

    private static PopupMenuListener onOpen(Runnable action) {
        return new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) { action.run(); }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(PopupMenuEvent e) { }
        };
    }

    // ── context ─────────────────────────────────────────────────────────────

    String statusText() {
        return status.getText();
    }

    private void refreshContexts() {
        Object selected = context.getSelectedItem();
        ContextChoice previous = selected instanceof ContextChoice choice ? choice : null;
        DefaultComboBoxModel<ContextChoice> model = new DefaultComboBoxModel<>();
        WatchProbeContexts.Context live = liveContext();
        model.addElement(new ContextChoice(ContextKind.LIVE, "", live == null ? "Last live request · none yet"
                : "Last live request · " + live.source() + " · " + WatchResultHistory.time(live.atMillis())));
        if (hook != null) {
            for (String lane : hook.knownLanes()) model.addElement(new ContextChoice(ContextKind.LANE, lane, "Manual lane · " + laneLabel.apply(lane)));
        }
        model.addElement(new ContextChoice(ContextKind.NONE, "", "None (no variables or inherited headers)"));
        adjusting = true;
        try {
            context.setModel(model);
            for (int i = 0; i < model.getSize(); i++) {
                ContextChoice choice = model.getElementAt(i);
                if (previous != null && choice.kind == previous.kind && choice.laneKey.equals(previous.laneKey)) model.setSelectedItem(choice);
            }
        } finally {
            adjusting = false;
        }
        updateStatus();
    }

    private WatchProbeContexts.Context liveContext() {
        return contexts == null || watch == null ? null : contexts.lookup(watch.id()).orElse(null);
    }

    /** Resolves the selected context for {@code definition} (EDT); never null. */
    private CaptureInput input(WatchDefinition definition) {
        ContextChoice choice = context.getSelectedItem() instanceof ContextChoice c ? c : new ContextChoice(ContextKind.NONE, "", "");
        WatchProbeContexts.Context live = liveContext();
        Map<String, String> variables = live == null ? Map.of() : live.variables();
        return switch (choice.kind) {
            case LIVE -> live == null ? new CaptureInput(definition, Map.of(), List.of(), "no context (no live request yet)")
                    : new CaptureInput(definition, variables, WatchProbeContexts.inherited(definition, live.headerLines()),
                    "last live request (" + live.source() + ", " + WatchResultHistory.time(live.atMillis()) + ")");
            case LANE -> new CaptureInput(definition, variables,
                    WatchProbeContexts.inherited(definition, hook == null ? List.of() : hook.lastHeaders(choice.laneKey, origin(definition))),
                    "lane " + laneLabel.apply(choice.laneKey));
            case NONE -> new CaptureInput(definition, Map.of(), List.of(), "no context");
        };
    }

    private static String origin(WatchDefinition definition) {
        StoredRequestTemplate probe = definition.probe().request();
        return probe == null ? "" : probe.scheme().toLowerCase(Locale.ROOT) + "://" + probe.host().toLowerCase(Locale.ROOT) + ":" + probe.port();
    }

    private void updateStatus() {
        if (watch == null) { status.setText("Select a watch."); return; }
        StringBuilder text = new StringBuilder();
        if (engine == null) text.append("Capturing is not available here.");
        else if (!watch.probe().configured()) text.append("This watch has no probe request yet: add one in Configure › Probe and Save.");
        else {
            ContextChoice choice = context.getSelectedItem() instanceof ContextChoice c ? c : null;
            if (choice != null && choice.kind == ContextKind.LIVE && liveContext() == null) {
                text.append("No live request has matched this watch yet: probes go out without request variables or inherited"
                        + " headers. Send one from Repeater (or a manual lane), or pick a lane.");
            } else if (choice != null && choice.kind == ContextKind.LANE && hook != null
                    && hook.lastHeaders(choice.laneKey, origin(watch)).isEmpty()) {
                text.append("That lane has not sent a request to ").append(origin(watch)).append(" yet: the probe gets no inherited headers.");
            } else {
                text.append(baselines.containsKey(watch.id()) ? "Baseline taken " + WatchResultHistory.time(baselines.get(watch.id()).receivedAtMillis())
                        : "No baseline yet: Snapshot baseline, then act in Repeater and Check now.");
            }
        }
        if (poller.running()) {
            text.append("  ·  Polling every ").append(label(poll.getSelected()));
            if (poller.failures() > 0) text.append(" (").append(poller.failures()).append(" failed in a row, backing off)");
        }
        if (busy > 0) text.append("  ·  Capturing…");
        status.setText(text.toString());
    }

    private void syncManual() {
        if (hook == null) return;
        adjusting = true;
        try {
            manualRun.setSelected(hook.isEnabled());
        } finally {
            adjusting = false;
        }
        reloadProbeAs();
    }

    private void reloadProbeAs() {
        if (hook == null) return;
        String key = hook.probeAs();
        DefaultComboBoxModel<Choice> choices = new DefaultComboBoxModel<>();
        choices.addElement(new Choice("", "This lane"));
        for (String lane : hook.knownLanes()) choices.addElement(new Choice(lane, "Owner lane: " + laneLabel.apply(lane)));
        if (!key.isEmpty() && !hook.knownLanes().contains(key)) choices.addElement(new Choice(key, "Owner lane: " + laneLabel.apply(key)));
        adjusting = true;
        try {
            probeAs.setModel(choices);
            for (int i = 0; i < choices.getSize(); i++) if (choices.getElementAt(i).key.equals(key)) choices.setSelectedItem(choices.getElementAt(i));
        } finally {
            adjusting = false;
        }
    }

    // ── capture ─────────────────────────────────────────────────────────────

    private void captureNow(WatchResultHistory.Kind kind) {
        if (watch == null || engine == null) return;
        WatchDefinition draft = definition.get();
        if (draft == null || !draft.probe().configured()) {
            Toast.warn(this, "Add a probe request first (Configure › Probe).");
            return;
        }
        if (kind == WatchResultHistory.Kind.CHECK && !baselines.containsKey(draft.id())) kind = WatchResultHistory.Kind.BASELINE;
        CaptureInput input = input(draft);
        WatchResultHistory.Kind finalKind = kind;
        busy++;
        snapshotButton.setEnabled(false);
        checkButton.setEnabled(false);
        updateStatus();
        executor.execute(() -> {
            WatchSnapshot snapshot = capture(input);
            SwingUtilities.invokeLater(() -> {
                busy--;
                boolean present = watch != null;
                snapshotButton.setEnabled(present && busy == 0);
                checkButton.setEnabled(present && busy == 0);
                record(input, finalKind, snapshot);
            });
        });
    }

    /** Blocking capture on the console thread; never throws. */
    private WatchSnapshot capture(CaptureInput input) {
        try {
            WatchSnapshot snapshot = engine.capture(input.definition, input.variables, input.headers);
            return snapshot == null ? WatchSnapshot.failed(System.currentTimeMillis(), 0, "Capture returned nothing") : snapshot;
        } catch (RuntimeException failure) {
            return WatchSnapshot.failed(System.currentTimeMillis(), 0, "Capture failed: " + CorestraLog.describe(failure));
        }
    }

    private void record(CaptureInput input, WatchResultHistory.Kind kind, WatchSnapshot snapshot) {
        WatchDefinition def = input.definition;
        WatchResultHistory.Entry base = baselines.get(def.id());
        if (base == null) {
            List<WatchResultHistory.Entry> own = history.forWatch(def.id());
            base = own.isEmpty() ? null : own.getLast();
        }
        if (kind != WatchResultHistory.Kind.BASELINE && base == null) kind = WatchResultHistory.Kind.BASELINE;
        List<String> notes = List.of("probe sent with " + input.label);
        WatchResult result;
        if (kind == WatchResultHistory.Kind.BASELINE) {
            WatchResult same = engine.evaluate(def, input.variables, snapshot, snapshot, true, 0, notes);
            result = new WatchResult(def.id(), def.name(), snapshot.failed() ? WatchResult.Status.ERROR : WatchResult.Status.NO_CHANGE,
                    same.rows(), true, 0, snapshot, snapshot, notes, same.actors());
        } else {
            result = engine.evaluate(def, input.variables, base.snapshot(), snapshot, true, 0, notes);
        }
        String source = switch (kind) {
            case BASELINE -> "Baseline";
            case POLL -> "Poll";
            default -> "Check now";
        };
        WatchResultHistory.Entry entry = history.add(System.currentTimeMillis(), result, source, kind,
                new WatchResultHistory.Trigger("", null, input.variables));
        if (kind == WatchResultHistory.Kind.BASELINE) baselines.put(def.id(), entry);
        CorestraLog.report(snapshot.failed() ? CorestraLog.Level.WARN : CorestraLog.Level.INFO, CorestraLog.Area.WATCH, def.name(),
                source + ": HTTP " + snapshot.probeStatusCode() + ", " + snapshot.values().size() + " value(s), " + result.status(),
                CorestraLog.details("context", input.label, "errors", String.join("; ", snapshot.errors())));
        historyChanged.run();
        if (watch != null && watch.id().equals(def.id())) {
            updateStatus();
            refresh();
        }
    }

    private void pollChanged(Long millis) {
        try {
            applyPoll(millis);
        } finally {
            historyChanged.run(); // the Board's ⟳ button shows the interval; Off here must reach it too
        }
    }

    private void applyPoll(Long millis) {
        if (millis == null || millis == 0 || watch == null || engine == null) {
            stopPolling();
            return;
        }
        String watchId = watch.id();
        String name = watch.name();
        pollFailureLogged = null;
        poller.start(millis, () -> pollOnce(watchId, name));
        CorestraLog.info(CorestraLog.Area.WATCH, name, "Polling every " + label(millis), "");
        pollingListener.accept("polling '" + name + "' every " + label(millis));
        updateStatus();
    }

    /** One poll on the console thread: resolve the input on the EDT, capture, record on the EDT. */
    private boolean pollOnce(String watchId, String name) {
        AtomicReference<CaptureInput> input = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                if (watch == null || !watch.id().equals(watchId)) return;
                WatchDefinition draft = definition.get();
                if (draft != null && draft.probe().configured()) input.set(input(draft));
            });
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.lang.reflect.InvocationTargetException failure) {
            return false;
        }
        if (input.get() == null) return false;
        WatchSnapshot snapshot = capture(input.get());
        boolean ok = !(snapshot.failed() && snapshot.probeBody().isEmpty());
        if (!ok && pollFailureLogged == null) {
            pollFailureLogged = name;
            CorestraLog.warn(CorestraLog.Area.WATCH, name, "Poll capture failed; backing off", String.join("; ", snapshot.errors()));
        } else if (ok && pollFailureLogged != null) {
            pollFailureLogged = null;
            CorestraLog.info(CorestraLog.Area.WATCH, name, "Poll capture recovered", "");
        }
        SwingUtilities.invokeLater(() -> record(input.get(), WatchResultHistory.Kind.POLL, snapshot));
        return ok;
    }

    private void stopPolling() {
        if (poller.running() && watch != null) CorestraLog.info(CorestraLog.Area.WATCH, watch.name(), "Polling stopped", "");
        poller.stop();
        pollingListener.accept(null);
        if (!Long.valueOf(0L).equals(poll.getSelected())) {
            adjusting = true;
            try {
                poll.setSelected(0L);
            } finally {
                adjusting = false;
            }
        }
        updateStatus();
    }

    private static String label(Long millis) {
        if (millis == null) return "";
        return millis >= 60_000 ? millis / 60_000 + " min" : millis / 1000 + " s";
    }

    // ── comparison ──────────────────────────────────────────────────────────

    private WatchResultHistory.Entry selectedPoint() {
        int index = WatchCompare.indexOf(points, selectedSeq);
        return index < 0 ? null : points.get(index);
    }

    private void updateCaption() {
        WatchResultHistory.Entry point = selectedPoint();
        openInRepeater.setVisible(point != null && point.trigger().request() != null && api != null);
        if (point == null) { caption.setText(" "); return; }
        StringBuilder text = new StringBuilder(WatchResultHistory.time(point.receivedAtMillis())).append(" · ");
        if (point.kind() == WatchResultHistory.Kind.PASSIVE) {
            text.append("after ").append(point.source());
            if (!point.trigger().summary().isEmpty()) text.append(' ').append(point.trigger().summary());
        } else {
            text.append(point.source());
        }
        WatchCompare.State state = WatchCompare.state(point);
        text.append(" · ").append(state.name().toLowerCase(Locale.ROOT));
        if (state == WatchCompare.State.FAILED && !point.snapshot().errors().isEmpty()) text.append(": ").append(point.snapshot().errors().getFirst());
        caption.setText(text.toString());
    }

    private void updateComparison() {
        WatchCompare.Pair pair = WatchCompare.select(mode.getSelected(), watch == null ? null : baselines.get(watch.id()),
                points, selectedPoint(), picks);
        boolean baselineMode = mode.getSelected() == WatchCompare.Mode.BASELINE;
        keysTable.getColumnModel().getColumn(1).setHeaderValue(baselineMode ? "Baseline" : "A");
        keysTable.getColumnModel().getColumn(2).setHeaderValue(baselineMode ? "Now" : "B");
        keysTable.getTableHeader().repaint();
        if (!pair.ready()) {
            shownPair = null;
            keysModel.setRows(List.of());
            jsonModel.setRows(List.of());
            rawModel.setRows(List.of());
            diffTitle.setText(watch == null ? "Probe response diff" : pair.reason());
            toComparer.setEnabled(false);
            return;
        }
        WatchDefinition def = definition.get();
        Map<String, String> variables = !pair.b().trigger().variables().isEmpty() ? pair.b().trigger().variables() : pair.a().trigger().variables();
        if (engine != null && def != null) {
            keysModel.setRows(engine.evaluate(def, variables, pair.a().snapshot(), pair.b().snapshot(), true, 0, List.of()).rows());
        }
        String title = (pair.a().kind() == WatchResultHistory.Kind.BASELINE ? "baseline " : "") + WatchResultHistory.time(pair.a().receivedAtMillis())
                + " ↔ " + WatchResultHistory.time(pair.b().receivedAtMillis());
        diffTitle.setText("Probe response diff · " + title);
        toComparer.setEnabled(true);
        if (shownPair != null && shownPair.a().seq() == pair.a().seq() && shownPair.b().seq() == pair.b().seq()) return;
        shownPair = pair;
        List<DiffAccount> accounts = diffAccounts(pair.a().snapshot(), pair.b().snapshot());
        fillingAccounts = true;
        try {
            diffAccount.removeAllItems();
            accounts.forEach(diffAccount::addItem);
            // The user's pick stays; otherwise the first account whose response differs.
            accounts.stream().filter(account -> account.id().equals(pickedAccount)).findFirst()
                    .or(() -> accounts.stream().filter(DiffAccount::changed).findFirst()).ifPresent(diffAccount::setSelectedItem);
        } finally { fillingAccounts = false; }
        diffAccount.setVisible(!accounts.isEmpty());
        computeDiff(pair);
    }

    /** One account of a compared pair; {@code changed} = its probe body differs. */
    record DiffAccount(String id, String name, boolean changed) {
        @Override public String toString() { return changed ? name + " · changed" : name; }
    }

    static List<DiffAccount> diffAccounts(WatchSnapshot a, WatchSnapshot b) {
        return b.actors().stream().map(actor -> {
            WatchSnapshot before = WatchRuns.part(a, actor.actorId());
            return new DiffAccount(actor.actorId(), actor.name(), before != null && WatchCompare.bodyChanged(before, actor.snapshot()));
        }).toList();
    }

    private String diffBody(WatchSnapshot snapshot) {
        WatchSnapshot part = diffAccount.getSelectedItem() instanceof DiffAccount account ? WatchRuns.part(snapshot, account.id()) : snapshot;
        return part == null ? "" : part.probeBody();
    }

    private void computeDiff(WatchCompare.Pair pair) {
        if (diffWorker != null) diffWorker.cancel(true);
        String a = diffBody(pair.a().snapshot()), b = diffBody(pair.b().snapshot());
        String title = diffTitle.getText().replaceFirst(" \\(body not kept.*", "");
        diffTitle.setText(title);
        diffWorker = new SwingWorker<>() {
            @Override protected Object[] doInBackground() {
                ResponseDiff.Result json = WatchBodyDiff.json(a, b);
                return new Object[]{json, WatchBodyDiff.changes(json), WatchBodyDiff.lines(a, b)};
            }

            @Override @SuppressWarnings("unchecked") protected void done() {
                if (isCancelled() || shownPair != pair) return;
                try {
                    Object[] out = get();
                    ResponseDiff.Result json = (ResponseDiff.Result) out[0];
                    jsonModel.setRows((List<ResponseDiff.Field>) out[1]);
                    rawModel.setRows((List<WatchBodyDiff.Line>) out[2]);
                    diffMode.setSegmentEnabled(Boolean.TRUE, json.json());
                    if (!json.json() && Boolean.TRUE.equals(diffMode.getSelected())) diffMode.setSelected(Boolean.FALSE);
                    if (a.isEmpty() || b.isEmpty()) {
                        diffTitle.setText(title + " (body not kept for " + (a.isEmpty() ? "A" : "B") + ")");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException failure) {
                    CorestraLog.warn(CorestraLog.Area.WATCH, watch == null ? "" : watch.name(), "Probe body diff failed",
                            CorestraLog.describe(failure.getCause()));
                }
            }
        };
        diffWorker.execute();
    }

    private ResponseDiff.Field selectedField() {
        int row = jsonTable.getSelectedRow();
        return row < 0 || row >= jsonModel.rows.size() ? null : jsonModel.rows.get(row);
    }

    private void watchSelectedPath() {
        ResponseDiff.Field field = selectedField();
        if (field == null || watch == null) return;
        WatchDefinition def = definition.get();
        List<String> names = def == null ? List.of() : def.observations().stream().map(WatchObservation::name).toList();
        String selector = WatchBodyDiff.selector(field.path());
        WatchObservation observation = WatchEditorModel.jsonObservation(UUID.randomUUID().toString(), selector,
                field.other() != null ? field.other() : field.ref(), names);
        addObservation.accept(observation);
        Toast.success(this, "Added observation \"" + observation.name() + "\" — save the watch to keep it.");
    }

    private void openInRepeater() {
        WatchResultHistory.Entry point = selectedPoint();
        if (point == null || point.trigger().request() == null || api == null) return;
        try {
            api.repeater().sendToRepeater(point.trigger().request(), "Watch · " + (watch == null ? "" : watch.name()));
            Toast.success(this, "Sent to Repeater");
        } catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.WATCH, watch == null ? "" : watch.name(), "Could not send the request to Repeater",
                    CorestraLog.describe(failure));
            Toast.error(this, "Could not send to Repeater (see Log)");
        }
    }

    private void sendToComparer() {
        if (shownPair == null || api == null) return;
        try {
            api.comparer().sendToComparer(ByteArray.byteArray(diffBody(shownPair.a().snapshot())),
                    ByteArray.byteArray(diffBody(shownPair.b().snapshot())));
            Toast.success(this, "Sent both bodies to Comparer");
        } catch (RuntimeException failure) {
            CorestraLog.warn(CorestraLog.Area.WATCH, watch == null ? "" : watch.name(), "Could not send to Comparer",
                    CorestraLog.describe(failure));
            Toast.error(this, "Could not send to Comparer (see Log)");
        }
    }

    // ── models ──────────────────────────────────────────────────────────────

    private static final class KeysModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Key", "Baseline", "Now", "Δ", "Expect", "Result"};
        private List<WatchResult.Row> all = List.of();
        private List<WatchResult.Row> rows = List.of();
        private boolean changedOnly = true;

        void setRows(List<WatchResult.Row> values) { all = List.copyOf(values); apply(); }
        void filter(boolean changed) { changedOnly = changed; apply(); }
        WatchResult.Row row(int index) { return rows.get(index); }

        private void apply() {
            rows = changedOnly ? all.stream().filter(r -> r.changed() || r.verdict() != WatchResult.Verdict.INFO).toList() : all;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override public Object getValueAt(int rowIndex, int column) {
            WatchResult.Row row = rows.get(rowIndex);
            return switch (column) {
                case 0 -> row.key();
                case 1 -> row.beforeRaw() == null ? "(absent)" : row.beforeRaw();
                case 2 -> row.afterRaw() == null ? "(absent)" : row.afterRaw();
                case 3 -> delta(row.delta());
                case 4 -> row.explanation();
                default -> WatchCompare.verdict(row);
            };
        }

        private static String delta(BigDecimal delta) {
            if (delta == null) return "";
            return (delta.signum() > 0 ? "+" : "") + delta.toPlainString();
        }
    }

    private static final class JsonDiffModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Path", "A", "B", "Change"};
        private List<ResponseDiff.Field> rows = List.of();

        void setRows(List<ResponseDiff.Field> values) { rows = List.copyOf(values); fireTableDataChanged(); }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override public Object getValueAt(int rowIndex, int column) {
            ResponseDiff.Field field = rows.get(rowIndex);
            return switch (column) {
                case 0 -> field.path();
                case 1 -> field.ref() == null ? "(absent)" : field.ref();
                case 2 -> field.other() == null ? "(absent)" : field.other();
                default -> switch (field.change()) {
                    case ADDED -> "Added";
                    case REMOVED -> "Removed";
                    default -> "Changed";
                };
            };
        }
    }

    private static final class RawDiffModel extends AbstractTableModel {
        private List<WatchBodyDiff.Line> rows = new ArrayList<>();

        void setRows(List<WatchBodyDiff.Line> values) { rows = List.copyOf(values); fireTableDataChanged(); }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 2; }

        @Override public Object getValueAt(int rowIndex, int column) {
            WatchBodyDiff.Line line = rows.get(rowIndex);
            return column == 0 ? String.valueOf(line.mark()) : line.text();
        }
    }

    private final class RawRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            Component component = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            if (!selected) {
                char mark = rawModel.rows.get(row).mark();
                UiPalette.Tone tone = mark == '+' ? UiPalette.Tone.OK : mark == '-' ? UiPalette.Tone.BAD : null;
                component.setBackground(tone == null ? table.getBackground() : tone.background());
                component.setForeground(tone == null ? table.getForeground() : tone.foreground());
            }
            return component;
        }
    }
}
