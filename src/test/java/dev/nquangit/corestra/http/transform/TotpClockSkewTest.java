package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpClockSkewTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final String HOST = "api.example";
    private static final long NOW = Instant.parse("2026-12-08T10:00:00.500Z").toEpochMilli();

    @BeforeEach
    void setUp() {
        TotpClockSkew.reset();
        TotpReplayGuard.reset();
    }

    @AfterEach
    void tearDown() {
        TotpClockSkew.reset();
        TotpReplayGuard.reset();
    }

    @Test
    void disabledSkewPassesThroughWithoutLearning() {
        TotpClockSkew.observe(HOST, dateForSample(NOW, 30_000L), false, NOW);

        assertFalse(TotpClockSkew.offset(HOST, NOW).isPresent());
        long corrected = TotpClockSkew.forHost(HOST, () -> TotpClockSkew.correct(NOW));
        assertEquals(NOW, corrected);
    }

    @Test
    void estimatesOffsetFromOneDateHeaderSample() {
        TotpClockSkew.setEnabled(true);
        long receivedAt = Instant.parse("2026-12-08T10:00:00Z").toEpochMilli();

        TotpClockSkew.observe(HOST, "Tue, 08 Dec 2026 10:00:30 GMT", false, receivedAt);

        assertEquals(30_500L, TotpClockSkew.offset(HOST, receivedAt).orElseThrow());
    }

    @Test
    void usesMedianOfFiveSamplesToRejectAnOutlier() {
        TotpClockSkew.setEnabled(true);

        observeSamples(HOST, 10_000L, 11_000L, 12_000L, 13_000L, 500_000L);

        assertEquals(12_000L, TotpClockSkew.offset(HOST, NOW).orElseThrow());
    }

    @Test
    void averagesTheMiddlePairForAnEvenNumberOfSamples() {
        TotpClockSkew.setEnabled(true);

        observeSamples(HOST, 1_000L, 3_000L, 7_000L, 9_000L);

        assertEquals(5_000L, TotpClockSkew.offset(HOST, NOW).orElseThrow());
    }

    @Test
    void ignoresInvalidCachedAndImplausibleSamples() {
        TotpClockSkew.setEnabled(true);

        TotpClockSkew.observe(HOST, null, false, NOW);
        TotpClockSkew.observe(HOST, "", false, NOW);
        TotpClockSkew.observe(HOST, "not a date", false, NOW);
        TotpClockSkew.observe(HOST, dateForSample(NOW, 30_000L), true, NOW);
        TotpClockSkew.observe(HOST, dateForSample(NOW, 601_500L), false, NOW);

        assertFalse(TotpClockSkew.offset(HOST, NOW).isPresent());
    }

    @Test
    void correctsOnlyOffsetsAtOrAboveTheThreshold() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe("near.example", dateForSample(NOW, 4_000L), false, NOW);
        TotpClockSkew.observe("far.example", dateForSample(NOW, 6_000L), false, NOW);

        long near = TotpClockSkew.forHost("near.example", () -> TotpClockSkew.correct(NOW));
        long far = TotpClockSkew.forHost("far.example", () -> TotpClockSkew.correct(NOW));
        assertEquals(NOW, near);
        assertEquals(NOW + 6_000L, far);
    }

    @Test
    void isolatesHostsAndNormalizesCasePortsAndBracketedIpv6() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe(" A.Example:443 ", dateForSample(NOW, 6_000L), false, NOW);
        TotpClockSkew.observe("[::1]:8443", dateForSample(NOW, 9_000L), false, NOW);

        long a = TotpClockSkew.forHost("a.example:9443", () -> TotpClockSkew.correct(NOW));
        long b = TotpClockSkew.forHost("b.example", () -> TotpClockSkew.correct(NOW));
        long ipv6 = TotpClockSkew.forHost("[::1]", () -> TotpClockSkew.correct(NOW));
        assertEquals(NOW + 6_000L, a);
        assertEquals(NOW, b);
        assertEquals(NOW + 9_000L, ipv6);
    }

    @Test
    void correctWithoutAHostScopePassesThrough() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe(HOST, dateForSample(NOW, 8_000L), false, NOW);

        assertEquals(NOW, TotpClockSkew.correct(NOW));
    }

    @Test
    void nestedHostScopesRestoreThePreviousHost() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe("a.example", dateForSample(NOW, 6_000L), false, NOW);
        TotpClockSkew.observe("b.example", dateForSample(NOW, 12_000L), false, NOW);

        List<Long> corrected = TotpClockSkew.forHost("a.example", () -> {
            List<Long> values = new ArrayList<>();
            values.add(TotpClockSkew.correct(NOW));
            values.add(TotpClockSkew.forHost("b.example", () -> TotpClockSkew.correct(NOW)));
            values.add(TotpClockSkew.forHost("  ", () -> TotpClockSkew.correct(NOW)));
            values.add(TotpClockSkew.correct(NOW));
            return values;
        });

        assertEquals(List.of(NOW + 6_000L, NOW + 12_000L, NOW, NOW + 6_000L), corrected);
        assertEquals(NOW, TotpClockSkew.correct(NOW));
    }

    @Test
    void expiresSamplesAfterThirtyMinutes() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe(HOST, dateForSample(NOW, 8_000L), false, NOW);

        assertEquals(8_000L,
                TotpClockSkew.offset(HOST, NOW + TotpClockSkew.SAMPLE_TTL_MILLIS).orElseThrow());
        assertFalse(TotpClockSkew.offset(HOST,
                NOW + TotpClockSkew.SAMPLE_TTL_MILLIS + 1L).isPresent());
    }

    @Test
    void evictsHostsWithoutLiveSamplesOnceTheMapIsLarge() {
        TotpClockSkew.setEnabled(true);
        for (int i = 0; i <= TotpClockSkew.MAX_HOSTS; i++) {
            TotpClockSkew.observe("h" + i + ".example", dateForSample(NOW, 6_000L), false, NOW);
        }
        long later = NOW + TotpClockSkew.SAMPLE_TTL_MILLIS + 1_000L;
        TotpClockSkew.observe("fresh.example", dateForSample(later, 6_000L), false, later);

        assertEquals(1, TotpClockSkew.hostCount());
        assertTrue(TotpClockSkew.offset("fresh.example", later).isPresent());
    }

    @Test
    void retainsOnlyTheFiveNewestSamples() {
        TotpClockSkew.setEnabled(true);

        observeSamples(HOST, 500_000L, 10_000L, 20_000L, 30_000L, 40_000L, 50_000L);

        assertEquals(30_000L, TotpClockSkew.offset(HOST, NOW).orElseThrow());
    }

    @Test
    void noticesOnlyMaterialChangesAndReturnUnderThreshold() {
        List<String> notices = new ArrayList<>();
        TotpClockSkew.setNotice(notices::add);
        TotpClockSkew.setEnabled(true);

        observeSamples(HOST, 6_000L);
        assertEquals(List.of("Corestra: TOTP clock skew for api.example: server clock is +6 s "
                + "from local; send-time TOTP codes for this host use server time"), notices);

        observeSamples(HOST, 7_000L, 16_000L, 16_000L);
        assertEquals(2, notices.size());
        assertTrue(notices.get(1).contains("server clock is +12 s from local"));

        observeSamples(HOST, 0L, 0L, 0L);
        assertEquals(3, notices.size());
        assertEquals("Corestra: TOTP clock skew for api.example is back under 5 s; using local time",
                notices.get(2));
        assertFalse(String.join("\n", notices).contains(SECRET));
    }

    @Test
    void disablingClearsLearnedOffsets() {
        TotpClockSkew.setEnabled(true);
        TotpClockSkew.observe(HOST, dateForSample(NOW, 8_000L), false, NOW);

        TotpClockSkew.setEnabled(false);
        TotpClockSkew.setEnabled(true);

        assertFalse(TotpClockSkew.offset(HOST, NOW).isPresent());
    }

    @Test
    void generatesTheCodeForServerTimeAfterLearningSkew() {
        TotpClockSkew.setEnabled(true);
        long localMillis = 59_500L;
        long serverMillis = localMillis + 32_000L;
        TotpClockSkew.observe(HOST, dateForSample(localMillis, 32_000L), false, localMillis);

        String correctedCode = TotpClockSkew.forHost(HOST,
                () -> Totp.code(SECRET, TotpClockSkew.correct(localMillis)));

        assertFalse(Totp.code(SECRET, localMillis).equals(Totp.code(SECRET, serverMillis)));
        assertEquals(Totp.code(SECRET, serverMillis), correctedCode);
    }

    @Test
    void replayGuardWaitsForTheNextServerTimeWindow() {
        List<Long> sleeps = new ArrayList<>();
        TotpClockSkew.setEnabled(true);
        TotpReplayGuard.setEnabled(true);
        TotpReplayGuard.setSleeper(sleeps::add);
        long localMillis = 59_500L;
        TotpClockSkew.observe(HOST, dateForSample(localMillis, 32_000L), false, localMillis);
        long correctedNow = TotpClockSkew.forHost(HOST, () -> TotpClockSkew.correct(localMillis));

        long firstSend = TotpReplayGuard.sendTime(SECRET, correctedNow);
        long secondSend = TotpReplayGuard.sendTime(SECRET, correctedNow);
        long boundary = (Math.floorDiv(correctedNow, 30_000L) + 1L) * 30_000L;

        assertEquals(correctedNow, firstSend);
        assertEquals(List.of(boundary - correctedNow + 250L), sleeps);
        assertEquals(Totp.code(SECRET, boundary), Totp.code(SECRET, secondSend));
    }

    private static void observeSamples(String host, long... samples) {
        for (long sample : samples) {
            TotpClockSkew.observe(host, dateForSample(NOW, sample), false, NOW);
        }
    }

    private static String dateForSample(long receivedAtMillis, long sampleMillis) {
        long dateMillis = receivedAtMillis + sampleMillis - 500L;
        return DateTimeFormatter.RFC_1123_DATE_TIME.format(
                Instant.ofEpochMilli(dateMillis).atZone(ZoneOffset.UTC));
    }
}
