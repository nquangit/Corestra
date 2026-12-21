package dev.nquangit.corestra.http.transform;

import dev.nquangit.corestra.auth.TotpReuse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
    void unguardedPreviewNeitherWaitsNorReserves() {
        TotpReplayGuard.setEnabled(true);
        assertEquals(31_000L, TotpReplayGuard.sendTime(SECRET, 31_000L));
        assertEquals(32_000L, (long) TotpReplayGuard.unguarded(() -> TotpReplayGuard.sendTime(SECRET, 32_000L)));
        assertEquals(List.of(), sleeps);
        assertEquals(61_000L, TotpReplayGuard.unguarded(() -> TotpReplayGuard.sendTime(SECRET, 61_000L)));
        assertEquals(61_000L, TotpReplayGuard.sendTime(SECRET, 61_000L), "the preview did not consume the 60 s window");
        assertEquals(List.of(), sleeps);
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
        assertEquals(90_250L, TotpReplayGuard.sendTime(SECRET, 59_000L));

        assertEquals(List.of(1_250L, 31_250L), sleeps);
        assertEquals(2, notices.size());
        assertTrue(notices.getFirst().contains("30 s window"));
        assertTrue(notices.getFirst().contains("waiting 1 s"));
    }

    @Test
    void listenersSeeWaitStartAndEnd() {
        TotpReplayGuard.setEnabled(true);
        List<String> events = new ArrayList<>();
        TotpReplayGuard.addWaitListener(new TotpReplayGuard.WaitListener() {
            @Override
            public void started(TotpReplayGuard.Wait wait) {
                events.add("started:" + wait.periodSeconds() + ":" + wait.untilEpochMillis());
            }

            @Override
            public void ended(TotpReplayGuard.Wait wait) {
                events.add("ended:" + wait.periodSeconds() + ":" + wait.untilEpochMillis());
            }
        });

        TotpReplayGuard.sendTime(SECRET, 59_000L);
        TotpReplayGuard.sendTime(SECRET, 59_000L);

        assertEquals(List.of("started:30:60250", "ended:30:60250"), events);
    }

    @Test
    void sendNowWakesCurrentWaitersWithTheCurrentTime() throws Exception {
        TotpReplayGuard.reset();
        TotpReplayGuard.setEnabled(true);
        String longPeriod = "otpauth://totp/Corestra?secret=" + SECRET + "&period=300";
        long initialNow = System.currentTimeMillis();
        TotpReplayGuard.sendTime(longPeriod, initialNow);
        CountDownLatch started = new CountDownLatch(2);
        TotpReplayGuard.addWaitListener(new TotpReplayGuard.WaitListener() {
            @Override
            public void started(TotpReplayGuard.Wait wait) {
                started.countDown();
            }

            @Override
            public void ended(TotpReplayGuard.Wait wait) { }
        });
        CompletableFuture<Long> firstWaiting = CompletableFuture.supplyAsync(
                () -> TotpReplayGuard.sendTime(longPeriod, initialNow));
        CompletableFuture<Long> secondWaiting = CompletableFuture.supplyAsync(
                () -> TotpReplayGuard.sendTime(longPeriod, initialNow));
        assertTrue(started.await(1, TimeUnit.SECONDS));

        long beforeSendNow = System.currentTimeMillis();
        TotpReplayGuard.sendNow();
        long firstReturned = firstWaiting.get(1, TimeUnit.SECONDS);
        long secondReturned = secondWaiting.get(1, TimeUnit.SECONDS);
        long afterWake = System.currentTimeMillis();

        assertTrue(firstReturned >= beforeSendNow && firstReturned <= afterWake);
        assertTrue(secondReturned >= beforeSendNow && secondReturned <= afterWake);

        TotpReplayGuard.setSleeper(sleeps::add);
        long afterSendNow = Math.max(firstReturned, secondReturned);
        assertTrue(TotpReplayGuard.sendTime(longPeriod, afterSendNow) > afterSendNow,
                "a send started after sendNow must wait normally");
        assertEquals(1, sleeps.size());
    }

    @Test
    void waitForFreshPolicyOverridesDisabledProjectSetting() {
        TotpReplayGuard.setEnabled(false);
        TotpReplayGuard.setPolicy(secret -> TotpReuse.WAIT_FOR_FRESH);

        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(60_250L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(List.of(1_250L), sleeps);
    }

    @Test
    void allowReusePolicyOverridesEnabledProjectSettingWithoutTracking() {
        TotpReplayGuard.setEnabled(true);
        TotpReplayGuard.setPolicy(secret -> TotpReuse.ALLOW_REUSE);

        TotpReplayGuard.markUsed(SECRET, 59_000L);
        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertEquals(59_000L, TotpReplayGuard.sendTime(SECRET, 59_000L));
        assertTrue(sleeps.isEmpty());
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

    @Test
    void windowReservedBeforeALockIsUsedWithoutReservingAgain() {
        TotpReplayGuard.setEnabled(true);
        long reserved = TotpReplayGuard.sendTime(SECRET, 59_000L);
        assertEquals(reserved, (long) TotpReplayGuard.withReserved(java.util.Map.of(SECRET, reserved),
                () -> TotpReplayGuard.sendTime(SECRET, 59_100L)));
        assertEquals(List.of(), sleeps, "the reserved window is not taken twice");
    }
}
