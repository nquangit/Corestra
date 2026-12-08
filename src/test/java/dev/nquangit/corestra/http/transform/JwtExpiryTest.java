package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class JwtExpiryTest {
    private static final long NOW = 1_700_000_000_000L;
    private static final long NOW_SECONDS = NOW / 1_000L;

    @AfterEach
    void reset() {
        JwtExpiry.reset();
    }

    @Test
    void plansLongAndShortLivedTokensWithoutDependingOnEnabledFlag() {
        assertFalse(JwtExpiry.enabled());
        assertEquals(NOW + 3_570_000L, refresh(jwt("{\"exp\":" + (NOW_SECONDS + 3_600L) + "}")));
        assertEquals(NOW + 48_000L, refresh(jwt("{\"exp\":" + (NOW_SECONDS + 60L) + "}")));
    }

    @Test
    void acceptsBearerPrefixIgnoringCase() {
        String token = jwt("{\"exp\":" + (NOW_SECONDS + 60L) + "}");

        assertEquals(NOW + 48_000L, refresh("  bEaReR   " + token + "  "));
    }

    @Test
    void rejectsMalformedOrUnsupportedTokens() {
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(List.of("not-a-jwt"), NOW));
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(
                List.of(jwt("{\"exp\":" + (NOW_SECONDS + 60L) + "}", "{\"typ\":\"JWT\"}")), NOW));
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(List.of(jwt("{\"sub\":\"alice\"}")), NOW));
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(
                List.of(jwt("{\"exp\":\"" + (NOW_SECONDS + 60L) + "\"}")), NOW));
    }

    @Test
    void rejectsExpiredAndTooSoonTokensToPreventLoginLoops() {
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(
                List.of(jwt("{\"exp\":" + (NOW_SECONDS - 1L) + "}")), NOW));
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(
                List.of(jwt("{\"exp\":" + (NOW_SECONDS + 11L) + "}")), NOW));
    }

    @Test
    void selectsEarliestUsableTokenAndIgnoresExpiredOnes() {
        String sixtySeconds = jwt("{\"exp\":" + (NOW_SECONDS + 60L) + "}");
        String twoMinutes = jwt("{\"exp\":" + (NOW_SECONDS + 120L) + "}");
        String expired = jwt("{\"exp\":" + (NOW_SECONDS - 60L) + "}");

        assertEquals(NOW + 48_000L, refresh(twoMinutes, sixtySeconds));
        assertEquals(NOW + 48_000L, refresh(expired, sixtySeconds));
    }

    @Test
    void usesIatLifetimeToCorrectAServerClockRunningFast() {
        String payload = "{\"iat\":" + (NOW_SECONDS + 600L)
                + ",\"exp\":" + (NOW_SECONDS + 4_200L) + "}";

        assertEquals(NOW + 3_570_000L, refresh(jwt(payload)));
    }

    @Test
    void acceptsFractionalExpAndRejectsValuesThatCannotFitEpochMillis() {
        assertEquals(NOW + 48_400L,
                refresh(jwt("{\"exp\":" + (NOW_SECONDS + 60L) + ".5}")));
        assertEquals(OptionalLong.empty(),
                JwtExpiry.refreshAt(List.of(jwt("{\"exp\":1e309}")), NOW));
    }

    @Test
    void ignoresNullBlankAndOversizedValues() {
        assertEquals(OptionalLong.empty(), JwtExpiry.refreshAt(
                Arrays.asList(null, "", " ", "a".repeat(JwtExpiry.MAX_VALUE_LENGTH + 1)), NOW));
    }

    @Test
    void combineOnlyShortensExistingExpiry() {
        OptionalLong jwt = OptionalLong.of(NOW + 48_000L);

        assertEquals(NOW + 48_000L, JwtExpiry.combine(0L, jwt));
        assertEquals(NOW + 30_000L, JwtExpiry.combine(NOW + 30_000L, jwt));
        assertEquals(NOW + 48_000L, JwtExpiry.combine(NOW + 60_000L, jwt));
        assertEquals(NOW + 60_000L, JwtExpiry.combine(NOW + 60_000L, OptionalLong.empty()));
    }

    private static long refresh(String... values) {
        return JwtExpiry.refreshAt(List.of(values), NOW).orElseThrow();
    }

    private static String jwt(String payload) {
        return jwt(payload, "{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
    }

    private static String jwt(String payload, String header) {
        return encode(header) + "." + encode(payload) + ".sig";
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void referencedValuesKeepsOnlyKeysUsedByTemplates() {
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        values.put("accessToken", "A");
        values.put("idToken", "I");
        values.put("token", "T");
        values.put("csrf", "C");
        assertEquals(List.of("A", "T"), JwtExpiry.referencedValues(values,
                List.of("Bearer {{auth.accessToken}}", "{{ token | trim }}", "x-{{accessTokenX}}")));
        assertEquals(List.of(), JwtExpiry.referencedValues(values, List.of()));
    }
}
