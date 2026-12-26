package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.BurpSuiteEdition;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.scanner.audit.issues.AuditIssue;
import burp.api.montoya.scanner.audit.issues.AuditIssueConfidence;
import burp.api.montoya.scanner.audit.issues.AuditIssueSeverity;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.report.AccessBurpExport;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.FlowStepEvidence;
import dev.nquangit.corestra.access.runner.PreparedAccessRequest;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.OrganizerLog;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.Toast;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Hands Access results back to Burp: Repeater (as any actor), Organizer (evidence) and Burp issues (by hand only). */
final class ResultBurpActions {
    private final AccessUiController controller;
    private final MontoyaApi api;
    private final JComponent owner;
    private final StoredRequestHttpRequestAdapter adapter = new StoredRequestHttpRequestAdapter();

    ResultBurpActions(AccessUiController controller, MontoyaApi api, JComponent owner) {
        this.controller = controller;
        this.api = api;
        this.owner = owner;
    }

    /** Picks an actor (the row's own first), renders the row's request as that actor and opens it in a Repeater tab. */
    void sendToRepeater(String resultId) {
        Optional<AccessTestCase> row = row(resultId);
        if (api == null || row.isEmpty()) return;
        String rowActor = row.get().target().targetAuthProfileId();
        List<ChooserPopup.Option> options = new ArrayList<>();
        List<ChooserPopup.Option> anonymous = new ArrayList<>();
        for (AuthProfile actor : controller.activeAuthProfiles()) {
            if (!actor.enabled() && !actor.id().equals(rowActor)) continue;
            ChooserPopup.Option option = new ChooserPopup.Option(actor.name(), actor.id().equals(rowActor) ? "row's actor"
                    : actor.role(), actor.id().equals(rowActor), false, () -> sendAs(row.get(), actor));
            if (actor.id().equals(rowActor)) options.addFirst(option);
            else (actor.anonymous() ? anonymous : options).add(option);
        }
        ChooserPopup.show(owner, "Send to Repeater as…", "Rendered with the actor's current auth; nothing is sent",
                ChooserPopup.withAnonymous(options, anonymous));
    }

    private void sendAs(AccessTestCase row, AuthProfile actor) {
        PreparedAccessRequest prepared;
        try {
            prepared = controller.renderRowAs(row.id(), actor.id());
        } catch (RuntimeException failure) {
            Toast.error(owner, failure.getMessage());
            return;
        }
        if (!prepared.success()) {
            Toast.error(owner, "Not sent to Repeater: " + prepared.reason());
            return;
        }
        String tab = AccessBurpExport.repeaterTabName(row.name(), actor.name());
        api.repeater().sendToRepeater(adapter.toHttpRequest(prepared.request().orElseThrow()), tab);
        CorestraLog.info(CorestraLog.Area.ACCESS, row.name(), "Sent to Repeater as " + actor.name(),
                prepared.warnings().isEmpty() ? "" : String.join("\n", prepared.warnings()));
        Toast.show(owner, "Repeater tab \"" + tab + "\""
                + (prepared.warnings().isEmpty() ? "" : " (" + prepared.warnings().size() + " warning(s) in Log)"));
    }

    /** Copies the shown run's evidence (and each race worker / flow step part) to Burp Organizer, tagged per row. */
    void addToOrganizer(String resultId) {
        Optional<AccessTestCase> row = row(resultId);
        Optional<AccessEvidence> evidence = controller.evidenceByResultId(resultId);
        Optional<StoredRequestTemplate> target = row.flatMap(r -> controller.targetRequest(r.id()));
        if (api == null || row.isEmpty()) return;
        if (evidence.isEmpty() || target.isEmpty()) {
            Toast.error(owner, evidence.isEmpty() ? "This run kept no evidence." : "The row's target no longer exists.");
            return;
        }
        String notes = AccessBurpExport.organizerNotes(row.get().id(), row.get().name(), actorName(row.get()), resultId);
        StoredRequestTemplate origin = target.get();
        int copied = 0;
        if (copy(origin, evidence.get().renderedRequestRaw(), evidence.get().responseRaw(), notes)) copied++;
        for (FlowStepEvidence part : evidence.get().flowStepEvidence()) {
            if (copy(origin, part.renderedRequestRaw(), part.responseRaw(), notes + " · " + part.stepName())) copied++;
        }
        CorestraLog.info(CorestraLog.Area.ACCESS, row.get().name(), "Added " + copied + " request(s) to Organizer", notes);
        Toast.show(owner, copied == 0 ? "Nothing to add: the evidence has no request." : "Added " + copied
                + " request(s) to Organizer (Inbox). Notes start with " + notes.substring(0, notes.indexOf(']') + 1));
    }

