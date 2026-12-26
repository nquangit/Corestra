package dev.nquangit.corestra.ui.shadow;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.shadow.ShadowConfig;
import dev.nquangit.corestra.shadow.ShadowEngine;
import dev.nquangit.corestra.shadow.ShadowStore;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.WrapLayout;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Shadow rail view: one row per replayed live request with each actor's status, length and how it compares with the
 * original (no verdict: the tester reads the markers), filters, the original and an actor's exchange side by side, and
 * the settings (explicit Save, {@link UnsavedChanges}).
 */
public final class ShadowPanel extends JPanel implements UnsavedChanges, AutoCloseable {
    /** Where a row's requests go. */
    public interface Destinations {
        /** Opens {@code request} (bytes as stored) to {@code row}'s service in a Repeater tab named {@code tabName}. */
        void repeater(ShadowStore.Row row, byte[] request, String tabName);

        /** Lets the user pick a Manual Testing flow for the row's original exchange. */
        void manualTesting(ShadowStore.Row row, Component anchor);
    }

    private static final String RESULTS = "results";
    private static final String SETTINGS = "settings";
    private static final int FIXED_COLUMNS = 4;
    static final String FILTER_ALL = "all";
    static final String FILTER_SAME = "same";
    static final String FILTER_DIFFERENT = "different";

    private final ShadowStore store;
    private final ShadowEngine engine;
    private final Supplier<ShadowConfig> load;
    private final Consumer<ShadowConfig> save;
    private final Supplier<List<ShadowSettingsForm.Actor>> actors;
    private final Destinations destinations;
    private final ShadowSettingsForm settings;
    private final SwitchBox enabled = new SwitchBox("Shadow replay");
    private final JButton pause = StyledButton.neutral("Pause");
    private final JLabel stats = new JLabel();
    private final SegmentedControl<String> mode = new SegmentedControl<>();
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final FilterField hostFilter = new FilterField("Filter hosts", this, text -> refresh());
    private final JComboBox<String> actorFilter = new JComboBox<>();
    private final SegmentedControl<String> resultFilter = new SegmentedControl<String>()
            .addSegment(FILTER_ALL, "All", "All replay results")
            .addSegment(FILTER_SAME, "Same as original", "The chosen actor, or any actor, matched the original")
            .addSegment(FILTER_DIFFERENT, "Different", "The chosen actor, or any actor, differed or was not sent");
    private final Model model = new Model();
    private final JLabel hidden = new JLabel();
    private final JButton showAll = StyledButton.ghost("Show all");
    private final JTable table = EmptyHint.table(model, this::emptyHint);
    private final MessageView originalRequest;
    private final MessageView originalResponse;
    private final MessageView actorRequest;
    private final MessageView actorResponse;
    private final JComboBox<String> detailActor = new JComboBox<>();
    private final JLabel detailNote = new JLabel(" ");
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final Timer statsTimer = new Timer(1_000, e -> refreshStats());
    private List<String> columnActors = List.of();
    private long seenId;
    private boolean fillingFilter;
    private ShadowStore.Row detailRow;
    private IntConsumer unseenListener = count -> { };

