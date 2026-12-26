package dev.nquangit.corestra.ui.session;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.integration.SessionDecisions;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * "Why this session" page of the Sessions view: the last live requests Session Handler looked at, which session each
 * got and why, the rules that ran or did not, re-login/resend and fail-closed stops; the selected row's request and
 * response in Burp editors. Reads {@link SessionDecisions}; nothing is stored.
 */
public final class SessionDecisionsPanel extends JPanel implements AutoCloseable {
    static final String ALL = "All sessions";
    static final String NONE = "No session";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final SessionDecisions decisions;
    private final JComboBox<String> filter = new JComboBox<>(new String[]{ALL});
    private final Model model = new Model();
    private final JTable table = EmptyHint.table(model, this::emptyHint);
    private final WrappedText details = new WrappedText("", 520);
    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;
    private final Timer refreshSoon = new Timer(300, event -> refreshIfShowing());
    private final Runnable removeListener;

    /** {@code api} null (tests) = no Burp editors, the Why tab only. */
    public SessionDecisionsPanel(SessionDecisions decisions, MontoyaApi api) {
        super(new BorderLayout());
        this.decisions = Objects.requireNonNull(decisions, "decisions");
        requestEditor = api == null ? null : api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        responseEditor = api == null ? null : api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        refreshSoon.setRepeats(false);

        JButton clear = StyledButton.ghost("Clear");
        clear.setToolTipText("Forget the listed requests");
        clear.addActionListener(event -> decisions.clear());
        filter.addActionListener(event -> refresh());
        JLabel note = new JLabel("Last " + SessionDecisions.CAPACITY + " live requests · not saved");
        note.setForeground(UiPalette.muted());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        bar.add(new JLabel("Show"));
        bar.add(filter);
        bar.add(clear);
        bar.add(note);
        add(bar, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.getTableHeader().setToolTipText("Newest first. Select a row for the reason, the rules and the messages.");
        java.awt.FontMetrics font = table.getFontMetrics(table.getFont());
        int[] least = {font.stringWidth("00:00:00") + 14, font.stringWidth("Extensions") + 14, 150, 80, 110, 110};
        int[] widths = {least[0], least[1], 220, 120, 220, 220};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setMinWidth(least[i]);
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showSelected();
        });
        JTabbedPane bottom = new JTabbedPane();
        details.setEditable(false);
        bottom.addTab("Why", new JScrollPane(details));
        if (requestEditor != null) bottom.addTab("Request", requestEditor.uiComponent());
        if (responseEditor != null) bottom.addTab("Response", responseEditor.uiComponent());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), bottom);
        split.setResizeWeight(0.5);
        split.setBorder(BorderFactory.createEmptyBorder());
        add(split, BorderLayout.CENTER);

        // start(), not restart(): steady traffic must not put the refresh off.
        removeListener = decisions.addListener(() -> SwingUtilities.invokeLater(refreshSoon::start));
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) refresh();
        });
        refresh();
    }

    private String emptyHint() {
        return decisions.snapshot().isEmpty() ? "No live request yet. Send one from Proxy or Repeater: this page then says which session it got and why."
                : "No request with this session. Pick \"" + ALL + "\" above to see the others.";
    }

    private void refreshIfShowing() {
        if (isShowing()) refresh();
    }

    /** Rebuilds the rows from the log, keeping the filter and the selected request. */
    void refresh() {
        List<SessionDecisions.Decision> all = decisions.snapshot();
        Set<String> names = new LinkedHashSet<>();
        names.add(ALL);
        all.stream().map(SessionDecisions.Decision::profile).filter(Objects::nonNull).sorted().forEach(names::add);
        names.add(NONE);
        String chosen = (String) filter.getSelectedItem();
        if (!names.equals(items())) {
            ActionListenerGuard.quietly(filter, () -> {
                filter.removeAllItems();
                names.forEach(filter::addItem);
                filter.setSelectedItem(chosen != null && names.contains(chosen) ? chosen : ALL);
            });
        }
        String shown = (String) filter.getSelectedItem();
        long selectedSeq = selected() == null ? -1 : selected().seq();
        model.set(all.stream().filter(d -> ALL.equals(shown) || (NONE.equals(shown) ? d.profile() == null
                : shown != null && shown.equals(d.profile()))).toList());
        for (int row = 0; row < model.rows.size(); row++) {
            if (model.rows.get(row).seq() == selectedSeq) {
                table.getSelectionModel().setSelectionInterval(row, row);
                return;
            }
        }
        showSelected();
    }

    private Set<String> items() {
        Set<String> items = new LinkedHashSet<>();
        for (int i = 0; i < filter.getItemCount(); i++) items.add(filter.getItemAt(i));
        return items;
    }

    private SessionDecisions.Decision selected() {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.rows.size() ? null : model.rows.get(row);
    }

    private void showSelected() {
        SessionDecisions.Decision decision = selected();
        details.setText(decision == null ? "Select a request." : describe(decision));
        details.setCaretPosition(0);
        if (requestEditor != null) {
            requestEditor.setRequest(decision == null || decision.sent() == null ? HttpRequest.httpRequest("")
                    : HttpRequest.httpRequest(ByteArray.byteArray(decision.sent())));
        }
        if (responseEditor != null) {
            responseEditor.setResponse(decision == null || decision.response() == null
                    ? HttpResponse.httpResponse("") : HttpResponse.httpResponse(ByteArray.byteArray(decision.response())));
        }
    }

    /** The Why tab text for one request. */
    static String describe(SessionDecisions.Decision decision) {
        List<String> lines = new ArrayList<>();
        lines.add("Request: " + decision.tool() + " " + decision.request() + (decision.host().isBlank() ? "" : " (" + decision.host() + ")")
                + " · " + TIME.format(Instant.ofEpochMilli(decision.at())));
        lines.add("Session: " + session(decision));
        lines.add("Why: " + decision.why());
        lines.add("Outcome: " + decision.outcome());
        if (!decision.rules().isEmpty()) lines.add("Rules: " + String.join(", ", decision.rules()));
        decision.skipped().forEach(problem -> lines.add("Not applied: " + problem));
        if (decision.relogin() != null) lines.add("Response: " + decision.relogin());
        if (decision.sent() == null) lines.add("No request left Burp for this entry.");
        return String.join("\n", lines);
    }

    static String session(SessionDecisions.Decision decision) {
        if (decision.profile() == null) return "none";
        return decision.selected() == null ? decision.profile() : decision.selected() + " ⇄ " + decision.profile();
    }

    @Override
    public void close() {
        removeListener.run();
        refreshSoon.stop();
    }

    int rowCount() {
        return model.getRowCount();
    }

    Object cell(int row, int column) {
        return model.getValueAt(row, column);
    }

    void setFilter(String value) {
        filter.setSelectedItem(value);
    }

    private static final class Model extends AbstractTableModel {
        private static final String[] COLUMNS = {"Time", "Tool", "Request", "Session", "Why", "Outcome"};
        private List<SessionDecisions.Decision> rows = List.of();

        void set(List<SessionDecisions.Decision> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override
        public Object getValueAt(int row, int column) {
            SessionDecisions.Decision decision = rows.get(row);
            return switch (column) {
                case 0 -> TIME.format(Instant.ofEpochMilli(decision.at()));
                case 1 -> decision.tool();
                case 2 -> decision.request();
                case 3 -> session(decision);
                case 4 -> decision.why();
                default -> decision.outcome()
                        + (decision.skipped().isEmpty() ? "" : " · " + skippedCount(decision.skipped()) + " not applied") + (decision.relogin() == null ? "" : " · " + decision.relogin());
            };
        }
    }

    /** A list that was cut ends with "… and N more". */
    static String skippedCount(List<String> skipped) {
        return skipped.stream().anyMatch(note -> note.startsWith("… and ")) ? skipped.size() - 1 + "+" : "" + skipped.size();
    }

    /** Runs a combo rebuild without firing its action listeners (they would refresh again mid-rebuild). */
    private static final class ActionListenerGuard {
        static void quietly(JComboBox<String> combo, Runnable change) {
            var listeners = combo.getActionListeners();
            for (var listener : listeners) combo.removeActionListener(listener);
            try {
                change.run();
            } finally {
                for (var listener : listeners) combo.addActionListener(listener);
            }
        }
    }
}
