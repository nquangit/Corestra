package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Converts a Montoya {@link HttpRequest} into a new {@link FlowStep} and appends it to a
 * target {@link FlowDefinition} via the {@link FlowWorkspaceController}.
 *
 * <p>The host header is excluded from the stored header lines because it is already captured
 * in the {@link StoredRequestTemplate} service fields (host, port, scheme).</p>
 */
public final class CaptureRequestIntoFlowAction {

    private final FlowWorkspaceController controller;

    /**
     * Creates the action wired to the supplied controller.
     *
     * @param controller the workspace controller used to persist the updated flow
     * @throws NullPointerException if {@code controller} is {@code null}
     */
    public CaptureRequestIntoFlowAction(FlowWorkspaceController controller) {
        this.controller = Objects.requireNonNull(controller, "controller");
    }

    /**
     * Appends a new step built from {@code requestResponse} to the flow with the supplied id.
     *
     * <p>If the event carries a response it is stored transiently in the controller so the
     * response editor can display it immediately after the step is selected.</p>
     *
     * @param targetFlowId    the id of the flow to append the step to
     * @param requestResponse the Montoya request/response pair to capture
     * @return id of the new step
     * @throws IllegalArgumentException if no flow with {@code targetFlowId} exists in the controller
     * @throws NullPointerException     if either argument is {@code null}
     */
    public String capture(String targetFlowId, HttpRequestResponse requestResponse) {
        Objects.requireNonNull(targetFlowId, "targetFlowId");
        Objects.requireNonNull(requestResponse, "requestResponse");

        return add(findFlow(targetFlowId), List.of(requestResponse)).getFirst();
    }

    /** Appends one step per pair to {@code target} (added when the workspace does not hold it) in one save; returns the step ids. */
    List<String> add(FlowDefinition target, List<HttpRequestResponse> pairs) {
        List<FlowStep> added = pairs.stream().map(CaptureRequestIntoFlowAction::step).toList();
        FlowDefinition updated = withSteps(target, added);
        if (controller.flows().stream().anyMatch(flow -> flow.id().equals(target.id()))) controller.updateFlow(updated);
        else controller.addFlow(updated);
        // Also keep an in-memory copy so the editor shows it immediately in this session.
        for (int i = 0; i < added.size(); i++) controller.setCapturedResponse(added.get(i).id(), pairs.get(i).response());
        controller.setActiveFlow(updated);
        controller.setSelectedStep(added.getLast());
        return added.stream().map(FlowStep::id).toList();
    }

    /** {@link #capture} for several pairs in one save: every step is added, or none. */
    public List<String> captureAll(String targetFlowId, List<HttpRequestResponse> pairs) {
        return add(findFlow(targetFlowId), pairs);
    }

    static FlowDefinition withSteps(FlowDefinition target, List<FlowStep> added) {
        List<FlowStep> steps = new ArrayList<>(target.steps());
        steps.addAll(added);
        return new FlowDefinition(target.id(), target.name(), target.description(), target.enabled(), steps, target.rules(),
                target.aggregation(), target.triggerConfig());
    }

    static FlowStep step(HttpRequestResponse requestResponse) {
        HttpRequest request = requestResponse.request();
        StoredRequestTemplate template = toTemplate(request);
        String stepName = defaultName(request);

        // Encode the response for persistence so it survives an extension reload.
        HttpResponse resp = requestResponse.response();
        String responseRaw = encodeResponse(resp);

        return new FlowStep(
                UUID.randomUUID().toString(),
                stepName,
                true,
                "",
                template,
                List.of(),
                List.of(),
                List.of(),
                FlowStep.StepErrorStrategy.FAIL_FLOW,
                responseRaw,
                StepTriggerRule.fromTemplate(template));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private FlowDefinition findFlow(String flowId) {
        for (FlowDefinition flow : controller.flows()) {
            if (flow.id().equals(flowId)) {
                return flow;
            }
        }
        throw new IllegalArgumentException("No flow found with id: " + flowId);
    }

    static StoredRequestTemplate toTemplate(HttpRequest request) {
        String host = "";
        int port = 443;
        boolean secure = true;

        if (request.httpService() != null) {
            host = request.httpService().host();
            port = request.httpService().port();
            secure = request.httpService().secure();
        }

        String scheme = secure ? "https" : "http";
        // path() already returns the full path including query string per the Montoya API contract.
        String pathAndQuery = request.path();
        if (pathAndQuery == null || pathAndQuery.isEmpty()) {
            pathAndQuery = "/";
        }

        // Host is stored as the template's host/port; a different Host (virtual host) is kept as a header line,
        // otherwise the replay would silently send Host = the connect host.
        String authority = new StoredRequestTemplate("GET", scheme, host, port, "/", List.of(), "").authority();
        List<String> headers = new ArrayList<>();
        for (HttpHeader h : request.headers()) {
            if (!h.name().equalsIgnoreCase("host") || !h.value().strip().equalsIgnoreCase(authority)) {
                headers.add(h.name() + ": " + h.value());
            }
        }

        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("This request has no target host, so Corestra cannot replay it. "
                    + "Send it from Proxy, Repeater or Logger, or use Add step › Paste raw request.");
        }

        byte[] body = request.body() == null ? new byte[0] : request.body().getBytes();
        return new StoredRequestTemplate(
                request.method(),
                scheme,
                host,
                port,
                pathAndQuery,
                headers,
                request.bodyToString(),
                request.httpVersion(),
                isText(body) ? null : body);
    }

    /** Plain UTF-8 text without NUL bytes: the text body replays these bytes exactly, so no raw copy is kept. */
    static boolean isText(byte[] body) {
        for (byte b : body) if (b == 0) return false;
        try {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(body));
            return true;
        } catch (java.nio.charset.CharacterCodingException binary) {
            return false;
        }
    }

    /** "METHOD /path" label for a captured request; also the default new-flow name. */
    static String defaultName(HttpRequest request) {
        return request.method() + " " + (request.path() == null ? "/" : request.path());
    }

    static String encodeResponse(HttpResponse response) {
        if (response == null) return null;
        try {
            return Base64.getEncoder().encodeToString(response.toByteArray().getBytes());
        } catch (Exception e) {
            return null;
        }
    }
}
