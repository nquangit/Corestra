package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.integration.CorestraSessionHttpHandler;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LiveTrafficDialogTest {
    @Test
    void resultNamesWhatWasInjectedOrWhyNothingWasSent() {
        assertEquals("Not sent: session 'Alice' is not ready (login failed: 401)", LiveTrafficDialog.describe(
                new CorestraSessionHttpHandler.Probe("Alice", List.of(), List.of(), "login failed: 401", null, null)));
        assertEquals("Sent as 'Alice': no response\nInjected: Bearer\nNot applied: Rule 'CSRF' did not match",
                LiveTrafficDialog.describe(new CorestraSessionHttpHandler.Probe("Alice", List.of("Bearer"),
                        List.of("Rule 'CSRF' did not match"), "", null, null)));
    }
}
