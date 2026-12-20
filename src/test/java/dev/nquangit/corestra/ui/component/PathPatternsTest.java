package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.ui.component.PathPatterns.Kind;
import dev.nquangit.corestra.ui.component.PathPatterns.Row;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathPatternsTest {
    @Test
    void defaultRegexIsTheTwoDefaultRowsBothWays() {
        List<Row> rows = PathPatterns.split(LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX);
        assertEquals(PathPatterns.DEFAULT_ROWS, rows);
        assertTrue(rows.stream().allMatch(Row::isDefault));
        assertEquals(LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX, PathPatterns.join(rows));
    }

    @Test
    void joinThenSplitIsIdentityForEveryKind() {
        List<Row> rows = List.of(
                new Row(true, "(log|sign)[-_]?(out|off)", Kind.REGEX),
                new Row(true, "revoke", Kind.CONTAINS),
                new Row(true, "/api/session/end", Kind.PREFIX),
                new Row(true, "a.b(c)", Kind.CONTAINS),
                new Row(true, "weird\\Etext", Kind.CONTAINS),
                new Row(true, "x|y[)]", Kind.REGEX));
        String joined = PathPatterns.join(rows);
        assertTrue(joined.startsWith("(?i)(?:"), joined);
        assertEquals(rows, PathPatterns.split(joined));
        new LiveResendPolicy(List.of(), joined); // compiles
    }

    @Test
    void joinedRegexMatchesLikeTheRows() {
        List<Row> rows = List.of(new Row(true, "/api/session/end", Kind.PREFIX), new Row(true, "a.b", Kind.CONTAINS));
        LiveResendPolicy policy = new LiveResendPolicy(List.of(), PathPatterns.join(rows));
        assertTrue(policy.ignores("/API/Session/End?x=1"));
        assertFalse(policy.ignores("/v1/api/session/end"), "prefix is anchored");
        assertTrue(policy.ignores("/q?A.B=1"));
        assertFalse(policy.ignores("/q?axb=1"), "contains is literal");
        assertEquals(0, PathPatterns.firstMatch(rows, "/api/session/end"));
        assertEquals(1, PathPatterns.firstMatch(rows, "/x/a.b"));
        assertEquals(-1, PathPatterns.firstMatch(rows, "/other"));
    }

    @Test
    void legacyRegexBecomesOneAdvancedRowStoredVerbatim() {
        String legacy = "(?i)/bye|/logout$";
        List<Row> rows = PathPatterns.split(legacy);
        assertEquals(List.of(new Row(true, legacy, Kind.ADVANCED)), rows);
        assertEquals(legacy, PathPatterns.join(rows));
        assertEquals(List.of(new Row(true, "^/exit", Kind.ADVANCED)), PathPatterns.split("^/exit"));
    }

    @Test
    void emptyMeansNoneAndDisabledOrBlankRowsAreDropped() {
        assertEquals(List.of(), PathPatterns.split(""));
        assertEquals(List.of(), PathPatterns.split(null));
        assertEquals("", PathPatterns.join(List.of()));
        assertEquals("", PathPatterns.join(List.of(new Row(false, "revoke", Kind.CONTAINS), new Row(true, " ", Kind.REGEX))));
        List<Row> oneOff = List.of(PathPatterns.DEFAULT_ROWS.get(0), PathPatterns.DEFAULT_ROWS.get(1).withEnabled(false));
        String joined = PathPatterns.join(oneOff);
        assertEquals("(?i)(?:(log|sign)[-_]?(out|off))", joined);
        List<Row> back = PathPatterns.split(joined);
        assertEquals(List.of(PathPatterns.DEFAULT_ROWS.get(0)), back);
        assertTrue(back.getFirst().isDefault());
    }

    @Test
    void advancedRowMixedWithOthersIsWrappedAndInvalidRowsAreReported() {
        String joined = PathPatterns.join(List.of(new Row(true, "/a$", Kind.ADVANCED), new Row(true, "b", Kind.CONTAINS)));
        assertEquals("(?i)(?:/a$)|(?:\\Qb\\E)", joined);
        assertNotNull(PathPatterns.error(new Row(true, "(", Kind.REGEX)));
        assertNull(PathPatterns.error(new Row(true, "(", Kind.CONTAINS)));
        assertEquals(-1, PathPatterns.firstMatch(List.of(new Row(true, "(", Kind.REGEX)), "("));
    }
}
