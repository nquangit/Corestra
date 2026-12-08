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
    void reservationFromAnotherClockFrameNeverBlocksForMinutes() {
        TotpReplayGuard.setEnabled(true);
        long local = 600_000_000L;
        TotpReplayGuard.markUsed(SECRET, local);           // Ctrl+Alt+O copy in local time
        long server = local - 300_000L;                     // send to a host whose clock is 300 s behind

        assertEquals(server, TotpReplayGuard.sendTime(SECRET, server));
        assertTrue(sleeps.isEmpty());
        TotpReplayGuard.sendTime(SECRET, server);           // same server step: still never reused
        assertEquals(1, sleeps.size());
        assertTrue(sleeps.getFirst() <= 30_250L, sleeps.toString());
    }

    @Test
    void stepSentInOneFrameIsNotReusedAfterACopyInAnotherFrame() {
        TotpReplayGuard.setEnabled(true);
        long local = 600_000_000L;
        long server = local - 300_000L;
        TotpReplayGuard.sendTime(SECRET, server);
        TotpReplayGuard.markUsed(SECRET, local);

        long codeTime = TotpReplayGuard.sendTime(SECRET, server);

        assertEquals(Math.floorDiv(server, 30_000L) + 1, Math.floorDiv(codeTime, 30_000L));
    }

    @Test
    void nextStepReservationInTheSameFrameStillWaits() {
        TotpReplayGuard.setEnabled(true);
        TotpReplayGuard.sendTime(SECRET, 59_000L);
        TotpReplayGuard.sendTime(SECRET, 59_000L);          // reserves step 2 after waiting
        sleeps.clear();

        assertEquals(90_250L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(List.of(31_250L), sleeps);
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
