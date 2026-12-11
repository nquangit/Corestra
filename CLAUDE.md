# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.
`AGENTS.md` holds the longer workspace guide; this file is the quick reference. When either
document disagrees with the code, **the code, `pom.xml`, and tests win**.

## Build and test

Build and test through **WSL (kali-linux)**, not native Windows:

```bash
wsl -d kali-linux -- bash -lc "cd /mnt/d/Me/PEN/Web/BurpsuiteHelp/Extensions/dev/Corestra && mvn test"
```

Inside that shell:

```bash
mvn test                                  # compile + all tests (~1000 tests; some Swing tests skip headless)
mvn -o test                               # offline, when dependencies are cached
mvn test -Dtest=FlowEngineTest            # one class
mvn test '-Dtest=FlowEngineTest#method'   # one method
mvn package                               # target/corestra-0.1.0-SNAPSHOT-all.jar (load this into Burp)
```

- Java 21, Maven. Montoya API is `provided` (supplied by Burp, `montoya.version` in `pom.xml`);
  Jackson is shaded. CI (`.github/workflows/ci.yml`) runs `mvn clean verify` plus
  `.github/scripts/check_jar.py`.
- **Verify Montoya APIs with `javap` before using them.** Local jar:
  `~/.m2/repository/net/portswigger/burp/extensions/montoya-api/<version>/montoya-api-<version>.jar`
  (e.g. `javap -cp <jar> burp.api.montoya.http.message.responses.HttpResponse`).
  Invented API shapes are the main source of rework.
- TDD: write the failing test first. `flow`, `http`, `integration`, `session`, `access` are
  unit-testable without Burp; tests use fake `HttpClient`s, dynamic proxies, injected clocks,
  sleepers and ID generators — reuse those seams.

## What the extension is

Corestra (`dev.nquangit.corestra`) is a Burp Suite extension with four feature areas:

1. **Flowise** — reusable multi-step HTTP flows: extract values into variables, inject them into
   later requests, conditions/actions (retry, sleep, break, trigger another flow), aggregation.
2. **Session Handler** — project-wide session profiles with scope rules, scheduled re-auth,
   scoped extraction/injection on live Burp traffic.
3. **Access Testing** — actor-isolated authorization testing: Auth Providers/Profiles, Data
   Profiles, request templates, flow targets, matrix generation, scenario setup/teardown, race
   runs, evaluation, evidence, findings.
4. **Manual Testing** — editable request templates (`{{var}}`) run with session selection.

