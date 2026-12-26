# Corestra workspace guidance

## Project and source of truth

Corestra is an implemented Burp Suite extension for multi-step HTTP flow orchestration,
session management, and access-control testing. It is not an empty workspace or a scaffold.
Package root: `dev.nquangit.corestra`.

Use current source code, `pom.xml`, and tests as the source of truth. `CLAUDE.md`,
`README.md`, and older architecture/planning documents provide context but contain stale
claims about UI placement, constructor signatures, feature scope, and Montoya isolation.
Check actual declarations before using APIs or reconstructing domain objects.

## Build and verification

- Java release target: 21.
- Maven project, Montoya API `2026.4` (provided), Jackson `2.20.2`, JUnit Jupiter `5.13.4`.
- Maven Shade packages Jackson dependencies; Montoya is supplied by Burp at runtime.
- Java 21 and Maven 3.9.12 were available in this workspace when checked on 2026-09-16.
  Check the current environment rather than assuming Maven is missing.

```bash
mvn compile
mvn test
mvn test -Dtest=FlowEngineTest
mvn test '-Dtest=FlowEngineTest#methodName'
mvn package
# Offline verification when dependencies are already cached:
mvn -o test
```

Load `target/corestra-0.1.0-SNAPSHOT-all.jar` into Burp. The thin JAR is
`target/corestra-0.1.0-SNAPSHOT.jar`. Build output belongs in ignored `target/`.

Tests mirror production packages under `src/test/java`; fixtures are in
`src/test/resources/fixtures`. They use fake transports, interface stubs/dynamic proxies,
injected clocks, sleepers, and ID generators. Reuse these seams instead of requiring a
live Burp runtime. Some Swing/bootstrap tests skip in headless environments; a passing
unit suite does not establish that the extension was manually tested in Burp.

For behavior changes, add a focused regression test and run the relevant tests, followed
by the full suite as appropriate. Documentation-only changes need no new unit tests.

## Runtime wiring and package map

`CorestraExtension.initialize()` sets the extension name and delegates to
`CorestraBootstrap.initialize()`. Bootstrap constructs services, repositories, controllers,
and panels, then registers the suite tab, context menus, session action, and HTTP handlers.
`ServiceRegistry` holds the API, flow repository, and engine and supports closeable services;
the bootstrap registers the session scheduler for cleanup through the unloading handler.

| Package | Responsibility |
| --- | --- |
| `bootstrap` | Object graph, registration, shared runtime lifecycle. |
| `config` | Persistence and preference keys. |
| `flow`, `flow.rule`, `flow.control` | Flow/step definitions, extraction/injection rules, triggers, conditions and actions. |
| `flow.execution` | Step execution, immutable context/results, dependencies, recovery and aggregation. |
| `http.extract`, `http.inject` | Snapshot-based extraction and request-template mutation. |
| `http.json` | `JsonPathSelector`, the one JSON selector every feature uses. |
| `integration` | HTTP transport, live traffic handlers and Burp session-handling action. |
| `session` | Project session profiles, scoped selection, authentication, extraction/injection and scheduling. |
| `auth`, `auth.runtime`, `auth.analysis` | Auth Providers/Profiles, auth flows and rules; shared by Session Handler and Access Testing. Storage behind `auth.AuthStore` (implemented by `InMemoryAccessRepository`). |
| `variable` | `{{scope.key}}` template rendering and variable resolution (shared). |
| `access` and subpackages | Access Testing domain, scenarios, matrices, runners, evaluation, evidence and persistence. |
| `intel`, `intel.flow`, `intel.access` | Offline, deterministic suggestions (no LLM, no traffic): value-based extract→inject correlation for flows; identifier detection, operation inference, risk scoring, strategy readiness and template parameterization for Access Testing. |
| `persistence` | Flow/project JSON, metadata, settings, migration and UI preferences. |
| `actions` | Burp context menus, request capture and flow execution actions. |
| `ui`, `ui.flowise`, `ui.project`, `ui.session`, `ui.access`, `ui.component` | Swing views/controllers, native editors and theme components. |

Keep the entrypoint minimal. Wire shared runtime collaborators in bootstrap and inject
them into consumers. Avoid adding business logic to Swing listeners or expanding already
large controllers/runners with unrelated responsibilities.

## Flow execution and HTTP transport

