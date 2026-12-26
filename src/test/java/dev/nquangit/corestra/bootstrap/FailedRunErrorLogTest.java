package dev.nquangit.corestra.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionFailureType;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FailedRunErrorLogTest {
    @Test
    void recordsFailedRunsButNotSuccessesOrCancelledPrompts() {
        CorestraLog log = new CorestraLog();
        var listener = CorestraBootstrap.failedRuns(log, CorestraLog.Area.MANUAL_TESTING, id -> Optional.empty());
        listener.accept(ExecutionResult.success("id", "Login", List.of()));
        listener.accept(ExecutionResult.failure("id", "Login", List.of(),
                InteractionAbortedException.FAILURE_PREFIX + "user cancelled"));
        listener.accept(ExecutionResult.failure("id", "Login", List.of(), "Step 'Get token' failed: 500"));
        listener.accept(ExecutionResult.failure("id", "Login", List.of(new StepExecutionRecord("s", "GET / HTTP/1.1", "", 0, false,
                "rendered", 1L, 2L, Map.of(), ExecutionFailureType.RENDERED)), List.of(), "Step 'Get token' failed: rendered",
                ExecutionContext.start("r", "id", Map.of(), 1L)));

        assertEquals(1, log.snapshot().size());
        CorestraLog.Entry entry = log.snapshot().get(0);
        assertEquals(CorestraLog.Level.ERROR, entry.level());
        assertEquals(CorestraLog.Area.MANUAL_TESTING, entry.area());
        assertEquals("Login", entry.source());
        assertEquals("Step 'Get token' failed: 500", entry.message());
        assertEquals("", entry.details());
    }

    @Test
    void stoppingARunIsNoError() {
        CorestraLog log = new CorestraLog();
        CorestraBootstrap.failedRuns(log, CorestraLog.Area.FLOWISE, id -> Optional.empty())
                .accept(ExecutionResult.failure("id", "Login", List.of(), "Run stopped"));
        assertEquals(CorestraLog.Level.INFO, log.snapshot().get(0).level());
    }

    @Test
    void detailsNameTheRunFailedStepStatusAndFailureTypeWithTheActiveTrace() {
        StoredRequestTemplate get = new StoredRequestTemplate("GET", "https", "example.test", 443, "/", List.of(), "");
        FlowStep login = new FlowStep("s1", "Login", true, "", get, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowStep token = new FlowStep("s2", "Get token", true, "", get, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowDefinition flow = new FlowDefinition("f1", "Checkout", "", true, List.of(login, token), null, null, null);
        StepExecutionRecord ok = new StepExecutionRecord("s1", "", "", 200, true, "", 1L, 2L, Map.of());
        StepExecutionRecord failed = new StepExecutionRecord("s2", "", "", 0, false, "timeout", 3L, 4L, Map.of(),
                ExecutionFailureType.TIMEOUT);
        ExecutionResult result = ExecutionResult.failure("f1", "Checkout", List.of(ok, failed), List.of(),
                "Step 'Get token' failed: timeout", ExecutionContext.start("run-9", "f1", Map.of(), 1L));

        CorestraLog log = new CorestraLog();
        try (var ignored = LogTrace.open("M-7")) {
            CorestraBootstrap.failedRuns(log, CorestraLog.Area.FLOWISE,
                    id -> id.equals("f1") ? Optional.of(flow) : Optional.empty()).accept(result);
        }

        CorestraLog.Entry entry = log.snapshot().get(0);
        assertEquals("M-7", entry.trace());
        assertEquals(CorestraLog.details("run", "run-9", "step", "#2 Get token", "failure", "TIMEOUT"), entry.details());

        StepExecutionRecord http500 = new StepExecutionRecord("gone", "", "", 500, false, "", 3L, 4L, Map.of());
        CorestraBootstrap.failedRuns(log, CorestraLog.Area.FLOWISE, id -> Optional.of(flow))
                .accept(ExecutionResult.failure("f1", "Checkout", List.of(http500), "HTTP 500"));
        assertEquals(CorestraLog.details("step", "(deleted step)", "status", 500), log.snapshot().get(0).details());
    }
}
