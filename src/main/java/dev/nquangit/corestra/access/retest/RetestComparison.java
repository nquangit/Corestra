package dev.nquangit.corestra.access.retest;

import dev.nquangit.corestra.access.result.Verdict;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Rows whose outcome moved between a baseline and a retest. Facts for the tester; nothing is re-judged. */
public final class RetestComparison {
    private RetestComparison() { }

    /** FIXED / REGRESSED = the verdict got better / worse (Suspicious > Review > OK); CHANGED = anything else that moved. */
    public enum Kind { FIXED, REGRESSED, CHANGED }

    public record Change(RetestEntry before, RetestEntry after, Kind kind) { }

    /** Changes in baseline order; rows missing from {@code after} (deleted or not rerun) are left out. */
    public static List<Change> compare(List<RetestEntry> before, List<RetestEntry> after) {
        Map<String, RetestEntry> now = after.stream().collect(Collectors.toMap(RetestEntry::testCaseId, Function.identity(), (a, b) -> b));
        List<Change> changes = new ArrayList<>();
        for (RetestEntry old : before) {
            RetestEntry current = now.get(old.testCaseId());
            if (current == null) continue;
            Kind kind = kind(old, current);
            if (kind != null) changes.add(new Change(old, current, kind));
        }
        return List.copyOf(changes);
    }

    /** How a row moved, or null when its verdict, status class and owner summary are all the same. */
    public static Kind kind(RetestEntry before, RetestEntry after) {
        int was = rank(before.verdict()), is = rank(after.verdict());
        if (was >= 0 && is >= 0 && was != is) return is < was ? Kind.FIXED : Kind.REGRESSED;
        boolean moved = before.verdict() != after.verdict()
                || !statusClass(before.status()).equals(statusClass(after.status()))
                || !before.ownerSummary().equals(after.ownerSummary());
        return moved ? Kind.CHANGED : null;
    }

    /** OK 0 < Review 1 < Suspicious 2; Error and Not run have no rank. */
    private static int rank(Verdict verdict) {
        return switch (verdict) {
            case OK -> 0;
            case REVIEW -> 1;
            case SUSPICIOUS -> 2;
            case ERROR, NOT_RUN -> -1;
        };
    }

    /** "2xx".."5xx", or "no response". */
    public static String statusClass(int status) {
        return status < 100 ? "no response" : (status / 100) + "xx";
    }

    public static String label(Kind kind) {
        return kind == null ? "Unchanged" : switch (kind) {
            case FIXED -> "Fixed";
            case REGRESSED -> "Regressed";
            case CHANGED -> "Changed";
        };
    }

    public static String label(Verdict verdict) {
        if (verdict == Verdict.OK) return "OK";
        String text = verdict.name().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** One side for tables: "Suspicious · 200 · differs in 2 fields". */
    public static String describe(RetestEntry entry) {
        return label(entry.verdict()) + " · " + (entry.status() < 0 ? "no response" : entry.status())
                + (entry.ownerSummary().isBlank() ? "" : " · " + entry.ownerSummary());
    }

    /** Markdown appended to a finding draft after "Retest this finding". */
    public static String outcomeMarkdown(RetestEntry before, RetestEntry after, String when) {
        return "\n\n## Retest " + when + "\n\n"
                + "- Outcome: " + label(kind(before, after)) + "\n"
                + "- Verdict: " + label(before.verdict()) + " → " + label(after.verdict()) + "\n"
                + "- Status: " + (before.status() < 0 ? "no response" : before.status()) + " → "
                + (after.status() < 0 ? "no response" : after.status()) + "\n"
                + (before.ownerSummary().isBlank() && after.ownerSummary().isBlank() ? ""
                : "- Vs owner: " + blank(before.ownerSummary()) + " → " + blank(after.ownerSummary()) + "\n");
    }

    private static String blank(String text) { return text.isBlank() ? "not compared" : text; }
}
