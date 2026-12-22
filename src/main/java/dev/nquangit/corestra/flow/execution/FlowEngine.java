package dev.nquangit.corestra.flow.execution;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.session.SessionBindingException;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionExecutionRecord;
import dev.nquangit.corestra.flow.control.StepActionStatus;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.control.StepConditionEvaluator;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.HttpClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Executes a complete {@link FlowDefinition} step by step.
 *
 * <p>For each enabled step the engine delegates to a {@link StepExecutor}, records the outcome
 * in the {@link ExecutionContext}, and stores the resulting variable values for use by subsequent
 * steps.
 *
 * <p>When a step fails, the configured {@link StepErrorStrategy} determines whether the flow
 * stops immediately ({@code FAIL_FLOW}) or continues with the remaining steps
 * ({@code CONTINUE_FLOW}).
 *
 * <p>Disabled steps are skipped and not recorded.
 */
public final class FlowEngine {
    /** Additional retries used when an action has no explicit maxAttempts parameter. */
    public static final int DEFAULT_RETRY_LIMIT = 1;
    /** Upper bound on additional retries for either retry action. */
    public static final int MAX_RETRY_LIMIT = 10;
    /** Upper bound on one sleep action, in seconds. */
    public static final long MAX_SLEEP_SECONDS = 300L;
    private static final int MAX_TRIGGER_DEPTH = 5;
    private static final Consumer<StepExecutionProgress> NO_PROGRESS = ignored -> { };

    private final StepExecutor stepExecutor;
    private final HttpClient httpClient;
    private final StepConditionEvaluator conditionEvaluator;
    private final FlowDefinitionResolver flowResolver;
    private final Sleeper sleeper;
    private final List<Consumer<ExecutionResult>> executionListeners = new CopyOnWriteArrayList<>();
    private volatile CorestraLog.Area logArea = CorestraLog.Area.FLOWISE;

    /**
     * Creates a {@code FlowEngine}.
     *
     * @param extractionService the service used to apply extract rules; must not be {@code null}
     * @param injectionService  the service used to apply inject rules; must not be {@code null}
     * @param httpClient        the HTTP transport used to send requests; must not be {@code null}
     */
    public FlowEngine(
            ExtractionService extractionService,
            InjectionService injectionService,
            HttpClient httpClient) {
        this(extractionService, injectionService, httpClient, FlowDefinitionResolver.empty(), new ThreadSleeper());
    }

    /**
     * Creates a {@code FlowEngine} with support for triggered-flow actions.
     *
     * @param extractionService the service used to apply extract rules; must not be {@code null}
     * @param injectionService the service used to apply inject rules; must not be {@code null}
     * @param httpClient the HTTP transport used to send requests; must not be {@code null}
     * @param flowResolver resolver used by {@link StepActionType#TRIGGER_FLOW}
     * @param sleeper sleeper used by {@link StepActionType#SLEEP}
     */
    public FlowEngine(
            ExtractionService extractionService,
            InjectionService injectionService,
            HttpClient httpClient,
            FlowDefinitionResolver flowResolver,
            Sleeper sleeper) {
        this(new StepExecutor(
                Objects.requireNonNull(extractionService, "extractionService"),
                Objects.requireNonNull(injectionService, "injectionService")),
             Objects.requireNonNull(httpClient, "httpClient"),
             flowResolver,
             sleeper,
             new StepConditionEvaluator());
    }

    /**
     * Creates a {@code FlowEngine} with an explicitly provided {@link StepExecutor}.
     *
     * <p>This constructor is intended for testing, where the step executor may be a subclass
     * that bypasses the Montoya HTTP request bridge.
     *
     * @param stepExecutor the step executor to use; must not be {@code null}
     * @param httpClient   the HTTP transport used to send requests; must not be {@code null}
     */
    FlowEngine(StepExecutor stepExecutor, HttpClient httpClient) {
        this(stepExecutor, httpClient, FlowDefinitionResolver.empty(), new ThreadSleeper(), new StepConditionEvaluator());
    }

