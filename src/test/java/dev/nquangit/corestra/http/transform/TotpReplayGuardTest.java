package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpReplayGuardTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private final List<Long> sleeps = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();

    @BeforeEach
    void setUp() {
        TotpReplayGuard.reset();
        TotpReplayGuard.setSleeper(sleeps::add);
        TotpReplayGuard.setNotice(notices::add);
    }

    @AfterEach
    void tearDown() {
        TotpReplayGuard.reset();
        Totp.setClockOffsetSeconds(0);
    }

    @Test
    void clockOffsetShiftsCodesAndWindowsTogether() {
        String atServerTime = Totp.code(SECRET, 60_250L);
        Totp.setClockOffsetSeconds(2);
        TotpReplayGuard.setEnabled(true);

        assertEquals(57_500L, TotpReplayGuard.sendTime(SECRET, 57_500L));
        long second = TotpReplayGuard.sendTime(SECRET, 57_500L);

        assertEquals(58_250L, second); // server window starts at local 58 s
        assertEquals(List.of(750L), sleeps);
        assertEquals(atServerTime, Totp.code(SECRET, second));
        assertEquals(30, Totp.secondsRemaining(SECRET, 58_000L));
    }

    @Test
    void clockOffsetIsBounded() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> Totp.setClockOffsetSeconds(Totp.MAX_CLOCK_OFFSET_SECONDS + 1));
        assertDoesNotThrow(() -> Totp.setClockOffsetSeconds(-Totp.MAX_CLOCK_OFFSET_SECONDS));
    }

    @Test
    void disabledGuardPassesThroughWithoutTracking() {
        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void firstUseIsImmediateAndSecondUseWaitsForNextWindow() {
        TotpReplayGuard.setEnabled(true);

        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(60_250L, TotpReplayGuard.sendTime(SECRET, 59_000L));

        assertEquals(List.of(1_250L), sleeps);
        assertEquals(1, notices.size());
        assertTrue(notices.getFirst().contains("30 s window"));
        assertTrue(notices.getFirst().contains("waiting 1 s"));
    }

    @Test
    void differentSecretsHaveIndependentWindows() {
        TotpReplayGuard.setEnabled(true);

        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(59_000L, TotpReplayGuard.sendTime("JBSWY3DPEHPK3PXP", 59_000L));
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void markUsedMakesTheNextSendWait() {
        TotpReplayGuard.setEnabled(true);

        TotpReplayGuard.markUsed(SECRET, 59_000L);

        assertEquals(60_250L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(List.of(1_250L), sleeps);
    }

    @Test
    void invalidSecretsNeverEscapeFromTheGuard() {
        TotpReplayGuard.setEnabled(true);

        assertDoesNotThrow(() -> assertEquals(12_345L, TotpReplayGuard.sendTime("not!base32", 12_345L)));
        assertDoesNotThrow(() -> TotpReplayGuard.markUsed("not!base32", 12_345L));
    }

    @Test
    void valueTransformReservesCodesButPreviewDoesNot() {
        TotpReplayGuard.setEnabled(true);
        ValueTransformService sending = new ValueTransformService(() -> 59_000L);

        sending.apply(SECRET, List.of("totp"));
        sending.apply(SECRET, List.of("totp"));
        assertEquals(List.of(1_250L), sleeps);

        TotpReplayGuard.reset();
        sleeps.clear();
        TotpReplayGuard.setSleeper(sleeps::add);
        TotpReplayGuard.setEnabled(true);
        ValueTransformService.preview().apply(SECRET, List.of("totp"));
        ValueTransformService.preview().apply(SECRET, List.of("totp"));
        assertTrue(sleeps.isEmpty());
    }
}