- `FlowDefinition`, `FlowStep`, rules and `StoredRequestTemplate` describe reusable flows.
  Prefer immutable updates; preserve all existing fields when replacing a step or flow.
  Current models include more fields and overloads than the original planning documents.
- `FlowWorkspaceController` owns flow selection, selected step, persistence updates and
  execution results; publish changes through its listener/update methods.
- `FlowEngine` delegates each enabled step to `StepExecutor`: inject variables into the
  request, send through `HttpClient`, record the response, extract variables and propagate
  a new `ExecutionContext`. Error strategies and condition/action rules control continuation,
  retries, sleeps and triggered flows. Preserve existing bounds on retries and trigger depth.
- `ExecutionContext` is immutable; use its returned replacement after each update.
- Flow settings live in `FlowDefinition.rules()` (`flow.FlowRuleSet`: shared inject/extract rules, per-rule
  `excludedSteps`, ordered `defaultVariables`). Any path that applies a step's rules must go through
  `flow.FlowStepEffective` (`of(flow, step)`, `materialize(flow)`, `withDefaults(flow, vars)`): `FlowEngine`,
  Auto Trigger's live step, Access Flow Targets, teardown, validators, hasher and analyzers already do. Copies of a
  flow (slices, setup prefixes) must keep `flow.rules()`.
