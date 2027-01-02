package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.WidthTrackingPanel;
import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.access.AccessTables;
import dev.nquangit.corestra.manual.ManualWatchHook;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.ChipValues;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.RecordTabs;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import javax.swing.BorderFactory;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RegexField;
import dev.nquangit.corestra.ui.component.SaveBar;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.watch.WatchEngine;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.ProportionalSplitPane;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchDefinitionValidator;
import dev.nquangit.corestra.watch.WatchDisplayOptions;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchProbeContexts;
import dev.nquangit.corestra.watch.WatchRepository;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;
import dev.nquangit.corestra.watch.WatchTiming;

import javax.swing.BoxLayout;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import dev.nquangit.corestra.ui.component.ShrinkingGridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;

/**
 * "Watch" rail view: before/after state watches around Repeater (and manual) requests.
 *
 * <p>Board | Configure. <b>Board</b> ({@link WatchBoard}): one row per enabled watch with a tile per observation and a
 * line per account; clicking a row opens <b>Console</b> ({@link WatchConsole}: capture on demand, timeline, observed
 * keys, body diff) and <b>History</b> (every observation, fed by the live handlers through {@link #showResult}) under
 * it. <b>Configure</b>: one {@link RecordTabs} tab per watch above the definition editor (General, Probe, Request
 * variables, Observations, Expectations, Display &amp; timing with Save/Revert). No watch = an empty-state card.</p>
 *
 * <p>All record rebuilding lives in {@link WatchEditorModel}; validation in
 * {@link WatchDefinitionValidator}. Probe tests run off the EDT.</p>
 */
public final class WatchPanel extends JPanel implements AutoCloseable, UnsavedChanges {
    private final WatchRepository repository;
    private final Function<WatchDefinition, WatchProbeContexts.ProbeTest> probeTester;
    private final Runnable repositoryListener = () -> SwingUtilities.invokeLater(this::reloadList);
    /** Message and buttons (the last one changes nothing) to the index of the button pressed. */
    private ToIntBiFunction<String, String[]> ask = (message, options) -> MessageDialogs.showOptionDialog(this, message, "Watch",
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[options.length - 1]);

    /**
     * An Auth Profile a watch can probe as.
     *
     * @param name  without the group, which stands above it
     * @param group the group (company), "" without one
     */
    public record Account(String id, String name, boolean archived, String group) {
        public Account(String id, String name) {
            this(id, name, false, "");
        }
    }

    static final String BOARD = "Board", CONFIGURE = "Configure", EMPTY = "Empty";

