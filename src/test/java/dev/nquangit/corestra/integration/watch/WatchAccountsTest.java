package dev.nquangit.corestra.integration.watch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WatchAccountsTest {
    private static final Map<String, String> NAMES = Map.of("a", "Alice", "b", "Bob");

    @Test
    void actorHeaderNamesTheTriggeringAccountCaseInsensitively() {
        assertEquals("b", WatchAccounts.triggering(List.of("a", "b"), List.of("Host: x", "x-corestra-user:  bob "), NAMES::get, null));
    }

    @Test
    void fallsBackToTheAccountOfTheAppliedSessionWhenItIsOneOfTheWatchAccounts() {
        assertEquals("a", WatchAccounts.triggering(List.of("a", "b"), List.of("Host: x"), NAMES::get, "a"));
        assertNull(WatchAccounts.triggering(List.of("a", "b"), List.of("X-Corestra-User: Carol"), NAMES::get, "c"));
    }
}
