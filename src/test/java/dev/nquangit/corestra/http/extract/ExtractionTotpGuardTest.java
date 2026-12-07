package dev.nquangit.corestra.http.extract;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A TOTP code must never be stored by an extractor: it would expire before use. */
class ExtractionTotpGuardTest {
    @Test
    void extractionWithTotpTransformFails() {
        ExtractRule rule = new ExtractRule("r", "Secret", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.BODY_TEXT, "", "otp", List.of("trim", "TOTP:8"));
        ExtractionResult result = new ExtractionService().extract(rule, null,
                new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of(), "GEZDGNBVGY3TQOJQ"));

        assertFalse(result.isSuccess());
        assertTrue(result.failureReason().contains("only allowed where a value is sent"), result.failureReason());
    }
}
