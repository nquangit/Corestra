package dev.nquangit.corestra.access.report;

import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessBurpExportTest {

    @Test
    void repeaterTabsNameTheRowAndActor() {
        assertEquals("Corestra · Bob reads order · Alice", AccessBurpExport.repeaterTabName("Bob reads order", "Alice"));
        assertTrue(AccessBurpExport.repeaterTabName("x".repeat(200), "Alice").length() < 90);
    }

    @Test
    void onlySuspiciousAndReviewResultsBecomeIssues() {
        assertTrue(AccessBurpExport.issueAllowed(Verdict.SUSPICIOUS));
        assertTrue(AccessBurpExport.issueAllowed(Verdict.REVIEW));
        assertFalse(AccessBurpExport.issueAllowed(Verdict.OK));
        assertFalse(AccessBurpExport.issueAllowed(Verdict.ERROR));
        assertFalse(AccessBurpExport.issueAllowed(Verdict.NOT_RUN));
    }

    @Test
    void issueDetailIsEscapedHtmlWithTheRunFacts() {
        AccessTestResult result = new AccessTestResult("r1", "c1", RunStatus.COMPLETED, Verdict.SUSPICIOUS,
                "Expected DENY but got 200 <ok>", 1L, 2L, "GET /orders/1", "HTTP/1.1 200 OK", List.of("warn & note"));

        String detail = AccessBurpExport.issueDetail("Bob reads <Alice> order", "Bob", ExpectedResult.DENY, result,
                List.of("Balance check: SUSPICIOUS"));

        assertTrue(detail.contains("Bob reads &lt;Alice&gt; order"), detail);
        assertTrue(detail.contains("Expected DENY but got 200 &lt;ok&gt;"), detail);
        assertTrue(detail.contains("warn &amp; note"), detail);
        assertTrue(detail.contains("Balance check: SUSPICIOUS"), detail);
        assertTrue(detail.contains("<b>Expected:</b> DENY"), detail);
        assertFalse(detail.contains("<Alice>"), detail);
    }

    @Test
    void organizerNotesCarryAnAccessTagStableForTheRow() {
        String notes = AccessBurpExport.organizerNotes("case-1", "Bob reads order", "Bob", "1234-5678-9abc");
        assertTrue(notes.startsWith("[Corestra Access #"), notes);
        assertTrue(notes.endsWith("] Bob reads order · Bob · run 12345678"), notes);
        assertEquals(notes.substring(0, notes.indexOf(']')),
                AccessBurpExport.organizerNotes("case-1", "Renamed", "Eve", "x").substring(0, notes.indexOf(']')));
    }
}