    private boolean copy(StoredRequestTemplate origin, String request, String response, String notes) {
        if (request == null || request.isBlank()) return false;
        return OrganizerLog.copy(HttpRequest.httpRequest(service(origin, request), dev.nquangit.corestra.http.WireText.keepBytes(request)),
                response == null || response.isBlank() ? null : HttpResponse.httpResponse(response), notes);
    }

    /** Asks for name, severity and confidence, then adds one issue to Burp's site map. Never automatic. */
    void createIssue(String resultId) {
        Optional<AccessTestCase> row = row(resultId);
        Optional<AccessTestResult> result = result(resultId);
        if (api == null || row.isEmpty() || result.isEmpty()) return;
        if (!AccessBurpExport.issueAllowed(result.get().verdict())) {
            Toast.info(owner, "Burp issues are offered for Suspicious and Review results.");
            return;
        }
        if (api.burpSuite().version().edition() == BurpSuiteEdition.COMMUNITY_EDITION) {
            Toast.info(owner, "Burp Community has no issue list; use the finding draft instead.");
            return;
        }
        Optional<AccessEvidence> evidence = controller.evidenceByResultId(resultId);
        Optional<StoredRequestTemplate> target = controller.targetRequest(row.get().id());
        if (target.isEmpty()) {
            Toast.error(owner, "The row's target no longer exists.");
            return;
        }
        JTextField name = new JTextField(AccessBurpExport.issueName(row.get().name()), 40);
        JComboBox<AuditIssueSeverity> severity = dev.nquangit.corestra.ui.component.EnumLabels.combo(
                AuditIssueSeverity.HIGH, AuditIssueSeverity.MEDIUM, AuditIssueSeverity.LOW, AuditIssueSeverity.INFORMATION);
        severity.setSelectedItem(AuditIssueSeverity.MEDIUM);
        JComboBox<AuditIssueConfidence> confidence = dev.nquangit.corestra.ui.component.EnumLabels.combo(AuditIssueConfidence.values());
        confidence.setSelectedItem(AuditIssueConfidence.TENTATIVE);
        JPanel form = new JPanel(new GridLayout(0, 2, 6, 6));
        form.add(new javax.swing.JLabel("Name"));
        form.add(name);
        form.add(new javax.swing.JLabel("Severity"));
        form.add(severity);
        form.add(new javax.swing.JLabel("Confidence"));
        form.add(confidence);
        if (!FormDialogs.showForm(owner, form, "Create Burp issue")) return;

        StoredRequestTemplate origin = target.get();
        List<HttpRequestResponse> messages = new ArrayList<>();
        evidence.ifPresent(found -> {
            add(messages, origin, found.renderedRequestRaw(), found.responseRaw());
            found.flowStepEvidence().forEach(part -> add(messages, origin, part.renderedRequestRaw(), part.responseRaw()));
        });
        List<String> postChecks = evidence.map(found -> found.postCheckEvidence().stream()
                .map(check -> check.name() + ": " + check.verdict() + " " + check.reason()).toList()).orElse(List.of());
        String detail = AccessBurpExport.issueDetail(row.get().name(), actorName(row.get()), row.get().expected(),
                result.get(), postChecks);
        AuditIssueSeverity chosen = (AuditIssueSeverity) severity.getSelectedItem();
        String baseUrl = baseUrl(target.get(), evidence.map(AccessEvidence::renderedRequestRaw).orElse(""));
        try {
            api.siteMap().add(AuditIssue.auditIssue(name.getText().strip(), detail, AccessBurpExport.remediation(),
                    baseUrl, chosen, (AuditIssueConfidence) confidence.getSelectedItem(), null, null, chosen, messages));
        } catch (RuntimeException refused) {
            CorestraLog.warn(CorestraLog.Area.ACCESS, row.get().name(), "Burp did not accept the issue",
                    CorestraLog.describe(refused));
            Toast.error(owner, "Burp did not accept the issue: " + refused.getMessage());
            return;
        }
        CorestraLog.info(CorestraLog.Area.ACCESS, row.get().name(), "Created Burp issue \"" + name.getText().strip() + "\"",
                CorestraLog.details("severity", chosen, "confidence", confidence.getSelectedItem(), "url", baseUrl));
        Toast.show(owner, "Burp issue created (Target > Site map, Dashboard).");
    }

