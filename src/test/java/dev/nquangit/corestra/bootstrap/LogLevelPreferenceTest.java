package dev.nquangit.corestra.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.nquangit.corestra.diagnostics.CorestraLog.Level;
import org.junit.jupiter.api.Test;

class LogLevelPreferenceTest {
    @Test
    void storedLevelParsesAndFallsBackToInfo() {
        assertEquals(Level.DEBUG, CorestraBootstrap.recordLevel("DEBUG"));
        assertEquals(Level.WARN, CorestraBootstrap.recordLevel(" warn "));
        assertEquals(Level.INFO, CorestraBootstrap.recordLevel(null));
        assertEquals(Level.INFO, CorestraBootstrap.recordLevel("verbose"));
    }
}
