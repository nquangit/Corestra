package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.proxy.ProxyHttpRequestResponse;
import dev.nquangit.corestra.actions.CaptureRequestIntoFlowAction;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * "+ Add step" sources for Flowise: a pasted raw request, or items picked from Burp's Proxy history. Both create
 * ordinary captured steps through {@link CaptureRequestIntoFlowAction} (the same path as "Send to Corestra"), so the
 * request template stays read-only afterwards. 2+ new steps go through the same auto-correlation as a multi capture.
 */
final class AddStepActions {
    static final int HISTORY_LIMIT = 1000;

    private final FlowWorkspaceController controller;
    private final MontoyaApi api;

    AddStepActions(FlowWorkspaceController controller, MontoyaApi api) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.api = api;
    }

    // -------------------------------------------------------------------------
    // Paste raw request
    // -------------------------------------------------------------------------

    void pasteRaw(Component anchor) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null) return;
        JTextArea raw = new JTextArea(14, 64);
        raw.setFont(new Font(Font.MONOSPACED, Font.PLAIN, raw.getFont().getSize()));
        raw.setName("pasteRawRequest");
        JTextField target = new JTextField(36);
        target.setName("pasteRawTarget");
        target.setToolTipText("https://host[:port] — empty = https and the Host header");
        JLabel error = new JLabel(" ");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(error, () -> UiPalette.Tone.BAD.foreground());
        JPanel targetRow = new JPanel(new BorderLayout(6, 0));
        targetRow.add(new JLabel("Target"), BorderLayout.WEST);
        targetRow.add(target, BorderLayout.CENTER);
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.add(new WrappedText("Paste a raw HTTP request (request line, headers, blank line, body). It becomes a normal "
                + "captured step; nothing is sent.", 520), BorderLayout.NORTH);
        form.add(new JScrollPane(raw), BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(targetRow, BorderLayout.NORTH);
        south.add(error, BorderLayout.SOUTH);
        form.add(south, BorderLayout.SOUTH);
        while (FormDialogs.showForm(anchor, form, "Add step · paste raw request", "flowise.pasteRaw")) {
            try {
                Target service = parseTarget(target.getText(), raw.getText());
                HttpRequest request = HttpRequest.httpRequest(
                        HttpService.httpService(service.host(), service.port(), service.secure()), normalize(raw.getText()));
                add(anchor, flow.id(), List.of(HttpRequestResponse.httpRequestResponse(request, null)));
                return;
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
            }
        }
    }

    /** Where a pasted request goes: the target URL when given, else https + the Host header. */
    record Target(String host, int port, boolean secure) { }

    static Target parseTarget(String url, String raw) {
        String text = Objects.requireNonNullElse(url, "").strip();
        if (normalize(raw).isBlank() || !normalize(raw).contains(" ")) throw new IllegalArgumentException("Paste a raw HTTP request first.");
        if (text.isEmpty()) {
            String host = hostHeader(raw);
            if (host == null) throw new IllegalArgumentException("Enter a target (https://host) or add a Host header.");
            text = "https://" + host;
        }
        if (!text.contains("://")) text = "https://" + text;
        try {
            URI uri = URI.create(text);
            String scheme = Objects.requireNonNullElse(uri.getScheme(), "https").toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) throw new IllegalArgumentException("Target must be http:// or https://.");
            if (uri.getHost() == null || uri.getHost().isBlank()) throw new IllegalArgumentException("Target has no host.");
            boolean secure = scheme.equals("https");
            int port = uri.getPort() > 0 ? uri.getPort() : secure ? 443 : 80;
            return new Target(uri.getHost(), port, secure);
        } catch (IllegalArgumentException invalid) {
            if (invalid.getMessage() != null && invalid.getMessage().startsWith("Target")) throw invalid;
            throw new IllegalArgumentException("Target is not a valid URL: " + text);
        }
    }

    private static String hostHeader(String raw) {
        for (String line : normalize(raw).split("\r\n")) {
            if (line.isEmpty()) break;
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase("host")) {
                String value = line.substring(colon + 1).strip();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    /** CRLF line endings in the head; the body is kept as typed. */
    static String normalize(String raw) {
        String text = Objects.requireNonNullElse(raw, "").stripLeading();
        int split = text.indexOf("\n\n");
        int crlfSplit = text.indexOf("\r\n\r\n");
        if (crlfSplit >= 0 && (split < 0 || crlfSplit < split)) return text;
        String head = split < 0 ? text : text.substring(0, split);
        String body = split < 0 ? "" : text.substring(split + 2);
        head = head.replace("\r\n", "\n").replace("\n", "\r\n");
        return head + "\r\n\r\n" + body;
    }

    // -------------------------------------------------------------------------
    // Proxy history
    // -------------------------------------------------------------------------

    /** One Proxy history row; {@code source} is the Montoya item (null in tests). */
    record Row(int id, String method, String url, int status, Object source) {
        String haystack() {
            return (id + " " + method + " " + url + " " + (status > 0 ? status : "")).toLowerCase(Locale.ROOT);
        }
    }

    /** Rows whose text contains every word of {@code query} (case-insensitive), keeping their order. */
    static List<Row> filter(List<Row> rows, String query) {
        String[] words = Objects.requireNonNullElse(query, "").toLowerCase(Locale.ROOT).strip().split("\\s+");
        return rows.stream().filter(row -> {
            String text = row.haystack();
            for (String word : words) if (!word.isEmpty() && !text.contains(word)) return false;
            return true;
        }).toList();
    }

    /** The newest {@code limit} rows, newest first. */
    static List<Row> newestFirst(List<Row> rows, int limit) {
        return rows.stream().sorted(Comparator.comparingInt(Row::id).reversed()).limit(limit).toList();
    }

    /** Picked rows in capture order (oldest first), so steps follow the browsing order. */
    static List<Row> inCaptureOrder(List<Row> picked) {
        return picked.stream().sorted(Comparator.comparingInt(Row::id)).toList();
    }

    void fromProxyHistory(Component anchor) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null || api == null) return;
        DefaultTableModel model = new DefaultTableModel(new Object[]{"#", "Method", "URL", "Status"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        JTable table = new JTable(model);
        table.setName("proxyHistoryPicker");
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setMaxWidth(60);
        table.getColumnModel().getColumn(1).setMaxWidth(80);
        table.getColumnModel().getColumn(3).setMaxWidth(60);
        JTextField filter = new JTextField(30);
        filter.setToolTipText("Every word must appear in the method, URL or status");
        List<Row> all = new ArrayList<>();
        List<Row> shown = new ArrayList<>();
        Runnable apply = () -> {
            shown.clear();
            shown.addAll(filter(all, filter.getText()));
            model.setRowCount(0);
            for (Row row : shown) model.addRow(new Object[]{row.id(), row.method(), row.url(), row.status() > 0 ? row.status() : ""});
        };
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { apply.run(); }
            @Override public void removeUpdate(DocumentEvent e) { apply.run(); }
            @Override public void changedUpdate(DocumentEvent e) { apply.run(); }
        });
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.add(new JLabel("Filter"), BorderLayout.WEST);
        top.add(filter, BorderLayout.CENTER);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(760, 360));
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.add(top, BorderLayout.NORTH);
        form.add(EmptyHint.wrap(table, "Loading Proxy history…"), BorderLayout.CENTER);
        form.add(new WrappedText("Newest " + HISTORY_LIMIT + " items. Select one or more (Ctrl/Shift+click); they are added "
                + "in the order they were captured.", 520), BorderLayout.SOUTH);
        form.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        new SwingWorker<List<Row>, Void>() {
            @Override protected List<Row> doInBackground() {
                List<ProxyHttpRequestResponse> history = api.proxy().history();
                List<Row> rows = new ArrayList<>();
                int from = Math.max(0, history.size() - HISTORY_LIMIT);
                for (ProxyHttpRequestResponse item : history.subList(from, history.size())) {
                    rows.add(new Row(item.id(), item.method(), item.url(),
                            item.hasResponse() && item.response() != null ? item.response().statusCode() : 0, item));
                }
                return newestFirst(rows, HISTORY_LIMIT);
            }

            @Override protected void done() {
                try {
                    all.addAll(get());
                } catch (Exception failure) {
                    CorestraLog.warn(CorestraLog.Area.FLOWISE, "Add step", "Could not read Proxy history",
                            CorestraLog.describe(failure));
                }
                apply.run();
            }
        }.execute();
        if (!FormDialogs.showForm(anchor, FormDialogs.pickOnly(form), "Add steps · from Proxy history", "flowise.proxyHistory")) return;
        List<Row> picked = new ArrayList<>();
        for (int index : table.getSelectedRows()) if (index < shown.size()) picked.add(shown.get(index));
        if (picked.isEmpty()) return;
        List<HttpRequestResponse> pairs = new ArrayList<>();
        for (Row row : inCaptureOrder(picked)) {
            ProxyHttpRequestResponse item = (ProxyHttpRequestResponse) row.source();
            HttpRequest request = item.finalRequest() != null ? item.finalRequest() : item.request();
            pairs.add(HttpRequestResponse.httpRequestResponse(request, item.response()));
        }
        add(anchor, flow.id(), pairs);
    }

    // -------------------------------------------------------------------------
    // Shared
    // -------------------------------------------------------------------------

    private void add(Component anchor, String flowId, List<HttpRequestResponse> pairs) {
        try {
            CaptureRequestIntoFlowAction capture = new CaptureRequestIntoFlowAction(controller);
            List<String> stepIds = new ArrayList<>();
            for (HttpRequestResponse pair : pairs) stepIds.add(capture.capture(flowId, pair));
            Toast.success(anchor, "Added " + stepIds.size() + (stepIds.size() == 1 ? " step" : " steps"));
            if (stepIds.size() >= 2) FlowRuleAnalysisAction.autoApply(null, controller, flowId, stepIds);
        } catch (RuntimeException failure) {
            MessageDialogs.showMessageDialog(anchor, failure.getMessage(), "Add step", JOptionPane.ERROR_MESSAGE);
        }
    }
}