    public ShadowPanel(ShadowStore store, ShadowEngine engine, Supplier<ShadowConfig> load, Consumer<ShadowConfig> save,
                       Supplier<List<ShadowSettingsForm.Actor>> actors, MontoyaApi api, Destinations destinations) {
        super(new BorderLayout());
        this.store = Objects.requireNonNull(store);
        this.engine = Objects.requireNonNull(engine);
        this.load = Objects.requireNonNull(load);
        this.save = Objects.requireNonNull(save);
        this.actors = Objects.requireNonNull(actors);
        this.destinations = Objects.requireNonNull(destinations);
        settings = new ShadowSettingsForm(load, this::saveSettings, actors);
        originalRequest = MessageView.request(api);
        originalResponse = MessageView.response(api);
        actorRequest = MessageView.request(api);
        actorResponse = MessageView.response(api);

        enabled.setSelected(load.get().enabled());
        enabled.setToolTipText("Replay matching live requests as the chosen actors (off by default)");
        enabled.addActionListener(e -> toggle(enabled.isSelected()));
        pause.addActionListener(e -> {
            if (engine.stats().paused()) engine.resume(); else engine.pause();
            refreshStats();
        });
        stats.setForeground(UiPalette.muted());
        mode.addSegment(RESULTS, "Results", "Replayed requests").addSegment(SETTINGS, "Settings", "Actors, scope, throttle");
        mode.setSelected(RESULTS);
        mode.addChangeListener(this::showMode);
        JPanel header = new JPanel(new BorderLayout(8, 0));
        JPanel left = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 4));
        left.add(enabled);
        left.add(pause);
        left.add(stats);
        header.add(left, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        right.add(mode);
        header.add(right, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        body.add(results(), RESULTS);
        body.add(settings, SETTINGS);
        add(body, BorderLayout.CENTER);

        store.addListener(this::queueRefresh);
        addHierarchyListener(e -> {
            if (isShowing()) {
                markSeen();
                statsTimer.start();
            } else {
                statsTimer.stop();
            }
        });
        refresh();
        refreshStats();
    }

    /** Called with the number of rows added since the view was last on screen. */
    public void setUnseenListener(IntConsumer listener) {
        unseenListener = Objects.requireNonNull(listener);
        listener.accept(unseen());
    }

    private JComponent results() {
        hostFilter.setToolTipText("Show rows whose host contains this text");
        actorFilter.addActionListener(e -> { if (!fillingFilter) refresh(); });
        resultFilter.addChangeListener(value -> refresh());
        JPanel filters = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        filters.add(hostFilter);
        filters.add(new JLabel("Actor"));
        filters.add(actorFilter);
        filters.add(resultFilter);
        hidden.setName("shadowHidden");
        filters.add(hidden);
        filters.add(showAll);
        showAll.addActionListener(e -> {
            hostFilter.setText("");
            if (actorFilter.getItemCount() > 0) actorFilter.setSelectedIndex(0);
            resultFilter.setSelected(FILTER_ALL);
            refresh();
        });

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.setDefaultRenderer(Object.class, new MarkerRenderer());
        table.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) showDetail(); });
        table.getTableHeader().setToolTipText("= same as original · ≈ same status class, other body · ≠ other status class · ! not sent");
        RowActions.on(table)
                .item("Send to Repeater…", this::sendToRepeater)
                .item("Send to Manual Testing…", () -> {
                    ShadowStore.Row row = selected();
                    if (row != null) destinations.manualTesting(row, table);
                })
                .remove("Remove", () -> {
                    ShadowStore.Row row = selected();
                    if (row != null && MessageDialogs.confirm(this, "Remove the replays of " + row.method() + " " + row.url()
                            + "? Their requests and responses are only kept in memory: they cannot be brought back.",
                            "Remove replays", "Remove", "Keep")) store.remove(row.id());
                })
                .clearAll("rows", () -> store.rows().size(), store::clear)
                .install();

        JPanel top = new JPanel(new BorderLayout());
        top.add(filters, BorderLayout.NORTH);
        top.add(new JScrollPane(table), BorderLayout.CENTER);

        detailActor.addActionListener(e -> showActorDetail());
        JPanel actorSide = new JPanel(new BorderLayout());
        JPanel actorBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        actorBar.add(new JLabel("As"));
        actorBar.add(detailActor);
        actorBar.add(detailNote);
        actorSide.add(actorBar, BorderLayout.NORTH);
        actorSide.add(tabs(actorRequest, actorResponse), BorderLayout.CENTER);
        JPanel originalSide = new JPanel(new BorderLayout());
        JPanel originalBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        originalBar.add(new JLabel("Original"));
        Dimension originalBarSize = originalBar.getPreferredSize();
        originalBar.setPreferredSize(new Dimension(originalBarSize.width, actorBar.getPreferredSize().height));
        originalSide.add(originalBar, BorderLayout.NORTH);
        originalSide.add(tabs(originalRequest, originalResponse), BorderLayout.CENTER);
        JSplitPane sideBySide = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, originalSide, actorSide);
        sideBySide.setResizeWeight(0.5);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, sideBySide);
        split.setResizeWeight(0.45);
        return split;
    }

    private static JTabbedPane tabs(MessageView request, MessageView response) {
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Request", request.component());
        tabs.addTab("Response", response.component());
        return tabs;
    }

    private void showMode(String value) {
        if (SETTINGS.equals(value)) {
            if (!settings.dirty()) settings.reload();
        }
        cards.show(body, value);
    }

    private void toggle(boolean on) {
        ShadowConfig current = load.get();
        if (on && current.actors().isEmpty()) {
            enabled.setSelected(false);
            mode.setSelected(SETTINGS);
            settings.showError("Shadow replay is still off: switch at least one actor on first.");
            return;
        }
        save.accept(current.withEnabled(on));
        CorestraLog.info(CorestraLog.Area.SHADOW, "Settings", "Shadow replay " + (on ? "on" : "off"), CorestraLog.details(
                "Actors", current.actors().size(), "Methods", String.join(", ", current.methods())));
        refreshStats();
    }

    private void saveSettings(ShadowConfig config) {
        save.accept(config);
        refresh();
    }

    private void queueRefresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(() -> {
                refreshQueued.set(false);
                refresh();
            });
        }
    }

    /** Rebuilds columns (actors of the settings), rows (filters) and the actor filter; keeps the selected row. */
    void refresh() {
        ShadowConfig config = load.get();
        Map<String, String> names = new LinkedHashMap<>();
        actors.get().forEach(actor -> names.put(actor.id(), actor.name()));
        if (!config.actors().equals(columnActors)) {
            columnActors = config.actors();
            Object picked = actorFilter.getSelectedItem();
            fillingFilter = true;
            actorFilter.removeAllItems();
            actorFilter.addItem("All actors");
            for (String id : columnActors) actorFilter.addItem(names.getOrDefault(id, "(deleted profile)"));
            actorFilter.setSelectedItem(picked == null ? "All actors" : picked);
            fillingFilter = false;
            model.columnNames(columnActors.stream().map(id -> names.getOrDefault(id, "(deleted profile)")).toList());
        }
        ShadowStore.Row keep = selected();
        String host = hostFilter.filter();
        int actorIndex = actorFilter.getSelectedIndex() - 1;
        String actor = actorIndex >= 0 && actorIndex < columnActors.size() ? columnActors.get(actorIndex) : null;
        List<ShadowStore.Row> shown = new ArrayList<>();
        for (ShadowStore.Row row : store.rows().reversed()) { // newest first
            if (!host.isEmpty() && !row.host().toLowerCase(Locale.ROOT).contains(host)) continue;
            if (actor != null && !row.results().containsKey(actor)) continue;
            if (!FILTER_ALL.equals(resultFilter.getSelected()) && row.results().values().stream().noneMatch(result ->
                    (actor == null || result.actorId().equals(actor)) && matchesFilter(result.marker()))) continue;
            shown.add(row);
        }
        model.rows(shown);
        int out = store.rows().size() - shown.size();
        hidden.setText(out == 0 ? "" : out + (out == 1 ? " row" : " rows") + " hidden by the filter");
        showAll.setVisible(out > 0);
        if (keep != null) {
            for (int i = 0; i < shown.size(); i++) {
                if (shown.get(i).id() == keep.id()) {
                    table.getSelectionModel().setSelectionInterval(i, i);
                    break;
                }
            }
        }
        if (isShowing()) markSeen();
        unseenListener.accept(unseen());
        showDetail();
    }

    private String emptyHint() {
        return store != null && !store.rows().isEmpty() ? "No row matches the filter."
                : "No replays yet. Turn Shadow replay on, switch actors on in Settings, then browse the target through Burp's Proxy.";
    }

    private boolean matchesFilter(ShadowStore.Marker marker) {
        return FILTER_SAME.equals(resultFilter.getSelected()) ? marker == ShadowStore.Marker.SAME
                : marker != ShadowStore.Marker.SAME && marker != ShadowStore.Marker.PENDING;
    }

    private void refreshStats() {
        ShadowEngine.Stats s = engine.stats();
        pause.setText(s.paused() ? "Resume" : "Pause");
        stats.setText((load.get().enabled() ? "" : "Off · ") + "Queued " + s.queued() + " · running " + s.running()
                + " · replayed " + s.replayed() + " · dropped " + s.dropped() + " · " + store.rows().size() + " rows");
        enabled.setSelected(load.get().enabled());
    }

    private void markSeen() {
        List<ShadowStore.Row> rows = store.rows();
        if (!rows.isEmpty()) seenId = Math.max(seenId, rows.getLast().id());
    }

    private int unseen() {
        int count = 0;
        for (ShadowStore.Row row : store.rows()) if (row.id() > seenId) count++;
        return count;
    }

    private ShadowStore.Row selected() {
        int index = table.getSelectedRow();
        return index < 0 || index >= model.rows.size() ? null : store.row(model.rows.get(index).id());
    }

    private void showDetail() {
        ShadowStore.Row row = selected();
        if (row == detailRow) return; // rows are immutable: same instance = nothing new to show
        detailRow = row;
        originalRequest.show(row == null ? null : row.original().request(), true);
        originalResponse.show(row == null ? null : row.original().response(), false);
        Object picked = detailActor.getSelectedItem();
        detailActor.removeAllItems();
        if (row != null) for (ShadowStore.Result result : row.results().values()) detailActor.addItem(result.actorName());
        if (picked != null) detailActor.setSelectedItem(picked);
        showActorDetail();
    }

    private void showActorDetail() {
        ShadowStore.Row row = selected();
        ShadowStore.Result result = null;
        if (row != null && detailActor.getSelectedIndex() >= 0) {
            result = new ArrayList<>(row.results().values()).get(detailActor.getSelectedIndex());
        }
        ShadowStore.Message message = result == null ? null : result.message();
        actorRequest.show(message == null ? null : message.request(), true);
        actorResponse.show(message == null ? null : message.response(), false);
        detailNote.setText(result == null ? " " : result.error() != null ? result.marker() + ": " + result.error()
                : result.marker() + (message != null && message.cut() ? " · body cut at 256 KB" : ""));
    }

    private void sendToRepeater() {
        ShadowStore.Row row = selected();
        if (row == null) return;
        List<ChooserPopup.Option> options = new ArrayList<>();
        options.add(new ChooserPopup.Option("Original", row.method() + " as captured", false, false,
                () -> destinations.repeater(row, row.original().request(), "Shadow · original")));
        for (ShadowStore.Result result : row.results().values()) {
            if (result.message() == null) continue;
            options.add(new ChooserPopup.Option("As " + result.actorName(), result.marker().toString(), false, false,
                    () -> destinations.repeater(row, result.message().request(), "Shadow · " + result.actorName())));
        }
        if (!ChooserPopup.show(table, "Send to Repeater", ChooserPopup.clip(row.url(), 80), options)) {
            options.getFirst().onPick().run();
        }
    }

    @Override
    public boolean hasUnsavedChanges() {
        return settings.dirty();
    }

    @Override
    public boolean saveChanges() {
        if (settings.saveChanges()) return true;
        mode.setSelected(SETTINGS); // asked from Results: the message is on Settings
        return false;
    }

    @Override
    public boolean confirmLeave() {
        if (!settings.dirty()) return true;
        String[] options = {"Save", "Discard", "Keep editing"};
        int choice = MessageDialogs.showOptionDialog(this, "The Shadow settings have unsaved changes.", "Shadow",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[2]);
        if (choice == 0) return saveChanges();
        if (choice == 1) settings.reload();
        return choice == 1;
    }

    @Override
    public void close() {
        statsTimer.stop();
    }

    /** Row text of the table, for tests. */
    String cell(int row, int column) {
        return String.valueOf(model.getValueAt(row, column));
    }

    int rowCount() {
        return model.getRowCount();
    }

    private final class Model extends AbstractTableModel {
        private List<ShadowStore.Row> rows = List.of();
        private List<String> actorColumns = List.of();

        void rows(List<ShadowStore.Row> next) {
            rows = List.copyOf(next);
            fireTableDataChanged();
        }

        void columnNames(List<String> names) {
            actorColumns = List.copyOf(names);
            fireTableStructureChanged();
            if (table.getColumnModel().getColumnCount() >= FIXED_COLUMNS) {
                FontMetrics font = table.getFontMetrics(table.getFont());
                int[] wanted = {font.stringWidth("0000"), font.stringWidth("OPTIONS"), 170, font.stringWidth("403 · 00000")};
                for (int column = 0; column < table.getColumnModel().getColumnCount(); column++) { // never cut what is compared
                    TableColumn shown = table.getColumnModel().getColumn(column);
                    int width = (column < FIXED_COLUMNS ? wanted[column] : font.stringWidth("≠ 403 · 00000") + 18) + 12;
                    shown.setMinWidth(width);
                    shown.setPreferredWidth(width);
                }
            }
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return FIXED_COLUMNS + actorColumns.size(); }

        @Override
        public String getColumnName(int column) {
            return column < FIXED_COLUMNS ? new String[] {"#", "Method", "URL", "Original"}[column]
                    : actorColumns.get(column - FIXED_COLUMNS);
        }

        @Override
        public Object getValueAt(int rowIndex, int column) {
            ShadowStore.Row row = rows.get(rowIndex);
            return switch (column) {
                case 0 -> row.id();
                case 1 -> row.method();
                case 2 -> row.url();
                case 3 -> row.original().status() + " · " + row.original().length();
                default -> {
                    String actor = column - FIXED_COLUMNS < columnActors.size() ? columnActors.get(column - FIXED_COLUMNS) : null;
                    ShadowStore.Result result = actor == null ? null : row.results().get(actor);
                    yield result == null ? "" : result;
                }
            };
        }
    }

    /** Actor cells: marker symbol, status and length, coloured by marker (no verdict). */
    private static final class MarkerRenderer implements TableCellRenderer {
        private final DefaultTableCellRenderer normal = new DefaultTableCellRenderer();
        private final StatusPill pill = new StatusPill("", UiPalette.Tone.MUTED);

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            if (!(value instanceof ShadowStore.Result result)) {
                return normal.getTableCellRendererComponent(table, value, selected, focus, row, column);
            }
            pill.setFont(table.getFont());
            pill.setOpaque(true);
            pill.setBackground(selected ? table.getSelectionBackground() : table.getBackground());
            pill.setText(text(result));
            pill.setTone(tone(result.marker()));
            pill.setToolTipText(dev.nquangit.corestra.ui.component.Tooltips.text(result.actorName() + ": "
                    + result.marker() + (result.error() == null ? "" : " (" + result.error() + ")")));
            return pill;
        }

        /** Marker symbol, then the actor's status and length (what the user compares); the tooltip names the marker. */
        private static String text(ShadowStore.Result result) {
            ShadowStore.Message message = result.message();
            return switch (result.marker()) {
                case PENDING -> "… Pending";
                case FAILED -> "! Not sent";
                default -> result.marker().symbol() + " " + message.status() + " · " + message.length();
            };
        }

        private static UiPalette.Tone tone(ShadowStore.Marker marker) {
            return switch (marker) {
                case SAME -> UiPalette.Tone.WARN;
                case SAME_STATUS -> UiPalette.Tone.INFO;
                case FAILED -> UiPalette.Tone.BAD;
                case DIFFERENT, PENDING -> UiPalette.Tone.MUTED;
            };
        }
    }

    /** A read-only message in Burp's editor, or a text area without Burp (tests). */
    private interface MessageView {
        Component component();

        void show(byte[] raw, boolean request);

        static MessageView request(MontoyaApi api) {
            if (api == null) return text();
            HttpRequestEditor editor = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
            return new MessageView() {
                @Override public Component component() { return editor.uiComponent(); }

                @Override public void show(byte[] raw, boolean request) {
                    editor.setRequest(HttpRequest.httpRequest(ByteArray.byteArray(raw == null ? new byte[0] : raw)));
                }
            };
        }

        static MessageView response(MontoyaApi api) {
            if (api == null) return text();
            HttpResponseEditor editor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
            return new MessageView() {
                @Override public Component component() { return editor.uiComponent(); }

                @Override public void show(byte[] raw, boolean request) {
                    editor.setResponse(HttpResponse.httpResponse(ByteArray.byteArray(raw == null ? new byte[0] : raw)));
                }
            };
        }

        private static MessageView text() {
            JTextArea area = new JTextArea();
            area.setEditable(false);
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
            JScrollPane scroll = new JScrollPane(area);
            return new MessageView() {
                @Override public Component component() { return scroll; }

                @Override public void show(byte[] raw, boolean request) {
                    area.setText(raw == null ? "" : new String(raw, StandardCharsets.ISO_8859_1));
                    area.setCaretPosition(0);
                }
            };
        }
    }
}
