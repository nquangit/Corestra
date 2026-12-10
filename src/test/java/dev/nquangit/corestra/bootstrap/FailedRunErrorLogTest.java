package dev.nquangit.corestra.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.nquangit.corestra.diagnostics.ErrorLog;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import java.util.List;
import org.junit.jupiter.api.Test;

class FailedRunErrorLogTest {
    @Test
    void recordsFailedRunsButNotSuccessesOrCancelledPrompts() {
        ErrorLog log = new ErrorLog();
        var listener = CorestraBootstrap.failedRuns(log, ErrorLog.Area.MANUAL_TESTING);
        listener.accept(ExecutionResult.success("id", "Login", List.of()));
        listener.accept(ExecutionResult.failure("id", "Login", List.of(),
                InteractionAbortedException.FAILURE_PREFIX + "user cancelled"));
        listener.accept(ExecutionResult.failure("id", "Login", List.of(), "Step 'Get token' failed: 500"));

        assertEquals(1, log.snapshot().size());
        ErrorLog.Entry entry = log.snapshot().get(0);
        assertEquals(ErrorLog.Area.MANUAL_TESTING, entry.area());
        assertEquals("Login", entry.source());
        assertEquals("Step 'Get token' failed: 500", entry.message());
    }
}