    /**
     * Creates a {@code FlowEngine} with explicitly provided collaborators.
     *
     * @param stepExecutor the step executor
     * @param httpClient the HTTP transport
     * @param flowResolver triggered-flow resolver
     * @param sleeper action sleeper
     * @param conditionEvaluator condition evaluator
     */
    FlowEngine(
            StepExecutor stepExecutor,
            HttpClient httpClient,
            FlowDefinitionResolver flowResolver,
            Sleeper sleeper,
            StepConditionEvaluator conditionEvaluator) {
        this.stepExecutor = Objects.requireNonNull(stepExecutor, "stepExecutor");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.flowResolver = Objects.requireNonNullElse(flowResolver, FlowDefinitionResolver.empty());
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        this.conditionEvaluator = Objects.requireNonNull(conditionEvaluator, "conditionEvaluator");
    }

    /** Lets steps read {@code {{profile.*}}} (Flowise and Manual Testing; never login flows or Access Testing). */
    public void setProfileVariables(boolean enabled) {
        stepExecutor.setProfileVariables(enabled);
    }

    /**
     * Executes the supplied flow definition using the provided execution context.
     *
     * <p>Enabled steps are executed in declaration order. Variables extracted from each step are
     * made available to subsequent steps. Disabled steps are skipped without recording.
     *
     * @param flow    the flow definition to execute; must not be {@code null}
     * @param context the initial execution context; must not be {@code null}
     * @return an {@link ExecutionResult} describing the final outcome
     */
    public ExecutionResult execute(FlowDefinition flow, ExecutionContext context) {
        return execute(flow, context, NO_PROGRESS);
    }

    /** Executes with an observer local to this run, including child flows and retries. Observer failures are isolated. */
    public ExecutionResult execute(FlowDefinition flow, ExecutionContext context, Consumer<StepExecutionProgress> progress) {
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(context, "context");
        // Manual Testing, Access and Auth callers open their own trace first and keep it.
        try (LogTrace.Scope trace = LogTrace.openIfAbsent(LogTrace.FLOWISE)) {
            ExecutionResult result = executeInternal(flow, context, new ControlState(Objects.requireNonNull(progress, "progress")));
            for (Consumer<ExecutionResult> listener : executionListeners) {
                try {
                    listener.accept(result);
                } catch (RuntimeException ignored) {
                    // Diagnostics must not change flow execution semantics.
                }
            }
            return result;
        }
    }

    /**
     * Sets the Log tab area this engine's step entries are recorded under (default Flowise); the
     * Manual Testing and Access/Auth engines use their own area.
     *
     * @param area log area
     */
    public void setLogArea(CorestraLog.Area area) {
        logArea = Objects.requireNonNull(area, "area");
    }

