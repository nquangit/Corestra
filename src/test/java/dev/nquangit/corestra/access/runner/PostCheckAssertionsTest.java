package dev.nquangit.corestra.access.runner;

import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.nquangit.corestra.access.evaluate.EvaluationResult;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.AssertionType;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.ResponseAssertion;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionResult;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionType;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostCheckAssertionsTest {
    private static final String ITEMS = "HTTP/1.1 200 OK\nX-State: archived-2\n\n"
            + "{\"items\":[{\"status\":\"OPEN\"},{\"status\":\"DELETED\"}]}";

    @Test
    void jsonEqualsPassesWhenAnyMatchEqualsAndNotEqualsWhenNoneDoes() {
        assertTrue(passes(PostCheckAssertionType.JSON_PATH_EQUALS, "items[*].status", "DELETED"));
        assertFalse(passes(PostCheckAssertionType.JSON_PATH_EQUALS, "items[*].status", "CLOSED"));
        assertFalse(passes(PostCheckAssertionType.JSON_PATH_NOT_EQUALS, "items[*].status", "DELETED"));
        assertTrue(passes(PostCheckAssertionType.JSON_PATH_NOT_EQUALS, "items[*].status", "CLOSED"));
        assertFalse(passes(PostCheckAssertionType.JSON_PATH_NOT_EQUALS, "missing", "CLOSED"));
    }

    @Test
    void regexAssertionsSearchBodyHeaderAndEveryJsonMatch() {
        assertTrue(passes(PostCheckAssertionType.BODY_MATCHES_REGEX, "", "DEL\\w+"));
        assertTrue(passes(PostCheckAssertionType.HEADER_VALUE_MATCHES_REGEX, "X-State", "^archived-\\d$"));
        assertTrue(passes(PostCheckAssertionType.JSON_PATH_MATCHES_REGEX, "items[*].status", "^DEL"));
        assertFalse(passes(PostCheckAssertionType.JSON_PATH_MATCHES_REGEX, "items[*].status", "^X"));
        assertFalse(passes(PostCheckAssertionType.BODY_MATCHES_REGEX, "", "("));
    }

    @Test
    void jsonAssertionsReadXssiPrefixedBodiesAndFailOnBodiesThatAreNotJson() {
        PostCheckAssertion exists = assertion(PostCheckAssertionType.JSON_PATH_EXISTS, "id", "");
        assertTrue(PostCheckAssertions.evaluate(List.of(exists), 200, "HTTP/1.1 200 OK\n\n)]}'\n{\"id\":1}")
                .getFirst().passed());
        PostCheckAssertionResult html = PostCheckAssertions.evaluate(List.of(exists), 200,
                "HTTP/1.1 200 OK\n\n<html></html>").getFirst();
        assertFalse(html.passed());
        assertTrue(html.reason().contains("not JSON"));
    }

    @Test
    void failedRowAssertionMakesDenyRowSuspiciousAndAllowRowReview() {
        EvaluationResult ok = new EvaluationResult(Verdict.OK, "Denied as expected with status 403", List.of());
        ResponseAssertion assertion = new ResponseAssertion("a-1", "No account data", AssertionType.BODY_NOT_CONTAINS,
                "", "DELETED", true);

        EvaluationResult deny = PostCheckAssertions.rowChecked(ok, row(ExpectedResult.DENY, assertion), 200, ITEMS);
        EvaluationResult allow = PostCheckAssertions.rowChecked(ok, row(ExpectedResult.ALLOW, assertion), 200, ITEMS);

        assertEquals(Verdict.SUSPICIOUS, deny.verdict());
        assertTrue(deny.reason().contains("No account data"), deny.reason());
        assertEquals(Verdict.REVIEW, allow.verdict());
    }

    @Test
    void passingAndCustomRowAssertionsKeepTheVerdict() {
        EvaluationResult ok = new EvaluationResult(Verdict.OK, "Allowed", List.of());
        ResponseAssertion json = new ResponseAssertion("a-1", "Has open item", AssertionType.JSON_PATH,
                "items[*].status", "OPEN", true);
        ResponseAssertion custom = new ResponseAssertion("a-2", "Manual", AssertionType.CUSTOM, "", "", true);

        assertSame(ok, PostCheckAssertions.rowChecked(ok, row(ExpectedResult.ALLOW, json), 200, ITEMS));
        EvaluationResult withCustom = PostCheckAssertions.rowChecked(ok, row(ExpectedResult.ALLOW, custom), 200, ITEMS);
        assertEquals(Verdict.OK, withCustom.verdict());
        assertTrue(withCustom.warnings().getFirst().contains("CUSTOM"));
    }

    @Test
    void regexAssertionTypesSurviveAJsonRoundTrip() throws Exception {
        JsonMapper mapper = JsonMapper.builder().build();
        for (AssertionType type : List.of(AssertionType.BODY_MATCHES_REGEX, AssertionType.HEADER_MATCHES_REGEX,
                AssertionType.JSON_PATH_MATCHES_REGEX)) {
            ResponseAssertion assertion = new ResponseAssertion("a", "A", type, "x", "^y", true);
            assertEquals(type, mapper.readValue(mapper.writeValueAsString(assertion), ResponseAssertion.class).type());
        }
        for (PostCheckAssertionType type : List.of(PostCheckAssertionType.BODY_MATCHES_REGEX,
                PostCheckAssertionType.HEADER_VALUE_MATCHES_REGEX, PostCheckAssertionType.JSON_PATH_MATCHES_REGEX)) {
            PostCheckAssertion assertion = assertion(type, "x", "^y");
            assertEquals(type, mapper.readValue(mapper.writeValueAsString(assertion), PostCheckAssertion.class).type());
        }
    }

    private static boolean passes(PostCheckAssertionType type, String expression, String expected) {
        return PostCheckAssertions.evaluate(List.of(assertion(type, expression, expected)), 200, ITEMS)
                .getFirst().passed();
    }

    private static PostCheckAssertion assertion(PostCheckAssertionType type, String expression, String expected) {
        return new PostCheckAssertion("p-1", "Check", true, type, expression, expected, false);
    }

    private static AccessTestCase row(ExpectedResult expected, ResponseAssertion assertion) {
        return new AccessTestCase("case-1", "Row", "template-1", "flow-1", "step-1", SetupConfig.none(),
                new TargetBinding("auth-1", "", "", ""), expected, "", List.of(assertion), List.of(),
                true, RunStatus.PENDING, 0L);
    }
}