Root UI (`CorestraRootPanel`) uses `JTabbedPane.TOP`: Flowise, Authentication, Session Handler,
Access Testing, Watch, Global Retry, Log, Project (+ Manual Testing).
- **Log** tab (`ui.log.LogPanel`) shows `diagnostics.CorestraLog`, the only runtime log — **never use `api.logging()`**
  (nothing goes to Burp's Extensions output). Levels ERROR/WARN/INFO/DEBUG; record level = Burp preference
  `corestra.log.level` (default INFO). Static helpers `CorestraLog.error/warn/info(area, source, message, details)`,
  `debug(area, source, message, Supplier<String>)` (supplier runs only when DEBUG is recorded — use it on hot paths),
  `details(label, value, …)`, `describe(Throwable)` (stack only in DEBUG), `report`/`reportQuarantine`, `sink(area[, level])`.
  Entries carry the per-thread `diagnostics.LogTrace` id (`L-<messageId>` live message, `M`/`F`/`A`/`S`/`T`/`W-n` runs;
  `open`/`openIfAbsent` scopes; capture `current()` before handing work to another thread). Ring buffer 5000 entries
  (16 KB message, 32 KB details), repeats collapse ×N, badge = unseen ERROR+WARN, never persisted. Log what Corestra *did*
  (INFO) and why it skipped (DEBUG), not only failures; no input-validation dialogs. Text shows names, never ids.
  `SessionManager.lastAuthChange(profileId)` (`AuthChangeCause`) is recorded at every generation advance; binding errors name it.
  `RowActions.shownAs(Supplier)` = menu label computed when the menu opens.

## Wiring (read `bootstrap/CorestraBootstrap.java` first)

`CorestraExtension` only sets the name and calls `CorestraBootstrap.initialize()`, which builds
everything and registers tabs, context menus, the session-handling action and HTTP handlers.
`ServiceRegistry` holds closeables released on unload.

- Transport: `SessionAwareHttpClient → RoutingHttpClient → MontoyaHttpClient | ProxyPipelineHttpClient`
  (send mode from `ProjectSettings`, overridable per step).
- **Three `FlowEngine` instances**: main (session-aware), `accessFlowEngine` (uses
  `ActorIsolatedHttpClient` so project sessions never overwrite the tested actor), and the Manual
  Testing engine (own repository document). Manual actor lanes: `manual.ManualLaneRunner` runs one range per
  lane through `ManualTestRunner.run(runId, …)` (whole range per lane, sequential or parallel); `ManualLane`/
  `ManualLaneStore` (key `corestra.manual.lanes`) persist lanes per flow; `ManualLane.validate` forbids two lanes
  on one session (same FIXED profile, or >1 SCOPED/ASK). A lane may use another Auth Profile's Data Profile (cross-actor/IDOR;
  listed last as "— data of <owner>", never dropped). Step rows follow the selected lane (`StepListPanel.setLaneExecutionStatuses(…, focusLane)`,
  per-lane pills); chips show `ManualRunProgress.shortSummary()` via `LaneBar.setSummaries`. UI: `ui.manual.LaneBar` chips; panel state keyed by
  `LaneKey(flowId, laneId)`, `runLanes` maps runId → lane (Flow Log filter, Watch resolver). Breakpoints:
  `ManualSegments` + `ManualLaneRunner.runWithBreakpoints` (pause handler off the EDT, `ManualSwapDialog`,
  `ManualSwapModel.SwapEvent`); `StepListPanel.setBreakpointGutter` is opt-in. Breakpoint Request tab: `ManualLaneRunner.render`
  (render-only, nothing kept) → `ManualSwapDialog.Side` editors; hand-edited raw goes in `Decision.requests` →
  `ManualTestRunner.RequestOverride` → `StepExecutor.REQUEST_OVERRIDE_STEP` (skips template/inject except SigV4/session prepare;
  sent with `SEND_EXACT`, which `ManualSessionHttpClient` does not validate or live-extract). Watch on manual sends:
  `manual.ManualWatchHook` late-bound via `ManualSessionHttpClient.setWatchHook` (lane key from `setLaneResolver`).
  Compare (off-EDT, cached): `ManualLaneMatrix` (steps × actors, equality groups after `ManualIgnoreRules`,
  key `corestra.manual.compare.ignore`), `ManualPairDiff`, `ManualSeenValues`, `ManualRequestIdentity`,
  `ManualCompareSummary`; marks persisted by `ManualMarkStore` (`corestra.manual.marks`). Layout: no Save button
  (focus-loss save + Ctrl+S), ⚙ Options dialog, `LaneBar` wraps chips, flows reorder via `moveFlow`.
  Promote: `ManualPromotionPlanner` →
  `ManualPromoteDialog`; promoted targets set `AccessFlowTarget.inlineTemplates` (Access runner renders manual
  `{{var}}` itself). No automatic verdict anywhere in Manual Testing. UI shows raw values (no masking);
  only file exports/finding drafts are redacted.
- `SessionManager` is late-bound through an `AtomicReference` to break the engine ↔ session cycle.
- Three independent automatic paths on live traffic — keep them separate:
  `CorestraSessionHandlingAction` (Burp session rules), `CorestraSessionHttpHandler`
  (scoped session injection), `AutoTriggerHttpHandler` (per-step trigger rules; prerequisites →
  inject → send → **extract from live response before running downstream steps**).
  `CorestraTrafficOrigin` (per-send nonce + message IDs) stops Corestra reprocessing its own traffic.
