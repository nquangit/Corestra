package dev.nquangit.corestra.access.evaluate;

import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BasicResultEvaluatorTest {
    private final BasicResultEvaluator evaluator = new BasicResultEvaluator();

    @Test
    void denyExpectedEvaluatesDeniedAndAllowedStatuses() {
        assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.DENY, 403).verdict());
        assertEquals(Verdict.SUSPICIOUS, evaluator.evaluate(ExpectedResult.DENY, 200).verdict());
    }

    @Test
    void allowExpectedEvaluatesAllowedAndDeniedStatuses() {
        assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.ALLOW, 200).verdict());
        assertEquals(Verdict.SUSPICIOUS, evaluator.evaluate(ExpectedResult.ALLOW, 403).verdict());
    }

    @Test
    void redirectsAndServerErrorsUseReviewAndErrorVerdicts() {
        assertEquals(Verdict.REVIEW, evaluator.evaluate(ExpectedResult.ALLOW, 302).verdict());
        assertEquals(Verdict.ERROR, evaluator.evaluate(ExpectedResult.DENY, 500).verdict());
    }

    @Test
    void nullProfileKeepsStatusOnlyBehavior() {
        EvaluationResult result = evaluator.evaluate(
                ExpectedResult.DENY,
                200,
                raw(200, "{\"errorCode\":\"ACCESS_DENIED\"}"),
                null);

        assertEquals(Verdict.SUSPICIOUS, result.verdict());
    }

    @Test
    void denyIndicatorCanTreatHttp200BusinessErrorAsDenyOk() {
        EvaluationProfile profile = profile(
                List.of(),
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "errorCode", "ACCESS_DENIED")),
                List.of(),
                List.of());

        EvaluationResult result = evaluator.evaluate(
                ExpectedResult.DENY,
                200,
                raw(200, "{\"errorCode\":\"ACCESS_DENIED\"}"),
                profile);

        assertEquals(Verdict.OK, result.verdict());
    }

    @Test
    void allowIndicatorCanTreatHttp200WrapperSuccessAsAllowOk() {
        EvaluationProfile profile = profile(
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "success", "true")),
                List.of(),
                List.of(),
                List.of());

        EvaluationResult result = evaluator.evaluate(
                ExpectedResult.ALLOW,
                200,
                raw(200, "{\"success\":true,\"data\":{\"id\":\"acct-1\"}}"),
                profile);

        assertEquals(Verdict.OK, result.verdict());
    }

    @Test
    void denyIndicatorsTakePrecedenceOverAllowIndicators() {
        EvaluationProfile profile = profile(
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "success", "true")),
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "errorCode", "ACCESS_DENIED")),
                List.of(),
                List.of());

        EvaluationResult result = evaluator.evaluate(
                ExpectedResult.ALLOW,
                200,
                raw(200, "{\"success\":true,\"errorCode\":\"ACCESS_DENIED\"}"),
                profile);

        assertEquals(Verdict.SUSPICIOUS, result.verdict());
    }

    @Test
    void maskedExpectedResultDetectsSensitiveLeakageAndAcceptsMaskedOrAbsentFields() {
        EvaluationProfile profile = profile(
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "success", "true")),
                List.of(),
                List.of(new SensitiveFieldRule("sensitive-1", "SSN", true, "user.ssn")),
                List.of(new MaskingRule("mask-1", "Masked SSN", true, "user.ssn", "\\*+")));

        assertEquals(Verdict.SUSPICIOUS, evaluator.evaluate(
                ExpectedResult.MASKED,
                200,
                raw(200, "{\"success\":true,\"user\":{\"ssn\":\"123-45-6789\"}}"),
                profile).verdict());
        assertEquals(Verdict.OK, evaluator.evaluate(
                ExpectedResult.MASKED,
                200,
                raw(200, "{\"success\":true,\"user\":{\"ssn\":\"******\"}}"),
                profile).verdict());
        assertEquals(Verdict.OK, evaluator.evaluate(
                ExpectedResult.MASKED,
                200,
                raw(200, "{\"success\":true,\"user\":{}}"),
                profile).verdict());
    }

    @Test
    void sensitiveFieldInsideJsonArrayIsDetectedAsLeak() {
        EvaluationProfile profile = profile(
                List.of(),
                List.of(),
                List.of(new SensitiveFieldRule("sensitive-1", "SSN", true, "ssn")),
                List.of(new MaskingRule("mask-1", "Masked SSN", true, "ssn", "\\*+")));

        assertEquals(Verdict.SUSPICIOUS, evaluator.evaluate(
                ExpectedResult.MASKED, 200, raw(200, "[{\"ssn\":\"******\"},{\"ssn\":\"123-45-6789\"}]"), profile).verdict());
        assertEquals(Verdict.OK, evaluator.evaluate(
                ExpectedResult.MASKED, 200, raw(200, "[{\"ssn\":\"******\"},{\"ssn\":\"***\"}]"), profile).verdict());
    }

    @Test
    void jsonPathsSupportIndexesWildcardsAndDollarPrefix() {
        String response = raw(200, "{\"data\":{\"items\":[{\"id\":\"a\",\"owner\":\"u1\"},{\"id\":\"b\",\"owner\":\"u2\"}]}}");

        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EQUALS, "data.items[1].id", "b"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EQUALS, "$.data.items[*].owner", "u2"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EQUALS, "data.items.0.id", "a"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EXISTS, "data.items.owner", ""), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_NOT_EXISTS, "data.items[5].id", ""), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EXISTS, "$[0].id", ""),
                raw(200, "[{\"id\":1}]"));
    }

    @Test
    void bodyHeaderStatusAndJsonExistenceIndicatorsAreSupported() {
        String response = "HTTP/1.1 200 OK\nX-Result: wrapped-success\n\n{\"success\":true,\"data\":{\"id\":\"acct-1\"}}";

        assertAllowIndicatorMatches(indicator(IndicatorType.STATUS_CODE_IN, "", "200-204"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.HEADER_EXISTS, "X-Result", ""), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.HEADER_VALUE_CONTAINS, "X-Result", "wrapped"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.BODY_CONTAINS, "", "success"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.BODY_NOT_CONTAINS, "", "password"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_EXISTS, "data.id", ""), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_NOT_EXISTS, "data.password", ""), response);
    }

    @Test
    void jsonBehindXssiPrefixOrJsonpCallbackIsRead() {
        EvaluationProfile profile = profile(List.of(),
                List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "error", "FORBIDDEN")), List.of(), List.of());

        for (String body : List.of(")]}',\n{\"error\":\"FORBIDDEN\"}", ")]}'{\"error\":\"FORBIDDEN\"}",
                "while(1);{\"error\":\"FORBIDDEN\"}", "for(;;);{\"error\":\"FORBIDDEN\"}",
                "cb_1({\"error\":\"FORBIDDEN\"});")) {
            assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.DENY, 200, raw(200, body), profile).verdict(), body);
        }
    }

    @Test
    void gzipAndDeflateBodiesAreDecoded() throws Exception {
        EvaluationProfile profile = profile(List.of(indicator(IndicatorType.JSON_PATH_EQUALS, "ok", "true")),
                List.of(), List.of(), List.of());
        byte[] json = "{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream gzip = new java.io.ByteArrayOutputStream();
        try (var out = new java.util.zip.GZIPOutputStream(gzip)) {
            out.write(json);
        }
        java.io.ByteArrayOutputStream deflate = new java.io.ByteArrayOutputStream();
        try (var out = new java.util.zip.DeflaterOutputStream(deflate)) {
            out.write(json);
        }

        for (var encoded : java.util.Map.of("gzip", gzip.toByteArray(), "deflate", deflate.toByteArray()).entrySet()) {
            String response = "HTTP/1.1 200 OK\nContent-Encoding: " + encoded.getKey() + "\n\n"
                    + new String(encoded.getValue(), java.nio.charset.StandardCharsets.ISO_8859_1);
            assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.ALLOW, 200, response, profile).verdict(),
                    encoded.getKey());
        }
    }

    @Test
    void bodyThatIsNotJsonNeverReadsAsJsonValueAbsent() {
        EvaluationProfile profile = profile(List.of(),
                List.of(indicator(IndicatorType.JSON_PATH_NOT_EXISTS, "data", "")), List.of(), List.of());

        EvaluationResult result = evaluator.evaluate(ExpectedResult.DENY, 200,
                raw(200, "<html><body>Your account</body></html>"), profile);

        assertEquals(Verdict.REVIEW, result.verdict());
        assertTrue(result.reason().contains("not JSON"), result.reason());
    }

    @Test
    void deniedHtmlPageFallsBackToTheStatusEvenWithJsonIndicators() {
        EvaluationProfile profile = profile(List.of(indicator(IndicatorType.JSON_PATH_EXISTS, "data", "")),
                List.of(indicator(IndicatorType.JSON_PATH_NOT_EXISTS, "data", "")), List.of(), List.of());

        assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.DENY, 403,
                raw(403, "<html><body>Request blocked</body></html>"), profile).verdict());
    }

    @Test
    void maskedRowWithABodyThatIsNotJsonIsReview() {
        EvaluationProfile profile = profile(List.of(), List.of(),
                List.of(new SensitiveFieldRule("sensitive-1", "SSN", true, "user.ssn")), List.of());

        assertEquals(Verdict.REVIEW, evaluator.evaluate(ExpectedResult.MASKED, 200,
                raw(200, "<pre>ssn 123-45-6789</pre>"), profile).verdict());
    }

    @Test
    void aMatchingTextIndicatorStillDecidesForABodyThatIsNotJson() {
        EvaluationProfile profile = profile(List.of(indicator(IndicatorType.JSON_PATH_EXISTS, "data", "")),
                List.of(indicator(IndicatorType.BODY_CONTAINS, "", "Forbidden")), List.of(), List.of());

        assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.DENY, 200,
                raw(200, "<h1>Forbidden</h1>"), profile).verdict());
    }

    @Test
    void regexIndicatorsSearchBodyHeaderAndEveryJsonMatch() {
        String response = "HTTP/1.1 200 OK\nX-Role: tenant-admin\n\n{\"items\":[{\"id\":\"a1\"},{\"id\":\"B-42\"}]}";

        assertAllowIndicatorMatches(indicator(IndicatorType.BODY_MATCHES_REGEX, "", "B-\\d+"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.HEADER_VALUE_MATCHES_REGEX, "X-Role", "^tenant-"), response);
        assertAllowIndicatorMatches(indicator(IndicatorType.JSON_PATH_MATCHES_REGEX, "items[*].id", "^B-\\d+$"), response);
        EvaluationResult invalid = evaluator.evaluate(ExpectedResult.ALLOW, 200, response,
                profile(List.of(indicator(IndicatorType.BODY_MATCHES_REGEX, "", "(")), List.of(), List.of(), List.of()));
        assertTrue(invalid.warnings().stream().anyMatch(warning -> warning.contains("regex in indicator")));
    }

    @Test
    void regexIndicatorTypesSurviveAJsonRoundTrip() throws Exception {
        var mapper = com.fasterxml.jackson.databind.json.JsonMapper.builder().build();
        for (IndicatorType type : List.of(IndicatorType.BODY_MATCHES_REGEX, IndicatorType.HEADER_VALUE_MATCHES_REGEX,
                IndicatorType.JSON_PATH_MATCHES_REGEX)) {
            ResponseIndicator indicator = indicator(type, "a", "^b");
            ResponseIndicator read = mapper.readValue(mapper.writeValueAsString(indicator), ResponseIndicator.class);
            assertEquals(type, read.type());
            assertEquals("^b", read.expectedValue());
        }
    }

    private static EvaluationProfile profile(
            List<ResponseIndicator> allowIndicators,
            List<ResponseIndicator> denyIndicators,
            List<SensitiveFieldRule> sensitiveFieldRules,
            List<MaskingRule> maskingRules) {
        return new EvaluationProfile(
                "profile-1",
                "Profile",
                true,
                allowIndicators,
                denyIndicators,
                sensitiveFieldRules,
                maskingRules);
    }

    private static ResponseIndicator indicator(IndicatorType type, String selector, String expectedValue) {
        return new ResponseIndicator(
                "indicator-" + type.name(),
                type.name(),
                true,
                type,
                selector,
                expectedValue);
    }

    private void assertAllowIndicatorMatches(ResponseIndicator indicator, String rawResponse) {
        EvaluationProfile profile = profile(List.of(indicator), List.of(), List.of(), List.of());

        assertEquals(Verdict.OK, evaluator.evaluate(ExpectedResult.ALLOW, 200, rawResponse, profile).verdict());
    }

    private static String raw(int statusCode, String body) {
        return "HTTP/1.1 " + statusCode + " OK\n\n" + body;
    }
}
