package dev.nquangit.corestra.access.evaluate;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.runner.BaselineVerdictReconciler;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.http.diff.ResponseDiff;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Facts comparing a result's response with its owner's: the ALLOW baseline row of the same target and data.
 * Display only: never changes a verdict.
 */
public final class OwnerDiff {
    private OwnerDiff() { }

    /** Project extension-data key of the user's ignore rules (same JSON format as Manual Compare's). */
    public static final String STORAGE_KEY = "corestra.access.diff.ignore";

    /** The first ALLOW row with the same target and data as {@code row}; empty for an ALLOW row itself. */
    public static Optional<AccessTestCase> ownerRow(AccessTestCase row, List<AccessTestCase> rows) {
        if (row.expected() == ExpectedResult.ALLOW) return Optional.empty();
        String key = BaselineVerdictReconciler.baselineKey(row);
        return rows.stream().filter(r -> r.expected() == ExpectedResult.ALLOW && !r.id().equals(row.id())
                && BaselineVerdictReconciler.baselineKey(r).equals(key)).findFirst();
    }

    /** True when the diff is worth computing unasked: a DENY row whose response was 2xx. */
    public static boolean automatic(AccessTestCase row, String responseRaw) {
        int status = parse(responseRaw).status();
        return row.expected() == ExpectedResult.DENY && status >= 200 && status < 300;
    }

    public static ResponseDiff.Result diff(String ownerResponseRaw, String responseRaw, DiffIgnoreRules rules) {
        return ResponseDiff.diff(parse(ownerResponseRaw), parse(responseRaw), rules);
    }

    /** Not-ignored differences: JSON leaves (or the whole non-JSON body as one), headers and the status. */
    public static int differences(ResponseDiff.Result diff) {
        long fields = diff.json()
                ? diff.fields().stream().filter(f -> !f.ignored() && f.change() != ResponseDiff.Change.SAME).count()
                : diff.bodiesIdentical() ? 0 : 1;
        long headers = diff.headers().stream().filter(h -> !h.ignored() && h.change() != ResponseDiff.Change.SAME).count();
        return (int) (fields + headers + (diff.refStatus() == diff.otherStatus() ? 0 : 1));
    }

    /** "same as owner" or "differs in N field(s)". */
    public static String summary(ResponseDiff.Result diff) {
        int n = differences(diff);
        return n == 0 ? "same as owner" : "differs in " + n + (n == 1 ? " field" : " fields");
    }

    /** Ignore rules learned from repeated identical requests; {@code statusVaries} when even the status changed. */
    public record Learned(List<DiffIgnoreRules.Rule> rules, boolean statusVaries) { }

    /**
     * Rules for the fields and headers that differ between responses to the same request (first sample vs each
     * other one). Fields {@code current} already ignores are skipped; array positions become {@code [*]}.
     */
    public static Learned noisyRules(List<String> samples, DiffIgnoreRules current) {
        Set<String> paths = new LinkedHashSet<>(), headers = new LinkedHashSet<>();
        boolean statusVaries = false;
        for (int i = 1; i < samples.size(); i++) {
            ResponseDiff.Result diff = diff(samples.getFirst(), samples.get(i), current);
            statusVaries |= diff.refStatus() != diff.otherStatus();
            diff.fields().stream().filter(f -> !f.ignored() && f.change() != ResponseDiff.Change.SAME)
                    .forEach(f -> paths.add(f.path().replaceAll("\\[(?:\\d+|[^'\\]][^\\]]*=[^\\]]*)]", "[*]")));
            diff.headers().stream().filter(h -> !h.ignored() && h.change() != ResponseDiff.Change.SAME)
                    .forEach(h -> headers.add(h.name()));
        }
        List<DiffIgnoreRules.Rule> rules = new ArrayList<>();
        for (String path : paths) {
            try { rules.add(new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.JSON_PATH, path, false).validated()); }
            catch (IllegalArgumentException notAPath) { /* odd keys such as $['a b'][*] that JSONPath refuses: left to the user */ }
        }
        if (!headers.isEmpty()) rules.add(new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.HEADER, String.join(", ", headers), false));
        return new Learned(List.copyOf(rules), statusVaries);
    }

    private static RawHttpMessage parse(String raw) {
        return RawHttpMessage.parse(raw == null ? null : raw.getBytes(StandardCharsets.UTF_8));
    }
}