- `GlobalRetryHttpHandler` (**Global Retry** tab, `ui.retry.GlobalRetryPanel`; ordered profiles → rules → AND/OR condition groups in `ProjectSettings.retry`, `http.retry`) is registered first among live
  handlers: host cooldown before session injection; retryable responses are resent
  (Corestra-origin) and replaced before Session Handler / Auto Trigger see them.

## Domain model (`flow`)

Immutable, Jackson-annotated. Rebuild the whole chain on change:
`new FlowStep(…) → new FlowDefinition(…) → controller.updateFlow(updated)`, preserving every field.

- `FlowStep` has ~15 fields (request template, extract/inject rules, preconditions, error
  strategy, `lastResponseRaw`, `triggerRule`, `includeInAggregation`, `conditionActionRules`,
  `sendModeOverride`, `manualInjectRulesEnabled`). Prefer the `with…` copy methods; if you use a
  constructor, use the full one so nothing is dropped.
- `ExecutionContext` is immutable — always use the returned instance.
- Flow settings: `FlowDefinition.rules()` = `FlowRuleSet` (shared inject rules run before the step's own, a step rule
  with the same target+selector wins; shared extract rules run after, a step extractor of the same variable wins;
  `excludedSteps` per rule id; `defaultVariables` < run/lane values < extracted). Apply only via `flow.FlowStepEffective`
  (`of`/`materialize`/`withDefaults`); copies of a flow keep `flow.rules()`. UI: pinned "⚙ Flow settings" row in
  `StepListPanel` (outside `listContainer`, so component index == step index), `FlowWorkspaceController.selectFlowSettings()`
  (then `selectedStep()` is null), `ui.flowise.FlowSettingsPanel.withStepDetail` swaps the detail area.
  `InjectRule.Target.REQUEST_REMOVE_HEADER` removes headers by name (no value; refused for session binding).
- `FlowEngine` limits: retries ≤ 10, sleep ≤ 300 s, triggered-flow depth ≤ 5 with cycle detection.

## Extraction / injection rules (`http.extract`, `http.inject`)

- `ExtractRule` side REQUEST|RESPONSE; types HEADER, COOKIE, JSON_PATH, REGEX, BODY_TEXT,
  BODY_RAW, STATUS_CODE. REGEX has `RegexSource` BODY | HEADERS (start line + headers) |
  FULL_MESSAGE (start line + headers + blank line + body) on **both** sides.
- **One JSON selector**: `access.evaluate.JsonPathSelector` (`select`, `bodyValues`/`bodyMatches`, `locations`,
  `validate`, `isQuery`, `rooted`, shared Jayway config `JAYWAY`). Simple paths (`a.b`, `items.0.id`, `items[*].id`,
  field-on-array broadcast, `$.a.b`) keep the legacy parser; anything else (`$..x`, filters, `['a.b']`, `[-1]`, `[0,1]`)
  goes to Jayway, unrooted queries get `$` prepended; `pointer:` = JSON Pointer. Every JSON selection uses it:
  extract (`JsonBodyExtractor` strict dot path first, array-aware fallback), inject (`JsonBodyInjector`: queries write
  every existing match via `locations`, never create), step conditions (first match), Auth/Session `AuthRuleType.JSON_PATH`
  (`AuthRuleEvaluator`, `TargetAuthFailureDetector`), Access evaluation/post-checks, Global Retry, `jsonPath` transform,
  Watch collections, Manual ignore rules (`ManualIgnoreRules.select` → per-body `Selected`), Auto Trigger
  `MatchType.JSON_PATH`, Session scope `SessionCriterionType.JSON_PATH`. Don't add another JSON path walker.
- `HttpMessageSnapshot.regexInput(source)` is the single source of truth for the text a regex
  searches; `ExtractionService` and `RegexSuggestionService` must both use it.
- Build snapshots from Montoya messages with `integration.HttpMessageSnapshots` so every path
  (engine, auto-trigger, session handler, manual, editor preview) renders start lines identically.
- `RegexSelection.fromRawMessage(...)` maps request/response editor selections to
  BODY/HEADERS/FULL_MESSAGE coordinates for "Suggest from editor selection".
