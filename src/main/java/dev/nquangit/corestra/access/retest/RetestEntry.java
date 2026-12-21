package dev.nquangit.corestra.access.retest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.nquangit.corestra.access.result.Verdict;

import java.util.Objects;

/**
 * One matrix row's outcome kept in a retest baseline: verdict, response status ({@code -1} = no response) and the
 * Vs owner summary ("" when the row has no owner response to compare with).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RetestEntry(String testCaseId, String rowName, String resultId, Verdict verdict, int status, String ownerSummary) {
    public RetestEntry {
        testCaseId = Objects.requireNonNullElse(testCaseId, "");
        rowName = Objects.requireNonNullElse(rowName, "");
        resultId = Objects.requireNonNullElse(resultId, "");
        verdict = Objects.requireNonNullElse(verdict, Verdict.NOT_RUN);
        ownerSummary = Objects.requireNonNullElse(ownerSummary, "");
    }
}
