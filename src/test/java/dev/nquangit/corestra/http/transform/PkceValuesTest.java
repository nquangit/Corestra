package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PkceValuesTest {
    @Test
    void matchesRfc7636S256Vector() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                PkceValues.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
    }

    @Test
    void derivesStableValidVerifierPerRunId() {
        byte[] key = new byte[32];

        String first = PkceValues.verifier("run-1", key);

        assertTrue(first.matches("[A-Za-z0-9_-]{43}"));
        assertEquals(first, PkceValues.verifier("run-1", key));
        assertNotEquals(first, PkceValues.verifier("run-2", key));
    }

    @Test
    void overlayOverridesStoredPkceValuesAndDelegatesOtherKeys() {
        Map<String, String> overlay = PkceValues.overlay(Map.of(
                "ordinary", "stored",
                PkceValues.VERIFIER, "stale-verifier",
                PkceValues.CHALLENGE, "stale-challenge"), "run-1");

        String verifier = overlay.get(PkceValues.VERIFIER);
        assertTrue(verifier.matches("[A-Za-z0-9_-]{43}"));
        assertNotEquals("stale-verifier", verifier);
        assertEquals(PkceValues.challenge(verifier), overlay.get(PkceValues.CHALLENGE));
        assertNotEquals("stale-challenge", overlay.get(PkceValues.CHALLENGE));
        assertEquals(verifier, overlay.get(PkceValues.VERIFIER), "generated values are cached in the view");
        assertEquals("stored", overlay.get("ordinary"));
        assertTrue(overlay.containsKey(PkceValues.VERIFIER));
        assertTrue(overlay.containsKey(PkceValues.CHALLENGE));
        assertFalse(overlay.containsKey("missing"));
        assertThrows(UnsupportedOperationException.class, () -> overlay.put("x", "y"));
    }

    @Test
    void blankRunIdReturnsOriginalMapAndDynamicOverlayPreservesPkceLookup() {
        Map<String, String> variables = Map.of("ordinary", "stored");

        assertSame(variables, PkceValues.overlay(variables, "  "));
        Map<String, String> layered = new DynamicValues().overlay(PkceValues.overlay(variables, "run-1"));
        assertEquals(PkceValues.challenge(layered.get(PkceValues.VERIFIER)),
                layered.get(PkceValues.CHALLENGE));
    }

    @Test
    void recognizesOnlyTheTwoPkceKeysAfterStripping() {
        assertTrue(PkceValues.isPkceKey(" pkce.verifier "));
        assertTrue(PkceValues.isPkceKey("pkce.challenge"));
        assertFalse(PkceValues.isPkceKey("pkce.other"));
        assertFalse(PkceValues.isPkceKey(null));
    }
}