- `InjectRule.Target`: HEADER, COOKIE, QUERY_PARAMETER, FORM_FIELD, JSON_PATH,
  REGEX_REPLACEMENT (body only), FULL_REGEX_REPLACEMENT (request line + headers + body; must keep
  the CRLFCRLF separator), RAW_BODY_APPEND, RAW_BODY_REPLACE. Regex replacements: STATIC/TEMPLATE
  use `$1` syntax; VARIABLE/INTERACTIVE values are inserted literally. Neither regex target is
  allowed for session-binding injections.
- TOTP (`http.transform.Totp`, RFC 6238, Base32 or `otpauth://` URI): `totp[:D[:P[:ALG]]]` transform and
  `{{totp:key}}` placeholders (InjectValueTemplate, ManualRequestTemplate, access VariableResolver,
  SessionManager) compute the code at send time. `ValueTransformService.sendTimeOnlyError` keeps `totp`
  out of every extract chain (ExtractionService + editors). Auth Profile "TOTP" tab = credentials whose
  value is an otpauth URI; its live preview timer runs only while the tab is visible.
- `Totp.setClockOffsetSeconds` (pref `corestra.totp.clockOffsetSeconds`, ±3600 s, default 0) shifts every TOTP code and the replay guard's windows (manual; no automatic skew detection).
- `http.transform.TotpReplayGuard` (process-wide, enabled by bootstrap from preference `corestra.totp.freshCodes`, default on): every send-time TOTP
  (`{{totp:}}` renderers, `totp` transform) reserves its time-step per secret and waits for the next step if already used; race runs,
  Access preview/validation and the transform tester use non-guarded paths (`VariableResolver(provider,false)`, `ValueTransformService.preview()`).
  Transforms `hmac`/`hmacBase64:ALG:KEY`, `pkceS256`, `base64Url*`, `jwtHeader`/`jwtPayload`/`jwtClaim:PATH`; InjectionService renders `{{var}}` in transform args.
  `{{pkce.verifier}}`/`{{pkce.challenge}}` (`http.transform.PkceValues`): verifier = Base64URL(HMAC-SHA256(process key, runId)), one per
  flow run; overlaid in `StepExecutor` and `AutoTriggerHttpHandler`, always overriding stored keys; never "missing" (`referencedVariableKeys`).
- `qrDecode[:all]` (`http.transform.QrCodes`, ZXing core shaded to `dev.nquangit.corestra.shaded.zxing`, QR readers only): image bytes,
  `data:image/...;base64,` or Base64 → the QR text verbatim (generic, never assumed otpauth). Text `base64Decode`/`base64UrlDecode`
  directly before `qrDecode` keeps raw bytes. Auth Profile TOTP tab: Import QR image… / Ctrl+V screenshot (non-TOTP text is shown,
  never stored; target row captured before the async decode); caps `QrCodes.MAX_BYTES`/`MAX_PIXELS` checked before allocation and a per-row otpauth inspector (never shows the secret).
- Transform groups: `group:NAME` in any chain runs a project group (`http.transform.TransformGroup`, stored in
  `ProjectSettings.transformGroups`; process-wide `TransformGroups` registry installed by bootstrap; depth ≤ 5,
  cycles rejected; send-time/raw-bytes checks see through groups). UI: `ui.flowise.TransformGroupsDialog`,
  "Groups ▾" in `ValueTransformHelp.controls`, Project > Transform groups. Checksums `md5/sha1/sha256/sha512/crc32`.
  Encoding: `htmlDecode/htmlEncode`, `jsonEscape/jsonUnescape` (Jackson), `unicodeUnescape`; `gunzip`/`inflate[:raw]` are raw-byte ops
  (16 MiB output cap). Text `base64Decode`/`base64UrlDecode` yield *lenient* bytes: UTF-8 text unless the next op decompresses.
- `{{runtime.*}}` (`http.transform.DynamicValues`: uuid, timestamp, epoch, isoTime, nonce, randomAlnum[.N],
  randomHex.N, randomDigits.N, randomInt.MIN.MAX; extra segment = label) resolve via `DynamicValues.overlay`, one
  overlay per send (InjectionService, ManualRequestTemplate, session RequestTemplateRenderer); never "missing" vars.