    // Board | Configure
    private List<WatchDefinition> watches = List.of();
    private final RecordTabs watchTabs = new RecordTabs("watch");
    private final SegmentedControl<String> mode = new SegmentedControl<>();
    private final java.awt.CardLayout cards = new java.awt.CardLayout();
    private final JPanel body = new JPanel(cards);
    private String shownCard = EMPTY;
    private WatchBoard board;
    private java.util.function.Supplier<List<Account>> accounts; // null until bootstrap installs the Auth Profiles
    private List<String> actorDraft = List.of();
    private final JPanel actorsPanel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 0));

    // Editor
    private WatchDefinition current;
    private final JTabbedPane editorTabs = new JTabbedPane();
    private final JTextField nameField = new JTextField(24);
    private final JCheckBox enabledBox = new SwitchBox("Enabled");
    private final ChipField methodsField = ChipField.free("Type a method, then Enter (none = any method)")
            .casing(ChipValues.Case.UPPER).suggestions(() -> List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"));
    private final RegexField hostPatternField = new RegexField(24);
    private final RegexField pathPatternField = new RegexField(24);
    private final JTextField probeHostField = new JTextField(18);
    private final JTextField probePortField = new JTextField("443", 5);
    private final JCheckBox probeHttpsBox = new SwitchBox("HTTPS", true);
    private final ChipField inheritHeadersField = ChipField.free("Type a header name, then Enter")
            .splitOnWhitespace(false).suggestions(() -> List.of("Cookie", "Authorization", "X-CSRF-Token", "X-XSRF-TOKEN", "X-Api-Key"));
    private final ProbeEditor probeEditor;
    private final JButton testProbeButton = StyledButton.neutral("Test probe");
    private final DefaultTableModel snapshotModel = readOnlyModel("Key", "Raw value", "Parsed number");
    private final RecordTableModel<WatchEditorModel.VariableDraft> variablesModel =
            new RecordTableModel<>(WatchEditorModel.VARIABLE_COLUMNS);
    private final RecordTableModel<WatchObservation> observationsModel =
            new RecordTableModel<>(WatchEditorModel.OBSERVATION_COLUMNS);
    private final RecordTableModel<WatchExpectation> expectationsModel =
            new RecordTableModel<>(WatchEditorModel.EXPECTATION_COLUMNS);
    private final JTable variablesTable = EnumLabels.install(EmptyHint.table(variablesModel, "Right-click to add a request variable"));
    private final JTable observationsTable = EnumLabels.install(EmptyHint.table(observationsModel, "Right-click to add an observation"));
    private final JTable expectationsTable = EnumLabels.install(EmptyHint.table(expectationsModel, "Right-click to add an expectation"));
    private final JCheckBox headersBox = new SwitchBox("Response headers (X-Corestra-Watch*)");
    private final JCheckBox envelopeBox = new SwitchBox("JSON envelope {\"corestraWatch\":…,\"response\":…}");
    private final JCheckBox textBlockBox = new SwitchBox("Text block prepended to the body");
    private final JCheckBox annotationsBox = new SwitchBox("Burp notes + highlight");
    private final JSpinner probeTimeout = spinner(5_000, 500, 60_000, 100);
    private final JSpinner settleInterval = spinner(700, 100, 30_000, 100);
    private final JSpinner stableCount = spinner(2, 1, 10, 1);
    private final JSpinner settleMax = spinner(6_000, 0, 300_000, 500);
    private final JSpinner flowWait = spinner(60_000, 1_000, 600_000, 1_000);
    private final JTextArea messages = new JTextArea(1, 40);
    private final SaveBar saveBar = new SaveBar(this, this::revert, this::save);
    /** The last Save was refused: {@link #messages} says why. */
    private boolean refused;
    private final JTabbedPane sections = new JTabbedPane();
    private final WatchConsole console;
    private SwingWorker<WatchProbeContexts.ProbeTest, Void> probeWorker;

    // Results
    private final WatchResultHistory history = new WatchResultHistory(WatchResultHistory.DEFAULT_CAPACITY);
    private final ResultsModel resultsModel = new ResultsModel();
    private final JTable resultsTable = EmptyHint.table(resultsModel, "");
    private final WatchRunViews runViews = new WatchRunViews();
    private JComponent historyPanel;
    /** Seq of the History row the user picked (Run shows it), -1 = Run follows the newest request. */
    private long pickedSeq = -1;
    private boolean selectingResult;
    private final DefaultTableModel detailModel = readOnlyModel("Key", "Before", "After", "Delta", "Verdict", "Explanation");
    private final JTextArea notesArea = new JTextArea(3, 30);

    /**
     * Creates the Watch tab.
     *
     * @param repository  watch storage
     * @param api         Montoya API for Burp-native editors; null uses a plain text area (tests)
     * @param probeTester sends one probe for "Test probe" (blocking; called off the EDT); null disables the button
     */
    public WatchPanel(WatchRepository repository, MontoyaApi api, Function<WatchDefinition, WatchProbeContexts.ProbeTest> probeTester) {
        this(repository, api, probeTester, null);
    }

    /**
     * Creates the Watch tab with the console.
     *
     * @param repository  watch storage
     * @param api         Montoya API for Burp-native editors, Repeater and Comparer; null in tests
     * @param probeTester sends one probe for "Test probe" (blocking; called off the EDT); null disables the button
     * @param engine      captures and compares for the console; null disables capturing there
     */
    public WatchPanel(WatchRepository repository, MontoyaApi api, Function<WatchDefinition, WatchProbeContexts.ProbeTest> probeTester,
                      WatchEngine engine) {
        super(new BorderLayout(4, 4));
        this.repository = Objects.requireNonNull(repository, "repository");
        this.probeTester = probeTester;
        this.probeEditor = api == null ? new TextProbeEditor() : new BurpProbeEditor(api.userInterface().createHttpRequestEditor());
        this.console = new WatchConsole(engine, history, this::draftDefinition, api, () -> {
            resultsModel.fireTableDataChanged();
            updateHistoryTitle();
            if (board != null) syncTabs();
        }, this::addObservation);

        sections.addTab("Console", console);
        sections.addTab("Run", runViews.runPanel());
        sections.setToolTipTextAt(1, "Each account before and after one request (the last one, or the one selected in History)");
        sections.addTab("Transfers", runViews.ledgerPanel());
        sections.setToolTipTextAt(2, "Every request on one line: its parameters and each account's change");
        historyPanel = resultsPanel();
        sections.addTab("History", historyPanel);
        sections.setPreferredSize(new Dimension(460, 420));
        board = new WatchBoard(sections, boardActions());
        JScrollPane boardScroll = new JScrollPane(board);
        boardScroll.setBorder(BorderFactory.createEmptyBorder());
        boardScroll.getVerticalScrollBar().setUnitIncrement(24);

        JPanel configure = new JPanel(new BorderLayout(0, 2));
        configure.add(tabsStrip(), BorderLayout.NORTH);
        configure.add(editorPanel(), BorderLayout.CENTER);
        body.add(boardScroll, BOARD);
        body.add(configure, CONFIGURE);
        body.add(EmptyStateCard.create("No watches yet", "A watch sends a read-only probe (e.g. GET /accounts) before and after each"
                + " matching Repeater or Manual Testing request, as one or several accounts, and checks how the observed values"
                + " changed. The Board then shows every watch's values live.", newWatchButton()), EMPTY);
        // Auth Profiles change elsewhere: re-read them whenever the account list comes on screen.
        actorsPanel.addAncestorListener(new javax.swing.event.AncestorListener() {
            @Override public void ancestorAdded(javax.swing.event.AncestorEvent event) { renderActors(); }
            @Override public void ancestorRemoved(javax.swing.event.AncestorEvent event) { }
            @Override public void ancestorMoved(javax.swing.event.AncestorEvent event) { }
        });
        mode.addSegment(BOARD, "Board", "Live values of every enabled watch")
                .addSegment(CONFIGURE, "Configure", "Edit the watches");
        mode.setName("watchMode");
        mode.addChangeListener(value -> { if (value != null && !nothingToShow()) showCard(value); });
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        top.add(mode);
        add(top, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);

        repository.addListener(repositoryListener);
        reloadList();
        if (!watches.isEmpty()) {
            mode.setSelected(BOARD);
            showCard(BOARD);
        } else {
            showDefinition(null);
        }
        syncTabs();
    }

    /** The project's list "Ignored in every comparison", for the console's response diff. */
    public void setIgnoredEverywhere(dev.nquangit.corestra.http.diff.IgnoredEverywhere list) { console.setIgnoredEverywhere(list); }

    private JComponent newWatchButton() {
        StyledButton button = StyledButton.primary("+ New watch");
        button.setName("watchNew");
        button.addActionListener(e -> addWatch());
        return button;
    }

    private void showCard(String card) {
        shownCard = nothingToShow() ? EMPTY : card;
        cards.show(body, shownCard);
        mode.getParent().setVisible(!nothingToShow());
        if (!nothingToShow() && !card.equals(mode.getSelected())) mode.setSelected(card);
    }

    /** No watch stored, and none deleted elsewhere whose unsaved edits are still in the editor. */
    private boolean nothingToShow() {
        return watches.isEmpty() && current == null;
    }

    /** The card on screen: "Board", "Configure" or "Empty" (tests). */
    String shownCard() {
        return shownCard;
    }

    WatchBoard board() {
        return board;
    }

    RecordTabs watchTabs() {
        return watchTabs;
    }

    /** Lists the Auth Profiles a watch can probe as (names only); read when the editor shows a watch. */
    public void setAccounts(java.util.function.Supplier<List<Account>> source) {
        accounts = source;
        renderActors();
    }

    private WatchBoard.Actions boardActions() {
        return new WatchBoard.Actions() {
            @Override public boolean focus(String watchId) {
                return current != null && current.id().equals(watchId) || selectWatch(watchId);
            }

            @Override public void checkNow(String watchId) {
                if (watchId.equals(console.watchId())) console.checkNow();
            }

            @Override public void autoRefresh(String watchId, long millis) {
                if (millis == 0 && !watchId.equals(console.watchId())) return;
                console.setAutoRefresh(millis);
            }

            @Override public long autoRefresh(String watchId) {
                return watchId.equals(console.watchId()) ? console.autoRefreshMillis() : 0;
            }
        };
    }

    private RecordTabs tabsStrip() {
        watchTabs.setName("watchTabs");
        watchTabs.setStripToolTip("Order = the order watches are matched in (the first enabled watch whose scope matches runs)"
                + " and the order of the Board rows.");
        watchTabs.onSelect(index -> selectWatch(watches.get(index).id()))
                .onAdd(this::addWatch)
                .onRename((index, name) -> renameWatch(watches.get(index), name))
                .onDuplicate(index -> duplicateWatch(watches.get(index)))
                .onMove(this::moveWatch)
                .onDelete(index -> deleteWatch(watches.get(index)))
                .onClearAll(this::deleteAllWatches);
        return watchTabs;
    }

    private void syncTabs() {
        watchTabs.setTabs(watches.stream().map(watch -> new RecordTabs.Tab(watch.name(), dot(watch), tabTip(watch))).toList());
        watchTabs.setSelectedIndex(current == null ? -1 : indexOf(watches, current.id()));
        board.setRows(WatchBoardModel.rows(watches, history), board.expanded() != null && current != null
                && board.expanded().equals(current.id()) ? current.id() : null);
        refreshRunViews();
    }

    private UiPalette.Tone dot(WatchDefinition watch) {
        if (!watch.enabled()) return UiPalette.Tone.MUTED;
        List<WatchResultHistory.Entry> own = history.forWatch(watch.id());
        return !own.isEmpty() && own.getLast().result().status() == WatchResult.Status.FAIL ? UiPalette.Tone.BAD : UiPalette.Tone.OK;
    }

    private static String tabTip(WatchDefinition watch) {
        return watch.enabled() ? null : "Disabled: live requests do not start it";
    }

    /**
     * Adds a result to "Recent results". Safe to call from any thread.
     *
     * @param result result from the live handler
     */
    public void showResult(WatchResult result) {
        showResult(result, "Repeater");
    }

    /**
     * Adds a result to "Recent results" with the place its request came from. Safe to call from any thread.
     *
     * @param result result
     * @param source shown in the Source column, e.g. "Manual · Alice"
     */
    public void showResult(WatchResult result, String source) {
        showResult(result, source, WatchResultHistory.Trigger.NONE);
    }

    /**
     * Adds a passive result with the live request behind it ("Open in Repeater" in the console). Any thread.
     *
     * @param result  result
     * @param source  shown in the Source column
     * @param trigger the request that triggered it, or {@link WatchResultHistory.Trigger#NONE}
     */
    public void showResult(WatchResult result, String source, WatchResultHistory.Trigger trigger) {
        Objects.requireNonNull(result, "result");
        long receivedAt = System.currentTimeMillis();
        Runnable add = () -> {
            selectingResult = true; // reloading and keeping a row selected is not the user picking it
            try {
                history.add(receivedAt, result, source, WatchResultHistory.Kind.PASSIVE, trigger);
                resultsModel.fireTableDataChanged();
                updateHistoryTitle();
                int index = pickedSeq < 0 ? 0 : indexOfSeq(pickedSeq); // unpicked: the newest row, like Run
                if (index >= 0 && index < resultsModel.getRowCount()) resultsTable.setRowSelectionInterval(index, index);
            } finally {
                selectingResult = false;
            }
            showResultDetail();
            console.refresh();
            syncTabs();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            add.run();
        } else {
            SwingUtilities.invokeLater(add);
        }
    }

    /** Stops listening to repository changes and cancels a running probe test. */
    @Override
    public void close() {
        repository.removeListener(repositoryListener);
        console.close();
        if (probeWorker != null) {
            probeWorker.cancel(true);
        }
    }

    // ── Package-private hooks for tests ─────────────────────────────────────

    void setAsk(ToIntBiFunction<String, String[]> ask) {
        this.ask = Objects.requireNonNull(ask);
    }

    WatchDefinition currentDefinition() {
        return current;
    }

    JTextField nameField() {
        return nameField;
    }

    String messageText() {
        return messages.getText();
    }

    SaveBar saveBar() {
        return saveBar;
    }

    JTable resultsTable() {
        return resultsTable;
    }

    DefaultTableModel detailModel() {
        return detailModel;
    }

    DefaultTableModel snapshotModel() {
        return snapshotModel;
    }

    JButton testProbeButton() {
        return testProbeButton;
    }

    RecordTableModel<WatchExpectation> expectationsModel() {
        return expectationsModel;
    }

    void setProbe(String host, int port, boolean https, String raw) {
        probeHostField.setText(host);
        probePortField.setText(Integer.toString(port));
        probeHttpsBox.setSelected(https);
        probeEditor.setText(raw);
    }

    // ── Layout ──────────────────────────────────────────────────────────────

    private JComponent editorPanel() {
        editorTabs.addTab("General", generalTab());
        editorTabs.addTab("Probe", probeTab());
        editorTabs.addTab("Request variables", tableTab(variablesTable, variablesModel, "Request variables", "Add variable", "variables",
                () -> WatchEditorModel.newVariable(UUID.randomUUID().toString()),
                "Read from the live request; use as {{name}} in expressions and the probe. "
                        + "JSON_PATH: $.amount · REGEX: amount=(\\d+) · HEADER/COOKIE: name."));
        editorTabs.addTab("Observations", tableTab(observationsTable, observationsModel, "Observations", "Add observation", "observations",
                () -> WatchEditorModel.newObservation(UUID.randomUUID().toString()),
                "JSON selector / Regex: one key = name. JSON collection: items path ($.accounts) + element key/value dot paths "
                        + "(accountNo, balance.available) → name[key]. Regex collection: regex with (?<key>…) and (?<value>…)."
                        + " Tip: Console › diff › \"Watch this JSON path\" adds one from a real response."));
        editorTabs.addTab("Expectations", expectationsTab());
        editorTabs.addTab("Display & timing", displayTimingTab());
        configureEnumEditors();

        messages.setEditable(false);
        messages.setLineWrap(true);
        messages.setWrapStyleWord(true);
        messages.setOpaque(false);
        messages.setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
        JPanel south = new JPanel(new BorderLayout());
        south.add(messages, BorderLayout.CENTER);
        south.add(saveBar, BorderLayout.SOUTH);
        saveBar.refreshWhileShown(this::refreshSaveState);

        JPanel panel = new JPanel(new BorderLayout(2, 2));
        panel.add(editorTabs, BorderLayout.CENTER);
        panel.add(south, BorderLayout.SOUTH);
        return panel;
    }

    private JComponent generalTab() {
        JPanel name = new JPanel(new BorderLayout(8, 0));
        name.add(nameField, BorderLayout.CENTER);
        name.add(enabledBox, BorderLayout.EAST);
        JPanel identity = new JPanel(new ShrinkingGridBagLayout());
        formRow(identity, 0, "Name", name);
        JPanel scope = new JPanel(new ShrinkingGridBagLayout());
        int row = 0;
        row = formRow(scope, row, "Methods", methodsField);
        row = helpRow(scope, row, "No method = any method.");
        row = formRow(scope, row, "Host regex", hostPatternField);
        row = helpRow(scope, row, "Java regex, found anywhere in the request host, e.g. bank\\.example\\.com");
        row = formRow(scope, row, "Path regex", pathPatternField);
        helpRow(scope, row, "Java regex, found anywhere in path + query, e.g. ^/api/transfer");
        return wrapNorth(Section.stack(
                Section.of("Watch", null, identity),
                Section.of("Which requests start it", "Repeater requests (and manual sends when enabled in the Console) that match"
                        + " all of these run the probe before and after.", scope),
                Section.of("Accounts", "Probe once per ticked Auth Profile, with the session of its linked Session profile (enable"
                        + " that profile in Session Handler). None ticked = the probe copies the inherited headers of the live request."
                        + " At most " + WatchDefinition.MAX_ACTORS + ".", actorsPanel)));
    }

    /** Rebuilds the account check boxes from the Auth Profiles and the draft (a deleted one stays listed, ticked). */
    private void renderActors() {
        actorsPanel.removeAll();
        actorsPanel.setName("watchAccounts");
        List<Account> all = new ArrayList<>(accounts == null ? List.of() : accounts.get());
        for (String id : actorDraft) {
            if (all.stream().noneMatch(a -> a.id().equals(id))) all.add(new Account(id, "(deleted profile)"));
        }
        if (all.isEmpty()) actorsPanel.add(new JLabel("No Auth Profiles yet (Authentication tab)."));
        all.removeIf(account -> account.archived() && !actorDraft.contains(account.id()));
        boolean grouped = Groups.used(all, Account::group);
        actorsPanel.setLayout(grouped ? new BoxLayout(actorsPanel, BoxLayout.Y_AXIS) : new WrapLayout(FlowLayout.LEFT, 6, 0));
        JPanel row = actorsPanel;
        String above = null;
        for (Account account : Groups.ordered(all, Account::group)) {
            if (grouped && !account.group().equalsIgnoreCase(above)) {
                above = account.group();
                JLabel heading = new JLabel(Groups.heading(above));
                heading.setFont(heading.getFont().deriveFont(java.awt.Font.BOLD));
                heading.setBorder(BorderFactory.createEmptyBorder(actorsPanel.getComponentCount() == 0 ? 0 : 6, 6, 2, 0));
                row = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 0));
                row.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
                for (JComponent part : List.of(heading, row)) {
                    part.setAlignmentX(LEFT_ALIGNMENT);
                    actorsPanel.add(part);
                }
            }
            JCheckBox box = new JCheckBox(account.name() + (account.archived() ? " (archived)" : ""), actorDraft.contains(account.id()));
            box.setEnabled(current != null && (box.isSelected() || actorDraft.size() < WatchDefinition.MAX_ACTORS));
            box.addActionListener(e -> {
                List<String> next = new ArrayList<>(actorDraft);
                if (box.isSelected()) next.add(account.id());
                else next.remove(account.id());
                actorDraft = List.copyOf(next);
                renderActors();
            });
            row.add(box);
        }
        actorsPanel.revalidate();
        actorsPanel.repaint();
    }

    /** Auth Profile name, or null when it no longer exists (validation). */
    private String accountName(String id) {
        return accounts.get().stream().filter(a -> a.id().equals(id)).map(Account::name).findFirst().orElse(null);
    }

    private JComponent probeTab() {
        JPanel target = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 2));
        target.add(new JLabel("Host"));
        target.add(probeHostField);
        target.add(new JLabel("Port"));
        target.add(probePortField);
        target.add(probeHttpsBox);
        JPanel inherit = new JPanel(new BorderLayout(6, 0));
        inherit.add(new JLabel("Inherit headers"), BorderLayout.WEST);
        inherit.add(inheritHeadersField, BorderLayout.CENTER);
        JPanel north = new JPanel(new BorderLayout(0, 2));
        north.add(target, BorderLayout.NORTH);
        north.add(inherit, BorderLayout.CENTER);
        north.add(help("Read-only request (e.g. GET /accounts) that shows the state; {{name}} is filled from request variables and"
                + " the listed headers are copied from the live request. Leave the editor empty for no probe."), BorderLayout.SOUTH);

        JPanel testPanel = new JPanel(new BorderLayout(2, 2));
        JPanel testButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 2));
        testButtons.add(button(testProbeButton, this::testProbe));
        testProbeButton.setEnabled(probeTester != null);
        testProbeButton.setToolTipText(Tooltips.text(probeTester == null ? "Probe testing is not available"
                : "Sends the probe as currently edited (unsaved edits included) and shows the observed values."));
        testPanel.add(Section.of("Probe test", "Sends the probe once with the last matching live request's variables and headers.",
                testButtons), BorderLayout.NORTH);
        JTable snapshotTable = new JTable(snapshotModel);
        testPanel.add(new JScrollPane(snapshotTable), BorderLayout.CENTER);

        Component editor = probeEditor.component();
        JSplitPane split = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, editor, testPanel, 0.6);
        JPanel panel = new JPanel(new BorderLayout(2, 2));
        panel.add(north, BorderLayout.NORTH);
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private JComponent expectationsTab() {
        JComponent table = tableTab(expectationsTable, expectationsModel, "Expectations", "Add expectation", "expectations",
                () -> WatchEditorModel.newExpectation(UUID.randomUUID().toString()), null);
        JTextArea help = new JTextArea(WatchEditorModel.EXPRESSION_HELP, 3, 20);
        help.setEditable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setCaretPosition(0);
        JPanel grammar = new JPanel(new BorderLayout());
        grammar.add(Section.header("Expression grammar", null), BorderLayout.NORTH);
        grammar.add(new JScrollPane(help), BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, table, grammar);
        split.setResizeWeight(1.0);
        return split;
    }

    private JComponent displayTimingTab() {
        JPanel display = new JPanel();
        display.setLayout(new BoxLayout(display, BoxLayout.Y_AXIS));
        for (JCheckBox box : List.of(headersBox, envelopeBox, textBlockBox, annotationsBox)) {
            display.add(box);
        }
        JPanel timing = new JPanel(new ShrinkingGridBagLayout());
        int row = 0;
        row = formRow(timing, row, "Probe timeout (ms)", probeTimeout);
        row = formRow(timing, row, "Settle interval (ms)", settleInterval);
        row = formRow(timing, row, "Stable captures needed", stableCount);
        row = formRow(timing, row, "Settle max (ms, 0 = no re-capture)", settleMax);
        formRow(timing, row, "Downstream flow wait (ms)", flowWait);
        return wrapNorth(Section.stack(
                Section.of("Show the result on the Repeater response", "Any combination.", display),
                Section.of("Timing", "AFTER is re-captured every settle interval until it is stable (or settle max passes).", timing)));
    }

    /** Inline-editable rows: double-click edits a cell, right-click / "+" adds, reorders, removes. */
    private <T> JComponent tableTab(JTable table, RecordTableModel<T> model, String title, String addLabel, String plural,
                                    java.util.function.Supplier<T> factory, String hint) {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int c = 0; c < table.getColumnCount(); c++) {
            table.getColumnModel().getColumn(c).setPreferredWidth(model.getColumnClass(c) == Boolean.class ? 45 : 130);
            int column = c;
            ConditionalCells.install(table, c, row -> model.applies(row, column), null);
        }
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setPreferredScrollableViewportSize(new Dimension(320, 120));
        Runnable add = () -> {
            stopEditing(table);
            model.add(factory.get());
            int last = model.getRowCount() - 1;
            table.setRowSelectionInterval(last, last);
        };
        UndoSlot undo = new UndoSlot();
        model.addTableModelListener(event -> undo.clear()); // any other change, another watch included
        TableHeaderBar bar = RowActions.on(table)
                .add(addLabel, add)
                .item("Move up", () -> move(table, model, -1))
                .item("Move down", () -> move(table, model, 1))
                .remove(() -> {
                    stopEditing(table);
                    int row = table.getSelectedRow();
                    if (row < 0) return;
                    T removed = model.rows().get(row);
                    model.remove(row);
                    undo.offer(table, "Deleted " + addLabel.substring("Add ".length()), () -> {
                        stopEditing(table); // a cell still open belongs to the row it was opened on
                        List<T> rows = new ArrayList<>(model.rows());
                        rows.add(Math.min(row, rows.size()), removed);
                        model.setRows(rows);
                    });
                })
                .add("Clear all " + plural, () -> {
                    stopEditing(table);
                    List<T> before = model.rows();
                    model.setRows(List.of());
                    undo.offer(table, "Deleted " + before.size() + " " + plural, () -> model.setRows(before));
                }).group(MenuGroup.DELETE).hiddenWhen(() -> model.getRowCount() == 0)
                .undo(undo)
                .install()
                .headerBar(title);
        JPanel panel = new JPanel(new BorderLayout(0, 2));
        JPanel north = new JPanel(new BorderLayout());
        north.add(bar, BorderLayout.NORTH);
        if (hint != null) north.add(help(hint), BorderLayout.CENTER);
        panel.add(north, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(table, "No " + plural + " yet.", EmptyHint.action("+ " + addLabel, add)), BorderLayout.CENTER);
        return panel;
    }

    private JComponent resultsPanel() {
        resultsTable.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        int time = resultsTable.getFontMetrics(resultsTable.getFont()).stringWidth("00:00:00") + 16;
        resultsTable.getColumnModel().getColumn(0).setMinWidth(time);
        resultsTable.getColumnModel().getColumn(0).setMaxWidth(time + 20);
        resultsTable.getColumnModel().getColumn(1).setMinWidth(80);
        resultsTable.getColumnModel().getColumn(2).setMinWidth(110);
        resultsTable.getColumnModel().getColumn(4).setMinWidth(180);
        resultsTable.getColumnModel().getColumn(1).setPreferredWidth(110);
        resultsTable.getColumnModel().getColumn(3).setMinWidth(90);
        resultsTable.getColumnModel().getColumn(3).setMaxWidth(120);
        resultsTable.getColumnModel().getColumn(3).setCellRenderer(StatusPill.renderer(v -> v instanceof WatchResult.Status status
                ? switch (status) {
                    case FAIL -> UiPalette.Tone.BAD;
                    case ERROR -> UiPalette.Tone.WARN;
                    case PASS -> UiPalette.Tone.OK;
                    case CHANGED -> UiPalette.Tone.INFO;
                    case NO_CHANGE -> UiPalette.Tone.MUTED;
                } : UiPalette.Tone.MUTED, EnumLabels::label));
        resultsTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                WatchResultHistory.Entry picked = selectedResult();
                if (!selectingResult && picked != null) pickedSeq = picked.seq(); // a reload's empty selection keeps it
                showResultDetail();
                refreshRunViews();
            }
        });
        RowActions.on(resultsTable)
                .item("Compare the two selected in Console", this::compareSelected).group(MenuGroup.RUN)
                .add("Clear results", () -> {
                    if (history.size() == 0 || ask.applyAsInt("Clear the " + history.size() + " results of every watch? They are only kept in"
                            + " memory: baselines, runs and transfers go too and cannot be brought back.",
                            new String[]{"Clear results", "Keep"}) != 0) return;
                    history.clear();
                    pickedSeq = -1;
                    resultsModel.fireTableDataChanged();
                    updateHistoryTitle();
                    showResultDetail();
                    console.historyCleared();
                }).group(MenuGroup.DELETE).install();
        resultsTable.setPreferredScrollableViewportSize(new Dimension(300, 120));
        JTable detailTable = new JTable(detailModel);
        detailTable.setPreferredScrollableViewportSize(new Dimension(300, 80));
        notesArea.setRows(2);
        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        JPanel detail = new JPanel(new BorderLayout(2, 2));
        detail.add(new JScrollPane(detailTable), BorderLayout.CENTER);
        detail.add(new JScrollPane(notesArea), BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, // each table gets the full width: nothing it compares is cut
                EmptyHint.wrap(resultsTable, "Results of watched Repeater and Manual Testing requests, baselines and checks appear here."),
                detail);
        split.setResizeWeight(0.45);
        JPanel panel = new JPanel(new BorderLayout(2, 2));
        panel.add(help("Last " + WatchResultHistory.DEFAULT_CAPACITY + " observations per watch, memory only. Select two rows of one"
                + " watch and right-click › Compare to diff them in the Console."), BorderLayout.NORTH);
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private void configureEnumEditors() {
        variablesTable.setDefaultEditor(ExtractRule.ExtractorType.class, new DefaultCellEditor(
                EnumLabels.combo(WatchEditorModel.VARIABLE_TYPES.toArray(ExtractRule.ExtractorType[]::new))));
        variablesTable.setDefaultEditor(ExtractRule.RegexSource.class,
                new DefaultCellEditor(EnumLabels.combo(ExtractRule.RegexSource.values())));
        observationsTable.setDefaultEditor(WatchObservation.Source.class,
                new DefaultCellEditor(EnumLabels.combo(WatchObservation.Source.values())));
        observationsTable.setDefaultEditor(WatchObservation.ValueType.class,
                new DefaultCellEditor(EnumLabels.combo(WatchObservation.ValueType.values())));
        expectationsTable.setDefaultEditor(WatchExpectation.Type.class,
                new DefaultCellEditor(EnumLabels.combo(WatchExpectation.Type.values())));
        expectationsTable.setDefaultEditor(WatchExpectation.AppliesTo.class,
                new DefaultCellEditor(EnumLabels.combo(WatchExpectation.AppliesTo.values())));
    }

    // ── Watches ─────────────────────────────────────────────────────────────

    private void reloadList() {
        watches = repository.load();
        if (current != null) {
            int index = indexOf(watches, current.id());
            if (index < 0 && isDirty()) {
                showCard(CONFIGURE);
                showMessage("\"" + current.name() + "\" was deleted elsewhere (project import, undo or clean-up). Your unsaved edits"
                        + " are still here: Save adds the watch again, Revert drops them.", true);
            } else if (index < 0) {
                showDefinition(watches.isEmpty() ? null : watches.getFirst());
            } else if (!watches.get(index).equals(current) && !isDirty()) {
                showDefinition(watches.get(index));
            }
        } else if (!watches.isEmpty()) {
            showDefinition(watches.getFirst());
        }
        if (nothingToShow()) showCard(EMPTY);
        else if (EMPTY.equals(shownCard)) showCard(BOARD);
        syncTabs();
        List<String> diagnostics = repository.loadDiagnostics();
        if (!diagnostics.isEmpty() && messages.getText().isBlank()) {
            showMessage(String.join("\n", diagnostics), true);
        }
    }

    /** Shows {@code watchId} in the editor and the console; false when the user kept unsaved edits of another watch. */
    boolean selectWatch(String watchId) {
        if (current != null && current.id().equals(watchId)) return true;
        if (indexOf(watches, watchId) < 0) return false;
        if (!confirmLeave()) {
            syncTabs();
            return false;
        }
        int index = indexOf(watches, watchId); // leaving may have reloaded the list
        if (index < 0) return false;
        showDefinition(watches.get(index));
        syncTabs();
        return true;
    }

    private void addWatch() {
        if (!confirmLeave()) return;
        WatchDefinition created = WatchDefinition.empty(UUID.randomUUID().toString(), "Watch " + (watches.size() + 1));
        repository.upsert(created);
        watches = repository.load();
        showDefinition(repository.find(created.id()).orElse(created));
        showCard(CONFIGURE);
        syncTabs();
        nameField.requestFocusInWindow();
    }

    private void renameWatch(WatchDefinition watch, String name) {
        if (name == null || name.isBlank()) return;
        repository.upsert(repository.find(watch.id()).orElse(watch).withName(name.strip()));
        if (current != null && current.id().equals(watch.id())) {
            nameField.setText(name.strip());
            current = current.withName(name.strip());
        }
    }

    private void duplicateWatch(WatchDefinition watch) {
        if (!confirmLeave()) return;
        WatchDefinition stored = repository.find(watch.id()).orElse(watch); // after a Save asked for just now
        WatchDefinition copy = WatchEditorModel.duplicate(stored, UUID.randomUUID().toString());
        List<WatchDefinition> next = new ArrayList<>(watches);
        next.add(indexOf(next, watch.id()) + 1, copy);
        repository.save(next);
        watches = repository.load();
        showDefinition(copy);
        syncTabs();
    }

    private void moveWatch(int from, int to) {
        List<WatchDefinition> next = new ArrayList<>(watches);
        next.add(to, next.remove(from));
        repository.save(next);
        reloadList();
    }

    private void deleteWatch(WatchDefinition watch) {
        boolean shown = current != null && current.id().equals(watch.id());
        repository.delete(watch.id());
        if (shown) current = null;
        watches = repository.load();
        if (nothingToShow()) showCard(EMPTY);
        if (shown) showDefinition(watches.isEmpty() ? null : watches.getFirst());
        syncTabs();
    }

    /** Clear all (already confirmed by the tab strip): deletes every watch. */
    void deleteAllWatches() {
        for (WatchDefinition watch : List.copyOf(watches)) repository.delete(watch.id());
        current = null;
        watches = repository.load();
        showDefinition(null);
        showCard(EMPTY);
        syncTabs();
    }

    // ── Editor ──────────────────────────────────────────────────────────────

    private void showDefinition(WatchDefinition watch) {
        // An open cell would otherwise be written into the next watch's row.
        for (JTable table : editorTables()) if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        current = watch;
        refreshRunViews();
        actorDraft = watch == null ? List.of() : watch.actors();
        console.setWatch(watch);
        boolean present = watch != null;
        setEditorEnabled(present);
        snapshotModel.setRowCount(0);
        refused = false;
        showMessage("", false);
        WatchEditorModel.EditorState state = WatchEditorModel.toState(
                present ? watch : WatchDefinition.empty("", ""));
        nameField.setText(present ? state.name() : "");
        enabledBox.setSelected(state.enabled());
        methodsField.setValues(WatchEditorModel.parseList(state.methods()));
        hostPatternField.setText(state.hostPattern());
        pathPatternField.setText(state.pathPattern());
        probeHostField.setText(state.probeHost());
        probePortField.setText(state.probePort());
        probeHttpsBox.setSelected(state.probeHttps());
        probeEditor.setText(state.probeRaw());
        inheritHeadersField.setValues(WatchEditorModel.parseList(state.inheritHeaders()));
        variablesModel.setRows(state.variables());
        observationsModel.setRows(state.observations());
        expectationsModel.setRows(state.expectations());
        WatchDisplayOptions display = state.display();
        headersBox.setSelected(display.headers());
        envelopeBox.setSelected(display.jsonEnvelope());
        textBlockBox.setSelected(display.textBlock());
        annotationsBox.setSelected(display.annotations());
        WatchTiming timing = state.timing();
        UnsavedChanges.show(probeTimeout, (int) timing.probeTimeoutMillis());
        UnsavedChanges.show(settleInterval, (int) timing.settleIntervalMillis());
        UnsavedChanges.show(stableCount, timing.settleStableCount());
        UnsavedChanges.show(settleMax, (int) timing.settleMaxMillis());
        UnsavedChanges.show(flowWait, (int) timing.flowWaitMillis());
        renderActors(); // after setEditorEnabled: unticked boxes stay disabled at the account limit
        refreshSaveState();
    }

    private List<JTable> editorTables() {
        return List.of(variablesTable, observationsTable, expectationsTable);
    }

    private List<JSpinner> spinners() {
        return List.of(probeTimeout, settleInterval, stableCount, settleMax, flowWait);
    }

    private static JFormattedTextField textField(JSpinner spinner) {
        return ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
    }

    /** A cell or a number is being typed and differs from the value it had. Only reads: the edit goes on. */
    private boolean typing() {
        for (JTable table : editorTables()) {
            if (!table.isEditing()) continue;
            int row = table.convertRowIndexToModel(table.getEditingRow());
            int column = table.convertColumnIndexToModel(table.getEditingColumn());
            if (!Objects.toString(AccessTables.liveValue(table, row, column), "")
                    .equals(Objects.toString(table.getModel().getValueAt(row, column), ""))) return true;
        }
        return spinners().stream().anyMatch(UnsavedChanges::typing);
    }

    /**
     * Widget values; {@code commit} first ends cell and spinner edits (false = read without disturbing the user).
     *
     * @throws IllegalArgumentException when {@code commit} meets typed text its cell or spinner refuses
     */
    private WatchEditorModel.EditorState readState(boolean commit) {
        if (commit) {
            for (JTable table : editorTables()) {
                if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
                    throw new IllegalArgumentException("\"" + table.getColumnName(table.getEditingColumn())
                            + "\": the cell being edited needs a whole number.");
                }
            }
            for (JSpinner spinner : spinners()) {
                dev.nquangit.corestra.ui.component.NumberField.commit(spinner, "Timing");
            }
        }
        return new WatchEditorModel.EditorState(nameField.getText(), enabledBox.isSelected(),
                WatchEditorModel.joinList(methodsField.getValues()),
                hostPatternField.getText(), pathPatternField.getText(), probeHostField.getText(), probePortField.getText(),
                probeHttpsBox.isSelected(), probeEditor.text(), WatchEditorModel.joinList(inheritHeadersField.getValues()),
                variablesModel.rows(), observationsModel.rows(), expectationsModel.rows(),
                new WatchDisplayOptions(headersBox.isSelected(), envelopeBox.isSelected(), textBlockBox.isSelected(),
                        annotationsBox.isSelected()),
                new WatchTiming(longValue(probeTimeout), longValue(settleInterval), (int) longValue(stableCount),
                        longValue(settleMax), longValue(flowWait)));
    }

    /** The editor's watch: widget values over {@code current}, accounts included. */
    private WatchDefinition build(boolean commit) {
        return WatchEditorModel.apply(current, readState(commit)).withActors(actorDraft);
    }

    /** Unsaved Configure edits: the drawer stashes instead of closing (and losing them). */
    @Override
    public boolean hasUnsavedChanges() {
        return isDirty();
    }

    /** Asks about unsaved edits before another watch, a new one or the closed drawer would drop them. */
    @Override
    public boolean confirmLeave() {
        if (!isDirty()) return true;
        int choice = ask.applyAsInt("\"" + current.name() + "\" has unsaved changes.", new String[]{"Save", "Discard", "Keep editing"});
        if (choice == 0) return saveChanges();
        if (choice == 1) revert();
        return choice == 1;
    }

    private void refreshSaveState() {
        if (!isDirty()) {
            if (refused) showMessage("", false); // the refused edit was taken back by hand
            refused = false;
            saveBar.saved("Saved");
        } else if (refused) saveBar.invalid("Not saved: see the message above");
        else saveBar.edited("Not saved: live requests still use the saved watch");
    }

    /** Ctrl+S in the drawer = the Save button; its message says what is wrong when nothing was stored. */
    @Override
    public boolean saveChanges() {
        save();
        if (!isDirty()) return true;
        if (BOARD.equals(shownCard)) showCard(CONFIGURE); // asked from the Board: the message is on Configure
        return false;
    }

    /** Told a note while the console polls ("polling 'x' every 5 s") and null when it stops. EDT. */
    public void setPollingListener(java.util.function.Consumer<String> listener) {
        console.setPollingListener(listener);
    }

    private boolean isDirty() {
        if (current == null) return false;
        try {
            return typing() || !build(false).equals(current);
        } catch (IllegalArgumentException exception) {
            return true;
        }
    }

    private void save() {
        if (current == null) return;
        refused = !store();
        refreshSaveState();
    }

    /** Validates and stores the edited watch; false = not stored, the message says why. */
    private boolean store() {
        WatchDefinition built;
        try {
            built = build(true);
        } catch (IllegalArgumentException exception) {
            showMessage(exception.getMessage(), true);
            return false;
        }
        WatchDefinitionValidator.Result result = WatchDefinitionValidator.validate(built, accounts == null ? null : this::accountName);
        if (!result.valid()) {
            showMessage("Not saved:\n" + String.join("\n", result.errors()), true);
            return false;
        }
        if (!mayReplaceStored(built)) return !isDirty(); // "Drop my edits" leaves nothing to save
        try {
            repository.upsert(built);
            current = built; // only once stored: a failed save stays unsaved
            console.setWatch(built); // same watch: keeps the console's history, refreshes its status (probe now set)
        } catch (RuntimeException exception) {
            showMessage("Save failed: " + exception.getMessage(), true);
            return false;
        }
        showMessage(result.warnings().isEmpty() ? "" : "Saved with warnings:\n" + String.join("\n", result.warnings()),
                !result.warnings().isEmpty());
        return true;
    }

    /**
     * Asks before {@code built} goes over a version stored elsewhere (project import, undo, clean-up) since the editor
     * loaded the watch; false when the user cancelled or took the stored version.
     */
    private boolean mayReplaceStored(WatchDefinition built) {
        WatchDefinition stored = repository.find(current.id()).orElse(null);
        if (stored != null && (stored.equals(current) || stored.equals(built))) return true;
        String since = " elsewhere (project import, undo or clean-up) since you opened it here. ";
        int choice = stored == null
                ? ask.applyAsInt("\"" + current.name() + "\" was deleted" + since + "Saving adds it again with your edits.",
                        new String[]{"Add it again", "Drop my edits", "Cancel"})
                : ask.applyAsInt("The saved watch \"" + current.name() + "\" was changed" + since + "Saving replaces it with yours.",
                        new String[]{"Save mine", "Use the saved one", "Cancel"});
        if (choice == 1) {
            revert();
            showMessage("Your edits were dropped.", false);
        } else if (choice != 0) showMessage("Not saved: your edits are still here.", true);
        return choice == 0;
    }

    /** The watch as edited (unsaved edits included), else as saved; null when none is selected. For the console. */
    private WatchDefinition draftDefinition() {
        if (current == null) return null;
        try {
            return build(false);
        } catch (IllegalArgumentException invalid) {
            return current;
        }
    }

    /** "Watch this JSON path": appends the observation to the editor (unsaved until Save). */
    private void addObservation(WatchObservation observation) {
        if (current == null) return;
        stopEditing(observationsTable);
        observationsModel.add(observation);
        int last = observationsModel.getRowCount() - 1;
        observationsTable.setRowSelectionInterval(last, last);
        showMessage("Added observation \"" + observation.name() + "\" (" + observation.selector() + "). Save to keep it.", false);
    }

    private void compareSelected() {
        int[] rows = resultsTable.getSelectedRows();
        List<WatchResultHistory.Entry> entries = history.entries();
        if (rows.length != 2 || rows[1] >= entries.size()) {
            Toast.warn(this, "Select exactly two rows (Ctrl+click) to compare.");
            return;
        }
        WatchResultHistory.Entry a = entries.get(rows[0]), b = entries.get(rows[1]);
        if (!Objects.equals(a.result().watchId(), b.result().watchId())) {
            Toast.warn(this, "Select two rows of the same watch.");
            return;
        }
        if (indexOf(watches, a.result().watchId()) < 0) {
            Toast.warn(this, "That watch no longer exists.");
            return;
        }
        if (!openOnBoard(a.result().watchId())) return; // discard refused
        console.compare(a, b);
    }

    private void updateHistoryTitle() {
        int index = sections.indexOfComponent(historyPanel); // by component: the title itself changes
        if (index >= 0) sections.setTitleAt(index, history.size() == 0 ? "History" : "History " + history.size());
    }

    private int indexOfSeq(long seq) {
        List<WatchResultHistory.Entry> entries = history.entries();
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).seq() == seq) return i;
        return -1;
    }

    /**
     * Wires the console's context sources: the remembered live requests and the Manual Testing watch hook
     * (its "Run on manual sends" / "Probe as" controls live in the console). EDT.
     */
    public void setContextSources(WatchProbeContexts contexts, ManualWatchHook hook, Function<String, String> laneLabel) {
        console.setContextSources(contexts, hook, laneLabel);
    }

    /** Shows the Console of the current watch, opened under its Board row. */
    public void showConsole() {
        if (current != null) openOnBoard(current.id());
    }

    /** Board card, the watch's row expanded, Console tab; false when the user kept unsaved edits of another watch. */
    private boolean openOnBoard(String watchId) {
        if (!selectWatch(watchId)) return false;
        showCard(BOARD);
        if (!watchId.equals(board.expanded())) board.toggle(watchId);
        sections.setSelectedIndex(0);
        return true;
    }

    private void revert() {
        if (current == null) return;
        showDefinition(repository.find(current.id()).orElse(null));
        if (current == null) reloadList(); // deleted elsewhere: the first watch, or the empty card
    }

    private void testProbe() {
        if (current == null || probeTester == null) return;
        WatchDefinition draft;
        try {
            draft = build(true);
        } catch (IllegalArgumentException exception) {
            showMessage(exception.getMessage(), true);
            return;
        }
        if (!draft.probe().configured()) {
            showMessage("Enter a probe request first.", true);
            return;
        }
        if (probeWorker != null && !probeWorker.isDone()) return;
        testProbeButton.setEnabled(false);
        snapshotModel.setRowCount(0);
        showMessage("Sending probe…", false);
        probeWorker = new SwingWorker<>() {
            @Override
            protected WatchProbeContexts.ProbeTest doInBackground() {
                return probeTester.apply(draft);
            }

            @Override
            protected void done() {
                testProbeButton.setEnabled(true);
                if (isCancelled()) return;
                try {
                    WatchProbeContexts.ProbeTest test = get();
                    WatchSnapshot snapshot = test.snapshot();
                    snapshotModel.setRowCount(0);
                    WatchResultHistory.snapshotRows(snapshot).forEach(snapshotModel::addRow);
                    showMessage("Probe returned HTTP " + snapshot.probeStatusCode() + ": " + snapshot.values().size()
                            + " value(s), " + snapshot.errors().size() + " error(s).\n" + test.note(),
                            !snapshot.errors().isEmpty());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    showMessage("Probe test failed: " + cause.getMessage(), true);
                }
            }
        };
        probeWorker.execute();
    }

    private void showMessage(String text, boolean problem) {
        messages.setText(text);
        messages.setVisible(!text.isBlank());
        messages.setForeground((problem ? UiPalette.Tone.BAD : UiPalette.Tone.OK).foreground());
    }

    private void setEditorEnabled(boolean enabled) {
        setTreeEnabled(editorTabs, enabled);
        testProbeButton.setEnabled(enabled && probeTester != null);
    }

    private static void setTreeEnabled(Component component, boolean enabled) {
        component.setEnabled(enabled);
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) setTreeEnabled(child, enabled);
        }
    }

    // ── Results ─────────────────────────────────────────────────────────────

    /** Run and Transfers follow the watch shown and the History selection (a run of another watch is ignored). */
    private void refreshRunViews() {
        int picked = pickedSeq < 0 ? -1 : indexOfSeq(pickedSeq);
        runViews.show(current, current == null ? List.of() : history.forWatch(current.id()),
                picked < 0 ? null : history.entries().get(picked));
    }

    WatchConsole console() {
        return console;
    }

    WatchRunViews runViews() {
        return runViews;
    }

    private WatchResultHistory.Entry selectedResult() {
        int row = resultsTable.getSelectedRow();
        List<WatchResultHistory.Entry> entries = history.entries();
        return row >= 0 && row < entries.size() ? entries.get(row) : null;
    }

    private void showResultDetail() {
        detailModel.setRowCount(0);
        WatchResultHistory.Entry entry = selectedResult();
        if (entry == null) {
            notesArea.setText("");
            return;
        }
        WatchResultHistory.detailRows(entry.result()).forEach(detailModel::addRow);
        notesArea.setText(WatchResultHistory.notesText(entry.result()));
        notesArea.setCaretPosition(0);
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static int indexOf(List<WatchDefinition> watches, String id) {
        if (id == null) return -1;
        for (int i = 0; i < watches.size(); i++) {
            if (watches.get(i).id().equals(id)) return i;
        }
        return -1;
    }

    private static <T> void move(JTable table, RecordTableModel<T> model, int delta) {
        stopEditing(table);
        int row = table.getSelectedRow();
        int target = row + delta;
        if (row < 0 || target < 0 || target >= model.getRowCount()) return;
        model.swap(row, target);
        table.setRowSelectionInterval(target, target);
    }

    private static void stopEditing(JTable table) {
        if (table.isEditing() && table.getCellEditor() != null) table.getCellEditor().stopCellEditing();
    }

    private static long longValue(JSpinner spinner) {
        return ((Number) spinner.getValue()).longValue();
    }

    private static JSpinner spinner(int value, int min, int max, int step) {
        JSpinner spinner = dev.nquangit.corestra.ui.component.NumberField.keepsTyped(new JSpinner(new SpinnerNumberModel(value, min, max, step)));
        spinner.setPreferredSize(new Dimension(110, spinner.getPreferredSize().height));
        return spinner;
    }

    private static JButton button(JButton button, Runnable action) {
        button.addActionListener(event -> action.run());
        return button;
    }

    private static int formRow(JPanel form, int row, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.insets = new Insets(3, 6, 3, 6);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = field instanceof JTextField || field instanceof JPanel ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        form.add(field, c);
        return row + 1;
    }

    private static int helpRow(JPanel form, int row, String text) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.gridx = 1;
        c.insets = new Insets(0, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(help(text), c);
        return row + 1;
    }

    /** One muted line of inline help (wraps). */
    private static JComponent help(String text) {
        return new WrappedText(text, 520) {
            @Override public Color getForeground() { return UiPalette.muted(); }
        };
    }

    private static JComponent wrapNorth(JComponent component) {
        JPanel panel = new WidthTrackingPanel(new BorderLayout()); // rows wrap instead of scrolling sideways
        panel.add(component, BorderLayout.NORTH);
        return new JScrollPane(panel);
    }

    private static DefaultTableModel readOnlyModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    // ── Models ──────────────────────────────────────────────────────────────

    private final class ResultsModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return history.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public String getColumnName(int column) {
            return List.of("Time", "Source", "Watch", "Status", "Summary").get(column);
        }

        @Override
        public Object getValueAt(int row, int column) {
            WatchResultHistory.Entry entry = history.entries().get(row);
            return switch (column) {
                case 0 -> WatchResultHistory.time(entry.receivedAtMillis());
                case 1 -> entry.source();
                case 2 -> entry.result().watchName();
                case 3 -> entry.result().status();
                default -> WatchResultHistory.summary(entry.result());
            };
        }
    }

    /**
     * Editable table over immutable rows; edits go through {@link WatchEditorModel.Column#setter()}.
     *
     * @param <T> row type
     */
    static final class RecordTableModel<T> extends AbstractTableModel {
        private final List<WatchEditorModel.Column<T>> columns;
        private final List<T> rows = new ArrayList<>();

        RecordTableModel(List<WatchEditorModel.Column<T>> columns) {
            this.columns = List.copyOf(columns);
        }

        List<T> rows() {
            return List.copyOf(rows);
        }

        void setRows(List<T> values) {
            rows.clear();
            rows.addAll(values);
            fireTableDataChanged();
        }

        void add(T row) {
            rows.add(row);
            fireTableRowsInserted(rows.size() - 1, rows.size() - 1);
        }

        void remove(int index) {
            rows.remove(index);
            fireTableRowsDeleted(index, index);
        }

        void swap(int a, int b) {
            T first = rows.get(a);
            rows.set(a, rows.get(b));
            rows.set(b, first);
            fireTableRowsUpdated(Math.min(a, b), Math.max(a, b));
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.size();
        }

        @Override
        public String getColumnName(int column) {
            return columns.get(column).name();
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return columns.get(column).type();
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return applies(row, column);
        }

        boolean applies(int row, int column) {
            return columns.get(column).applies().test(rows.get(row));
        }

        @Override
        public Object getValueAt(int row, int column) {
            return columns.get(column).getter().apply(rows.get(row));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            rows.set(row, columns.get(column).setter().apply(rows.get(row), value));
            fireTableRowsUpdated(row, row);
        }
    }

    private interface ProbeEditor {
        String text();

        void setText(String text);

        Component component();
    }

    private static final class TextProbeEditor implements ProbeEditor {
        private final JTextArea area = new JTextArea(12, 50);
        private final JScrollPane scroll = new JScrollPane(area);

        @Override
        public String text() {
            return area.getText();
        }

        @Override
        public void setText(String text) {
            area.setText(text);
        }

        @Override
        public Component component() {
            return scroll;
        }
    }

    private static final class BurpProbeEditor implements ProbeEditor {
        private final HttpRequestEditor editor;
        private String blankText = "";

        BurpProbeEditor(HttpRequestEditor editor) {
            this.editor = editor;
        }

        @Override
        public String text() {
            HttpRequest request = editor.getRequest();
            String text = request == null ? "" : request.toString();
            return text.equals(blankText) ? "" : text;
        }

        @Override
        public void setText(String text) {
            editor.setRequest(HttpRequest.httpRequest(text == null ? "" : dev.nquangit.corestra.http.WireText.keepBytes(text)));
            if (text == null || text.isEmpty()) {
                HttpRequest request = editor.getRequest();
                blankText = request == null ? "" : request.toString();
            }
        }

        @Override
        public Component component() {
            return editor.uiComponent();
        }
    }
}