    /** Registers an observer invoked after each top-level execution completes. */
    public void addExecutionListener(Consumer<ExecutionResult> listener) {
        executionListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private ExecutionResult executeInternal(FlowDefinition flow, ExecutionContext context, ControlState controlState) {
        if (controlState.flowStack.contains(flow.id())) {
            return ExecutionResult.failure(
                    flow.id(),
                    flow.name(),
                    List.of(),
                    List.of(),
                    "Triggered flow cycle detected: " + String.join(" -> ", controlState.flowStack.stream()
                            .map(id -> flowResolver.resolve(id).map(FlowDefinition::name).orElse("(deleted)")).toList())
                            + " -> " + flow.name(),
                    context);
        }
        if (controlState.flowStack.size() >= MAX_TRIGGER_DEPTH) {
            return ExecutionResult.failure(
                    flow.id(),
                    flow.name(),
                    List.of(),
                    List.of(),
                    "Triggered flow depth exceeded " + MAX_TRIGGER_DEPTH,
                    context);
        }

        controlState.flowStack.addLast(flow.id());
        List<StepExecutionRecord> allRecords = new ArrayList<>();
        List<StepActionExecutionRecord> actionRecords = new ArrayList<>();
        ExecutionContext currentContext = context;
        // Flow settings: default variables fill only keys the caller did not supply.
        for (Map.Entry<String, String> entry : FlowStepEffective.withDefaults(flow, context.variables()).entrySet()) {
            if (!Objects.equals(currentContext.variables().get(entry.getKey()), entry.getValue()))
                currentContext = currentContext.withVariable(entry.getKey(), entry.getValue());
        }
        ExecutionContext startContext = currentContext; // what "Retry flow from start" goes back to

        int stepIndex = 0;
        boolean observing = controlState.progress != NO_PROGRESS;
        try {
        while (stepIndex < flow.steps().size()) {
            if (Thread.currentThread().isInterrupted()) // Stop (toolbar, palette, Manual) interrupts the run's thread
                return ExecutionResult.failure(flow.id(), flow.name(), List.copyOf(allRecords), List.copyOf(actionRecords),
                        "Run stopped", complete(currentContext));
            FlowStep step = flow.steps().get(stepIndex);
            if (!step.enabled()) {
                // Skip disabled steps — not recorded
                stepIndex++;
                continue;
            }

            ExecutionContext beforeStepContext = currentContext;
            int attempt = observing ? controlState.attempts.merge(new StepKey(flow.id(), step.id()), 1, Integer::sum) : 0;
            if (observing) report(controlState, new StepExecutionProgress(context.runId(), flow.id(), flow.name(), step.id(), step.name(),
                    StepExecutionProgress.Phase.STARTED, attempt, 0, ""));
            StepExecutionRecord record;
            FlowStep effective = FlowStepEffective.of(flow, step);
            ExecutionContext stepContext = currentContext;
            try { record = OrganizerLog.during(flow, step, () -> stepExecutor.execute(effective, stepContext, httpClient)); }
            catch (RuntimeException failure) {
                if (observing) report(controlState, new StepExecutionProgress(context.runId(), flow.id(), flow.name(), step.id(), step.name(),
                        StepExecutionProgress.Phase.FAILED, attempt, 0, Objects.requireNonNullElse(failure.getMessage(), "Step failed")));
                throw failure;
            }
            if (observing) report(controlState, new StepExecutionProgress(context.runId(), flow.id(), flow.name(), step.id(), step.name(),
                    record.success() ? StepExecutionProgress.Phase.COMPLETED : StepExecutionProgress.Phase.FAILED,
                    attempt, record.responseStatusCode(), record.errorMessage()));
            allRecords.add(record);
            logStep(flow, step, record);

            if (!record.success() && (record.failureType() == ExecutionFailureType.CANCELLED
                    || record.failureType() == ExecutionFailureType.RENDERED
                    || record.failureType() == ExecutionFailureType.SESSION_BINDING
                    || record.failureType() == ExecutionFailureType.INPUT_ERROR
                    || InteractionAbortedException.isAborted(record.errorMessage())
                    || SessionBindingException.isAborted(record.errorMessage())
                    || ("true".equals(currentContext.metadata().get(FlowInputValidator.REQUIRE_INPUTS))
                    && record.errorMessage().startsWith(FlowInputValidator.FAILURE_PREFIX)))) {
                String reason = record.errorMessage();
                if (reason.startsWith(FlowInputValidator.FAILURE_PREFIX)) {
                    String dependencies = FlowInputDiagnostics.describe(flow, effective, currentContext);
                    if (!dependencies.isBlank()) reason += "; " + dependencies;
                }
                return ExecutionResult.failure(flow.id(), flow.name(), List.copyOf(allRecords),
                        List.copyOf(actionRecords), "Step '" + flow.stepLabel(step) + "' failed: " + reason,
                        complete(currentContext.withStepRecord(record)));
            }

            // Store extracted variables in context for subsequent steps
            for (Map.Entry<String, String> entry : FlowInputValidator.scopedOutputs(record.extractedVariables(),
                    currentContext.metadata().get(FlowInputValidator.OUTPUT_SCOPE)).entrySet()) {
                currentContext = currentContext.withVariable(entry.getKey(), entry.getValue());
            }

            // Record the step in the execution context history
            currentContext = currentContext.withStepRecord(record);

            ActionOutcome actionOutcome = processConditionActions(
                    flow,
                    effective, // Flow settings If/Then rules run after the step's own
                    record,
                    currentContext,
                    startContext,
                    beforeStepContext,
                    controlState);
            actionRecords.addAll(actionOutcome.records());
            logActions(flow, step, actionOutcome.records());
            currentContext = actionOutcome.context();

            if (actionOutcome.control() == ActionControl.FAIL_FLOW) {
                return ExecutionResult.failure(
                        flow.id(),
                        flow.name(),
                        List.copyOf(allRecords),
                        List.copyOf(actionRecords),
                        actionOutcome.message(),
                        complete(currentContext));
            }
            if (actionOutcome.control() == ActionControl.BREAK_FLOW) {
                return ExecutionResult.success(
                        flow.id(),
                        flow.name(),
                        List.copyOf(allRecords),
                        List.copyOf(actionRecords),
                        complete(currentContext),
                        actionOutcome.message());
            }
            if (actionOutcome.control() == ActionControl.RETRY_CURRENT_STEP) {
                continue;
            }
            if (actionOutcome.control() == ActionControl.RETRY_FLOW_FROM_START) {
                currentContext = startContext;
                stepIndex = 0;
                continue;
            }

            // Handle step failure
            if (!record.success()) {
                if (step.errorStrategy() == StepErrorStrategy.FAIL_FLOW) {
                    String failureMessage = "Step '" + flow.stepLabel(step) + "' failed: " + record.errorMessage();
                    return ExecutionResult.failure(
                            flow.id(),
                            flow.name(),
                            List.copyOf(allRecords),
                            List.copyOf(actionRecords),
                            failureMessage,
                            complete(currentContext));
                }
                // CONTINUE_FLOW: record failure and continue
            }

            stepIndex++;
        }

        return ExecutionResult.success(
                flow.id(),
                flow.name(),
                List.copyOf(allRecords),
                List.copyOf(actionRecords),
                complete(currentContext),
                "COMPLETED");
        } finally {
            controlState.flowStack.removeLast();
        }
    }

    private void logStep(FlowDefinition flow, FlowStep step, StepExecutionRecord record) {
        if (record.target() != null && record.responseStatusCode() > 0)
            CorestraLog.info(logArea, flow.name(), "Step '" + flow.stepLabel(step) + "' retargeted by " + record.target(), null);
        if (!CorestraLog.isEnabled(CorestraLog.Level.DEBUG)) return;
        try {
            if (record.failureType() == ExecutionFailureType.RENDERED) {
                CorestraLog.debug(logArea, flow.name(), "Step '" + flow.stepLabel(step) + "' "
                        + requestLine(record.renderedRequest()) + ": " + StepExecutor.RENDERED_MESSAGE.toLowerCase(java.util.Locale.ROOT), () -> "");
                return;
            }
            String status = record.responseStatusCode() > 0 ? "HTTP " + record.responseStatusCode() : "no response";
            CorestraLog.debug(logArea, flow.name(), "Step '" + flow.stepLabel(step) + "' " + requestLine(record.renderedRequest())
                    + " -> " + status + (record.success() ? "" : " (failed)"), () -> CorestraLog.details(
                    "extracted", String.join(", ", record.extractedVariables().keySet()),
                    "error", record.success() ? null : record.errorMessage(),
                    "duration", Math.max(0L, record.completedAtEpochMillis() - record.startedAtEpochMillis()) + " ms"));
        } catch (RuntimeException ignored) {
            // Diagnostics must not change flow execution semantics.
        }
    }

    private void logActions(FlowDefinition flow, FlowStep step, List<StepActionExecutionRecord> records) {
        if (records.isEmpty() || !CorestraLog.isEnabled(CorestraLog.Level.DEBUG)) return;
        for (StepActionExecutionRecord action : records) {
            CorestraLog.debug(logArea, flow.name(), "Step '" + flow.stepLabel(step) + "' action " + action.actionType()
                    + " " + action.status() + ": " + action.message(), null);
        }
    }

    /** {@code METHOD path (host)} from a rendered raw request. */
    private static String requestLine(String raw) {
        if (raw == null || raw.isBlank()) return "(not sent)";
        String[] lines = raw.split("\r?\n");
        String[] start = lines[0].split(" ");
        String line = start.length >= 2 ? start[0] + " " + start[1] : lines[0];
        for (int i = 1; i < lines.length && !lines[i].isEmpty(); i++) {
            if (lines[i].regionMatches(true, 0, "Host:", 0, 5)) return line + " (" + lines[i].substring(5).strip() + ")";
        }
        return line;
    }

    private ActionOutcome processConditionActions(
            FlowDefinition flow,
            FlowStep step,
            StepExecutionRecord record,
            ExecutionContext currentContext,
            ExecutionContext initialContext,
            ExecutionContext beforeStepContext,
            ControlState controlState) {
        if (step.conditionActionRules().isEmpty()) {
            return ActionOutcome.none(currentContext);
        }

        List<StepActionExecutionRecord> records = new ArrayList<>();
        ExecutionContext workingContext = currentContext;
        for (StepConditionActionRule rule : step.conditionActionRules()) {
            if (!rule.enabled()) {
                continue;
            }
            List<String> warnings = new ArrayList<>();
            if (!conditionEvaluator.matchesRule(rule, record, workingContext, warnings)) {
                continue;
            }

            for (StepAction action : rule.actions()) {
                if (!action.enabled()) {
                    continue;
                }
                ActionOutcome outcome = executeAction(
                        flow,
                        step,
                        rule,
                        action,
                        workingContext,
                        initialContext,
                        beforeStepContext,
                        controlState);
                records.addAll(outcome.records());
                workingContext = outcome.context();
                if (outcome.control() != ActionControl.NONE) {
                    return outcome.withPrependedRecords(records);
                }
            }
        }
        return new ActionOutcome(ActionControl.NONE, workingContext, List.copyOf(records), "");
    }

    private ActionOutcome executeAction(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            ExecutionContext initialContext,
            ExecutionContext beforeStepContext,
            ControlState controlState) {
        return switch (action.type()) {
            case BREAK_FLOW -> completed(
                    flow,
                    step,
                    rule,
                    action,
                    currentContext,
                    ActionControl.BREAK_FLOW,
                    "Flow stopped by action '" + action.name() + "' on step '" + flow.stepLabel(step) + "'");
            case SLEEP -> sleep(flow, step, rule, action, currentContext);
            case RETRY_CURRENT_STEP -> retryCurrentStep(flow, step, rule, action, currentContext, beforeStepContext, controlState);
            case RETRY_FLOW_FROM_START -> retryFlowFromStart(flow, step, rule, action, currentContext, initialContext, controlState);
            case TRIGGER_FLOW -> triggerFlow(flow, step, rule, action, currentContext, controlState);
        };
    }

    private ActionOutcome sleep(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext) {
        Optional<Long> seconds = longParameter(action, "seconds");
        if (seconds.isEmpty() || seconds.get() < 0L || seconds.get() > MAX_SLEEP_SECONDS) {
            return failed(flow, step, rule, action, currentContext,
                    "Sleep action requires seconds between 0 and " + MAX_SLEEP_SECONDS);
        }
        long startedAt = System.currentTimeMillis();
        try {
            sleeper.sleep(seconds.get() * 1_000L);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return failed(flow, step, rule, action, currentContext, "Sleep interrupted");
        }
        return new ActionOutcome(
                ActionControl.NONE,
                currentContext,
                List.of(record(flow, step, rule, action, StepActionStatus.COMPLETED,
                        "Slept for " + seconds.get() + " second(s)", startedAt)),
                "");
    }

    private ActionOutcome retryCurrentStep(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            ExecutionContext beforeStepContext,
            ControlState controlState) {
        int maxAttempts = retryLimit(action);
        String key = flow.id() + ":" + step.id() + ":" + action.id();
        int attempts = controlState.stepRetryCounts.getOrDefault(key, 0);
        if (attempts >= maxAttempts) {
            return failed(flow, step, rule, action, currentContext,
                    "Retry current step limit reached (" + maxAttempts + "); " + latestOutcome(currentContext, step));
        }
        controlState.stepRetryCounts.put(key, attempts + 1);
        return completed(flow, step, rule, action, beforeStepContext, ActionControl.RETRY_CURRENT_STEP,
                "Retrying current step '" + flow.stepLabel(step) + "' (" + (attempts + 1) + "/" + maxAttempts + ")");
    }

    private ActionOutcome retryFlowFromStart(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            ExecutionContext initialContext,
            ControlState controlState) {
        int maxAttempts = retryLimit(action);
        String key = flow.id() + ":" + action.id();
        int attempts = controlState.flowRetryCounts.getOrDefault(key, 0);
        if (attempts >= maxAttempts) {
            return failed(flow, step, rule, action, currentContext,
                    "Retry flow limit reached (" + maxAttempts + "); " + latestOutcome(currentContext, step));
        }
        controlState.flowRetryCounts.put(key, attempts + 1);
        return completed(flow, step, rule, action, initialContext, ActionControl.RETRY_FLOW_FROM_START,
                "Retrying flow from start (" + (attempts + 1) + "/" + maxAttempts + ")");
    }

    private ActionOutcome triggerFlow(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            ControlState controlState) {
        String targetFlowId = action.parameters().getOrDefault("flowId", "").strip();
        if (targetFlowId.isBlank()) {
            return failed(flow, step, rule, action, currentContext, "Trigger flow action requires flowId");
        }
        Optional<FlowDefinition> resolved = flowResolver.resolve(targetFlowId);
        if (resolved.isEmpty()) {
            return failed(flow, step, rule, action, currentContext, "Triggered flow not found (deleted)");
        }
        String targetName = resolved.get().name();
        if (controlState.flowStack.contains(targetFlowId)) {
            return failed(flow, step, rule, action, currentContext, "Triggered flow cycle detected for '" + targetName + "'");
        }

        ExecutionContext triggerContext = contextForTriggeredFlow(currentContext, resolved.get());
        long startedAt = System.currentTimeMillis();
        ExecutionResult triggered = executeInternal(resolved.get(), triggerContext, controlState);
        // The parent result keeps only action records, so the child gets its own Flow Log entry.
        for (Consumer<ExecutionResult> listener : executionListeners) {
            try { listener.accept(triggered); } catch (RuntimeException ignored) { }
        }
        List<StepActionExecutionRecord> records = new ArrayList<>(triggered.actionRecords());
        if (!triggered.success()) {
            String reason = "Triggered flow '" + targetName + "' failed: "
                    + Objects.requireNonNullElse(triggered.failureMessage(), "unknown failure");
            records.add(record(flow, step, rule, action, StepActionStatus.FAILED, reason, startedAt));
            return new ActionOutcome(ActionControl.FAIL_FLOW, currentContext, List.copyOf(records), reason);
        }

        ExecutionContext mergedContext = triggered.finalContext()
                .map(finalContext -> mergeVariables(currentContext, finalContext.variables()))
                .orElse(currentContext);
        records.add(record(flow, step, rule, action, StepActionStatus.COMPLETED,
                "Triggered flow '" + targetName + "' completed", startedAt));
        return new ActionOutcome(ActionControl.NONE, mergedContext, List.copyOf(records), "");
    }

    private ActionOutcome completed(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            ActionControl control,
            String message) {
        return new ActionOutcome(
                control,
                currentContext,
                List.of(record(flow, step, rule, action, StepActionStatus.COMPLETED, message)),
                message);
    }

    private ActionOutcome failed(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            ExecutionContext currentContext,
            String message) {
        return new ActionOutcome(
                ActionControl.FAIL_FLOW,
                currentContext,
                List.of(record(flow, step, rule, action, StepActionStatus.FAILED, message)),
                message);
    }

    private StepActionExecutionRecord record(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            StepActionStatus status,
            String message) {
        return record(flow, step, rule, action, status, message, System.currentTimeMillis());
    }

    private StepActionExecutionRecord record(
            FlowDefinition flow,
            FlowStep step,
            StepConditionActionRule rule,
            StepAction action,
            StepActionStatus status,
            String message,
            long startedAt) {
        long completedAt = Math.max(System.currentTimeMillis(), startedAt);
        return new StepActionExecutionRecord(
                flow.id(),
                step.id(),
                rule.id(),
                action.id(),
                action.type(),
                status,
                message,
                startedAt,
                completedAt);
    }

    private int retryLimit(StepAction action) {
        Optional<Long> configured = longParameter(action, "maxAttempts");
        if (configured.isEmpty()) {
            return DEFAULT_RETRY_LIMIT;
        }
        long value = configured.get();
        if (value < 0L) {
            return DEFAULT_RETRY_LIMIT;
        }
        return (int) Math.min(value, MAX_RETRY_LIMIT);
    }

    private String latestOutcome(ExecutionContext context, FlowStep step) {
        var history = context.stepHistory().get(step.id());
        if (history == null || history.isEmpty()) return "no recorded step outcome";
        var latest = history.getLast();
        return latest.responseStatusCode() > 0 ? "last response status: " + latest.responseStatusCode()
                : "no HTTP response; execution failure: " + latest.failureType();
    }

    private Optional<Long> longParameter(StepAction action, String key) {
        String value = action.parameters().get(key);
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(value.strip()));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private ExecutionContext contextForTriggeredFlow(ExecutionContext currentContext, FlowDefinition targetFlow) {
        ExecutionContext triggerContext = ExecutionContext.start(
                currentContext.runId(),
                targetFlow.id(),
                currentContext.metadata(),
                System.currentTimeMillis());
        return mergeVariables(triggerContext, currentContext.variables());
    }

    private ExecutionContext mergeVariables(ExecutionContext base, Map<String, String> variables) {
        ExecutionContext merged = base;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            merged = merged.withVariable(entry.getKey(), entry.getValue());
        }
        return merged;
    }