- Pipe transforms `{{key | t1 | t2:arg}}` (`http.transform.PlaceholderPipe`: parse with `\|` escape, args keep spaces;
  apply via `ValueTransformService`, errors name the key only) in all four renderers: session `RequestTemplateRenderer`
  (failure → unresolved), `InjectValueTemplate` (rename keeps the pipe suffix), `ManualRequestTemplate`, Access
  `VariableResolver` (`VariableErrorType.TRANSFORM_FAILED`; preview resolvers use the unguarded service).
- JSON casts `number`/`bool`/`json` (`http.transform.JsonCast`): as transforms they only validate; last in a placeholder pipe that fills
  a whole JSON string (`"{{id|number}}"`) all four renderers drop the quotes (`JsonCast.quoted`); last in a JSON_PATH rule chain
  `JsonBodyInjector.inject(..., cast)` writes that node type. `ManualFlowImporter.jsonEncoding` picks the cast from the original field;
  `InjectionSuggestionService.Suggestion` carries current/injected values; JSON number leaves in `ValueCorrelationService` get `number`.
- AWS SigV4: `InjectRule.Target.REQUEST_AWS_SIGV4` (value = `key=value` block parsed by `http.inject.AwsSigV4Config`,
  signed by `AwsSigV4Signer` with an injectable `Clock`); `InjectionService` defers these rules after all other rules of the
  call. Stored templates pass `StoredRequestTemplate.authority()` as `MutableHttpRequest.defaultAuthority` for the Host.
  Allowed for session binding (re-signing replaces headers); excluded from Manual Testing inlining; config/signer errors
  never echo input. Linked Session Handler rules render `{{credentials.*}}` (`SessionManager.renderProfileTemplate`).
  Bootstrap installs Burp's String→bytes (`AwsSigV4Signer.useBurpEncoding`). Export redacts only credential lines (`FlowExportSanitizer.sanitizeInjectValue`). UI: `ui.component.AwsSigV4Form`.
- Condition sources include `REQUEST_FULL_MESSAGE` / `RESPONSE_FULL_MESSAGE` for regex over the
  whole message.

## Intelligence (`intel`)

Deterministic, explainable heuristics only — no LLM, never sends traffic, reads captured data.
- `http.inject.InjectionSuggestionService.suggest(flow, step, storedValues)` also matches stored
  `credentials.*`/`auth.*`/`data.*` keys (last segment = field name, or equal value); RuleSummaryPanel
  reads them on the EDT via `InjectionVariableCatalog.storedValues()`.
- `ui.component.JsonPathCompletion.install(field, body, dialect)` autocompletes JSON selectors from a
  sample body (Flowise extract/inject rule editor). Auto extract hides noise headers
  (`ResponseExtractionSuggestionService.isNoiseHeader`).
- `intel.flow.ValueCorrelationService` matches values from earlier steps' `lastResponseRaw` /
  existing extractors against a later request (header incl. `Bearer` prefix, cookie, query, form,
  JSON leaf, path segment) and proposes extract+inject pairs; new extractors are re-verified with
  `ExtractionService`. `CorrelationApplier` applies them immutably. Used by Flowise "Suggest".
  Earlier steps' *requests* are also sources (REQUEST-side extractors; response sources win).
  `intel.flow.FlowRuleAutoApplier` (analyze → Plan with conflicts; apply) drives multi-request capture
  auto-apply and `ui.flowise.FlowRuleAnalysisAction` ("Analyze & apply rules…", confirms conflicts).
- `intel.access`: `ObjectIdentifierDetector`, `OperationClassifier`, `AccessInsightService`
  (score + strategy readiness), `TemplateParameterizer` (literal ids → `{{data.*}}`). Used by
  Access Testing > Templates > Insights.
