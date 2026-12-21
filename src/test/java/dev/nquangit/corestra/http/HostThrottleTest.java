package dev.nquangit.corestra.http;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostThrottleTest {

    @Test
    void noLimitsNeverWait() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> ThrottleLimits.NONE);
        long started = System.nanoTime();
        for (int i = 0; i < 20; i++) throttle.acquire("a.test", true).close();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 500);
    }

    @Test
    void concurrencyIsCappedPerHostAndOtherHostsAreFree() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(1, 0));
        HostThrottle.Permit held = throttle.acquire("A.test", true);
        CountDownLatch acquired = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try (HostThrottle.Permit ignored = throttle.acquire("a.test", true)) {
                acquired.countDown();
            } catch (InterruptedException ignored) { }
        });
        waiter.start();
        assertFalse(acquired.await(150, TimeUnit.MILLISECONDS), "a second request to the same host waits");
        assertEquals(1, throttle.waiting());
        throttle.acquire("b.test", true).close(); // another host is not limited
        held.close();
        assertTrue(acquired.await(2, TimeUnit.SECONDS));
        waiter.join(2000);
        assertEquals(0, throttle.waiting());
    }

    @Test
    void minimumDelaySpacesRequestStartsUnlessDelayIsSkipped() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(0, 120));
        long started = System.nanoTime();
        throttle.acquire("a.test", true).close();
        throttle.acquire("a.test", true).close();
        throttle.acquire("a.test", true).close();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= 230);

        long race = System.nanoTime();
        for (int i = 0; i < 5; i++) throttle.acquire("a.test", false).close();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - race) < 100, "races skip the delay");
    }

    @Test
    void aThreadOverrideReplacesTheProjectLimits() throws Exception {
        HostThrottle throttle = new HostThrottle(() -> new ThrottleLimits(0, 5_000));
        AtomicInteger sent = new AtomicInteger();
        long started = System.nanoTime();
        HostThrottle.withOverride(ThrottleLimits.NONE, () -> {
            for (int i = 0; i < 3; i++) {
                try (HostThrottle.Permit ignored = throttle.acquire("a.test", true)) {
                    sent.incrementAndGet();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            return null;
        });
        assertEquals(3, sent.get());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_000);
    }

    @Test
    void limitsAreClamped() {
        assertEquals(new ThrottleLimits(ThrottleLimits.MAX_CONCURRENT, ThrottleLimits.MAX_DELAY_MILLIS),
                new ThrottleLimits(10_000, 10_000_000));
        assertEquals(ThrottleLimits.NONE, new ThrottleLimits(-1, -5));
        assertTrue(ThrottleLimits.NONE.off());
    }
}