- Target rules (`flow.TargetRule`): `FlowRuleSet.targetRules` (first enabled match on the template origin, `excludedSteps`)
  and `FlowStep.targetRule` (wins; disabled = use the flow's). `FlowStepEffective.of` puts the effective rule on the step;
  `StepExecutor` resolves it before inject rules (`TargetRule.resolve`: connect origin/URL, Host, SNI; render failure =
  INPUT_ERROR, not sent) and skips it in Manual Testing. SNI rides `integration.TransportOptions` (thread-local for one
  synchronous send) to `MontoyaHttpClient` → `RequestOptions.withServerNameIndicator`; `ProxyPipelineHttpClient` refuses it.
  `StepExecutionRecord.target` / `FlowExecutionLog.Entry.target` carry the summary.
- Every JSON value selection (extract, inject, conditions, auth/session outcome rules, Access evaluation,
  Global Retry, transforms, Watch, Manual ignore rules, Auto Trigger and Session scope criteria) goes through
  `http.json.JsonPathSelector`: legacy dot/index paths keep their old meaning, other paths are full
  Jayway JSONPath. New JSON features must reuse it rather than walking paths by hand.
- Transport is `SessionAwareHttpClient -> RoutingHttpClient -> MontoyaHttpClient` or
  `ProxyPipelineHttpClient`, selected by project settings. Preserve both sending modes.
- Bootstrap uses a late-bound `SessionManager` reference to resolve its dependency cycle
  with the engine and session-aware transport.
- The engine is independent of Swing and concrete transport, but the execution boundary
  is not wholly Montoya-free: `HttpClient` uses Montoya `HttpRequest`/`HttpResponse`, and
  `StepExecutor` bridges stored requests to these types. Test through the existing seams.

## Three distinct automatic integration paths

1. `CorestraSessionHandlingAction` uses `SessionHandlingFlowMapper` to run flows opted into
   Burp session handling. Keep failures isolated from the live request.
2. `CorestraSessionHttpHandler` and `SessionAwareHttpClient` use project `SessionManager`
   profiles for scoped authentication and extraction/injection. `SessionGuard` prevents
   recursive session work; `SessionSchedulerService` handles scheduled authentication.
   Runtime binds (`SessionManager.bind/unbind`, linked profiles only, one hop, never persisted): a
   bound profile keeps its scope but every `prepare*` resolves to the target, so the plan's
   `profileId` (extraction, re-login, templates) is the target's. Linked profiles keep no local
   injection/extraction rules (`SessionProfile` constructor drops them).
3. `AutoTriggerHttpHandler` applies per-step trigger rules to matching Burp traffic. It runs
   prerequisites before the live request, applies the trigger step's request rules, then
   extracts from the live response before running downstream steps and the matched trigger's own
   aggregation (`flow.TriggerAggregation`; the flow-level `AggregationPlan` is legacy, migrated on load).

`GlobalRetryHttpHandler` (registered right after `CorestraTrafficOrigin`, before the paths
above) applies `ProjectSettings.retry()` (`http.retry.RetryConfig`) to live
Proxy/Repeater/Intruder/Scanner traffic. Request side: `RetryConfig.select` picks the first
enabled `RetryProfile` covering the request (tools, Burp scope, host/path regex, methods); the
request waits on `HostCooldownGate` if its host is cooling down. Response side:
`LiveRetryEngine` evaluates the profile's ordered `RetryRule`s with `RetryRuleEvaluator`
(conditions: same group = AND, groups = OR) on the original and every resent response; RETRY
resends via a Corestra-origin `MontoyaHttpClient`, STOP delivers as-is; notes and highlights are
added to the annotations. `RetryRuleTester` backs the tab's offline Test view; `RetryPresets`
holds WAF/rate-limit templates; `LegacyGlobalRetryPolicy` only migrates the first flat
`globalRetry` format. It must stay before the Session Handler so session-lost detection and Auto
Trigger see the final response. No-response failures never reach a response handler.
UI (`ui.retry.GlobalRetryPanel`): profiles are a tab strip (`ui.component.RecordTabs`, generic: dot tone, "+",
inline rename, drag reorder, MenuGroup menu with confirmed Delete/Clear all) in priority order, leftmost tried first;
no profiles = `EmptyStateCard` "No retry profiles". Edits stay in the form until the explicit Save.

Everything Corestra logs goes to `diagnostics.CorestraLog` (Log view on the right-edge icon rail, `ui.log.LogPanel`); `api.logging()` is not
used at all. It is created and installed first in bootstrap (record level from the Burp preference `corestra.log.level`,
default INFO) so storage quarantine (`CorestraLog.reportQuarantine`) is captured. Levels: ERROR (failures, a request sent
without its session), WARN (failed re-login/resend, swallowed traffic-path exceptions, session injected into a
logout-like request), INFO (what Corestra did: re-login, resend or why not, auth flow runs, lane runs, Global Retry,
Auto Trigger, Watch, scheduler, Access runs), DEBUG (per-request Session Handler decisions, per-step flow detail, stack
traces; build text only inside the `debug(..., Supplier)` form). Each entry carries the thread's `LogTrace` id: the Session
Handler opens `L-<messageId>` around both callbacks, so re-login and its auth flow share it; runs use `openIfAbsent`
(`M`, `F`, `A`, `S`, `T`, `W`) so a run started by a traced action keeps the caller's trace; work handed to an executor
reopens the captured id. `SessionManager` records an `AuthChangeCause` at every generation advance; Manual Testing's
"Authentication changed" error names it. In memory only, 5000 entries, repeats collapse, 250 ms batched refresh.
Names, never ids, in text.

Global HTTP handlers are already part of the implementation. Preserve scope matching,
recursion guards, Corestra-origin traffic exclusion in auto-trigger, execution stop bounds,
and pending request/response context. In particular, do not move downstream execution ahead
of trigger-response extraction: later steps can depend on those extracted variables.

Other extensions can explicitly opt into Auto Trigger through `EXTENSIONS` (`EXTENDER`
alias); legacy empty tool lists exclude this source. `CorestraTrafficOrigin` uses per-send
nonces and live message IDs across callback threads and strips its private header before
transmission. Bootstrap shares it with the native sender, trigger and session boundaries.
Preserve this guard; a thread-local alone is insufficient, and blanket EXTENSIONS exclusion
would disable foreign-extension triggers. Session Handler: `SessionScope.tools()` (`SessionToolSources`: All Burp tools / Only PROXY,REPEATER,INTRUDER,SCANNER,OTHER + opt-in EXTENSIONS; absent = all Burp tools, no extensions) is checked by `SessionManager.selectLiveProfile` for live traffic only; `selectProfile` (Corestra's own sends) ignores it; an inherit-session Auto Trigger match keeps the unfiltered path. Network failures have `ExecutionFailureType` in
`StepExecutionRecord`; cancellation/input/session-binding safeguards precede retry actions.
The live Burp target does not execute through the engine's send/retry loop.

Use `api.http().sendRequest(...)` through the transport for execution.
`sendToRepeater(...)` opens a prepared request; it does not automatically send it.
Verify unfamiliar Montoya signatures against the actual dependency JAR with `javap` or the
local Javadocs before implementation.

## Access Testing subsystem

- `AccessWorkspace` is an immutable snapshot; `InMemoryAccessRepository` owns updates and
  invokes the project persistence callback. `AccessUiController` connects it to the UI.
- Auth providers describe flow-backed authentication; auth profiles describe actors and
  bindings/manual auth. `auth.runtime.AuthManager` manages Access Testing auth.
  This is a different service from the project-wide `session.SessionManager`.
- Data profiles, request templates and saved flow targets feed `AccessTestCase` matrix rows.
  `MatrixGenerator` and dependency analysis assist setup and row generation.
- Scoped template variables use `env`, `auth`, `data`, `scenario`, `runtime`, and `legacy`.
  Reuse `TemplateRenderer`, `VariableResolver` and scoped stores; preserve strict rendering
  and unresolved-variable reporting. A lone `}}` (nested JSON bodies) is literal text, not a
  malformed placeholder, matching Flowise rendering.
- Flowise flow tab menu "Create Auth Provider from Flow…" opens the Auth Provider editor via
  `ui.access.AuthProviderEditor.createFromFlow` (shared `AuthProvidersPanel.showEditor` loop).
- Auth Provider templates (`auth.template.OAuthTemplates.generate(Inputs, ids)` → provider + Flowise flows; UI
  `ui.access.AuthProviderTemplateDialog`, "+ > New provider from template…", `AuthProvidersPanel.saveTemplate` adds the
  flows through `AccessUiController.setFlowAdder` before saving the provider). Provider values are flow default
  variables (`client_id`, `client_secret`, `scope`, `audience`, `redirect_uri`); a same-named credential wins. Refresh-token
  rotation uses flat `{{refreshToken}}` (state beats credential in `AuthFlowExecutor.initialVariables`). PKCE paste mode =
  INTERACTIVE rule whose prompt `InjectionService` renders with the step variables. OIDC discovery: `OidcDiscovery` +
  `AccessUiController.setUrlFetcher` (bootstrap, Corestra-origin GET).
- Whoami (`auth.AuthWhoami` on `AuthProvider.whoami`, absent = none; request + success rules, no rule = 2xx): the Access
  pre-run actor check (`SingleAccessTestRunner.unusableActors`) sends it instead of the validate flow (relogin once);
  `SingleAccessTestRunner.whoami/checkWhoami` + drawer section Check > Whoami ("▶ Check now as", `AccessUiController.checkWhoami`,
  raw text ↔ template via `ui.access.WhoamiRequestText`). `AuthProviderFormModel` carries it (keep it in every copy).
- `SingleAccessTestRunner` supports request templates and flow targets, scenario setup,
  authentication, target execution, evaluation, post-checks, teardown and evidence. It delegates to
  package-private parts in `access.runner`: `FlowTargetRunner` (flow-target rows), `PostCheckRunner` +
  `PostCheckAssertions`, `TeardownSteps`, `TargetSender` (send + target auth retry decision) and
  `RunnerSupport` (stateless helpers). Target requests are rendered by `AccessTargetRequestPreparer`
  (shared with `RaceRunner`).
  `AccessPlanRunner` orchestrates batches; `RaceRunner` runs synchronized parallel batches.
- Preserve dry-run/validation behavior, cancellation, concurrency limits, actor/scenario
  isolation, and distinctions between run status and evaluation verdict.
- `BasicResultEvaluator` applies response checks/evaluation profiles. `RedactionService`
  redacts evidence summaries; project exports keep every value; finding drafts use `access.report`.
- `access.importer` supports OpenAPI (JSON/YAML via shaded jackson-dataformat-yaml, SnakeYAML relocated; local `$ref`s only) and Postman request-template imports.

## UI conventions

Before any UI change, read and follow the UI contract; the first section of `CLAUDE.md` says where it is and what to do when it is missing.

The root `CorestraRootPanel` uses **`JTabbedPane.TOP`** with tabs in this order:
Flowise, Manual Testing, Authentication (sub-tabs Auth Providers, Auth Profiles, Session Handler), Access Testing, Project. Watch, Global Retry and Log are
not tabs: they are global views on the `ui.component.ViewRail` icon rail at Corestra's right edge (Ctrl+Alt+W/G/N),
opened as drawers; per-tab views (Flowise Target, If/Then, Trigger; Manual Testing If/Then, Compare) follow the global ones on
the same rail, with number badges (`ViewRail.setCount`); names show on hover, always or never (`ViewRail.Labels`). A click outside or Esc closes a drawer with nothing unsaved and
stashes it only when it is dirty (`Drawer.Spec.dirty`, `ui.component.UnsavedChanges`); the host keeps one stash per drawer key
(Flow settings, Auth Provider, Auth Profile, If/Then, …) aside while another drawer is open, each with its own rail item.
Opening a held key with the same title brings that drawer back; drawers open at full width at once.
Do not restore the historical left-tab
layout unless the requested UI change calls for it.

Flowise contains per-flow tabs; each has a left column (one-line reorderable/toggleable step
rows over the Rules tab; Target, If/Then and Trigger are rail views; If/Then rules are edited on an inline card page,
`ConditionActionEditorPage`, and the view implements `ui.component.UnsavedChanges`) and Burp-native request | response editors
at full height on the right. Authentication
contains the shared Auth Providers (card grid) and Auth Profiles (avatar rows grouped by provider); both are painted
JLists with an in-row switch (see `ui.component.ActorAvatar`). Access Testing contains Data Profiles,
Templates, Flow Targets, Evaluation Profiles, Matrix and Results tabs.

- Use native editors from `createHttpRequestEditor` / `createHttpResponseEditor`.
- Follow `ThemeCoordinator`, `UiTheme`, `StyledButton`, and Burp theme/font APIs.
- Keep network execution off the Swing event-dispatch thread. Follow existing `SwingWorker`
  usage and marshal UI updates back to the EDT.
- Keep controller state authoritative; avoid independent copies of selected flows in panels.
- `setActiveFlow()` clears step selection. Validate selected-step membership before
  refreshing step-specific fields.
- Step drag listeners must exclude interactive children such as enable/disable checkboxes.
- Prefer restrained colors, clear spacing, and dialogs/collapsible controls for advanced options.
- Copy shortcuts on rows: `RowActions.copy(label, row -> text)` binds Ctrl/Cmd+C (replacing the table's raw-cell
  copy and cut), `copyValue` binds Ctrl/Cmd+Shift+C, `copyReported` adds per-row feedback; rows are model indexes,
  feedback is a `Toast`, and `clipboard(sink)` injects a fake clipboard for headless tests.
- Row actions live in right-click menus via `ui.component.RowActions` (double-click/Enter edits,
  Delete removes); keep only primary workflow buttons (Run, Generate, Import) in toolbars.
- Menu items belong to a `ui.component.MenuGroup` (Create, Edit, Copy/Paste, Run, Suggest, Delete); menus are sorted
  by group with separators between groups and colored bars/text (light/dark). Give non-default `RowActions` items a
  `.group(...)`; there is no `separator()` any more.
- Rule clipboard/copy: `flow.rule.RuleClipboard` + `flow.rule.RuleCopy`, UI in `ui.flowise.RuleTransfer`. Read and
  write rule JSON only through `RuleClipboard` (never concatenate strings).
- Shadow replay (`shadow`, `ui.shadow`): Autorize-style replay of live traffic as chosen Auth Profiles; handler registered last; see CLAUDE.md and `guides/SHADOW_REPLAY.md`.
- GraphQL (`http.graphql`, shared parser; never throws) and WebSocket as actors (`websocket`, `ui.websocket`, reuses `ShadowPreparer`): see CLAUDE.md and `guides/GRAPHQL_WEBSOCKET.md`. A GraphQL session-scope criterion parses the body of every live request it checks; keep it next to a HOST/PATH condition.
- UI kit, drawers, view rail (`ui.component.ViewRail`: Watch, Global Retry, Log, Sessions (`ui.session.SessionQuickPanel`: live-session pause switch `ProjectSettings.liveSessions`, per-profile enable/bind/auth/open) and per-tab views such as Flowise Target/If/Then/Trigger and Manual If/Then/Compare),
  palette, CollapsibleTabs, `EmptyStateCard` and Watch console: see the root UI paragraph and UI conventions in `CLAUDE.md`.
- Watch (Board | Configure, multi-account watches): see the Watch bullets in `CLAUDE.md`. Keep one session path: account
  probes go through `integration.watch.WatchAccounts` (the FIXED Manual lane calls), never a second injector. Board values
  come only from `WatchResultHistory` (`WatchBoardModel` is pure and unit-tested); the board never sends traffic itself.
  `WatchResult`/`WatchSnapshot` keep their single-account constructors; multi-account parts live in `actors()`.
- Flowise and Manual Testing detail pop-out (`ui.flowise.StepDetailColumn` + `ui.component.PopOutWindow`, one reused JFrame per workspace, real tabs reparented, bounds pref
  `corestra.detailWindow.bounds` clamped to connected screens; the window also holds the step's rail views, `ViewRail.lend`/`giveBack`): see the Flowise layout bullet in `CLAUDE.md`.
- Flowise Highlight view (`ui.flowise.highlight`): `RuleHighlighter` locates rules with the runtime's own code (never a
  second matcher); `HighlightText` (pretty JSON + phantom lines, exact offsets) and `HighlightPalette` are pure and
  unit-tested; `HighlightPane` owns the switch, worker and cache. Flowise only (Manual Testing has its own editors).
- Flowise rule editing is an inline page, not a dialog: `RuleSummaryPanel.useInlineEditor()` swaps the Rules tab to
  `ui.flowise.RuleEditorPage` (← Rules · Extract/Inject rule, Enabled switch, Save) around `RuleEditorDialog.build*Form(..., page=true)`
  (one column, `compactPage`: the everyday fields and a one-line `ruleResult`, the rest (name, write strategy, transforms, full live test) folded under
  "▸ More · name · N transforms", which maximizes the column while open; an error on a folded field opens it; hidden OK button `SAVE_BUTTON`, same validation, errors inline; Suggest reads the editor selection on click).
  Saves re-resolve flow/step/rule by id (`RuleEditSession`; deleted → inline problem + "Save as new rule"). Unsaved changes
  (`RuleEditorPage.state` snapshot) ask Save / Discard / Keep editing on ← Rules/Esc, another step/flow (Keep re-selects it)
  or another detail tab; `HotkeyAction.RULE_EDITOR_SAVE` (Ctrl+S). Manual Testing uses the same page (`useInlineEditor`, detail-tab veto). Flow settings shared rules: `FlowSettingsPanel.RulesHost` (same page and questions, flow-change veto) implements `UnsavedChanges`, so the drawer stashes, shows "Not saved" and saves on Ctrl+S. `RuleSummaryPanel`'s dialog path (without `useInlineEditor`) has no production caller left.
- Form dialogs go through `ui.component.FormDialogs.showForm`; inline-editable tables must commit
  on focus loss and on OK. Layouts must work in a ~1280x720 Burp window (`WrapLayout` toolbars,
  `StableSidebarSplitPane`, no large fixed preferred sizes).
- Never display ids/UUIDs; show names and disambiguate duplicates without the id.
- Auto Trigger match rules: METHOD, HOST, PATH, HEADER, BODY, QUERY, URL, COOKIE, PARAMETER,
  CONTENT_TYPE, each with NOT / ignore-case, combined ALL (default) or ANY.

## Persistence and compatibility

- Burp `extensionData()` stores project-scoped flows, metadata, settings, session profiles,
  and Access Testing state. UI preferences use `preferences()`.
- Flow JSON is versioned via `FlowSerializer` and `PersistenceMigrationService`.
  Captured step responses use Base64 `lastResponseRaw` for viewer restoration.
- `ProjectSerializer` / `ProjectDocument` handle project import/export across subsystems.
  Preserve secret exclusion and compatibility with existing files when adding fields.
- Access project persistence includes reusable configuration, matrix rows, results, evidence,
  latest summary and report drafts. Runtime scenarios are omitted by
  `AccessWorkspaceConfiguration.projectState()`.
- Session profiles include session state; do not assume all authentication/session values
  are transient. Project export writes every value (one mode, no sanitizing).
- Access/session repositories quarantine malformed stored documents. Preserve these recovery
  paths and do not overwrite valid user data with constructor defaults.
- Round-trip and migration tests belong with serialization changes.

## Code conventions and reading guide

JavaDoc public classes, interfaces, enums and public methods. Prefer small focused classes,
explicit immutable data and structured HTTP/JSON parsing. Keep dependencies minimal and
follow the existing Java/JUnit style.

Start with the source entrypoint and bootstrap, then the relevant controller, service and
tests. `USAGE.md` covers the broader feature set. Supplemental local references:

- `CLAUDE.md` — useful orientation, but verify against current code.
- `docs/architecture.md` and `docs/user-guide.md` — older architectural/user context.
- `docs/plans/corestra-flowise-implementation-plan.md` — historical Flowise plan.
- `docs/research/montoya-reference.md` — historical API notes, not current environment facts.
- `docs/superpowers/` — later persistence and auto-trigger design/fix notes.
- `docs/burp-suite-montoya-javadoc/` — local API reference.

`docs/` and `screenshots/` are ignored by the current `.gitignore`; local documents may be
absent in another checkout. Do not assume they are tracked or force-add them incidentally.