- Access runs strip captured identity first (`access.runner.CapturedIdentityScrubber`); JSON paths
  in evaluation use `access.evaluate.JsonPathSelector`; `BaselineVerdictReconciler` downgrades
  DENY→OK rows whose ALLOW baseline failed in the same plan run.
- JWT expiry planning: `http.transform.JwtExpiry` (static toggle, pref `corestra.jwt.expiryPlanning`, default on) — `refreshAt(extractedValues, now)`
  reads `exp`/`iat` of JWTs in values an enabled injection rule references (`referencedValues`); `combine` only shortens `SessionState`/`AuthState` expiresAt (standalone auth in SessionManager,
  `AuthManager.updateAuthState`, skipped when provider expiry is 0 = auth every target); tokens due < 10 s are ignored (login-loop guard).
- Live re-login: `SessionManager.recoverFromLiveFailure` checks each Session Handler response against
  the linked provider's failure rules + `targetRetryPolicy` (or a standalone profile's failure rules + policy),
  re-authenticates once per generation with a 30 s failure cooldown, and `CorestraSessionHttpHandler` resends the
  request once via a Corestra-origin sender. User-defined `access.auth.LiveResendPolicy` (`AuthProvider.liveResend`,
  `SessionAuthConfig.liveResend`; UI `ui.component.LiveResendFields`; absent = GET/HEAD/OPTIONS + logout/signout/revoke
  path regex): `ignores(path)` → no re-login, no resend (+ WARN when a session is injected into one); resend (also
  ALREADY_REAUTHENTICATED) only when `allowsResend(method)`. Live traffic only — Access runs ignore it.
- `SessionProfile.authSource` (`SessionAuthSource` STANDALONE/LINKED; derived from the Auth Profile id when absent): LINKED
  without an Auth Profile = idle slot (`idleLinked()`: matches scope, does nothing; bind source only). List order = match
  priority; `SessionManager.moveProfile` keeps General first. UI: "⇄ Session" strip (`bindCombo`, ↺ reset) above the tabs.
- Session bind (runtime only): `SessionManager.bind(source, target)` between linked profiles (one hop, no cycles;
  pruned on delete/unlink). Source keeps its scope; `prepareInjectionRules`/`prepareExisting*`/`prepareBound`/`prepareScoped`
  and `requestTemplateValues` resolve to the target, so `plan.profileId()` (extraction, re-login, templates) is the target.
  A target counts as enabled while an enabled source is bound to it. Labels: `SessionProfile.displayName()` (bind note
  installed by bootstrap from `SessionManager.bindingNote`); event `BINDING_CHANGED`; `ManualLane.validate(lanes, binds)`.
  Linked profiles never keep local injection/extraction rules (dropped in the `SessionProfile` constructor; switching to
  Linked in the UI confirms and deletes them). Per-user replacements live on the Auth Provider:
  `AuthInjectionLocation.AWS_SIGV4` (block rendered with the actor's `{{credentials.*}}`/`{{auth.*}}` by
  `AuthInjectionRuleRenderer.renderSigV4Config`; Session Handler → `REQUEST_AWS_SIGV4` rule, Access runs →
  `AuthProviderRequestApplier.sign` after actor auth) and `AuthProvider.liveExtractRules` (tab "Live extract"; run in
  `SessionManager.applyExtractionRules` for linked profiles, listed by `liveExtractionRules(profileId, tool)`; not in Access runs).
