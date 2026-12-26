package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;

import javax.swing.SwingUtilities;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Keeps the {@link HttpRequestEditor} and {@link HttpResponseEditor} in sync with the step
 * currently selected in {@link FlowWorkspaceController}.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Converts a {@link StoredRequestTemplate} to a Montoya {@link HttpRequest} and calls
 *       {@link HttpRequestEditor#setRequest} when the selected step changes.</li>
 *   <li>Shows the aggregated or last-captured response when a step is selected.</li>
 *   <li>Provides {@link #sendToRepeater()} to send the selected step's request to Burp Repeater.</li>
 * </ul>
 *
 * <p>This class is not thread-safe. All calls should be made on the Swing Event Dispatch Thread.</p>
 */
public final class RequestResponseController {

    private final FlowWorkspaceController workspaceController;
    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;
    private final MontoyaApi api;
    private final FlowExecutionLog executionLog;
    private final Consumer<String> previewLabel;
    private boolean initialized;
    private boolean showLastSent;
    private boolean showLastRun;
    private boolean displayedLastSent;
    private boolean displayedLastRun;
    private StoredRequestTemplate displayedRequest;
    private HttpResponse displayedCaptured;
    private String displayedResponseRaw;
    private String displayedLastRequest;
    private String displayedLastResponse;

    /**
     * Creates a controller that wires the supplied editors to the workspace controller.
     *
     * @param workspaceController the controller owning flow and step selection state
     * @param requestEditor       the Burp-native request editor to keep in sync
     * @param responseEditor      the Burp-native response editor to keep in sync
     * @param api                 the Montoya API used for Repeater integration
     * @param executionLog        shared Flow Log used for last-run previews
     * @param previewLabel        receives the last-run status label
     * @throws NullPointerException if any argument is {@code null}
     */
    public RequestResponseController(
            FlowWorkspaceController workspaceController,
            HttpRequestEditor requestEditor,
            HttpResponseEditor responseEditor,
            MontoyaApi api,
            FlowExecutionLog executionLog,
            Consumer<String> previewLabel) {
        this.workspaceController = Objects.requireNonNull(workspaceController, "workspaceController");
        this.requestEditor = Objects.requireNonNull(requestEditor, "requestEditor");
        this.responseEditor = Objects.requireNonNull(responseEditor, "responseEditor");
        this.api = Objects.requireNonNull(api, "api");
        this.executionLog = Objects.requireNonNull(executionLog, "executionLog");
        this.previewLabel = Objects.requireNonNull(previewLabel, "previewLabel");

        workspaceController.addFlowChangeListener(this::refresh);
        executionLog.addListener(() -> {
            if (SwingUtilities.isEventDispatchThread()) {
                refresh();
            } else {
                SwingUtilities.invokeLater(this::refresh);
            }
        });
        refresh();
    }

    /** Chooses whether the request editor shows the last sent request or the stored template. */
    public void setShowLastSent(boolean showLastSent) {
        this.showLastSent = showLastSent;
        refresh();
    }

    /** Chooses whether the response editor shows the last run response or the saved response. */
    public void setShowLastRun(boolean showLastRun) {
        this.showLastRun = showLastRun;
        refresh();
    }

    /**
     * Sends the selected step's request template to Burp Repeater.
     *
     * <p>Does nothing when no step is selected.</p>
     */
    public void sendToRepeater() {
        FlowStep step = workspaceController.selectedStep();
        if (step == null) {
            return;
        }

        HttpRequest request = templateToMontoyaRequest(step.requestTemplate());
        api.repeater().sendToRepeater(request, step.name());
    }

    // -------------------------------------------------------------------------
    // Internal
    // -------------------------------------------------------------------------

    private void refresh() {
        var flow = workspaceController.activeFlow();
        FlowStep step = workspaceController.selectedStep();
        LastRunPreview lastRun = LastRunPreview.select(executionLog.snapshot(),
                flow == null ? null : flow.id(), step == null ? null : step.id(), ZoneId.systemDefault());
        String lastRequest = lastRun.entry().map(FlowExecutionLog.Entry::request).orElse("");
        String lastResponse = lastRun.entry().map(FlowExecutionLog.Entry::response).orElse("");
        StoredRequestTemplate request = step == null ? null : step.requestTemplate();
        // Never run: the stored messages instead of two blank editors; the label says which ones.
        boolean showLastSent = this.showLastSent && lastRun.entry().isPresent();
        boolean showLastRun = this.showLastRun && lastRun.entry().isPresent();
        HttpResponse captured = step == null ? null : workspaceController.getCapturedResponse(step.id());
        String raw = step == null ? null : step.lastResponseRaw();
        if (!initialized || displayedLastSent != showLastSent
                || (showLastSent ? !Objects.equals(displayedLastRequest, lastRequest)
                : !Objects.equals(displayedRequest, request))) {
            requestEditor.setRequest(showLastSent
                    ? HttpRequest.httpRequest(lastRequest)
                    : request == null
                            ? HttpRequest.httpRequest("") // no step selected: show nothing rather than a fake request
                            : templateToMontoyaRequest(request));
            displayedRequest = request;
            displayedLastRequest = lastRequest;
        }
        if (!initialized || displayedLastRun != showLastRun
                || (showLastRun ? !Objects.equals(displayedLastResponse, lastResponse)
                : displayedCaptured != captured || (captured == null && !Objects.equals(displayedResponseRaw, raw)))) {
            HttpResponse response = showLastRun
                    ? HttpResponse.httpResponse(lastResponse)
                    : captured != null ? captured : decodeResponse(raw);
            responseEditor.setResponse(response == null ? HttpResponse.httpResponse("") : response);
            displayedCaptured = captured;
            displayedResponseRaw = raw;
            displayedLastResponse = lastResponse;
        }
        displayedLastSent = showLastSent;
        displayedLastRun = showLastRun;
        previewLabel.accept(step == null || lastRun.entry().isPresent() ? lastRun.label()
                : LastRunPreview.notRun(this.showLastSent, this.showLastRun, captured != null || (raw != null && !raw.isEmpty())));
        initialized = true;
    }

    private static HttpResponse decodeResponse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(raw);
            return HttpResponse.httpResponse(ByteArray.byteArray(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Converts a {@link StoredRequestTemplate} to a Montoya {@link HttpRequest} suitable for
     * display in the request editor.
     */
    static HttpRequest templateToMontoyaRequest(StoredRequestTemplate template) {
        StringBuilder raw = new StringBuilder();
        raw.append(template.method()).append(" ").append(template.pathAndQuery()).append(" HTTP/1.1\r\n");
        // Host is stripped at capture time (stored in template fields); reconstruct it here.
        boolean defaultPort = ("https".equalsIgnoreCase(template.scheme()) && template.port() == 443)
                || ("http".equalsIgnoreCase(template.scheme()) && template.port() == 80);
        String hostValue = defaultPort ? template.host() : template.host() + ":" + template.port();
        // A virtual-host Host kept in the template wins, as when it is sent (StepExecutor.buildMontoyaRequest).
        if (template.headerLines().stream().noneMatch(h -> h.regionMatches(true, 0, "Host:", 0, 5))) {
            raw.append("Host: ").append(hostValue).append("\r\n");
        }
        for (String header : template.headerLines()) {
            raw.append(header).append("\r\n");
        }
        raw.append("\r\n");
        if (!template.body().isEmpty()) {
            raw.append(template.body());
        }

        boolean secure = "https".equalsIgnoreCase(template.scheme());
        HttpService service = HttpService.httpService(template.host(), template.port(), secure);
        return HttpRequest.httpRequest(service, dev.nquangit.corestra.http.WireText.keepBytes(raw.toString()));
    }

}
