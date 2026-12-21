package dev.nquangit.corestra.access.report;

import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.flow.execution.OrganizerLog;

import java.util.List;

/** Text for Access results handed back to Burp: Repeater tab names, Organizer notes and Burp issue details. */
public final class AccessBurpExport {
    /** Organizer area of Access evidence (Notes tag {@code [Corestra Access #key]}, key from the row id). */
    public static final String AREA = "Access";

    private AccessBurpExport() {
    }

    /** "Corestra · &lt;row&gt; · &lt;actor&gt;", the row clipped so the Repeater tab stays readable. */
    public static String repeaterTabName(String rowName, String actorName) {
        String row = rowName == null ? "" : rowName.strip();
        if (row.length() > 48) row = row.substring(0, 47) + "…";
        return "Corestra · " + row + " · " + (actorName == null ? "" : actorName.strip());
    }

    /** Burp issues are offered for results a tester has to look at: Suspicious and Review. */
    public static boolean issueAllowed(Verdict verdict) {
        return verdict == Verdict.SUSPICIOUS || verdict == Verdict.REVIEW;
    }

    /** Issue name shown in Burp's issue list. */
    public static String issueName(String rowName) {
        return "Corestra Access: " + (rowName == null ? "" : rowName.strip());
    }

    /** Issue detail (Burp renders a small HTML subset): the row, actor, expectation, verdict, reason, warnings, checks. */
    public static String issueDetail(String rowName, String actorName, ExpectedResult expected, AccessTestResult result,
                                     List<String> postChecks) {
        StringBuilder html = new StringBuilder("<p>");
        html.append("<b>Matrix row:</b> ").append(escape(rowName)).append("<br>");
        html.append("<b>Actor:</b> ").append(escape(actorName)).append("<br>");
        html.append("<b>Expected:</b> ").append(expected == null ? "" : expected.name()).append("<br>");
        html.append("<b>Verdict:</b> ").append(result.verdict().name()).append("<br>");
        html.append("<b>Reason:</b> ").append(escape(result.reason())).append("</p>");
        if (!result.warnings().isEmpty()) html.append(list("Warnings", result.warnings()));
        if (postChecks != null && !postChecks.isEmpty()) html.append(list("Post-checks", postChecks));
        html.append("<p>Created by hand from Corestra Access Testing; Corestra never raises issues on its own."
                + " The request and response below are the run's evidence.</p>");
        return html.toString();
    }

    /** Generic remediation for broken access control findings. */
    public static String remediation() {
        return "<p>Enforce authorization on the server for every request: check that the authenticated user may perform"
                + " this operation on this object (ownership, tenant, role), and deny by default.</p>";
    }

    /** Organizer Notes line: {@code [Corestra Access #key] row · actor · run 12345678}; the key follows the row id. */
    public static String organizerNotes(String rowId, String rowName, String actorName, String resultId) {
        String run = resultId == null ? "" : resultId.replace("-", "");
        return "[Corestra " + AREA + " #" + OrganizerLog.flowKey(AREA, rowId) + "] " + rowName + " · " + actorName
                + " · run " + (run.length() <= 8 ? run : run.substring(0, 8));
    }

    private static String list(String title, List<String> lines) {
        StringBuilder html = new StringBuilder("<p><b>").append(title).append(":</b></p><ul>");
        lines.forEach(line -> html.append("<li>").append(escape(line)).append("</li>"));
        return html.append("</ul>").toString();
    }

    private static String escape(String text) {
        return (text == null ? "" : text).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
