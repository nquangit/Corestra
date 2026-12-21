package dev.nquangit.corestra.ui.watch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.http.diff.ResponseDiff;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Swing-free probe body diff for the Watch console: JSON by path (Manual Testing's {@link ResponseDiff}, no
 * second JSON walker) and raw by line (JSON bodies are pretty-printed first so one-line JSON still diffs by line).
 */
public final class WatchBodyDiff {
    // Exact decimals so pretty-printing keeps 1250.00 as written.
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
    /** Largest middle section (after common prefix/suffix) diffed line by line: rows × columns of the LCS table. */
    static final long MAX_LCS_CELLS = 1_000_000;
    private static final Pattern ID_SEGMENT = Pattern.compile("\\[([A-Za-z_$][A-Za-z0-9_$]*)=([^\\]]*)]");

    private WatchBodyDiff() {
    }

    /** One line of a raw diff: {@code '+'} only in B, {@code '-'} only in A, {@code ' '} in both. */
    public record Line(char mark, String text) { }

    /**
     * JSON fields that differ (SAME rows dropped); empty with {@code json=false} when either body is not JSON.
     *
     * @param a older body
     * @param b newer body
     * @return diff
     */
    public static ResponseDiff.Result json(String a, String b) {
        return ResponseDiff.diff(message(a), message(b), ManualIgnoreRules.builtIn());
    }

    /**
     * Changed fields of a JSON diff (ignore flags are not applied: Watch shows every change).
     *
     * @param result diff
     * @return fields whose change is not SAME
     */
    public static List<ResponseDiff.Field> changes(ResponseDiff.Result result) {
        return result.fields().stream().filter(f -> f.change() != ResponseDiff.Change.SAME).toList();
    }

    /**
     * Line diff of two bodies.
     *
     * @param a older body
     * @param b newer body
     * @return lines in order
     */
    public static List<Line> lines(String a, String b) {
        String[] left = pretty(a).split("\r?\n", -1), right = pretty(b).split("\r?\n", -1);
        int start = 0;
        while (start < left.length && start < right.length && left[start].equals(right[start])) start++;
        int endA = left.length, endB = right.length;
        while (endA > start && endB > start && left[endA - 1].equals(right[endB - 1])) { endA--; endB--; }
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < start; i++) out.add(new Line(' ', left[i]));
        int n = endA - start, m = endB - start;
        if ((long) n * m > MAX_LCS_CELLS) {
            // shortcut: a huge middle section is shown as removed-then-added, not aligned line by line.
            for (int i = start; i < endA; i++) out.add(new Line('-', left[i]));
            for (int j = start; j < endB; j++) out.add(new Line('+', right[j]));
        } else {
            int[][] lcs = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--)
                for (int j = m - 1; j >= 0; j--)
                    lcs[i][j] = left[start + i].equals(right[start + j]) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            int i = 0, j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && left[start + i].equals(right[start + j])) { out.add(new Line(' ', left[start + i])); i++; j++; }
                else if (i < n && (j == m || lcs[i + 1][j] >= lcs[i][j + 1])) out.add(new Line('-', left[start + i++]));
                else out.add(new Line('+', right[start + j++]));
            }
        }
        for (int i = endA; i < left.length; i++) out.add(new Line(' ', left[i]));
        return out;
    }

    /**
     * Turns a {@link ResponseDiff} field path into a selector a JSON_SELECTOR observation accepts: id-keyed array
     * segments ({@code [id=9913]}) become filters ({@code [?(@.id==9913 || @.id=='9913')]}).
     *
     * @param path diff path
     * @return selector
     */
    public static String selector(String path) {
        Matcher matcher = ID_SEGMENT.matcher(path);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1), value = matcher.group(2).replace("'", "\\'");
            String filter = value.matches("-?\\d+(\\.\\d+)?")
                    ? "[?(@." + key + "==" + value + " || @." + key + "=='" + value + "')]"
                    : "[?(@." + key + "=='" + value + "')]";
            matcher.appendReplacement(out, Matcher.quoteReplacement(filter));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static RawHttpMessage message(String body) {
        return new RawHttpMessage("HTTP/1.1 200", List.of(), (body == null ? "" : body).getBytes(StandardCharsets.UTF_8));
    }

    private static String pretty(String body) {
        String text = body == null ? "" : body;
        String trimmed = text.stripLeading();
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return text;
        try {
            JsonNode node = JSON.readTree(text);
            return node == null ? text : JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (Exception notJson) {
            return text;
        }
    }
}