    private ExecutionContext complete(ExecutionContext context) {
        long completedAt = Math.max(System.currentTimeMillis(), context.startedAtEpochMillis());
        return context.markCompleted(completedAt);
    }

    private enum ActionControl {
        NONE,
        BREAK_FLOW,
        RETRY_CURRENT_STEP,
        RETRY_FLOW_FROM_START,
        FAIL_FLOW
    }

    private static final class ControlState {
        private final Consumer<StepExecutionProgress> progress;
        private final Map<StepKey, Integer> attempts = new HashMap<>();
        private ControlState(Consumer<StepExecutionProgress> progress) { this.progress = progress; }
        private final java.util.ArrayDeque<String> flowStack = new java.util.ArrayDeque<>();
        private final Map<String, Integer> stepRetryCounts = new HashMap<>();
        private final Map<String, Integer> flowRetryCounts = new HashMap<>();
    }

    private record StepKey(String flowId, String stepId) { }

    private void report(ControlState state, StepExecutionProgress event) {
        try { state.progress.accept(event); } catch (RuntimeException ignored) { /* Observers cannot alter execution. */ }
    }

    private record ActionOutcome(
            ActionControl control,
            ExecutionContext context,
            List<StepActionExecutionRecord> records,
            String message) {
        private static ActionOutcome none(ExecutionContext context) {
            return new ActionOutcome(ActionControl.NONE, context, List.of(), "");
        }

        private ActionOutcome withPrependedRecords(List<StepActionExecutionRecord> existing) {
            return new ActionOutcome(control, context, List.copyOf(existing), message);
        }
    }
}
