package dev.nquangit.corestra.update;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateCheckerTest {
    @Test
    void comparesNumericallyAndIgnoresPrefixAndQualifier() {
        assertTrue(UpdateChecker.isNewer("v0.2.0", "0.1.9"));
        assertTrue(UpdateChecker.isNewer("v0.10.0", "0.9.0"));
        assertTrue(UpdateChecker.isNewer("v1.0.0", "0.99.99-SNAPSHOT"));
        assertFalse(UpdateChecker.isNewer("v0.1.0", "0.1.0"));
        assertFalse(UpdateChecker.isNewer("v0.1.0", "0.1.0-SNAPSHOT"));
        assertFalse(UpdateChecker.isNewer("v0.1.0", "0.2.0"));
    }

    @Test
    void unparseableVersionsNeverPrompt() {
        assertFalse(UpdateChecker.isNewer("", "0.1.0"));
        assertFalse(UpdateChecker.isNewer("v1.0.0", "dev"));
        assertFalse(UpdateChecker.isNewer("nightly", "0.1.0"));
        assertFalse(UpdateChecker.isNewer(null, "0.1.0"));
    }

    @Test
    void buildFiltersProjectVersionIntoResource() {
        // Maven test runs use filtered resources, so the placeholder must be gone.
        String v = UpdateChecker.currentVersion();
        assertFalse(v.contains("${"));
        assertEquals(3, v.split("-", 2)[0].split("\\.").length, v);
    }
}