- Auth success/failure/keep-alive rules (Auth Provider, Session Handler standalone): `access.auth.runtime.AuthRuleMatcher` is the
  only matcher (login/refresh/validate via `AuthRuleEvaluator.firstMatch`, keep-alive, `TargetAuthFailureDetector`). It maps each rule
  to a Global Retry `RetryCondition` (`RetryRuleEvaluator`, `matchesValues` for `VARIABLE`). `AuthRuleOptions` (operator, group 0 = alone /
  1-20 = AND, negate, ignoreCase, appliesTo ANY/AUTH_FLOW/TARGET) is absent in old JSON = `LEGACY` (type's fixed operator, case-sensitive).
  `ui.access.AuthOutcomeRulesTable` shows legacy rows in the new form and returns untouched rows as stored.
- `apply(...)` skips unresolved rules with diagnostics; `applyRequired(...)` throws. Paths that
  must not send half-rendered requests (auth flows, auto-trigger, teardown) use the required mode
  or `FlowInputValidator.missingStepVariables`.

## UI conventions (`ui.*`)

- `FlowWorkspaceController` owns active flow / selected step / results; publish via its listeners.
- Flowise request/response editors (`RequestResponsePanel`): Template/Last sent and Saved/Last run combos; last-run
  views read the shared Flow Log via `LastRunPreview` (view only: no render, never rewrites `lastResponseRaw`).
  `setActiveFlow()` clears `selectedStep` — validate step membership before refreshing fields.
- `StepListPanel` drag listener: pass interactive children (checkboxes) as `excluded` to
  `installOnTree(c, ma, excluded)`.
- Record tables/lists: no Add/Edit/Remove button bars. Use `ui.component.RowActions`
  (right-click menu, double-click/Enter = edit, Delete = remove) plus a one-line empty hint.
  Record tables offer Duplicate (`util.Duplicates` for unique "(copy)" names/placement); Auth/Data
  Profiles also "Duplicate as blank template" (keys kept, values cleared, saved disabled).
- Names (flow tabs, steps) rename inline via `ui.component.InlineEditor` (Enter/focus-out commit, Esc cancel).
- Flow groups (Repeater-style): `flow.FlowGroup` in `ProjectSettings.flowGroups` (FlowDefinition unchanged); pure ops + tab
  layout in `flow.FlowGroups` (`layout` → Label/Tab entries, collapsed group keeps the active flow). `FlowTabsPanel` maps tab
  index → entry; groups are pruned only on explicit edits. Drag and drop: `FlowGroups.moveFlow`/`moveGroup` (pure) →
  `FlowWorkspaceController.reorderFlows` + saved groups; label menu Add flow… (`ChooserPopup`) / Duplicate group (flow names kept, group gets "(copy)").
  Flow labels in pickers use `FlowGroups.displayName` ("Group → Flow"; registry installed by bootstrap), then `UniqueLabels`. No "run group". Manual Testing grouping is a planned phase 2.
- Table copy: `RowActions.copy` (Ctrl+C, usually the `{{placeholder}}`) / `copyValue` (Ctrl+Shift+C); replaces
  JTable copy/cut so raw cells (secrets) never reach the clipboard. Feedback via `ui.component.Toast`.
- Context menus: every item has a `ui.component.MenuGroup` (CREATE blue, EDIT plain, CLIPBOARD purple, RUN green,
  SUGGEST amber, DELETE red + light red background); `MenuGroup.popup` sorts by group and inserts separators (no titles).
  `RowActions` defaults: `add` CREATE, `edit`/`item` EDIT ("Duplicate…" → CREATE), `copy*` CLIPBOARD, `remove`/`clearAll`
  DELETE; override with `.group(...)` after the item. `add(label, key, action)` binds a key that works without a selection.
  `StepListPanel` menus use `MenuGroup` directly (`addRowAction(label, group, action)`).
- Rule copy/paste: `flow.rule.RuleClipboard` (JSON `{"corestra":"rules","version":1,"extract","inject"}`, one Jackson mapper,
  ids dropped, fresh ids on read, invalid rules reported by name) and `flow.rule.RuleCopy` (copy to steps in one update;
  conflict = same inject target+selector / extract target variable → SKIP/REPLACE/ADD_COPY). UI: `ui.flowise.RuleTransfer`
  (Ctrl+Alt+C / Ctrl+V on rule tables and the step list, focus-scoped; asks before copying STATIC/SigV4 values;
  `RuleSummaryPanel.setBeforeBulkEdit` lets Manual Testing save its editor first).
- Hotkeys (`actions.CorestraHotkeys`/`CorestraHotkeyRegistrar`, user prefs, Project > Extension): Ctrl+Alt+F/J send
  selection via `actions.FlowSender` (shared with the context menu); Ctrl+Alt+H inserts a session header from
  `session.SessionHeaderChoices`; Ctrl+Alt+O (`actions.CredentialCopyAction`, AWT-wide via `actions.GlobalHotkey`, not Burp's hotkey API) copies any
  Auth Profile credential raw, or a live TOTP code for otpauth values, from any Burp window (users as `ChooserPopup.Option.folder` rows, last user reopened for 5 min; `ChooserPopup` supports `inGroup` headers, folder drill-down with search across levels, ≤10 single-line rows + scroll; `filter` matches every word); Ctrl+Alt+V (`actions.InsertVariableAction`) inserts `{{auth.*}}`/`{{credentials.*}}`/
  `{{session.*}}`/`{{totp:...}}` at the caret. `CorestraSessionHttpHandler` renders those placeholders
  (`session.RequestTemplateRenderer`, values from `SessionManager.requestTemplateValues`) in any request a session
  handles, before injection rules. Ctrl+Alt+S "Select session" (`actions.SessionSelectAction`) lists every Session
  profile and sets the headers `session.SessionTargeting` plans from its scope (never Host; unmet host/other
  non-header conditions → shown, not pickable; `ChooserPopup.Option` with null onPick). New Auth Profiles create a disabled linked Session profile scoped by
  `X-Corestra-User` (`SessionManager.createLinkedProfile`); a form rename follows via `renameLinkedProfile` (only a still-generated
  name/criterion changes). One Session profile per Auth Profile (`saveProfile` refuses a second link; duplicates start unlinked). Flowise flow tab "Create Auth Provider from Flow…"
  → `ui.access.AuthProviderEditor.createFromFlow` (flow preselected as login flow; Access `TemplateRenderer` keeps a lone `}}` literal); the marker is stripped in `RoutingHttpClient` and
  `CorestraSessionHttpHandler` so it never reaches the target.
- Form dialogs: `ui.component.FormDialogs.showForm` (resizable, screen-bounded, commits cell edits,
  `autoFit` refits when fields show/hide: height follows content, width only grows),
  compact multi-field rows; target a ~1280x720 Burp window. Never show UUIDs: show names, and
  disambiguate duplicates with a position/suffix (`ui.component.UniqueLabels`, `EmptyHint` for empty tables; `FlowLabels` for step positions).
- Message/confirm/input dialogs: `ui.component.MessageDialogs.show*` (same signatures as `JOptionPane.show*`), never
  `JOptionPane.show*` directly: long text (URLs, step names) wraps/scrolls and inputs have a bounded width, so buttons stay
  on screen. Menu items built from names are clipped with `ChooserPopup.clip` (full text in the tooltip).
- No HTML in Swing text (`<html>` labels render badly in Burp); use `WrappedText` for multi-line guidance.
- Use Burp-native editors, `StyledButton.primary/success/danger/neutral`, `UiTheme.pick(light, dark)`.
- Network work off the EDT (`SwingWorker`); no business logic in Swing listeners.

## Persistence (`persistence`, `access.persistence`)

Versioned JSON in `extensionData()` (`FlowSerializer` + `PersistenceMigrationService`);
preferences in `preferences()`; `lastResponseRaw` is Base64. Project import/export
(`ProjectSerializer`) must keep secret sanitization (`FlowExportSanitizer`). New enum values are
appended so existing documents keep loading; add round-trip tests for schema changes. Malformed
stored documents are quarantined — don't overwrite valid user data with defaults.

## References

- `AGENTS.md` — detailed workspace guide (more current than `docs/`).
- `USAGE.md`, `guides/*.md` — user documentation (guides are in Vietnamese). Published to the GitHub
  wiki (`nquangit/Corestra.wiki`, parallel EN + `VI-` pages) by hand: update both languages when features change.
- `BUG_REVIEW.md`, `PERFORMANCE_REVIEW.md` — past review reports.
- `docs/` is git-ignored (local only): `architecture.md`, `research/montoya-reference.md`,
  `plans/`, `superpowers/`, `burp-suite-montoya-javadoc/` — historical, may be stale.