    private static void add(List<HttpRequestResponse> messages, StoredRequestTemplate origin, String request, String response) {
        if (request == null || request.isBlank() || messages.size() >= 10) return;
        messages.add(HttpRequestResponse.httpRequestResponse(HttpRequest.httpRequest(service(origin, request), dev.nquangit.corestra.http.WireText.keepBytes(request)),
                response == null || response.isBlank() ? null : HttpResponse.httpResponse(response)));
    }

    /** scheme://authority + the path of the sent request line (the template's path when there is no evidence). */
    static String baseUrl(StoredRequestTemplate target, String requestRaw) {
        String path = target.pathAndQuery();
        String firstLine = requestRaw == null ? "" : requestRaw.lines().findFirst().orElse("");
        String[] parts = firstLine.split(" ");
        if (parts.length >= 2 && parts[1].startsWith("/")) path = parts[1];
        return target.scheme() + "://" + target.authority() + path;
    }

    /** Where one evidence part was sent. */
    record Endpoint(String host, int port, boolean secure) { }

    /**
     * The part's own host: an absolute request line, else its Host header (scheme from the row's target; the target's
     * port for the target host, the scheme's default for another host), else the target. Setup/login steps on an IdP,
     * race and flow parts are filed under the host they went to.
     */
    static Endpoint endpoint(StoredRequestTemplate target, String requestRaw) {
        boolean secure = "https".equalsIgnoreCase(target.scheme());
        Endpoint fallback = new Endpoint(target.host(), target.port(), secure);
        if (requestRaw == null || requestRaw.isBlank()) return fallback;
        List<String> lines = requestRaw.lines().toList();
        String[] start = lines.getFirst().split(" ");
        if (start.length >= 2 && start[1].matches("(?i)https?://.*")) {
            try {
                java.net.URI uri = java.net.URI.create(start[1]);
                boolean absoluteSecure = "https".equalsIgnoreCase(uri.getScheme());
                if (uri.getHost() != null) return new Endpoint(uri.getHost().replaceAll("^\\[|]$", ""),
                        uri.getPort() > 0 ? uri.getPort() : absoluteSecure ? 443 : 80, absoluteSecure);
            } catch (IllegalArgumentException notAUri) {
                // fall through to the Host header
            }
        }
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) break;
            int colon = line.indexOf(':');
            if (colon <= 0 || !line.substring(0, colon).strip().equalsIgnoreCase("Host")) continue;
            String value = line.substring(colon + 1).strip();
            String host = value;
            int port = -1;
            int portAt = value.startsWith("[") ? value.indexOf("]:") + 1 : value.lastIndexOf(':');
            if (portAt > 0) {
                try {
                    port = Integer.parseInt(value.substring(portAt + 1));
                    host = value.substring(0, portAt);
                } catch (NumberFormatException notAPort) {
                    port = -1;
                }
            }
            host = host.replaceAll("^\\[|]$", "");
            if (host.isBlank()) return fallback;
            if (port < 0) port = host.equalsIgnoreCase(target.host()) ? target.port() : secure ? 443 : 80;
            return new Endpoint(host, port, secure);
        }
        return fallback;
    }

    private static HttpService service(StoredRequestTemplate target, String requestRaw) {
        Endpoint endpoint = endpoint(target, requestRaw);
        return HttpService.httpService(endpoint.host(), endpoint.port(), endpoint.secure());
    }

    private String actorName(AccessTestCase row) {
        return controller.authProfile(row.target().targetAuthProfileId()).map(AuthProfile::name).orElse("(deleted actor)");
    }

    private Optional<AccessTestResult> result(String resultId) {
        if (resultId == null || resultId.isBlank()) return Optional.empty();
        return controller.results().stream().filter(r -> r.id().equals(resultId)).findFirst()
                .or(() -> controller.results().stream().flatMap(r -> controller.resultHistory(r.testCaseId()).stream())
                        .filter(r -> r.id().equals(resultId)).findFirst());
    }

    private Optional<AccessTestCase> row(String resultId) {
        Optional<AccessTestResult> result = result(resultId);
        if (result.isEmpty()) Toast.info(owner, "Select a result first.");
        return result.flatMap(r -> controller.testCases().stream().filter(c -> c.id().equals(r.testCaseId())).findFirst());
    }
}
