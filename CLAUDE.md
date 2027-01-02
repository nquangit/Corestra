# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.
`AGENTS.md` holds the longer workspace guide; this file is the quick reference. When either
document disagrees with the code, **the code, `pom.xml`, and tests win**.

## Before any UI change: read the UI contract

Before you plan, mock up, write or review anything the user sees (screen, dialog, drawer, table, button, colour, spacing, wording,
focus, key, save or undo behaviour, or code that runs on the EDT), read `docs/UI_CONTRACT.md` in full, in every new session, and follow it:

```bash
cat "$(git rev-parse --path-format=absolute --git-common-dir)/../docs/UI_CONTRACT.md"
```

- `docs/` is git-ignored and exists only in the main checkout; the command also works from a worktree. A subagent or Codex doing UI work gets
  the same instruction in its brief. File missing (another clone): follow "UI conventions" below and say so.
- The contract decides how a screen looks and behaves, also where older code differs; "UI conventions" below says how it is built. Section 9 lists the class for each need and the known gaps.
- Need to break a rule, or the contract is silent: ask the owner first. Once decided, update `docs/UI_CONTRACT.md` and its illustrated copy
  `docs/UI_CONTRACT.html` (steps at the top of the .md), and take a closed gap off section 9.
- `UiContractTest` and `UiPolishTest` check only a small part of it: green tests do not mean the contract is met.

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

Corestra (`dev.nquangit.corestra`) is a Burp Suite extension with five feature areas:

1. **Flowise** — reusable multi-step HTTP flows: extract values into variables, inject them into
   later requests, conditions/actions (retry, sleep, break, trigger another flow), aggregation.
2. **Session Handler** — project-wide session profiles with scope rules, scheduled re-auth,
   scoped extraction/injection on live Burp traffic.
3. **Access Testing** — actor-isolated authorization testing: Auth Providers/Profiles, Data
   Profiles, request templates, flow targets, matrix generation, scenario setup/teardown, race
   runs, evaluation, evidence, findings.
4. **Manual Testing** — editable request templates (`{{var}}`) run with session selection.
5. **Scenarios** — runs flows in unusual ways (skip, repeat, at once, borrow, other person, values) and checks a stated rule.

Root UI (`CorestraRootPanel`) uses `JTabbedPane.TOP`: Flowise, Manual Testing, Scenarios, Authentication (a `SegmentedControl`, not tabs: Auth Providers,
Auth Profiles, Data Profiles, Session Handler; `showTab("Session Handler")` selects that page; what reads a Data Profile = `AccessUiController.dataProfileUsers`: `DataProfileUsers` + `ManualTestingPanel.actorsWithData`), Access Testing, Project. Right edge (outside the host): `ui.component.ViewRail` (36 px icon rail, Burp's panel colour a shade darker, `KitColors.rail/railTile/railHover/railGlyph/railSelected/railCount`;
every icon orange on a grey tile (`railGlyph`; names `railName`), view on screen = Burp-orange tile + white glyph, stashed = orange outline; `setCount(name, n)` = neutral dark/light pill top-right ("9+" above 9),
`setNews` = amber dot bottom-right; order: Search, global views in fixed sections (`arrange(heading, names…)` in `CorestraRootPanel`: Live traffic · Building blocks · Diagnostics · Help; unlisted = "More"), then views of the selected tab via `addView(name, icon, title, view, tab, region)` (`setLabel` when the shown name differs from the unique one), then stashes ("Waiting"). Names (`Labels` NEVER | HOVER default | ALWAYS, menu of the last button, pref `corestra.rail.labels`) run to the left of icons that never move; group titles = small plain capitals on the left + a line, names plain (`nameFont`/`headingFont`, `KitColors.railHeading/railRule`), only the open view stands out; HOVER keeps 36 px in the layout and `CorestraRootPanel.doLayout` → `placeOverlay` widens the rail over the content (polled `hoverTick`: ~250 ms to open, ~300 ms outside to close; a click on a bare icon keeps it shut until the pointer leaves). Inside `Item` write `ViewRail.WIDTH`: `Component` inherits a `WIDTH` = 1. Global views are toggled by
`HotkeyAction.VIEW_WATCH/VIEW_GLOBAL_RETRY/VIEW_LOG/VIEW_SESSIONS` Ctrl+Alt+W/G/N/U; `setAlert(name, note)` = lasting "!" disc + tooltip note (kept while shown); `showTab(name)` falls back to `rail.show`). Rail views
open as `Drawer`s (`Spec.global` = belongs to no tab, survives tab switches, docks into the selected tab when pinned;
`Spec.escapeStashes` = Esc hides; Esc outside a pinned drawer does nothing; `Spec.draft(key, dirty, question)` = forms that are not records (finding draft, matrix, race, import): kept while dirty, asks before another one replaces them; pinned/width remembered per `Spec.key`. A click outside, Esc on a rail view or its rail icon closes a drawer with nothing
unsaved and stashes it only when dirty (`Spec.dirty(BooleanSupplier)` or content implementing `ui.component.UnsavedChanges`); `Spec.beforeHide` runs first on every hide (click outside, Esc, another drawer, another root tab) and `RecordDrawer` saves a valid Auth Provider/Profile there, so a stash never holds edits a run elsewhere would miss; the host keeps one stash per
`Spec.key` aside while another drawer is open (Auth Provider/Profile and Access drawers have per-kind keys). `Drawer.open` with a held key and the same title brings
that drawer back; another title (another record) closes it first, asking "Back to … / Close it and open …" when it is dirty; drawers appear at full width at once, no slide animation; the left edge is a
separate `Drawer.Grip` that owns the W-resize cursor; `OverlayHost.refreshIfStale` runs `updateComponentTreeUI` once on a drawer
body/section page built under an older look and feel (client property `corestra.drawer.lookAndFeel`) when it opens, and on the whole panel of a waiting drawer brought back, then revalidates). A stashed drawer not opened from the rail gets a
temporary rail item, one per stash of the selected tab (`OverlayHost.addDrawerListener`/`stashedTitles`/`restoreStashed`).
Narrow forms use `ui.component.ShrinkingGridBagLayout` (keeps preferred sizes and shrinks the weighted columns; plain GridBag drops every cell to its
minimum size once a row is too wide, which squeezed the rule editor's transforms box to a line); rule editor rows cap combo widths at 170 px. The root is wrapped in `ui.component.OverlayHost`
(drawers) and installs the command palette (`ui.palette`; groups in `CommandRegistry.ORDER`: Go to, Open view, Run (sends requests), Log in, Help, so a bare name never sends; `HotkeyAction.COMMAND_PALETTE` Ctrl+Alt+K, window-wide while
Corestra is shown, opens top-centre; also the search button at the top of the rail, `ViewRail.setPaletteAction`). Access Testing is a left stepper (`ui.access.AccessSteps`), not sub-tabs.
- **Beside Burp's own tabs** (experimental, off by default: Project > Experimental = `ui.project.ExperimentalPage`, asks for consent each time it is turned on, pref `Hotkeys.BESIDE_BURP_PREFERENCE`): the ONE `ViewRail` moves:
  `CorestraRootPanel.openBesideBurp` → `placeBesideBurp` (again on every parent change of the root: Burp rebuilt its tabs, Corestra detached = the rail stays with it) → `OverlayHost.besideTabs(burpTabs, corestra, rail)` = a second host in the layered pane of Burp's frame,
  only as large as rail + drawer; `ViewRail.moveBeside` puts the rail there while one of Burp's own tabs is selected, back in the root on Corestra's tab. The Burp tab gives up room by an empty right border (rail 36 px, + a pinned drawer; `neededInset`). There: global views only, opened over the tab (unpinned),
  drawer key `beside.<name>` (pin/width of its own; `rail.<name>` in Corestra). A view is in one place: its icon force-closes the other drawer and takes the view with its edits (`liveElsewhere`, `waitsElsewhere` = marked as unsaved); `follow(null)` (off, unload) brings dirty ones home.
  View keys and the palette key are bound on the rail, so they work where it is. `root.showTab(<root tab>)` brings Corestra's tab to front, a global view opens where the rail is; `showManualTesting()` never does.
  Own GLOBAL key `HotkeyAction.SESSIONS_BESIDE` (while off `Hotkeys.available` = false: blank, its row locked): `toggleViewHere` → the rail in that window, else `ViewRail.toggleWindow` (detached tool: a window of its own). Montoya has no API for this: tests `BesideBurpTest`, check in real Burp after a Burp update.
  Burp keeps preferences per extension *name*: anything read or written before `setName` lands elsewhere.
- **Getting started** (`ui.onboarding`, global rail view, checklist icon; palette command "Getting started"): `GettingStarted.recipes(Progress)`
  = three recipes (capture a flow; live re-login; access matrix), each step ticked from project state (`Onboarding.progress`,
  never stored; anonymous profiles are not actors) and a Go button (`Onboarding.navigate`: `root.showTab`, Access stepper row via
  `CommandPalette.selectRow`). Opens by itself the first time Corestra is shown on an empty project. "Help: …" palette commands
  open the wiki (`HelpPages.TOPICS`, desktop browser off the EDT, else the link is copied); in-product text links the wiki, never `guides/*.md`.
- **Sessions** view (`ui.session.SessionQuickPanel`, rail, key icon): quick switches only (Session Handler stays the editor). Top switch
  "Live session handling" = `ProjectSettings.liveSessions` (absent = on): off pauses `CorestraSessionHttpHandler` (request and response:
  injection, live extraction, re-login/resend) and `CorestraSessionHandlingAction` via `setLivePaused(BooleanSupplier)` (wired in bootstrap);
  Flowise/Manual/Access sends unaffected; INFO on toggle, DEBUG per skipped request; rail `setAlert` while paused. One row per profile
  (`SessionManager.profiles()` order): avatar (`SessionHandlerPanel.avatarOf`, shared with the list), name, state pill (`SessionQuickPanel.status`), provider/Standalone +
  `lastAuthChange`, ⇄ bind combo (`ui.session.SessionBinds`, shared with Session Handler's strip), ▶ Auth ▾ (`SessionActionMenu`, SwingWorker),
  Open (`SessionHandlerPanel.selectProfile`), enabled switch at the right edge (`SwitchBox`, `EnabledToggle.toggle`). Rebuilds on profile events (coalesced) and every 30 s while showing
  (5 s while a login fails). Login health (`session.SessionHealth`, runtime only, `SessionManager.health/retryNow`, event
  `HEALTH_CHANGED`): failed on-demand/live/scheduled logins, a resent request that still matches a failure rule
  (`checkResentResponse`) or ≥5 re-logins/min back off 30 s doubling to 5 min, paused after 5 in a row; pill
  `healthStatus` + "Retry now"; rail note via `setAlertListener` (installed by `CorestraRootPanel.installSessions`).
  Pages: `SessionQuickPanel.addPage` (switch Sessions | Why this session | Scheduled logins). "Scheduled logins" = `ui.session.ScheduledLoginsPanel` over
  `SessionSchedulerService.snapshot` (profiles with a schedule or that ran, not archived; Edit schedule → `SessionHandlerPanel.showSchedule`). "Why this session" = `ui.session.SessionDecisionsPanel`:
  `integration.SessionDecisions` (200 entries, runtime only, messages kept as byte copies ≤64 KB each, ≤8 MB total; `update` = O(1) lookup by messageId) filled by `CorestraSessionHttpHandler` (`setDecisions`; one
  `Pending` per request: why via `SessionScope.matchReason`, outcome, rules, problems, spoofed 503; response side adds
  relogin note + final response); Corestra-origin/closed requests are not recorded.
  "Use for live traffic…" (`ui.session.LiveTrafficDialog`, wired in bootstrap to Auth Profile menu + drawer via
  `AuthenticationPanel.setLiveTrafficAction` and Sessions rows via `SessionQuickPanel.setLiveTrafficAction`):
  `SessionManager.useForLiveTraffic(authProfileId, LiveTrafficScope, loginHosts)` (linked profile created if missing,
  enabled, scope BURP_TARGET_SCOPE | HOST `(?i)^(?:…)$` | generated header; tools kept), `AccessUiController.addDefaultFailureRules`
  (`AuthFailureRule.defaultSessionLost` 401/403, only when none), test send = `CorestraSessionHttpHandler.probe` (resend transport).
  Linked profile whose Auth Profile or Auth Provider is off (`SessionManager.offProblem`): not ready, no rules, no login, no backoff
  (scheduler skips it too); Flowise sends go out without a session + WARN, but stop when `X-Corestra-User` names the user.
  Fail-closed: `SessionInjectionPlan.notReady` (login failed / backing off with an expired session / rule without value,
  profiles with authentication only) → `LiveResendPolicy.notReady` BLOCK (default, `RequestToBeSentAction.spoof` 503
  "Corestra: session … not ready") | DROP | SEND. An `X-Corestra-User` no enabled profile matches never falls back to
  General (`select` → none, `unmatchedActorProblem` → 503 + WARN; disabled profile → `requestedWhileOff` "Enable" offer). Flowise
  (`SessionAwareHttpClient`) and Manual SCOPED sends call `requireNoUnmatchedActor` when `selectProfile` is empty → `SessionBindingException`: nothing sent, the flow ends.
  `LiveResendPolicy.stripCapturedIdentity` (provider) prepends `AuthInjectionRuleRenderer.stripCapturedIdentityRule`.
  A request that names its person: live = as written, only the provider's "Strip captured identity" takes something out; what a server may take instead of the session is named in "Why this session" and once in the Log. A Flowise or Manual step (`integration.NamedPerson`, `IdentityScrubber.identity`): what was *captured* and is surely a person's goes (Log; Manual also on the step), what the step's own rule or `{{…}}` wrote, application keys and the body stay, with a note on the step unless a step of the same person obtained it. Captured `Authorization: Basic/Digest` (the gate of a test site) and names that are only often a login (`X-Auth-Token`…) stay too, with a note. Two profiles match: the exact name wins, also when it is off (= nothing sent). A session placeholder whose transform fails = 503.
  `CorestraSessionHttpHandler.stripActorHeader` removes every copy of it and of `X-PwnFox-Color` (also `RoutingHttpClient`).
  PwnFox: `SessionSelectionConfig.pwnFoxColours` (colour → Auth Profile id, `ui.session.PwnFoxColoursDialog`); the live handler
  runs `SessionManager.pwnFox(context)` → `PwnFoxChoice` (NONE | USE = the colour's linked Session profile by id, `linkedProfileOf` | OUT_OF_SCOPE = host neither in Burp target scope nor matching the profile's non-header conditions (`SessionScope.matchesIgnoringHeaders`): no session, DEBUG | STOP = 503); explicit header wins, unmapped = WARN once. A request naming an actor (header or colour) is served only by that actor's profile (`servesActor`: name, `X-Corestra-User` criterion, or linked Auth Profile name). Session prep that throws on such a request applies the not-ready policy (default 503) instead of sending the captured identity.
  Hot path: `SessionProfileRepository.updateState` skips equal states; live extraction drops unchanged values; the
  Anonymous marker keeps its first time; `rememberGeneration` tests captures outside the lock and only while
  `setInheritingTriggers` says an inheriting Auto Trigger exists; the response snapshot is built lazily. Linked actor
  writes (live extract, expire, clear) go through `AuthManager.updateState` (actor lock). `{{totp:}}` windows of the
  send paths are reserved before the profile lock (`withReservedTotp`); listings render unguarded. `saveProfile`
  keeps the stored state. Clear state runs off the EDT; `clearAllProfiles` waits ≤3 s per running login.
- **Credentials** view (`ui.access.CredentialsView`, rail, global, read-only): one painted JList, people in `ProfileRows` order (active profiles only), values through `CredentialCopyAction.entries/copy` (shared with Ctrl+Alt+O);
  a click copies and the row says "Copied", the view stays open. "Tokens and cookies" (state variables, headers, cookies, jar) = own list per person, folded by default; folds in pref `corestra.credentials.collapsed`
  (person id = folded, `<id>/session` = open). One 1 s timer only while showing: re-reads the profiles, changes the model only when it differs.
- **Log** view (`ui.log.LogPanel`, rail) shows `diagnostics.CorestraLog`, the only runtime log — **never use `api.logging()`**
  (only exception: the "Corestra <version> loaded" line bootstrap writes to Burp's Extensions output). Levels ERROR/WARN/INFO/DEBUG; record level = Burp preference
  `corestra.log.level` (default INFO). Static helpers `CorestraLog.error/warn/info(area, source, message, details)`,
  `debug(area, source, message, Supplier<String>)` (supplier runs only when DEBUG is recorded — use it on hot paths),
  `details(label, value, …)`, `describe(Throwable)` (stack only in DEBUG), `report`/`reportQuarantine`, `sink(area[, level])`.
  Entries carry the per-thread `diagnostics.LogTrace` id (`L-<messageId>` live message, `M`/`F`/`A`/`S`/`T`/`W-n` runs;
  `open`/`openIfAbsent` scopes; capture `current()` before handing work to another thread). Ring buffer 5000 entries
  (16 KB message, 32 KB details), repeats collapse ×N, rail dot + tooltip count = unseen ERROR+WARN, never persisted. Log what Corestra *did*
  (INFO) and why it skipped (DEBUG), not only failures; no input-validation dialogs. Text shows names, never ids.
  `SessionManager.lastAuthChange(profileId)` (`AuthChangeCause`) is recorded at every generation advance; binding errors name it.
  `RowActions.shownAs(Supplier)` = menu label computed when the menu opens.
- `diagnostics.UiWatchdog` (daemon thread, started last in bootstrap): an empty event every 250 ms; not run after 500 ms → EDT stack
  sampled (100 ms, ≤ 20) → one WARN "UI blocked 1.6 s · Class.method (File:line)" (DEBUG "not by Corestra"), "still blocked" once at 10 s,
  repeats of one method grouped per minute; machine sleep / JVM pause subtracted.
- `diagnostics.UiThreadGuard.check(what)` at every network exit (`CorestraTrafficOrigin.send`, proxy pipeline, watch probe, WebSocket
  message): on the EDT = ERROR once per caller, the send goes on; under Surefire (`corestra.strictUiThread`, `pom.xml`) = `AssertionError`.
  A new sender that bypasses `CorestraTrafficOrigin` must call it.

## Wiring (read `bootstrap/CorestraBootstrap.java` first)

`CorestraExtension` only sets the name and calls `CorestraBootstrap.initialize()`, which builds
everything and registers tabs, context menus, the session-handling action and HTTP handlers.
`ServiceRegistry` holds closeables released on unload. `JacksonBuffers` (tracked before the first Jackson class, released last): without it Burp's threads keep every old copy after a reload.

- Transport: `SessionAwareHttpClient → RoutingHttpClient → MontoyaHttpClient | ProxyPipelineHttpClient`
  (send mode from `ProjectSettings`, overridable per step).
- **Five `FlowEngine` instances** (the last two: `runnerFor` in bootstrap, one for scenario tests and one for function calls, see Scenarios): main (session-aware), `accessFlowEngine` (uses
  `ActorIsolatedHttpClient` so project sessions never overwrite the tested actor), and the Manual
  Testing engine (own repository document). Manual actor lanes: `manual.ManualLaneRunner` runs one range per
  lane through `ManualTestRunner.run(runId, …)` (whole range per lane, sequential or parallel); `ManualLane`/
  `ManualLaneStore` (key `corestra.manual.lanes`) persist lanes per flow; `ManualLane.validate` forbids two lanes
  on one session (same FIXED profile, or >1 SCOPED/ASK). `ManualLane.stripIdentity` → `ManualRunOptions.stripIdentity`: `ManualSessionHttpClient.prepare` applies a
  `REQUEST_STRIP_IDENTITY` rule (default `IdentityScrubber` names) before the session. ＋ = `addChoices()` (people, then Anonymous profiles);
  first ＋ on an untouched flow (`ManualLaneStore.untouched`) replaces A1; disabled linked Session profile → Enable & use / strip.
  "Test as the other actors" (step menu, Compare cell menu) = lend variables for that send (`lendVariables`/`returnVariables`) + run step for all lanes + open Compare. Profile values follow the profile (`followLogins`, `authStateChanged`) unless edited. A lane may use another Auth Profile's Data Profile (cross-actor/IDOR;
  listed last as "— data of <owner>", never dropped). Step rows follow the selected lane (`StepListPanel.setLaneExecutionStatuses(…, focusLane)`,
  per-lane pills; two actors of one name also show the company, `StepListPanel.pillNames`); chips show `ManualRunProgress.shortSummary()` via `LaneBar.setSummaries`. UI: `ui.manual.LaneBar` chips; panel state keyed by
  `LaneKey(flowId, laneId)`, `runLanes` maps runId → lane (Flow Log filter, Watch resolver). Breakpoints:
  `ManualSegments` + `ManualLaneRunner.runWithBreakpoints` (pause handler off the EDT, `ManualSwapDialog`,
  `ManualSwapModel.SwapEvent`); `StepListPanel.setBreakpointGutter` is opt-in. Breakpoint Request tab: `ManualLaneRunner.render`
  (render-only, nothing kept) → `ManualSwapDialog.Side` editors; hand-edited raw goes in `Decision.requests` →
  `ManualTestRunner.RequestOverride` → `StepExecutor.REQUEST_OVERRIDE_STEP` (skips template/inject except SigV4/session prepare;
  sent with `SEND_EXACT`, which `ManualSessionHttpClient` does not validate or live-extract).
  "Keep running" check boxes (2+ actors) → `Decision.stopped`: those lanes end at the pause (applied after swaps), later pauses only name them. `Pause.ended` (`Ended(laneId, how)`, text from `ManualLaneRunner.howEnded`: failed step, Stop flow action, thrown failure, unticked) =
  lanes of the run no longer in it: warning on top of the dialog; `finishRun` and `ManualRunProgress.markEnded` (chip "ended"/"failed": an If/Then action that fails after a 200 makes `overall()` FAILED) use the same text. `ManualRunProgress.earlier(stepId, answerRunId)` = the last finished run that
  was to send that step did not (carried to later runs by `due`; not for a render, nothing while a run is on) → `Exchange/Cell.earlier` (Compare: gray "earlier run: …", never `allEqual`), right combo "Earlier run" + time. Body tab = same `Side`, CardLayout
  request/body editor (`bodyOf`/`withBody` split at the first blank line; leaving Body writes back; `Side.raw()` is what is sent).
  Opening tab: `ManualSwapDialog.View`/`OpenTab`, prefs `corestra.manual.breakpoint.tab` / `.lastTab` (⚙ Options). Watch on manual sends:
  `manual.ManualWatchHook` late-bound via `ManualSessionHttpClient.setWatchHook` (lane key from `setLaneResolver`); no Manual Watch
  tab: results go to the global Watch view (source "Manual · <lane>"), whose `WatchConsole` holds Run on manual sends / Probe as.
  Compare (off-EDT, cached): `ManualLaneMatrix` (steps × actors, equality groups after `ManualIgnoreRules`, `A*` = `Cell.afterRules`, `Cell.problem` = why no response, ⚑ = `seenNew` without echoes,
  key `corestra.manual.compare.ignore`), `http.diff.ResponseDiff` (shared core with `RawHttpMessage`, `DiffIgnoreRules`; `ManualIgnoreRules` extends it; `IgnoredEverywhere` = the project list "Ignored in every comparison", key `corestra.compare.ignore`, Project > Ignored fields, added to each tool's own rules in Compare, Shadow, Vs owner/Retest, Watch diff and the Scenario reason text; never a verdict; every comparison shows `Result.leftOut` and marks "equal only after rules"), `ManualSeenValues`, `ManualRequestIdentity`,
  `ManualCompareSummary`; marks persisted by `ManualMarkStore` (`corestra.manual.marks`). `ui.manual.RunBar` = one page bar; a chip per setting not at its default (`refreshSettings`), those that do not fit in "+N"; "⋯" (`manualMore`) = Undo, Render, Reset runtime, Send via, Options; removing an actor or variables = `UndoSlot`; a value over 64 K chars opens in a raw editor. One Run ⇄ Stop button derived only from
  `running`/`stopping` (`applyRunState`; 400 ms double-click guard, clicks ignored 700 ms after a run ends) + ▾ (Run selected,
  Render); `Range` split button (pref `corestra.manual.rangeAction`, actor-mode radios with 2+ lanes; `runMode`
  combo is state only). Variables: `ManualVariablesView` (source badges, key fit that survives Burp's stale header resizing
  column, filter, changed marks, JWT/JSON detail; detail stacks under the table below 600 px). Layout: left column (420 px, min 340) =
  `StepDetailColumn` (as Flowise): step pane over Variables · Rules (view kept per flow id; Compare and If/Then = rail views `addView(…, this, region)`, If/Then badge = enabled rules), ⧉ pop-out
  "Corestra · Manual · flow › Step n: name" (pref `corestra.manual.detailWindow.bounds`); request | response at full height; no Save button
  (focus-loss save + Ctrl+S), `LaneBar` keeps chips on one line (compact, then a "+N" menu). Flows: a
  selector-only `FlowTabsPanel` (`TabsHost`, groups in `ProjectSettings.manualFlowGroups`, status dot `FlowStatusDot`) above the
  single workspace (empty state card when no flow); run lock = host `canSelect`/`canEdit` (tab snaps back + status line). "+" tab:
  New flow… / Copy from Flowise… / Copy Flowise group… (`copyGroupFrom` → `ManualFlowImporter.copyAll`, one id map, shared
  children copied once, after the members). Burp menu "One flow per request, in a new group…" = `FlowSender.sendAsGroup`.
  Request versions (`ManualVersionStore`, key `corestra.manual.versions`, `BackgroundSave`, not exported; UI `ui.manual.ManualVersionButton`): v1 is kept in `commitDisplayed` before the first hand edit (a second writer of a manual request's
  text by hand must call `keepFirst` too), a request added later joins v1 at its own first edit (`Version.later`: "Restore all" leaves it alone); "edited" = differs from its base version (`ManualRequestCodec.same`: same bytes to the same place).
  Undo = a stack per flow, asks before it replaces newer text. Only deleting the flow or a clean drops versions, never a missing flow (undo of an import brings it back).
  Promote: `ManualPromotionPlanner` →
  `ManualPromoteDialog`; promoted targets set `AccessFlowTarget.inlineTemplates` (Access runner renders manual
  `{{var}}` itself). No automatic verdict anywhere in Manual Testing. UI shows raw values (no masking);
  only finding drafts are redacted.
- Organizer evidence (`flow.execution.OrganizerLog`, sink installed by bootstrap): `StepExecutor` calls `OrganizerLog.sent` after a
  send with the recorded request (`recordSent`); `FlowEngine` sets the flow/step scope (`OrganizerLog.during`). Only contexts with
  metadata `OrganizerLog.AREA` (Flowise toolbar runs `RunFlowAction(engine, metadata)`, `ManualTestRunner`) are copied; items go to the
  Organizer Inbox (no collection API) with Notes `[Corestra <Area> #flowKey] flow · step · run`; `flowKey` = 8 hex of
  SHA-256("corestra:"+area+":"+flowId). Access results: `OrganizerLog.copy` (explicit, ignores the switch) from
  `ui.access.ResultBurpActions` (Results menu: Send to Repeater as… via `AccessUiController.renderRowAs`, Add to Organizer,
  Create Burp issue… = `siteMap().add(AuditIssue)`, Suspicious/Review, Pro only); texts in `access.report.AccessBurpExport`.
  "Test this request as other actors…" (Burp menu + palette): `ui.access.ActorTestShortcut` → `AccessUiController.prepareActorTest`
  (template reuse by source hash, `parameterizeTemplate` for the owner, OWNER_VS_OTHERS rows) → `runTestCase` per row → drawer
  `ActorTestResultsView`; owner from `X-Corestra-User` (`capturingActor`) else asked; `AccessTestingPanel.showResult`. Modes `flow.OrganizerLogMode` (FULL/NO_RESPONSE_BODY/OFF): `FlowRuleSet.organizerLog`
  (absent = FULL) < `FlowStep.organizerLog` (null = flow's). Project switch `ProjectSettings.organizerLog` (absent = on; project-scoped).
- **Scenarios** (root tab; `scenario`, `ui.scenario`; guide `guides/SCENARIOS.md`; not Access Testing's `scenario.*` variables / `ScenarioPolicy`). `Scenario` = YAML record (functions, inputs, run blocks
  call/mutate/repeat/vary/orders, rules), never a host, flow, account or token; `ProjectFunction` = a Flowise or Manual flow (`ScenarioFlows`), or its steps `from`–`to` (ids, blank = whole flow; always read it through `ProjectFunction.of(flow)` / `ScenarioPlanner.flow(function)`, which turns the other steps off; step labels keep the flow's real numbers), + parameter/result slots; `ScenarioTest` (id, scenarioId, copy of the scenario it last ran with, `ScenarioSetup`) = one scenario on one flow in this project; `ScenarioSetup` = its
  functions, inputs, me/other (Session profile ids, blank = as captured), skipped cells, limits, reset function, `mustRefuse`.
  `ScenarioPlanner` (problems, estimate, lazy cases; `MAX_CASES`/`MAX_VALUES` 10000, `MAX_TOGETHER` 30) → `ScenarioRunner` (runs on the calling thread, interrupt = Stop, works on `planner.frozen()`) → `CaseJudge` → `ScenarioResult.Verdict`
  PROVEN "Rule broken" | CHECK | NO_ANSWER "No verdict" | OBSERVED (nothing in the scenario judges, `ScenarioPlanner.observes`; never OK) | OK. **Verdict principle: broken only on proof (a request went through or a value moved against a rule), OK only on evidence;
  anything doubtful = Check or No verdict with the reason, never OK.** A bare refusal is no evidence: OK needs a sign that this call works otherwise (an accepted control call, the normal run), else Check. A new way to be unsure adds to `state.problems`.
  Allowed (`ScenarioSetup.allowed`, `Allowed`): stored verdicts stay as the run gave them, `ScenarioRun.judgedBy` puts it on top for showing and counting; a finding is known again by `ScenarioResult.findings` (`CaseJudge.about`: words without counts, ids or times; plus the inputs of the test), so a new finding text with such a part needs `about(…)`; `open` = why there is no verdict without it.
  People: `Scenario.Who` (interned, compare with `==`; `ME`, `OTHER`, or a name of `Scenario.people`, file version 2) → Session profile ids in `ScenarioSetup.person`; `ScenarioPlanner.people` = who the scenario really uses. `Block.mustAccept` (`must-accept`): refused = No verdict for the case, never hides a broken rule; it is also the only sign that an accepted call just prepared the case (`CaseJudge.onlyPrepared`: rules "when accepted"), never guessed from the values it gets.
  `flow.execution.RunWatch` (given to `FlowEngine.execute`) sees every request of a run: retries and triggered flows are shown, counted, judged and held to the limits. A refusal of a value that came with the capture (one-time token) = No verdict (`capturedToken`); so is one of a one-time value that an accepted request of the run had sent too (`oneTime`, `usedUp`: CSRF fields and made-up ids, never ordinary ids or amounts, values the scenario passes itself or trace ids; `X-Request-Id` = a note). A deciding step that was not sent leaves the decision to the step before it (`best` = null). Quiet accepted cases are watched once per run (`stillWatched`).
  Lists (`ScenarioPlanner.items`): quotes = one on each side, or three when the text has both kinds (a doubled quote is no escape: `' OR ''='` is a payload); `asItem(text)` writes any text as exactly one value (`asReadItem` for a text nobody typed: `{{name}}` in it is text, written `\{{name}}` in a list), `ui.scenario.ValuesField` uses it for pasted lines and shows a line break as ⏎. `FunctionSlots.gone` = a parameter whose field the captured request no longer has (problem before the run). JSON written into a body stays as typed (`JsonBodyInjector`, `RawValue`).
  `NormalRun` = the step to compare with (`ui.component.ResponseDiffTable`, shared with `OwnerDiffView`). `CaseFlow` (Open in Manual Testing) = the case run by a real `ScenarioRunner` against a `Recorder` that sends nothing; `CaseFlow.MARK` stands for a value an answer would give (never calculate with it).
  A change of the flow is compared with the unchanged "Normal run" of the same values; values are read once first, and after the first accepted case watched up to 8 s (late change = wait for later cases).
  `ScenarioRunner.number(raw, dots)`: one dot + three digits = thousands beside đ/VND/Rp… (`Units`) or when other readings of the value showed it (`RunState.Dots`, kept by function + arguments + result, then by function + result; both styles seen, or a bare `950.000` beside a bare number below 1000 = unclear), a decimal in a bare number, else null (No verdict). `readAs` shows the reading; limits are read as the money of their rule (`RunState.limit`).
  `RunState.quiet` = accepted cases that moved nothing: until `lateMillis` has passed, a value finding of a later case is Check, not Rule broken, and a normal run waits for them. When the values move after such a case was judged, its OK is taken back (`doubtQuiet`). A rule broken by a value that did *not* move is watched for `lateMillis` first (`CaseState.standing`).
  The step that decides = `ProjectFunction.decides` (blank = last step that changes something; then a refusal of an earlier changing step makes an accept a Check). An answer after a sign-in in the middle of a case is No verdict (`CaseState.afterSignIn`); `Block.endRefused` (YAML `ended-is-refused`) = an ended session is the refusal and no sign-in follows. A changed flow is run unchanged once more at the end (`confirm`, `AT_END`; without a changed flow: an earlier OK case, which answers only for the people and functions it calls, `RunState.unconfirmed`): accepted again = an OK row (`Allowed.again`), never a second finding; refused too = the refusals before it prove nothing.
  `ScenarioPlanner.items` = one value list (quotes = a text whatever it looks like, marked in the context under `QUOTED + name`; `long(n)`, ranges, `rounding`); 500 on a tried value = Check (`CaseJudge.tried`). A whole text of numbers, `{{…}}`, spaced `+ - * /`, `( )`, `round(…, n)` is calculated in `ScenarioPlanner.render` (`Calculation`; `fill` = never): an operand that is not clearly one number throws `Calculation.Bad` = not sent, No verdict; values Corestra wrote or inputs that are calculations are marked in the context (`Calculation.DOTS/INPUT/HOW/BAD` + name). A near calculation sent as text (`nearly`: every value filled in is a number; mark `Calculation.NEAR` for a listed value) adds a problem; `{{7*7}}` is no name and stays as typed (`NO_NAME`).
  Lists: `LiveList` = `each(fn.result as who up to N)`, one item of a value list, read once when a run starts (`ScenarioRunner.readList`; the values go into the frozen scenario and into `ScenarioRun.lists`; unread or empty = "Nothing was tested"); who a test needs = `people(asked(scenario, setup))`,
  never `people(scenario)`, because only the test's own list may name somebody. `vary: user, password` = values two by two (typed only); `Block.oneCase` = all of them one after another in one case (≤ 200). Long lists (> `LONG_LIST` 50 cases): every 50 cases an accepted case runs again (`control(label)`, "After 50 cases: …"; refused = the refusals since prove nothing, the run ends);
  `rechecks` = a broken case runs once more (≤ 50 a run; not again = Check; never for calls at the same time). `ScenarioResult.tried` = the values of the case, columns of the results table. UI: `ListBox` (dialog) / `ListField` (in a row) for every list, `ManyValuesDialog` = "Run with many values…" of a Repeater request (flow in group "From Repeater" + function + test, one Undo; `ManyValues` = the scenario it makes, kept inside the test, not in the Library).
  `Block.name` = results under `{{name.x}}` instead of `{{fn.x}}` (`Block.result()`; rename = `ScenarioRefactor.call`). `Block.blockedAfter` (in a Repeat, one after another) → `CaseJudge.blockedAfter`: 429/423/`blockedText` (`ScenarioRunner.Blocking`) is a refusal; never blocked = Check, never broken; only the step that decides can be blocked (`Call.blocked`), a text in a 2xx answer without an Answer rule is unclear (`MAYBE_BLOCKED`), a sign-in never makes a block come in time; later refusals of other calls prove nothing (`RunState.afterBlock`).
  Session lost → `signInAndGoOn` once from that request, not when a later state-changing step may have been carried out (`mayHaveChanged`: then only a sign-in, No verdict). A refusal over an already sent CSRF token proves nothing (`usedTokens` for a burst), unless the same field was accepted again by a changing request of that server (`reusedToken`) or its page still shows it (`CsrfTokens` `again`). A changed flow that loses the session signs in once per run.
  `executeTogether`: one `Lane` per call inside, one `Unit` per request; sent again after a sign-in only when every lane was turned away; `allow` on the burst counts all of them, different calls without it need a check of a value. `AtOnce` holds the finished requests of a burst and sends one batch (`batchSender`), else one by one + warning (throttle below the burst, proxy pipeline). `LostValue` = extra cases of Skip. **A test never writes a scenario and never creates one** (owner decision 2026-12-28): only `LibraryPage` writes the folder. `FlowFit` ("Test this flow…", + New test) = READY | NEEDS | NO with the reason, fills in only what is no guess, `prepare` → tests + functions; a NO read from the requests (`whyNot`) keeps a setup and can be ticked by hand, never by Select all; optional functions (`Scenario.Fn.optional`) left out = their rules are not checked: `Summary.partly()` → "Partly checked", never OK.
  `ScenarioRun.used` (`settings(…)`: people, values, flows and places of the run; blank = older run) → "settings changed since"; limits, switched off changes and edits of the flow's own steps do not count. `ScenarioPlanner.noLongerAsked` = a choice under a function name the scenario lost, not ready while an optional function has none.
  Deleting a function keeps the tests' choice (planner: "its function was deleted"); deleting a scenario file first gives its newest version to its tests (`TestsPage.keepCopy`); changing where a shared function's values go asks "Only this test" (a copy) or all.
  Transport: bootstrap `runnerFor.apply(area)` = one `ScenarioRunner` for tests (log area `SCENARIOS`) and one for single calls (Repeater, Try once: `FUNCTIONS`), each with its own `FlowEngine` (`setProfileVariables(true)`) over `ManualSessionHttpClient` → `ThrottledHttpClient`; called through `EngineFlowCaller`.
  Threads `corestra-scenario-run/-try/-together-N/-io`; one run at a time. `ScenarioFolder`: `*.yaml` ≤ 256 KB, ≤ 3 levels (sub-folder = group), no anchors, unknown fields refused, asks when the file changed on disk;
  bundled templates in resources `scenarios/`. Keys: `corestra.scenarios` (functions + tests; old `setups` become tests with id = scenario id), `corestra.scenarios.run.<testId>` (`ScenarioRun`, last run, not exported), prefs `corestra.scenarios.folder/.collapsed`.
  UI: `ScenariosPanel` = shell, `SegmentedControl` Tests | Library, one background thread. `TestsPage` (list `TestList` grouped by flow, setup rows, Plan `ScenarioCanvas` read-only | Steps `MutationMatrix` | Results `ResultsView`), `LibraryPage` (list `ScenarioLibrary`, files, editor drawer `ScenarioForms`, saved automatically, `ScenarioHistory` undo); lists share `GroupedList`, pickers `PickList` (`TestPicker`, `BatchPicker`); global rail view `FunctionsView` (group Building blocks; also flow menu "Make a function of this flow…", palette).
  `FunctionDialog` proposes places to tick (`SuggestedPlaces`; `PathPart` = `REQUEST_PATH_PART`, not in the rule editors) and tries the unsaved function (`TryOnce`).
  Functions belong to the project, not to Scenarios: Repeater calls them by name; a parameter left out is sent as captured when the request has a value there (`FunctionSlots.notGiven`), else it has to be given. So `FlowFit.forFlow` never adds a parameter to a stored function (only to one made in the same `prepare`), names are unique
  (`ProjectFunction.freeName`, `FunctionDialog`; older duplicates are only marked), and rename, parameter change, delete and deleting the flow name what stops in Repeater.
  **Functions made of steps** (`ProjectFunction.ofSteps()`, `FunctionSteps` = `run` + `always` + limits; guide `guides/STEP_FUNCTIONS.md`): steps CALL, EACH, REPEAT, WAIT + `onlyIf` on a step; no Else, every loop has a most. `StepsPlan` (before: problems, most requests, waits, `deciding`/`decidingFlow`) →
  `StepsRun` (sends; `Tried.path`/`ScenarioResult.Turn` = the way it took). Anything that asks a function for its flow goes through `planner.made.flows(function)`/`decidingFlow`, never `flowId` (blank here). `As` of a step = a Session profile id of this project, blank = the caller.
  A condition is yes / no / unknown: unknown (no value, no number) ends the function with the value's name. A skipped step that decides = No verdict (`RunState.leftOut` counts them). If/Then of a flow run with a `RunWatch` (tests, functions) follows the same rule (`StepConditionEvaluator.undecided` → FAIL_FLOW); elsewhere the old reading + a Log entry.
  Clean-up runs after a failure, never after Stop. In a case the clean-up of the function that a block calls waits (`CaseState.later`) until the values were read and judged; that of a function inside runs at once (`CaseJudge.cleanedUp` = Check / No verdict). Once per object a loop made (`StepsRun.Round`, `StepsPlan.cleanUps`), newest first; its requests are reserved in every function around it; loops inside loops: `StepsRun.jobs`, in the order the clean-up steps are written. After a clean-up that sent something the values are read again (`readAfterCleanUp`, same wait as after a case; the first one after a case that moved a value is watched, which learns `lateBy`): the next case starts from them. The first accepted case with a clean-up is watched to the end, which learns how the clean-up moves each value (`cleanUpWays`; a plain refund teaches nothing, or a late change of the same amount would pass). A value that moves there in another way and not back towards what it was before the case (`cleanUpDid`) = No verdict for the case, and takes back the OK of quiet cases; once it moved after a case that had moved nothing, such cases are watched to the end (`cleanUpAlone`).
  `Halt` = `Stopped` | `RequestLimit`, both carry what the flow had answered; a clean-up cut short inside a function keeps its own rest (`keepsRest`, `undone`), so nothing answered is sent twice. Every way a run can end leaves a mark in the path (`StepsRun.mine`), and a replay (`CaseFlow`) ends at exactly that mark: a new way to end needs one.
  What is left or failed = `Summary.cleanUp`/`Tried.cleanUp` (`ScenarioRunner.CleanUp`: its own steps + values, so edits of the function do not matter), stored with the run, or kept in `TryOnce.Left` (one for all Try once), until "Run clean-up now" made it. `Stopped` carries what the flow had answered.
  Every call inside besides the one that decides = `CaseState.inner`/`around` (`ScenarioRunner.Inner`): a refused or accepted one may be the reason (Check), `RunState.harmless` = refused although the decider went through. Refused in AT ONCE and mutate blocks. UI: `StepsEditor` (cards, `Node` tree; renames follow into every `{{…}}`), `ScenarioCanvas.inside` (plan, read-only). A parameter that no step or result uses = a problem (`StepsPlan.problems`), the function does not run. The request a case shows first and its Answer column (`ScenarioResult.focus`) = the accepted call that should not have been (`tooMany`), else the last block with `allow`, else the last call of a person who must be refused, else the last one not marked must-accept; nothing decided = the last request (`lookAtTried`).
  **Send as** (`ui.flowise.StepPerson`, step menu of Flowise and Manual) only writes or removes the `X-Corestra-User` line of the step's request.
- **Function calls** (`integration.calls`, `integration.FunctionCallHandlers`; guide `guides/CALL_FUNCTIONS.md`): request headers `X-Corestra-Before|After: <key> <name> = <function> {json args}`, Repeater and Intruder (once per payload; written in Repeater, sent on; other tools 503;
  another project's key: Repeater and Intruder 503, elsewhere removed + WARN; key = `corestra.calls.key`, not exported). `before()` is registered between Global Retry and the Session Handler, `after()` last. `CallPlan.of` checks every call and
  placeholder before the first one runs; person = `CorestraSessionHttpHandler.personOf` (asked again for the filled request: someone else = 503); `ScenarioRunner.tryFunction` (`Tried.problem` also when a step that counts was not accepted: `decides`, else every changing step) on thread `corestra-call-<name>`, 60 s; any problem = `StoppedResponse`. Results → `X-Corestra-Result` (body unchanged).
  `CallHeaders.strip` in every own sender (`RoutingHttpClient`, `AtOnce`, `ShadowPreparer`); Global Retry skips such requests. A filled text with a session placeholder it did not have before (`CallPlaceholders.newOfSession`, also built from pieces) stops the request; `\{{a.b}}` = that text itself (an odd number of backslashes; also in a header argument). `integration.RequestLinePlaceholders`: Burp's `path()` ends at the first space, so spaces inside our placeholders of the first line are removed before anything reads it (also without calls, for the Session Handler's variables; the fake of `ManualTestMessages` behaves the same). A 503 with `X-Corestra-Blocked` counts as Corestra's only
  when `after()` never saw the request (`left`); no response after 150 s = WARN naming the After calls. UI `ui.scenario.CallDialog` (Burp menu in a Repeater request editor).
- **Answer rules** (`http.answer`; Project > Answer rules = `ui.retry.AnswerRulesPage`, `AnswerRuleDialog`): `AnswerRules` (`Store` key `corestra.answers`; hosts "HTTP status is enough" = `corestra.answers.status`, not exported)
  read a response as `Answer.Meaning` ACCEPTED/REFUSED/SESSION_LOST/unclear…; no rule = HTTP status. Used by Scenarios, Access evaluation (after the profile, before the status), races, Shadow words, run status of Flowise/Manual;
  never by flows, If/Then or error strategies. `AnswerGuess` + `AnswerQuestion` = the question bar (≥ 3 answers of a host, all 200, a code field). One-time ids on capture: `intel.flow.OneTimeValues` → `FlowRuleAnalysisAction.askOneTime`.
- `SessionManager` is late-bound through an `AtomicReference` to break the engine ↔ session cycle.
- Layering: shared packages (`http`, `flow`, `variable`, `auth`, `session`) never import feature packages (`access`,
  `manual`, `watch`, `intel`, `actions`, `ui`); `auth`/`session` read Auth Profiles through `auth.AuthStore`. `PackageLayeringTest` enforces it.
- Three independent automatic paths on live traffic — keep them separate:
  `CorestraSessionHandlingAction` (Burp session rules), `CorestraSessionHttpHandler`
  (scoped session injection), `AutoTriggerHttpHandler` (per-step trigger rules; prerequisites →
  inject → send → **extract from live response before running downstream steps**).
  `CorestraTrafficOrigin` (per-send nonce + message IDs) stops Corestra reprocessing its own traffic.
  `X-Corestra-Proxy-Pipeline` counts as its own only from Proxy (Proxy history shows it, so Send to Repeater copies it: `CorestraTrafficOrigin` removes it from
  every other tool first); Burp session rules, which know no tool, ask `ProxyPipelineHttpClient.isSending`.
- Auto Trigger stopped request = `AutoTriggerHttpHandler.stopped`: `StoppedResponse` 503 (header `X-Corestra-Blocked`; flow, step, reason, log id) for every tool but
  SCANNER/EXTENSIONS (drop). `StoppedResponse.is` keeps Global Retry and `CorestraSessionHttpHandler` (relogin, live extract) off it.
- Auto Trigger Auth Profile `TriggerInputBindings.SAME_USER` (`@session`, not an id): resolved per run in `processMatch` = `SessionFlowBindingService.linkedAuthProfileId`
  or `TriggerInputService.userOf` (one enabled profile of the provider whose stored values equal the captured ones, never a guess).
- Auto Trigger session source: `StepTriggerRule.sessionProviderId` (blank = the applied Session profile, `inheritsProfileSession()`); set = the
  request's own session, read by `integration.RequestSessionCapture` (provider injection rules run backwards: values + `auth.*` variables, every
  missing field in one `SessionBindingException`) and pinned by `SessionFlowBindingService.bindRequestSession` (rules with values in run metadata, no `SessionManager`).
- **Take session for ▸ user** (Burp menu, one HTTP request; `ui.session.TakeSessionDialog`, `CorestraContextMenuProvider.setTakeSession`): `integration.SessionTake.read`
  = `RequestSessionCapture.field` per enabled provider rule + the headers/cookies the profile stores → values (new/current/read from), `problems` (any = nothing
  stored: missing field, other shape, two values, a `{{placeholder}}`, a rule without a way back whose `auth.*` value is not stored), warnings (another profile's value or `credentials.*`,
  another user named by `X-Corestra-User`/PwnFox (`SessionManager.otherUserNamed`), a field only live extract brings (`neverLogsIn`: only `AuthManager.csrfToken`, by variable name or rule target, else a problem), expired JWT, same values, TTL 0), notes; one confirm (read again on OK, shown again when it changed) → `SessionManager.takeSession` → `AuthManager.takeSession` (counts as a login: epoch + generation advance, backoff/health
  cleared, live-extract values dropped (`neverLogsIn`: only `csrfToken` ones), the rest kept). `AuthManager.neverLogsIn(provider)` (no login or refresh flow and no keep-alive or validate the policy
  runs): the provider TTL is not applied (JWT `exp` or 0 = until replaced), stored values are used without a login; a JWT the rules send past its `exp` = `takeAgainProblem`
  (stops, no login try, no backoff), any other passed expiry is sent with one WARN (`sentPastExpiry`/`warnPastExpiry`); a matched failure rule warns once per session (state kept: a 401 may be a correct denial), Access rows
  skip the auth retry. `usedUntilReplaced` (`!renews`, also with a login flow the policy never runs) = sent while a failed re-login backs off. `policyRunsNothing` = SKIPPED, no generation advance. Hand edits that
  leave the expiry alone get the new values' one (`editedExpiry`, State tab; the Auth Profile drawer shows no expiry, so always there); the JWTs sent unchanged = expiry kept; a pasted JWT that has ended stores 0 and says so (`endedJwtNote`: toast/status line + WARN; pills "JWT ended": never for a JWT no enabled rule sends or a provider that renews; Session pills also not for a user who is off, which reads "user or provider off"; manual Auth Profiles always read "Manual"). `SessionQuickPanel.status(sessions, profile, now)` = the one session pill (Sessions rows, Session Handler list and pill): disabled > user off > login health > stored state.
  Not covered: `TriggerInputService` drops any expired state, Access sends a manual profile without `ensureAuth`.
- **Shadow replay** (`shadow`, rail view `ui.shadow.ShadowPanel`, Autorize-style, off by default, settings `ProjectSettings.shadow`
  = `ShadowConfig`): `ShadowHttpHandler` is registered **last** among live handlers (notes chosen-tool message ids on the request
  side, skips Corestra-origin; response side → `ShadowDecider.skipReason` (tool, method, Burp scope or host list, static assets)
  → `Deduper` (method + host + `pathTemplate` + body hash) → `ShadowEngine.submit`; never changes live traffic). `ShadowEngine`:
  bounded queue (full = drop + count), concurrency, per-host delay, pause; per actor `ShadowPreparer` = `AuthManager.ensureAuth`
  → `stripCapturedIdentityRule` (not Anonymous) + `AuthInjectionRuleRenderer.render` via `InjectionService.apply`, strips
  `X-Corestra-User`; sent by `ActorIsolatedHttpClient(MontoyaHttpClient(api, trafficOrigin))` (never proxy pipeline).
  `ShadowPreparer` also strips `X-PwnFox-Color` and rewrites `Content-Length` when scrubbing changed the body; `ShadowConfig.fromJson` gives absent numbers their defaults; a project import (Replace) always lands Shadow disabled and the preview names unsafe methods/tools (`ProjectImportService.shadowOff`, `SectionResult.notes`). `ShadowStore` (memory only: 1,000 rows / 64 MB, 256 KB per body) marks `=`/`≈`/`≠`/`!` via `ManualLaneMatrix.normalize`
  + Manual ignore rules. No verdict, no Burp issues; rail count = unseen rows. Guide `guides/SHADOW_REPLAY.md`.
- **WebSocket as actors** (`websocket.ActorSockets`, `websocket.MontoyaSocketConnector`, drawer `ui.websocket.WebSocketActorsView`,
  global): Burp menu "Open this WebSocket as actors…" on one HTTP upgrade request (`ActorSockets.isUpgrade`) and in WebSocket
  history/editors (`CorestraContextMenuProvider.provideMenuItems(WebSocketContextMenuEvent)` → `upgradeRequest()`), wired in
  bootstrap via `setWebSocketActors`. Per actor the bootstrap's shared `ShadowPreparer` renders the upgrade request, then
  `api.websockets().createWebSocket(HttpRequest)` (whole request: custom headers OK) inside `CorestraTrafficOrigin.send` (Burp runs the upgrade through the HTTP handlers, so it must be Corestra-origin); close = `ExtensionWebSocket.close()`; Send to all = text message to every open
  socket; per-actor log (2,000 msgs, 64 K chars, binary as hex; `Direction.NOTE` lines, kept over Reconnect), memory only; `inUse()` = dirty, so a click outside stashes the drawer; close = sockets closed. Montoya registers the
  message handler after the socket exists (a message pushed in that instant can be missed). Log area `WEBSOCKET`.
  Placeholders in a message are filled per actor at send time by `websocket.ActorMessages` (`ActorSockets.Renderer`; the actor's own Auth Profile
  values `ProfileVariableSource.values`, never a bound session's; `{{auth/credentials/totp:/runtime/profile}}` + pipes via `RequestTemplateRenderer`;
  no login; no placeholder of ours = same text; one pass `renderAll` (keys may hold spaces/accents; live HTTP patterns do not), a stored value is never read as a placeholder). First fill collects the TOTP secrets
  without reserving (a refused message uses up no code), then they are reserved once each and the values read again; missing/blank value, failed transform or
  `RequestTemplateRenderer.malformed` → that socket is skipped with a NOTE "not sent: …" + WARN, the others go out; expired login, or a JSON message that a value made invalid (names `| jsonEscape`) = NOTE, still sent.
  Every lane left out gets such a NOTE. `send` returns `Sent(to, notTo)`, shown on the status line under the box; one send at a time, Reconnect waits for it. "Insert variable…" = `InsertVariableAction.choose(JTextComponent, …)`.
- `GlobalRetryHttpHandler` (**Global Retry** rail view, `ui.retry.GlobalRetryPanel`; ordered profiles (tab strip `ui.component.RecordTabs`, leftmost first; empty → `EmptyStateCard`; explicit Save) → rules → AND/OR condition groups in `ProjectSettings.retry`, `http.retry`) is registered first among live
  handlers: host cooldown before session injection; retryable responses are resent
  (Corestra-origin) and replaced before Session Handler / Auto Trigger see them.
- Request throttle: `http.HostThrottle` (per host: max in flight + min gap between starts, `ThrottleLimits` in
  `ProjectSettings.throttle`, absent = off) via `integration.ThrottledHttpClient` right above `RoutingHttpClient` for Access
  rows/teardown, races (`delay=false`; `RaceRunner.useThrottle` drops the single-packet batch when the limit < workers) and
  Manual, Scenario and function sends. Not Flowise, auth flows or live traffic. Plan override = `AccessPlanRunConfig.throttle` →
  `HostThrottle.withOverride` (thread-local, the plan thread). UI: "throttled: N waiting" (`HostThrottle.status`).

- Right user on Auto Trigger: `SessionWrites` (what the Session Handler put on a live request, by messageId) → without `inheritSession` and without a
  chosen Auth Profile, a step rule that would replace one of those fields stops the request (`requireSameUser`; per-request tokens such as CSRF do not count), unless `StepTriggerRule.replaceSession`.

## Domain model (`flow`)

Immutable, Jackson-annotated. Rebuild the whole chain on change:
`new FlowStep(…) → new FlowDefinition(…) → controller.updateFlow(updated)`, preserving every field.

- `FlowStep` has ~15 fields (request template, extract/inject rules, preconditions, error
  strategy, `lastResponseRaw`, `triggerRule`, `includeInAggregation` (read-only legacy), `conditionActionRules`,
  `sendModeOverride`, `manualInjectRulesEnabled`). Prefer the `with…` copy methods; if you use a
  constructor, use the full one so nothing is dropped.
- `ExecutionContext` is immutable — always use the returned instance.
- Flow settings: `FlowDefinition.rules()` = `FlowRuleSet` (shared inject rules run before the step's own, a step rule
  with the same target+selector wins; shared extract rules run after, a step extractor of the same variable wins;
  `sharedConditionActionRules` = If/Then run after the step's own (FlowEngine runs them on the effective step);
  `excludedSteps` per rule id, shared by all four kinds; `defaultVariables` < run/lane values < extracted). Per-step toggle =
  check box on "⚙ From flow settings" rows (`RuleSummaryPanel.withApplies`; skipped rows stay listed, struck, "skipped here"),
  Step Target "Use the flow target on this step", step menu "Skip all / Use all flow settings here" (`withAllApplied`, current
  rules only); Flow settings pages have Enable all / Disable all; If/Then page = `ConditionActionPanel.forFlowSettings`. Apply only via `flow.FlowStepEffective`
  (`of`/`materialize`/`withDefaults`); copies of a flow keep `flow.rules()`. UI: pinned "⚙ Flow settings" row in
  `StepListPanel` (outside `listContainer`, so component index == step index), `FlowWorkspaceController.selectFlowSettings()`
  (then `selectedStep()` is null), `ui.flowise.FlowSettingsPanel.withStepDetail` swaps the detail area.
  `InjectRule.Target.REQUEST_REMOVE_HEADER` removes headers by name (no value; refused for session binding).
- Target rules (`flow.TargetRule`, Flow settings tab Target + step Target rail view, step wins): connect origin/URL, Host, SNI rendered
  at send time (`{{var}}`, pipes, `$1` of a `re:` match) in `StepExecutor` before inject rules; render failure stops the step
  (never falls back). SNI via `integration.TransportOptions` → `RequestOptions.withServerNameIndicator` (Montoya only). Not in
  Manual Testing. Transforms `urlOrigin/urlHost/urlPort/urlPath`. Guide `guides/TARGET_RULES.md`.
- `FlowEngine` limits: retries ≤ 10, sleep ≤ 300 s, triggered-flow depth ≤ 5 with cycle detection.
- A step that changes something is not sent when an earlier step of the run (triggered flows included) should have given its value, did not, and a captured value would go out instead (`FlowInputValidator.notGiven`; Flowise and Manual, also without Strict).
- A run whose answers say "session lost" ends as "Finished · step 2 approve: session lost (401)" (`AnswerGuess`, `ManualRunProgress.State.CHECK`), also by a failure rule of the provider (`TransportOptions.noteLost`). "Session lost" only when a session was written into the request; else "not signed in", and with a password field "wrong password, or the session is lost".
- Stop = interrupt the run's thread: `FlowEngine` checks it before every step ("Run stopped"); Flowise keeps Run disabled until
  the worker returns; the palette's Run flow clicks Flowise's ▶ Run flow (`FlowWorkspaceController.RUN_FLOW_BUTTON`).
  Retry flow from start goes back to the context with the flow's default variables. `FlowWorkspaceController.flows()` is
  an immutable volatile snapshot (proxy threads read it).

## Extraction / injection rules (`http.extract`, `http.inject`)

- `ExtractRule` side REQUEST|RESPONSE; types HEADER, COOKIE, JSON_PATH, REGEX, BODY_TEXT,
  BODY_RAW, STATUS_CODE. REGEX has `RegexSource` BODY | HEADERS (start line + headers) |
  FULL_MESSAGE (start line + headers + blank line + body) on **both** sides.
- **One JSON selector**: `http.json.JsonPathSelector` (`select`, `bodyValues`/`bodyMatches`, `locations`,
  `validate`, `isQuery`, `rooted`, shared Jayway config `JAYWAY`). Simple paths (`a.b`, `items.0.id`, `items[*].id`,
  field-on-array broadcast, `$.a.b`) keep the legacy parser; anything else (`$..x`, filters, `['a.b']`, `[-1]`, `[0,1]`)
  goes to Jayway, unrooted queries get `$` prepended; `pointer:` = JSON Pointer. Every JSON selection uses it:
  extract (`JsonBodyExtractor` strict dot path first, array-aware fallback), inject (`JsonBodyInjector`: queries write
  every existing match via `locations`, never create), step conditions (first match), Auth/Session `AuthRuleType.JSON_PATH`
  (`AuthRuleEvaluator`, `TargetAuthFailureDetector`), Access evaluation/post-checks, Global Retry, `jsonPath` transform,
  Watch collections, Manual ignore rules (`ManualIgnoreRules.select` → per-body `Selected`), Auto Trigger
  `MatchType.JSON_PATH`, Session scope `SessionCriterionType.JSON_PATH`. Don't add another JSON path walker.
- `integration.HttpRequestMutationAdapter` edits only header names whose values changed (never remove-all/re-add:
  that also re-added Host, which Burp maps to `:authority` on HTTP/2). Test fakes must honour `withRemovedHeaders(list)`
  and `withUpdatedHeader`.
- **Text on the wire** (`http.WireText`, measured in Burp): Montoya writes a String as the low byte of every char ("ế" → BF; Repeater's own editor
  too) and reads bytes back as one char per byte. So every String handed to `httpRequest(…)`, `withBody(…)` or a header goes through `WireText`:
  `of` = typed text → UTF-8 (captured UTF-8 stays), `keepBytes` = heads and binary bodies, `edited(before, after)` = a value written into a body
  (binary parts keep every byte), `readable` before URL encoding. `StoredRequestTemplate.wireBody()` = a template's body to send or sign. SigV4 signs the
  same bytes. Known limit: a header, path or binary-upload value with only chars ≤ U+00FF ("ú") stays one byte. `ManualTestMessages` encodes as Burp does.
  `ValueTransformService.apply` decodes such text (value and arguments), so transforms see characters, and returns the same form.
  Rules read a message as a person does (`RetryMessage` = auth, Global Retry and answer rules; `StepConditionEvaluator` = If/Then): decompressed by
  `ContentDecoding.message` before line ends change, then `readable`; only `BODY_LENGTH` counts bytes.
  WebSocket text is the same: `MontoyaSocketConnector` sends `of` and hands on `readable`; `ActorSockets` logs readable text.
- Debug response headers (`integration.ResponseDebugHeaders`, pref `corestra.debug.responseHeaders`, default off, Project >
  General): `CorestraSessionHttpHandler` notes profile/bind/rules per messageId and adds `X-Corestra-Session[-Bound|-Detail]`
  to the live response only (never to the request); values are single-line.
- `RequestMutationResult.problems()` = rules that did not change the request (missing var, failed transform, regex/JSON
  no match); every non-required caller logs them at WARN (never drop `diagnostics()` silently).
- Transports report the request actually sent via `integration.TransportOptions.recordSent` (Montoya: the request Corestra handed to Burp, never `reqRes.request()`, which carries rewrites by extensions loaded below Corestra, e.g. body encryption);
  `StepExecutor` records/extracts from it (`capturingSent`), so the Flow Log includes unbound session injection.
- Capture (`CaptureRequestIntoFlowAction.toTemplate`): refuses a request without a target host (no `example.com` fallback);
  stores `StoredRequestTemplate.httpVersion` (written only when not HTTP/1.1) and `bodyBase64` (only when the body is not
  plain UTF-8 text); `StepExecutor` puts the version on the request line and sends the raw bytes while the rendered body
  equals `body()`. Rebuild templates with `template.with(...)` to keep both. Multi-request capture:
  `FlowSender.collect` keeps the listed order (it runs on every menu opening); once a destination is picked,
  `FlowSender.inSentOrder` (off the EDT, used by every action on several requests) hands over a `SentOrder`: by
  `timingData().timeRequestSent()` when every entry has it, else (Burp gives Proxy history selections none) by the `id()` of the
  `api.proxy().history()` entry with the same target + request + response. No match, or an unselected identical pair sent between them = kept as
  listed; `SentOrder.note()` says so to the user (summary dialog or toast, plus WARN).
- Host: capture keeps a Host line only when it differs from the service authority (virtual host); every request builder
  adds `Host: authority` only when the template has none; proxy pipeline sends the request's own Host.
- User regexes on live paths (Auto Trigger criteria, `RegexExtractor`, regex inject rules) go through `http.Regexes`:
  `compile` (cached) and `bounded(text)` (stops with `Regexes.Timeout` after 2 s or on interrupt = no match / skipped rule).
- Rolling tokens: `SessionInjectionPlan.liveUpdates` (counted by `SessionManager.applyExtractionRules`) lets
  `SessionInjectionFingerprint.sameSession` accept values live extraction replaced within the same generation + auth revision; compare
  fingerprints only with it, never `equals`. A new session token (`AuthProviderFlowAnalyzer.loginOutputs` ∩ injected) restarts the
  provider TTL (`rolledExpiry`; linked only, TTL 0 unchanged). LOGIN drops `AuthProvider.liveExtractKeys()` it did not return
  (`AuthManager.withoutLiveValues`); a rule waiting for such a value (`awaitsLiveValue`) is rendered as `removeTargetRule`
  (`IdentityScrubber.only`), not "not ready". LOGIN/REFRESH inputs omit `FlowInputValidator.producedBeforeUse`. A live resend starts from
  `CorestraSessionHttpHandler.BeforeSession` (parts other handlers changed are kept).
- Response cookies: `ExtractionService.setCookieLine` (last live `Set-Cookie`, deletions per Domain+Path, judged at the response's
  `Date`) is the only picker; highlight and suggestions use it.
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
- Injectors edit only the targeted value, never the rest of the bytes: FORM_FIELD edits the raw pair via
  `QueryParameterInjector.injectPairs` (non-urlencoded body = skip problem, required mode throws); `CookieInjector` edits pairs in
  place in whichever `Cookie` header holds them (new pair → first Cookie header); `JsonBodyInjector` splices the value into the
  original text (new field after the object's last member) and reserialises only when a location has no place in the text
  (overlapping query matches), saying so via `InjectionOutcome.note()` in the rule's diagnostic.
- TOTP (`http.transform.Totp`, RFC 6238, Base32 or `otpauth://` URI): `totp[:D[:P[:ALG]]]` transform and
  `{{totp:key}}` placeholders (InjectValueTemplate, ManualRequestTemplate, access VariableResolver,
  SessionManager) compute the code at send time. `ValueTransformService.sendTimeOnlyError` keeps `totp`
  out of every extract chain (ExtractionService + editors). Auth Profile "TOTP" tab = credentials whose
  value is an otpauth URI (`Totp.EMPTY_URI` = a TOTP key without a secret yet, kept by a blank template; left out where values are listed); its live preview timer runs only while the tab is visible.
  Credentials page: a typed URI moves there by itself, a Base32 secret by "Move to TOTP" (`TotpCredentialsPanel.take`).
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
  never stored; target row captured before the async decode; it is filled only when it has no secret, otherwise a new row); caps `QrCodes.MAX_BYTES`/`MAX_PIXELS` checked before allocation and a per-row otpauth inspector (never shows the secret).
- Transform groups: `group:NAME` in any chain runs a project group (`http.transform.TransformGroup`, stored in
  `ProjectSettings.transformGroups`; process-wide `TransformGroups` registry installed by bootstrap; depth ≤ 5,
  cycles rejected; send-time/raw-bytes checks see through groups). UI: `ui.flowise.TransformGroupsDialog` (`panel()` is the one groups UI, also on the Project page),
  "Groups ▾" in `ValueTransformHelp.controls`, Project > Transform groups. Checksums `md5/sha1/sha256/sha512/crc32`.
  Encoding: `htmlDecode/htmlEncode`, `jsonEscape/jsonUnescape` (Jackson), `unicodeUnescape`; `gunzip`/`inflate[:raw]` are raw-byte ops
  (16 MiB output cap). Text `base64Decode`/`base64UrlDecode` yield *lenient* bytes: UTF-8 text unless the next op decompresses.
- `{{runtime.*}}` (`http.transform.DynamicValues`: uuid, timestamp, epoch, isoTime, nonce, randomAlnum[.N],
  randomHex.N, randomDigits.N, randomInt.MIN.MAX; extra segment = label) resolve via `DynamicValues.overlay`, one
  overlay per send (InjectionService, ManualRequestTemplate, session RequestTemplateRenderer); never "missing" vars.
- `{{profile.<slug>.<key>}}` (`http.transform.ProfileValues`: `slug`, `keysIn`, `require`, `over(vars)`; source installed by bootstrap from
  `integration.ProfileVariableSource`: Auth Profile `auth.*`/`credentials.*`, Data Profile `data.*`, standalone Session profile `session.*`) reads a named
  profile whatever the session. Read-only, no login; missing/disabled/duplicate name = the send stops (expired = WARN). Never in `referencedVariableKeys`:
  `FlowInputValidator.profileKeys` lists them and `StepExecutor` checks before sending, only on engines with `FlowEngine.setProfileVariables(true)`
  (Flowise, Manual, Scenarios; not `accessFlowEngine`). Live traffic: `integration.ProfileVariableFill`, called by `CorestraSessionHttpHandler` before the session's
  rules, also without a matching profile (values from it in `decision.request`); `ProjectSettings.profileVariables` = `ProfileVariableConfig` (Repeater,
  Intruder on; Proxy off and always limited to Burp scope or a host list; Replace import turns Proxy off). `proxy` is the master switch
  of every variable in Proxy traffic: the session's own (`renderTemplates` asks `ProfileVariableFill.leftOut`, null = render) follow it too, narrowed by
  `proxyVariables` (kinds PROFILE/CREDENTIALS/AUTH/SESSION/RUNTIME, absent = all; `profile.x.credentials.y` needs both); `%7B%7B…%7D%7D` in paths and forms via
  `RequestTemplateRenderer.renderEncodedProfiles` (the session's own variables: Proxy only, `renderEncoded`); problem = 503. UI: Project > Variables (`ProfileVariablesPage`), Sessions view quick switch + "Proxy saw …" note.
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
  UI: `ui.component.AwsSigV4Form`.
- Condition sources include `REQUEST_FULL_MESSAGE` / `RESPONSE_FULL_MESSAGE` for regex over the
  whole message.

## Intelligence (`intel`)

Deterministic, explainable heuristics only — no LLM, never sends traffic, reads captured data.
- GraphQL (`http.graphql.GraphQl`, shared): `parse(contentType, body)` / `parseRequest(method, target, contentType, body)` →
  `GraphQlOperation` (type, name, root fields + alias + span, variable names, variables, envelope, batch index); JSON object, batch
  array, `application/graphql`, GET `?query=`, persisted queries; hand tokenizer, never throws (malformed = empty; StackOverflowError caught as a backstop), caps 1 MiB / 50,000 tokens / nesting 64 (inline fragments, spread chains). Label
  `mutation UpdateUser` / `query a,b` / `operation Name` is what `SessionCriterionType.GRAPHQL_OPERATION` and
  `MatchType.GRAPHQL_OPERATION` regexes see (empty = any GraphQL; the session criterion parses the body of every live request it
  checks). `ManualRequestIdentity.stepLabel/describe` (Compare Step column, "GraphQL operation" identity fact); `OperationClassifier`
  (any mutation ⇒ state-changing); `ObjectIdentifierDetector` walks string/GET variables. Access Templates right-click "Split GraphQL
  batch…" / "GraphQL alias variants…" = `access.template.GraphQlTemplates` (placeholders protected, also unquoted) via
  `AccessUiController.splitGraphQlBatch` / `addGraphQlAliasVariants` (inserted after the source). Guide `guides/GRAPHQL_WEBSOCKET.md`.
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
  Page values (`pageValues`, ranked after JSON/header/cookie, before requests): HTML `<input>`/`<meta>` and form `action`
  parameters (`HtmlFields`, one forward pass, first 2 MB), `Location` query/fragment parameters, cookies read with `urldecode`. Only values the target
  request sends are looked at, up to 256 K chars (SAMLResponse, `__VIEWSTATE`; other sources stay 4,096). Output = ordinary
  REGEX rules keyed on the field name (group 2 + `htmlDecode`), read only inside its form when several forms use the name with
  different values: first of action path/id/name that no other such form has, else no proposal. Keep those patterns linear: `[^<>]` per tag, possessive walk through a form. LOW (`doubt`, named in the reason) = no digit +
  short or single-case (constant), digits only from the page itself (row ids; a redirect parameter of the same name is fine), or under another
  name anything below HIGH (decoded cookies excepted; also when reusing a page extractor). A LOW page value never replaces a request source. A page that echoes a sent value never replaces the
  request source. A re-read field (`__VIEWSTATE2`) and a cookie issued again are not conflicts, and in Suggest a value held by a later
  response beats a [NAME] match on another variable, a field with an enabled inject rule gets no [NAME] match; a [NAME] match on a page extractor is unticked when a later response holds the value sent (`newerResponse`, UpdatePanel).
  `intel.flow.FlowRuleAutoApplier` (analyze → Plan with conflicts; apply) drives multi-request capture
  auto-apply and `ui.flowise.FlowRuleAnalysisAction` ("Analyze & apply rules…", confirms conflicts).
- `intel.access`: `ObjectIdentifierDetector`, `OperationClassifier`, `AccessInsightService`
  (score + strategy readiness), `TemplateParameterizer` (literal ids → `{{data.*}}`). Used by
  Access Testing > Templates > Insights.
- Access runs strip captured identity first (`http.inject.IdentityScrubber` via `AuthInjectionRuleRenderer.identityScrubber`); JSON paths
  in evaluation use `http.json.JsonPathSelector`; `BaselineVerdictReconciler` downgrades
  DENY→OK rows whose ALLOW baseline failed in the same plan run.
- Access tables update in place by id (`AccessTables.sync`: selection, scroll and equal cells untouched), never `setRowCount(0)` + refill. Matrix: Stop takes
  Start Plan's place while something runs; Results: Status column, evidence editors are created with the first evidence shown; stepper badge "!" = look at it.
- Owner diff (display only, never a verdict): `access.evaluate.OwnerDiff` (owner = ALLOW row with the same
  `BaselineVerdictReconciler.baselineKey`; `automatic` = DENY row with 2xx; `summary` "same as owner"/"differs in N fields";
  `noisyRules` from repeated identical responses) on `http.diff.ResponseDiff`. UI `ui.access.OwnerDiffView` (Results "Vs owner"
  column + detail switch; rules key `corestra.access.diff.ignore`, edited with `ui.manual.ManualIgnoreRulesDialog`; Learn
  noisy fields = `AccessUiController.sampleResponses`, runs not kept). Montoya `ResponseVariationsAnalyzer` is not used: its
  attributes (status, length, word counts…) do not name JSON fields.
- Retest (`access.retest`): `RetestEntry` (row, result, verdict, status, Vs owner summary) captured by
  `AccessUiController.retestEntry/retestEntries`; `RetestBaseline` saved append-only by `RetestBaselineStore` (key
  `corestra.access.retest.baselines`, `StoredJson` + `Quarantine`); `RetestComparison.compare` lists FIXED (now OK) / REGRESSED (now
  Suspicious) / CHANGED (now Review, or Review → OK with the same status class; status class, owner summary, unranked verdicts). UI `ui.access.RetestActions`
  (Results "Retest ▾", drawer of moved rows; finding draft "Retest this finding" reruns the owner row first, appends `outcomeMarkdown` and saves the draft). Rows run one by one outside a plan (Retest, "Test as other actors") go through `AccessUiController.reconcileBaselines` like `AccessPlanRunner`.
- JWT expiry planning: `http.transform.JwtExpiry` (static toggle, pref `corestra.jwt.expiryPlanning`, default on) — `refreshAt(extractedValues, now)`
  reads `exp`/`iat` of JWTs in values an enabled injection rule references (`referencedValues`); `combine` only shortens `SessionState`/`AuthState` expiresAt (standalone auth in SessionManager,
  `AuthManager.updateAuthState`, skipped when provider expiry is 0 = auth every target); tokens due < 10 s are ignored (login-loop guard).
- Live re-login: `SessionManager.recoverFromLiveFailure` checks each Session Handler response against
  the linked provider's failure rules + `targetRetryPolicy` (or a standalone profile's failure rules + policy),
  re-authenticates once per generation with a 30 s failure cooldown, and `CorestraSessionHttpHandler` resends the
  request once via a Corestra-origin sender. User-defined `auth.LiveResendPolicy` (`AuthProvider.liveResend`,
  `SessionAuthConfig.liveResend`; UI `ui.component.LiveTrafficPanel` (method chips, one pattern row each, Test path;
`ui.component.PathPatterns` joins rows into the single stored regex and splits it back, so the schema is unchanged); absent = GET/HEAD/OPTIONS + logout/signout/revoke
  path regex): `ignores(path)` → no re-login, no resend (+ WARN when a session is injected into one); resend (also
  ALREADY_REAUTHENTICATED) only when `allowsResend(method)`. Live traffic only — Access runs ignore it.
- Auth Provider templates: `auth.template.OAuthTemplates` (client credentials, password, rotating refresh token, auth code
  + PKCE cookie/paste) generate a provider + Flowise flows (token request = inject rules, provider values = flow default
  variables overridden by same-named credentials); UI `AuthProviderTemplateDialog` (+ menu), discovery `OidcDiscovery` via
  `AccessUiController.setUrlFetcher` (cross-host endpoints → `OidcDiscovery.crossHostWarning`). Interactive prompts render
  `{{…}}` (`InjectionService.renderedPrompt`). "Session lost" defaults are 401 only (templates opt into 403,
  `AuthFailureRule.defaultSessionLost`, rule editor presets); `TargetSender.deadSession` ignores a 403 matched only by
  STATUS_CODE rules on DENY/READ_ONLY rows.
- Choosing a Provider in the Auth Profile drawer adds an empty row per credential it reads (`AuthProviderFlowAnalyzer.credentialInputs`: key → TOTP; flows, flows they trigger, injection rules;
  not what has a flow default or an extractor). Only rows the form added itself and that are still empty are taken back on the next change (`AuthProfileFormPanel.fillCredentials`).
- Whoami (`auth.AuthWhoami` on `AuthProvider.whoami`, absent = none; request + success rules, no rule = 2xx): the Access
  pre-run actor check (`SingleAccessTestRunner.unusableActors`) sends it instead of the validate flow (relogin once);
  `SingleAccessTestRunner.whoami/checkWhoami` + drawer section Check > Whoami ("▶ Check now as", `AccessUiController.checkWhoami`,
  raw text ↔ template via `ui.access.WhoamiRequestText`). `AuthProviderFormModel` carries it (keep it in every copy).
- Anonymous profiles: every Auth Provider owns one `AuthProfile.anonymous(...)` = providerId `anonymous:<providerId>`
  (`anonymous()`/`anonymousOf()`; `manualAuth()` = manual or anonymous → never logs in, provider lookups by providerId find
  nothing), role `anonymous`, name "Anonymous - <Provider>". `AccessUiController.ensureAnonymousProfile` on provider
  save/duplicate + `ensureAnonymousProfiles()` at bootstrap (backfill); deleted with its provider; read-only, always on
  (forced in the `AuthProfile` constructor; edit/delete/duplicate/credentials refused) and never listed: `ProfileRows` and
  `SessionManager.listedProfiles()` (Session Handler, Sessions, palette) leave it out, so list positions ≠ stored ones
  (`moveProfileNextTo`). Pickers show it last (`AuthProfile.anonymousLast`, `SessionManager.profilesAnonymousLast`) or behind one
  "Anonymous" entry (`ChooserPopup.withAnonymous`, `JMenu`); Matrix generation does not preselect it. Its linked Session profile is
  always enabled (`enableAnonymousProfiles` at bootstrap and after an import), `SessionManager.anonymousManaged` → no edits,
  delete or duplicate, always "ready" (no state); ⇄ bind another profile to it to strip that traffic. Sending as it = one
  `InjectRule.Target.REQUEST_STRIP_IDENTITY` rule (`AuthInjectionRuleRenderer.anonymousRule`, value =
  `http.inject.IdentityScrubber.config()`: provider header/query/cookie names + SigV4 headers, plus the default identity
  names, `PLATFORM_LOGIN_COOKIE` = ASP.NET/SharePoint/WebSphere/SAP/WordPress login cookies). `IdentityScrubber` (was access `CapturedIdentityScrubber`) is shared: Access runs use
  `AuthInjectionRuleRenderer.identityScrubber(profile, provider)`; `Target.editable()` hides the generated target from editors.
- Archive (Auth Provider / Auth Profile): `archived` is stored only on the item the user archived (`withArchived`, JSON only when true),
  separate from `enabled`; everything below it is computed: `AuthStore`/`AccessWorkspace.archivedReason` (profile, else its provider, Anonymous
  included), `SessionManager.archived/archivedReason`. Every copy of the two models must keep the flag (forms: `AccessUiController.save…`;
  runtime state writes read the stored flag). Archived = no login/scheduler (also by hand), skipped in live matching, 503 when named by
  header/PwnFox, Matrix rows SKIPPED. Lists: "Archived" group (`ProfileRows.ARCHIVED_KEY`: its key in the folded set means *open*), strip under
  the provider cards; `listedProfiles()`/`profilesAnonymousLast()` leave them out. Pickers use `AccessUiController.activeAuthProfiles([selectedId])`/
  `activeAuthProviders()`/`SessionManager.authProfilesInUse()` and `label(profile)` ("(archived)"), never `authProfiles()`.
- On-demand actions: `session.SessionAction` (LOGIN/REFRESH/VALIDATE/KEEP_ALIVE run one flow, no fallback, via
  `AuthManager.run(id, AuthFlowPurpose)`; AUTO = `forceAuth` policy; EXPIRE_NOW; CLEAR) through `SessionManager.run` /
  `runForAuthProfile`; `actionProblems` gives each unavailable action's reason (standalone = login only). UI:
  `ui.session.SessionActionMenu` (Run Auth Now ▾, profile list and Auth Profiles "Auth actions…", disabled items keep the reason).
- Hand-edited state: `SessionManager.stateSnapshot` → `StateSnapshot`/`StateEntry` (bucket VALUE | VARIABLE/HEADER/COOKIE, never
  parse prefixed keys); `replaceState(id, entries, expiresAt, expectedUpdatedAt)` replaces values + expiry, refused when
  `lastUpdatedAt` moved (linked: `AuthManager.replaceState` under the actor lock); advances the generation. State tab RowActions + one undo step.
- `SessionProfile.authSource` (`SessionAuthSource` STANDALONE/LINKED; derived from the Auth Profile id when absent): LINKED
  without an Auth Profile = idle slot (`idleLinked()`: matches scope, does nothing; bind source only). List order = match
  priority; `SessionManager.moveProfile` keeps General first. UI: "⇄ Session" strip (`bindCombo`, ↺ reset) above the tabs.
- Request sources (Scope tab "Requests from", `ui.session.SessionToolSourcesPanel`): `SessionScope.tools()` =
  `SessionToolSources` (All Burp tools | Only PROXY/REPEATER/INTRUDER/SCANNER/OTHER, + opt-in EXTENSIONS; absent = all Burp
  tools, no extensions). Checked only for live traffic by `SessionManager.selectLiveProfile` (`CorestraSessionHttpHandler`);
  `selectProfile` (Flowise/Manual sends) ignores it; an inherit-session Auto Trigger match keeps the unfiltered path.
  `SessionTargeting` reports `not applied to <Tool> requests`. Per-rule Tools columns narrow further inside a matched profile.
- Session bind (runtime only): `SessionManager.bind(source, target)` between linked profiles (one hop, no cycles;
  pruned on delete/unlink). Source keeps its scope; `prepareInjectionRules`/`prepareExisting*`/`prepareBound`/`prepareScoped`
  and `requestTemplateValues` resolve to the target, so `plan.profileId()` (extraction, re-login, templates) is the target.
  A target counts as enabled while an enabled source is bound to it. Labels: `SessionProfile.displayName()` (bind note
  installed by bootstrap from `SessionManager.bindingNote`); event `BINDING_CHANGED`; `ManualLane.validate(lanes, binds)`.
  Linked profiles never keep local injection/extraction rules (dropped in the `SessionProfile` constructor; switching to
  Linked in the UI asks on Save, naming how many go). Per-user replacements live on the Auth Provider:
  `AuthInjectionLocation.AWS_SIGV4` (block rendered with the actor's `{{credentials.*}}`/`{{auth.*}}` by
  `AuthInjectionRuleRenderer.renderSigV4Config`; Session Handler → `REQUEST_AWS_SIGV4` rule, Access runs →
  `AuthProviderRequestApplier.sign` after actor auth) and `AuthProvider.liveExtractRules` (tab "Live extract"; run in
  `SessionManager.applyExtractionRules` for linked profiles, listed by `liveExtractionRules(profileId, tool)`; not in Access runs).
- **Cookie jar** ("All cookies", `AuthInjectionLocation.COOKIE_JAR`, `AuthProvider.keepsCookies()`; without an enabled rule nothing below runs):
  `http.cookie.CookieJar` (immutable; host/domain/path/expiry like a browser, deleted cookies kept as such) stored as text in the Auth State
  variable `auth.cookieJar` (`CookieJar.KEY`; hidden from variable lists), edited per cookie in State (`StateEntry.Bucket.JAR_COOKIE`). Sent by one
  generated rule `InjectRule.Target.REQUEST_COOKIE_JAR` (value = jar, selector = provider id), rendered before the other rules so a rule for
  one cookie wins; Access: `AuthProviderRequestApplier`. Whose cookies = `CookieJar.host(named, connected)`: the connected host
  (`MutableHttpRequest.defaultAuthority`: every request built for a session must carry it, `HttpRequestMutationAdapter.message`), the Host header's when the
  connected host misses session cookies that one has (IP address, origin server). No cookie for the host = `RequestMutationResult.NO_COOKIE` problem (sent without a session; live WARN once per host, step row via
  `TransportOptions.note`; Access DENY row = REVIEW) and, when the jar is the only rule, no login for it (`SessionManager.neverHadCookies`).
  A CSRF token goes with the cookie of its own page, also one that stays (`keepPair`), and `X-Corestra-Csrf: keep` keeps the typed cookie:
  `CsrfTokens.Applied.paired` after the session's rules.
  Auth flows: `flow.execution.FlowCookies` (`during`, thread-bound; login starts empty, refresh/validate/keep-alive with the held jar): follows redirects
  to hosts the flow names, leaves one to the later step that asks for it, `refusal()` = no success rule and the page after the credentials or the
  last page refuses. Learning: every sender calls `SessionManager.receivedCookies` / `AuthManager.receivedCookies` with the login read before
  sending (`epoch` / `cookieLogin`); a new sender must too, and shows the returned note. While a login or keep-alive holds the actor lock the change
  waits on a virtual thread (Burp's thread never does), in the order the answers came (`answers` queue), and is dropped when that login replaced the session. `auth.runtime.LoginAddresses` is the only
  place that knows a login's addresses (flow + triggered flows, target rules, Host header, placeholders, page names in the query): `logsIn` = a
  request that logs somebody in (credential step, later step that may set cookies, SSO callback), whose answer never changes the jar; `redirect` = an answer
  that sends to a login page (credential step, login-like name or a captured password form; paths compared decoded, without case and last slash), never to a page the flow asks for
  again or its login leads to, nor to `/`. A password field left as captured makes a credential step too. After a login caused by such a redirect that was
  not resent, the same page causes no other one for 60 s (WARN).
  Names: `auth.runtime.SessionCookieNames` (installed into `IdentityScrubber` by bootstrap) = cookies the users of ONE provider hold or its captured
  login sets; stripped for its other users and its Anonymous only (`IdentityScrubber.knowingUsersOf`), never for another provider's users.
- CSRF tokens by live extract: `AuthProvider.csrf` = `http.csrf.CsrfFields` (switch + field names, absent = off with `COMMON`; `ALSO` = alias
  names a token is published under, `COOKIE` = its double-submit cookie; keep it in every provider/form-model copy, `withCsrf`), drawer
  Live traffic > CSRF tokens. `http.csrf.CsrfTokens` (sends nothing): `learn` (HTML input/meta, JSON, headers, Set-Cookie), `apply` (query, form,
  JSON, multipart, header; only fields already there). `session.SessionCsrf` (`SessionManager.csrf()`) holds one per Session profile (bind =
  target) and auth generation, keyed by host, runtime only. Live order (`CorestraSessionHttpHandler`, also resend and `probe`): `{{profile.*}}` →
  CSRF (a value with `{{` stays) → `{{…}}` → injection rules (win on the same field). `ManualSessionHttpClient`: rendered template → CSRF →
  session; not with `SEND_EXACT` or mode NONE. Pick (`use`/`newest`): received and unsent value stays (Proxy: any
  received value) → form posting to this path (best: same query, `_method`) → page token (meta/header/JSON) → other form (not Proxy, not
  `perForm`) → cookie; newest within each; a value seen in two places = one token per session → the newest wins. `perForm` = different tokens
  of one name on one page, or an old value received again after another (`reusable`: a sent value then stays until its own page has a new one;
  `Issued.again` = the same for one value its page still showed after it was sent). A Proxy request's unknown query token stays (links' own tokens are not read).
  Only from the request's own host:port (`CsrfTokens.host`); values must be printable ASCII without `{{` (templates are rendered after). A
  replaced field also replaces the CSRF cookies its page had (`pairedCookie`; never added). Blank, or several different values = left (`kept`).
  Fields and cookies an OVERWRITE injection rule targets are left to it. Request header `X-Corestra-Csrf: keep` (`SessionCsrf.KEEP_HEADER`,
  stripped with `X-Corestra-User`) = send as written; responses get `X-Corestra-Csrf: <SessionCsrf.shown>` (Repeater, Intruder, Manual: all
  notes; Proxy: replaced only; Scanner none; the target's own copy is removed). Learned after the failure rules. `apply(…, sending=false)` (Manual render) uses up no token and logs
  nothing. Compressed bodies are read through `http.extract.ContentDecoding`. Replaced = INFO + `decision.rules`; already sent, nothing newer = `kept`, DEBUG + `decision.rules`; no token = sent as written, WARN + `decision.skipped`. Not Flowise, Auto Trigger steps, Access setup flows, WebSocket messages, standalone.
  Access and Shadow: `http.csrf.ActorCsrf` (`SessionCsrf` implements it; `useCsrf` on `SingleAccessTestRunner`, the race preparer; a constructor
  argument of `ShadowPreparer`): `fit(actor, host, captured, request)` after every rule and before SigV4, only fields that still hold the
  captured value (`CsrfTokens.captured`), nothing marked as sent; `received(fit, status, …)` after the answer marks, logs and learns (never a
  captured token the request still had, `Fit.foreign`), unless the login changed (generation + `AuthManager.storedSessions`: advances after a new state is
  stored, for keep-alive and validate only when values changed, so a failed login keeps the tokens and an Access login drops them for live traffic too; read `csrf().epoch` right after the session is prepared;
  a request written with a state that another login replaced since, `AuthManager.sessionReplaced`, = `Fit.outdated`: REVIEW, learns nothing). `Fit.stale` = still the
  captured token and never received by this actor (a value only seen in answers to live requests that carried it, `CsrfTokens.carried`, = `echoed`, not received), a guess from another form, its cookie missing, or already
  taken once (2xx/3xx) in a checked field by this path and never shown again (`usedUp`; else a rerun reads OK and Retest "Fixed") → `access.evaluate.CsrfRefusal`: DENY→OK and ALLOW→SUSPICIOUS become REVIEW (not 401/404/5xx, not
  when a deny indicator other than status/absence matches; also with the switch off); `Fit.doubt` = warning (sent once already; old header on a read). Post-checks and 0-success limited races too.
  A CSRF field named `token` is kept by `IdentityScrubber.keeping`. Shadow `Result.csrf/unproven` → note / "CSRF?".
- Auth success/failure/keep-alive rules (Auth Provider, Session Handler standalone): `auth.runtime.AuthRuleMatcher` is the
  only matcher (login/refresh/validate via `AuthRuleEvaluator.firstMatch`, keep-alive, `TargetAuthFailureDetector`). It maps each rule
  to a Global Retry `RetryCondition` (`RetryRuleEvaluator`, `matchesValues` for `VARIABLE`). `AuthRuleOptions` (operator, group 0 = alone /
  1-20 = AND, negate, ignoreCase, appliesTo ANY/AUTH_FLOW/TARGET) is absent in old JSON = `LEGACY` (type's fixed operator, case-sensitive).
  `ui.access.AuthOutcomeRulesTable` shows legacy rows in the new form and returns untouched rows as stored.
- `apply(...)` skips unresolved rules with diagnostics; `applyRequired(...)` throws. Paths that
  must not send half-rendered requests (auth flows, auto-trigger, teardown) use the required mode
  or `FlowInputValidator.missingStepVariables`.

## UI conventions (`ui.*`)

- `FlowWorkspaceController` owns active flow / selected step / results; publish via its listeners. `addSelectionVeto` checks run
  before `setActiveFlow`/`setSelectedStep`/`selectFlowSettings` (both return false when refused; the inline rule editor asks there).
  Open a flow at a step with `setActiveFlow(flow, step)` (asks once; an answer of Save changes the flow, so it is read again afterwards).
  It stores first, then changes memory, then notifies (one failing listener does not stop the others). A refused save logs, shows a toast
  and throws `IllegalStateException`: editors catch it and stay open, switches go back to the stored value.
  Several flows or steps go in one save (`addFlows`, `CaptureRequestIntoFlowAction.captureAll`), never one save per item.
- `FlowTabsPanel` rebuilds only when `shown(layout)` changes and `StepListPanel` replaces only changed rows: anything new painted on a tab
  or a row must be added to `shown` / `rowChanged`. The list follows the running step until the user scrolls it away.
  Tab and group menus are built when opened. Tabs are cards on a tray (`ui.component.RecordStrip`, shared with `RecordTabs`; the open card has the
  orange line on top), tab colour = a dot, group = a line along the bottom; the × (delete, asks) shows and works only on the open tab.
  Group labels are disabled tabs, so the arrow keys cross them. Keys of every strip = `RecordStrip.bindKeys` (Home/End, F2, Delete, Alt+←/→, Shift+F10); all flows with group
  headings = `FlowTabsPanel.chooseFlow` (▾ at the strip's end, `MANUAL_QUICK_SWITCH` Ctrl+Alt+P via `bindFlowList`, both workspaces). Tab menu "Copy as Mermaid diagram" = `FlowMermaid.of` (sequence diagram: enabled steps, names of values, never values).
- Value lanes (Flowise step list only: Manual requests read `{{var}}` in their text, which the graph does not see; `ui.flowise`): `ValueGraph.of(flow)` (pure, effective inject
  rules with their transform arguments, target rules, variables of If/Then conditions; the engine's own rule: last enabled
  earlier extractor wins, then default variables; Origin STEP | DEFAULT | OUTSIDE | NOWHERE) → `ValueLinks` (selected step only; steps without a
  rule are matched by `ValueCorrelationService` on its own single thread 250 ms after the selection rests, only while showing; `suggest` throws `CancellationException` when interrupted) → `ValueLanes` (row header of the step list:
  solid = rule, dashed = match without a rule, amber ring = nothing in the flow sets it; click goes to the step) + `stepValueTag` on linked rows
  ("gives token" / "uses token +1", in place of the E/I badges). Inject pill "from step N" and menu "Go to step N · name" come from the same graph.
- Number spinners: `ui.component.NumberField.keepsTyped(spinner)` once, `commit(spinner, name)`/`read` on save: Swing's own reads "30s" as 30 and
  drops a refused text on focus loss. An `UndoSlot` action ends open cells before it moves rows.
- **State rules**: a form writes only what the user changed, on top of the record stored now; store first, then move the baseline.
  Session Handler saves only on Save/Ctrl+S (`SaveBar`, `UnsavedChanges`; live traffic keeps the saved version): one named `FormField` per form
  part (a new field needs one in `formFields` and its line in `save`), `problems()` checks edited parts only, `showStored` refreshes the parts not
  edited; the Enabled switch, bind, login actions, State edits and the order act at once. `requireSaved()` guards import and clean;
  `logUnsavedOnUnload()` writes the lost edits to the Log.
  `RecordDrawer` saves through `RecordBase.merge`; the same field changed on both sides, or a deleted record, throws `ChangedElsewhere`
  (asked on Ctrl+S/Close, kept with a toast on hide). `saveAuthProvider`/`saveAuthProfile` refuse an id that is no longer stored.
  `AccessDrawers.editor(…, stored, save, …)`, Watch and Global Retry ask before replacing a record changed elsewhere.
  `MatrixPanel.busy()` (`claim`/`release`) is the only source of run state: one plan, race, row, Retest or "Test as other actors" at a time.
- **Speed rules**: event coalescers use `Timer.start()`, never `restart()` (steady events would starve them); a hidden view updates only its
  rail note; fill a shown list with `addAll`, never `addElement` in a loop. Danger Zone clean: `ProjectPanel.configureCleanup` (sessions off the EDT).
- Flowise layout (`FlowWorkspacePanel`): one bar (`FlowToolbar`: Run flow · Run step (`FLOWISE_RUN_STEP` Ctrl+Enter) · Run from here, Stop (`FLOWISE_STOP` Ctrl+Alt+X) in Run flow's place while running; Render, Strict, Context, Send via
  in "⋯" (`flowRunMore`), and as a chip beside Run when not at the default (`flowRunContext/flowRunVia/flowRunStrict`); runs report live step state to the step rows through
  `ManualRunProgress`; the run status names the outcome and a click selects the failed step) over a left column (420 px, min 340,
  `StableSidebarSplitPane`, « hides it) = timeline step rows (`StepListPanel.StepRow`, shared with Manual Testing: `StepMarker` =
  number disc in the tone of the live or last run, joined by a line; hover tint, no tint for a result; "⋯" (`stepMore`) only on the hovered or selected row;
  44 px, two lines: name · host where it changes · status code/ms over method · endpoint (cut in the middle) · E/I/If/⚡ badges; notes and counts in the tooltip; "Clear note" in the menu, no notes editor; If opens the If/Then view; filter from 15 steps hides rows with `setVisible(false)`, never removes them; deletes are saved, then `RemovalUndo.offer`, no question)
  over the Rules tab only (`CollapsibleTabs` strip kept for ⤢/▾/⧉, `MODE_PROPERTY`; maximized = "Step n/N · name ▾ ◀ ▶" selector,
  Ctrl+Alt+D collapses the tabs; mode/divider kept per flow in `ViewState`); request | response on the right at full height.
  The column (split, selector, pop-out) is `ui.flowise.StepDetailColumn`, shared with Manual Testing.
  No Execution or Notes tab. Target, If/Then and Trigger of the selected step are rail views of Flowise
  (`FlowisePanel.setViewRail` → `FlowWorkspacePanel.setViewRail(rail, tab)`, region = request | response; badges via
  `setCount`: Target 1 when the step's own or a matching flow target rule applies, If/Then = enabled rules, Trigger 1 when
  enabled). Trigger = `TriggerTab` → `TriggerPanel` form directly (header "Auto trigger [On/Off]" + one-line summary + WARN
  pills; one column below 760 px, When | rest from 760 px); match rules edited in an inline card under the list (Apply/Cancel,
  Enter/Esc; menu Add/Edit/Duplicate/Remove/Clear all), "Requests must match: All rules / Any rule"; generated rules =
  `StepTriggerRule.criteriaFromTemplate` (exact Method/Host/Path, `^\Q…\E$`, shown "Host is x") on capture, on ticking Enable
  with no rules (Toast) and via "↻ From request" (missing ones only); enabled with no rules = WARN. Section "Live response" =
  the trigger's own `flow.TriggerAggregation` (mode Raw responses / Summaries / Extracted variables, check list of the steps in
  this trigger's run range, first enable = all; JSON `"aggregation"` in `StepTriggerRule`, absent = off). `AutoTriggerHttpHandler`
  uses the matched step's aggregation (waits for downstream only when an included step is downstream). `FlowSerializer` migrates
  an enabled flow `AggregationPlan` into the triggers it applied to (included = `includeInAggregation` steps), then stores it
  disabled; `FlowDefinition.aggregation`/`FlowStep.includeInAggregation` are read-only legacy. No flow Aggregation page.
  If/Then rows: `ConditionActionText` sentences + last-run pill; add/edit opens the inline card editor `ConditionActionEditorPage`
  (no dialog; When cards All/Any, Then cards, ⋮ menus, same Save/Discard/Keep editing + selection veto + Ctrl+S as the rule page;
  `ConditionActionPanel` implements `ui.component.UnsavedChanges`, which drawers read to stash instead of close). Target view (`StepTargetPanel`): pill + one line + check box
  "Override the target for this step" (tick = rule from the matching flow rule or captured origin; untick confirms "Use the
  flow target instead?") over the embedded `TargetRuleForm` (text fields save on focus loss/Enter, combos/check boxes at once,
  only when valid; state line "Saved · …"/error; live preview). Flow settings Target page = rule table + the same inline form
  for the selected rule; "Steps using '…'" (excluded steps) opens inline under the rule on Shared rules and Target pages.
  Pop out (⧉ strip button, `CollapsibleTabs.addStripButton`): `ui.component.PopOutWindow` = one independent JFrame per
  workspace (not owned by Burp's frame), the real detail tabs are reparented into it, plus the step's rail views lent by `ViewRail.lend`/`giveBack` (`StepDetailColumn.setRailViews`: Flowise If/Then · Trigger · Target, Manual If/Then; their rail icons focus the window's tab meanwhile; a view with unsaved edits reopens in its drawer on dock) (never copied; ⧉/Focus/Ctrl+Alt+D
  bring it to front); title "Corestra · flow › Step n: name"; the column shows the steps + "Bring back · Focus" bar; X/Esc/
  Bring back dock with tab, divider and mode kept. Bounds in pref `corestra.detailWindow.bounds`, `PopOutWindow.place`
  clamps to connected screens (gone screen → centred on Burp's). Disposed on removal and unload (`disposeAll`).
- Flowise toolbar extras: **Render** (selected step with `StepExecutor.RENDER_ONLY_STEP`, shown in a read-only dialog, without the Session Handler session: unbound runs get it in `send`; the
  bootstrap's failed-run log skips RENDERED results; Flow Log shows them as "RENDERED (not sent)", `FlowLogPanel.outcome`), **Strict** (runs with
  `FlowInputValidator.REQUIRE_INPUTS`; Run Context pre-check = `FlowRunContext.missingVariables(..., true)`, every referenced key;
  on/off remembered per flow, runtime only, like Highlight). Run step carries the last run's values
  (`carryOver`) like Run from here; Run flow is disabled without an enabled step; an empty flow shows an `EmptyStateCard`
  (capture guidance) in the request | response area. `StepExecutionRecord.skippedRules` (inject problems + extractors that set
  nothing; JSON NON_EMPTY) → step-row pill "N not applied".
- Flowise request/response editors (`RequestResponsePanel`): Template/Last sent and Saved/Last run combos; last-run
  views read the shared Flow Log via `LastRunPreview` (view only: no render, never rewrites `lastResponseRaw`).
- Highlight view (`ui.flowise.highlight`, Flowise only): `Editor | ◉ Highlight` switch next to those combos
  (`HotkeyAction.FLOWISE_HIGHLIGHT` Ctrl+Alt+I, on/off remembered per flow) swaps each Burp editor for a `HighlightView`
  of the message shown. `RuleHighlighter` (pure) finds extract sources / inject targets with the runtime's code
  (`regexInput`, `ExtractionService.regexConfiguration`, `JsonBodyInjector.valueSpans`/`creationPoint`,
  `InjectionService.notUrlencodedReason`); values = earlier steps' extracts on saved messages + defaults; rules that
  add something are phantom insertions (own line or inline); JSON strings without quotes; body > 512 KB = notice, no
  spans. `HighlightText` pretty-prints JSON with an exact offset map; `HighlightPalette` = 8 fixed colours by first
  appearance in the flow. `HighlightPane` computes off the EDT, caches per (flow instance, step, message hashes) and
  links `RuleSummaryPanel.addRuleSelectionListener`/`addRuleHoverListener`/`selectRule` (shared rule → Flow settings).
  `setActiveFlow()` clears `selectedStep` — validate step membership before refreshing fields.
- `StepListPanel` drag listener: pass interactive children (checkboxes) as `excluded` to
  `installOnTree(c, ma, excluded)`.
- Record tables/lists: no Add/Edit/Remove button bars. A "⋯" on the hovered or selected row (`RowMore`, Shift+F10) opens the same menu; removed rows come
  back through `UndoSlot` (`RowActions.undo(slot)`, Ctrl+Z), a question stays for evidence, results and records in use (`ui.access.Deletions`). Lists filter from
  15 items (`FilterField`; Access tables `AccessTables.filter`/`filteredRows`, removal with Undo `removeSelected`), many choices = `CheckList`. Use `ui.component.RowActions`
  (right-click menu, double-click/Enter = edit, Delete = remove) plus a one-line empty hint.
  Record tables offer Duplicate (`util.Duplicates` for unique "(copy)" names/placement); Auth/Data
  Profiles also "Duplicate as blank template" (keys kept, values cleared, saved disabled).
  Enabled columns toggle in place via `ui.component.EnabledToggle.install` (click/Space; off asks with consequences from
  `ui.access.DisableConsequences`; drawers keep one header Enabled checkbox, `confirmUntick`).
- Authentication lists are painted JLists, not tables: Auth Providers = card grid (`HORIZONTAL_WRAP`, `ui.access.ProviderCardRenderer`:
  kind glyph inferred from injection rules, Login/Refresh/Validate/Keep-alive chips, Health pill, rule counts, "Used by" avatars);
  Auth Profiles = groups by provider, foldable (heading click; folded = valid/expired/JWT ended pills), two layouts switched by the ☰/▦
  button on the bar of `AuthenticationPanel`, last used kept in pref `corestra.authProfiles.layout` (absent = cards), folds in
  `corestra.authProfiles.collapsed`: rows (one JList, `ProfileRows.rows` header items, `ProfileRows.SelectionModel` skips
  headers, zebra) and cards (`ProfileCardGroups`: per group a heading strip + its own
  HORIZONTAL_WRAP JList; one wrap JList gives every cell one height, headings included; one selection across groups, ↑/↓ hop
  groups); `ProfileRowRenderer` paints all, pill = relative expiry, 30 s repaint while shown; the list reloads from the repository when a stored profile differs (`AuthProfilesPanel.reloadIfChanged`: that tick, and `AuthenticationPanel.authStateChanged` on every Session profile event, wired in bootstrap) so a live login shows on the card as in Sessions. "+"/"⋯" sit at the right of that bar
  (`AccessTabPanel.tabActions`), no title row. Auth Profile "Open session profile" ↔ Session
  profile "Open Auth Profile" (wired in bootstrap). **Group** (`AuthProfile.group`, a company; "" = none) is display only (Matrix MAKER_CHECKER only warns when groups differ and `tenantId` is missing): it never decides who sends, a verdict, `X-Corestra-User` or
  `{{profile.…}}`. Under a heading the plain name, elsewhere `profile.label()`/`controller.label(profile)` ("maker · GLOBEX Ltd"), in every picker (two people may have one name); popups = `actions.People` (`label`/`path` unique).
  Auth Profiles and Credentials sort by group; lists in priority order (Session Handler, Sessions) never do: `ui.session.SessionGroups` = a heading over each run of neighbours, "Bring … together" asks and moves. A new linked Session profile whose name is taken is called "maker GLOBEX Ltd".
  Tick lists: `CheckList(items, ticked, label, group, changed)` = a heading ticks its rows shown; `ticked()` keeps the order given. Manual actors: `ManualTestingPanel.shown(lane)` adds the company for everything on screen, `ManualLane.name` never holds it. Data Profiles take the group of their owner
  (`controller.label(data)`/`group(data)`). `activeAuthProfiles()` and the `AccessUi` options stay in stored order (forms preselect the first one): order by group only where a list is painted.
  Session Handler list = two-line avatar rows + painted enabled switch
  (`SessionHandlerPanel.ProfileCellRenderer`, `text()` unchanged). Avatars via `ui.component.ActorAvatar` (initials, colour by
  role else name, glyphs for anonymous/General/standalone/empty slot). On/off controls (owner decision 2026-12-21, #334):
  a switch for every on/off state (Enabled of records/rows, feature switches) and every option that is a persistent setting,
  also in forms with a Save (`ui.component.SwitchBox` = a JCheckBox painted as the switch; painted rows use
  `ActorAvatar.paintSwitch`; table columns named On/Enabled/Active/"Apply on live target" get `ui.component.SwitchCells` (column never narrower than its switch),
  installed on every table by `ThemeCoordinator`); short fixed choice sets (methods, Burp tools) = `ChipField.toggle`;
  exclusive choices = `SegmentedControl`; check boxes stay only for picking items for an action ("Add"/"Use" columns,
  steps/actors for one run) and options of one-off action dialogs or view filters. Drawer titles take `Drawer.Spec.icon` (provider kind glyph
  `ProviderCardRenderer.kindIcon`, profile avatar): `ActorAvatar.switchBounds`/`switchHit`/`geometryFontHeight` are shared by paint and hit test, list toggles via
  `EnabledToggle.install(JList, …, inToggle, …)` (RowActions skips double-click edit on the switch).
- Names (flow tabs, steps) rename inline via `ui.component.InlineEditor` (Enter/focus-out commit, Esc cancel; a refused name stays open).
  Deleting a flow names what runs it (`FlowTabsPanel.usersOf`; Session profiles via `AccessUiController.setSessionFlowUsers`).
- Flow groups (Repeater-style): `flow.FlowGroup` in `ProjectSettings.flowGroups` (FlowDefinition unchanged); pure ops + tab
  layout in `flow.FlowGroups` (`layout` → Label/Tab entries, collapsed group keeps the active flow). `FlowTabsPanel` maps tab
  index → entry; groups are pruned only on explicit edits. Drag and drop: `FlowGroups.moveFlow`/`moveGroup` (pure) →
  `FlowWorkspaceController.reorderFlows` + saved groups; label menu Add flow… (`ChooserPopup`) / Duplicate group (flow names kept, group gets "(copy)").
  Flow labels in pickers use `FlowGroups.displayName` ("Group → Flow"; registry installed by bootstrap), then `UniqueLabels`. No "run group". Other workspaces reuse the strip through `FlowTabsPanel.Host`
  (Manual Testing: `FlowTabsPanel(controller, api, host)`, scroll layout, no per-tab content; Flowise = built-in `FlowiseHost`); pickers of
  manual flows use `FlowGroups.displayName(flow, manualGroups)` (`FlowSender.label`). Flowise group label: Copy group to Manual Testing.
- Table copy: `RowActions.copy` (Ctrl+C, usually the `{{placeholder}}`) / `copyValue` (Ctrl+Shift+C); replaces
  JTable copy/cut so raw cells (secrets) never reach the clipboard. Feedback via `ui.component.Toast`.
- Context menus: every item has a `ui.component.MenuGroup` (CREATE, EDIT, CLIPBOARD, RUN, SUGGEST, DELETE; normal
  menu text, only DELETE is red); `MenuGroup.popup` sorts by group and inserts separators (no titles).
  `RowActions` defaults: `add` CREATE, `edit`/`item` EDIT ("Duplicate…" → CREATE), `copy*` CLIPBOARD, `remove`/`clearAll`
  DELETE; override with `.group(...)` after the item. `add(label, key, action)` binds a key that works without a selection.
  `StepListPanel` menus use `MenuGroup` directly (`addRowAction(label, group, action)`).
- Rule copy/paste: `flow.rule.RuleClipboard` (JSON `{"corestra":"rules","version":1,"extract","inject"}`, one Jackson mapper,
  ids dropped, fresh ids on read, invalid rules reported by name) and `flow.rule.RuleCopy` (copy to steps in one update;
  conflict = same inject target+selector / extract target variable → SKIP/REPLACE/ADD_COPY). UI: `ui.flowise.RuleTransfer`
  (Ctrl+Alt+C / Ctrl+V on rule tables and the step list, focus-scoped; asks before copying STATIC/SigV4 values;
  `RuleSummaryPanel.setBeforeBulkEdit` lets Manual Testing save its editor first).
- Project tab = `ui.project.SettingsSidebar` (Burp Settings-style searchable page list): "This project" pages (Details,
  Sending & evidence, Import / Export, Transform groups, Answer rules, Danger Zone) then "Extension (all projects)" pages added
  by bootstrap via `ProjectPanel.addExtensionPage` (General, Hotkeys, Experimental). New settings = a new page or a section on one.
- Every command key is customizable: `actions.HotkeyAction` (id, label, group, kind BURP/GLOBAL/LOCAL, default) +
  `actions.Hotkeys` registry (prefs `corestra.hotkey.<id>`, `validate` checks format only, duplicates allowed; LOCAL keys
  need Ctrl/Alt/Meta unless F1-F24). Never hardcode a command `KeyStroke`: bind with `ui.component.HotkeyBinder.bind`
  (re-binds on save) or `RowActions.item/add(label, HotkeyAction, …)`; tooltips use `Hotkeys.hint`. Navigation keys
  (Enter/Delete/Esc/arrows, table Ctrl+C) stay fixed. Editor: `ui.project.HotkeySettingsPanel` (Project > Hotkeys, records key presses).
- Quick list (Ctrl+Alt+Q, `actions.QuickListAction`): one `ChooserPopup` (`everywhere` search, `ChooserPopup.Action` = footer text + Ctrl+C) over the values, calls, flows and sessions of the keys below;
  whose request = `CorestraSessionHttpHandler.personOf`, "stays text" = `whyNotFilled` (same decisions as live traffic); the press is watched by `GlobalHotkey.observe` and opened by Burp's event, or without a request after 100 ms. Its key again closes it, as for the flow list (`ChooserPopup.close(list)`; FlatLaf closes every popup on Alt alone, so a list taken with `keyed()` consumes Alt, the others must not: Burp's hotkeys need the focus back in its editor; `behind` = the anchor for a list opened from inside another). A new Repeater tab hands out a request whose path cannot be read: `FlowSender.readable`.
- Hotkeys (`actions.CorestraHotkeys`/`CorestraHotkeyRegistrar`, user prefs, Project > Hotkeys): Ctrl+Alt+F/J send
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
- UI kit (`ui.component`, gallery `ComponentGalleryMain` / `UiKitDemoMain` in test sources): colours only via `UiPalette`
  (`accentFill` = orange under white text, `accent` = orange line "you are here", blue = chosen/on/focused: `switchOn`, `selectionBar`; `Tone` = results only, `muted`, `disabled`, surfaces; `UiPolishTest` checks 4.5:1) or `UiTheme.pick`; lines in borders via `ThemeBorder` (colour read per paint; `BorderFactory` matte/line borders keep the old theme's colour); `StyledButton.primary` (filled orange, bold, one per screen; the red confirming button of a question is the only other filled one),
  `neutral`/`danger` (bordered; danger = loss of data, Stop is neutral), `ghost`, `icon`; `FocusRing.paint` = the one focus mark (2 px blue ring; a filled part keeps `SPACE` free); `Section`, `SegmentedControl`, `StatusPill`, `Toast` (stacked,
  bottom-right), `TableHeaderBar` (`RowActions.install().headerBar(title)`), `EnumLabels` (never show raw enum names),
  `ChipField`/`ChipValues`, `RegexField` (+ `RegexTester`), `ConditionGroups` (OR of AND cards; Global Retry, auth outcome rules).
  `EmptyHint.wrap(table, hint, actions…)` = hint + up to 3 buttons below the header; it replaces the table's own painted hint; "empty" = the model has no rows (a filter
  that hides everything is not empty); `EmptyHint.table` scrolls sideways once the columns' minimum widths do not fit.
- Detail panes: `CollapsibleTabs` (⤢ maximize / ▾ collapse, double-click a tab, `HotkeyAction.TOGGLE_DETAILS` Ctrl+Alt+D);
  two parts that share the room = `ProportionalSplitPane` (keeps the user's share through a narrow window, which a plain `JSplitPane` with minimum sizes loses; double click = default);
  sidebars collapse to a 28 px strip (`StableSidebarSplitPane`; `rememberWidth(key)` keeps the dragged width in the FormDialogs size store,
  Session Handler list 300 px by default).
- New per-tab side views go on the rail (`ViewRail.addView(name, icon, title, view, tab, region)`; `setNews` = dot), not as
  extra detail tabs or root tabs. Workspace first-use screens: `ui.component.EmptyStateCard.create(title, guidance, actions…)`
  (centred block, guidance ≤ 620 px).
- Overlays: `Drawer.open(anchor, Spec)` → `Handle` inside the root `OverlayHost` (one drawer on screen, one stash per key aside, hidden while another
  root tab is shown unless `Spec.global`, Esc/Close run the close veto). Nav: category titles are muted with a rule, items indented with hover; badges are coloured by text (`Drawer.badgeTone`: error red, warning amber, on/OK green). Record editors use `ui.access.RecordDrawer` (Auth Provider/Profile:
  save on close, Ctrl+S `DRAWER_SAVE` via `Spec.onSave` (works wherever the focus is in the drawer, header included), invalid → "Discard / Keep editing"); Access setup uses `AccessDrawers` (unsaved record: Save · Discard · Keep editing).
  Flowise ⚙ Flow settings opens as a drawer (`showFlowSettings`); the Flowise request template stays read-only (steps come
  from capture, `AddStepActions` paste raw / Proxy history). Flowise toolbar = `ui.flowise.FlowToolbar`.
- **One save model for drawer content**: a view with an explicit save implements `ui.component.UnsavedChanges`
  (`hasUnsavedChanges()` side-effect free, polled every 500 ms while shown: read open cells with `AccessTables.liveValue`, half-typed
  numbers with `UnsavedChanges.typing`; `saveChanges()` = its Save). `Drawer` then
  stashes instead of closing on click-outside/Esc, shows a "Not saved" header pill and binds `DRAWER_SAVE` (Ctrl+S) to
  `saveChanges()` (action enabled only while something is unsaved). Global Retry, Watch and Shadow settings adopt it, with a `SaveBar`
  (`refreshWhileShown` = 500 ms refresh only while shown); a new drawer view never adds its own Ctrl+S, pill or "Saved" toast. ✕/Close calls
  `confirmLeave()` (Save · Discard · Keep editing); `Spec.draft(key, dirty, question, close, keep)` = own button verbs. `UnsavedChanges.show(spinner, value)`
  also replaces typed text. Toasts stay above the drawer footer and above the button row of a dialog (`Toast.buttonsHeight`). Burp's light theme paints `JTextField.placeholderText` as dark as typed text: an example value starts with "e.g. ". `OverlayHost.disposeAll` (unload, via `CorestraRootPanel.closeDrawers`) closes every drawer unasked.
- Watch view (rail, `ui.watch.WatchPanel`): `SegmentedControl` Board | Configure (no watch = `EmptyStateCard` "+ New watch" →
  Configure). Configure = `RecordTabs` (one tab per watch, order = match order) over the definition editor. Board =
  `WatchBoard` rows built by the pure `WatchBoardModel` from the History (no polling of its own; ▶ / ⟳ drive the console of the
  focused watch, one poller); clicking a row reparents the shared Console · History tabs under it. A tile shows the last request's
  own before→after (`WatchRuns.lastRequest`; values and Δ never mix runs, a later poll/check that differs adds "now X"; an unread side is `Cell.unknown` = "not read", never 0; one failed account = a failed point); the row's
  request strip = `WatchRuns.params` chips (request variables, then request parameters except cookies). No automatic verdict,
  FX or conservation check: the user reads the numbers. Tiles widen to fit values (≤ `MAX_TILE_WIDTH`). Under an open row:
  Console · Run · Transfers · History (`WatchRunViews`, pure data in `WatchRuns`): Run = `runTable` accounts × (before, after, Δ)
  for the newest request, or the History row the user picked (`WatchPanel.pickedSeq`; History follows the newest row until then);
  Transfers = `ledger` one line per PASSIVE request, newest first, a signed Δ column per account × observation (hide unchanged
  columns, default on), decimals aligned with figure spaces, "Copy all as CSV" (`WatchRuns.csv`, RFC 4180). Multi-account watches:
  `WatchDefinition.actors` (Auth Profile ids, ≤ 8, absent = inherit live headers) → `DefaultWatchEngine` probes each account
  sequentially through `WatchProbeClient.fetchAs` (`integration.watch.WatchAccounts`: linked Session profile, `prepareInjectionRules`
  + `prepareBoundSession`, required apply, like a FIXED Manual lane); `WatchSnapshot.actors`/`WatchResult.actors` hold per-account
  parts, flattened values/rows keyed `"<account> · <key>"`; triggering account = `X-Corestra-User` or the Session Handler's
  `sessionProfileId(messageId)` (`WatchTriggering`); `WatchExpectation.appliesTo` ALL/TRIGGERING/OTHERS (absent = ALL).
- Watch console: `ui.watch.WatchConsole` (Snapshot baseline, Check now `WATCH_CHECK_NOW` F5,
  `WatchPoller` 5 s/30 s/1 min, compare vs baseline/previous/pick 2 via `WatchCompare`/`WatchBodyDiff`). Probes reuse the
  last live request context per watch (`watch.WatchProbeContexts`); `WatchSnapshot.probeBody` is capped at 256 KB.
- Form dialogs: `ui.component.FormDialogs.showForm` (resizable, screen-bounded, commits cell edits, never shrinks a size the
  user chose; pass a `sizeKey` to remember it in pref `corestra.dialog.size.<key>`,
  `autoFit` refits when fields show/hide: height follows content, width only grows; Esc/✕ ask when an input changed since the form
  first opened: wrap pick-only forms in `FormDialogs.pickOnly`, call `markChanged` on a form rebuilt with the user's edits),
  compact multi-field rows; target a ~1280x720 Burp window. Never show UUIDs: show names, and
  disambiguate duplicates with a position/suffix (`util.UniqueLabels`, `EmptyHint` for empty tables; `FlowLabels` for step positions).
- Subclasses of Swing components (anonymous `JOptionPane`, `JTable`…) get their FlatLaf UI only because `ThemeCoordinator.loadUiClasses()`
  runs at bootstrap: the extension's class loader cannot find those classes (symptom: an empty dialog, in real Burp only).
- Questions: `MessageDialogs.confirm(parent, message, title, verb, keep)` ("Delete 3 rows" · "Keep"; Enter, Esc, ✕ = keep; red `StyledButton.confirmDanger`), only for what cannot be
  undone or records in use; `MessageDialogs.ask(…)` = the same without red, for sending to the target and other steps that lose no data; a harmless creation answers with a `Toast`. `ui.UiContractTest` forbids `JOptionPane.show*` and
  titled borders outside the kit and holds falling ceilings for `new JButton(` / `new Color(`.
- Message/confirm/input dialogs: `ui.component.MessageDialogs.show*` (same signatures as `JOptionPane.show*`), never
  `JOptionPane.show*` directly: long text (URLs, step names) wraps/scrolls and inputs have a bounded width, so buttons stay
  on screen. Menu items built from names are clipped with `ChooserPopup.clip` (full text in the tooltip).
- Burp's `applyThemeToComponent` (now and on every theme change) replaces JList/JComboBox renderers, makes both
  unfocusable (JTabbedPane, JButton, JToggleButton, JCheckBox and JRadioButton too: given back to every button outside Burp's own editors, of the tab strips only to `RecordStrip`), resets JTextArea fonts and JTable row heights. `ThemeCoordinator.keepCorestraUi` (run by `applyTheme`, also
  for components added later) undoes those changes when Burp's code made them over a Corestra value; nothing extra to do.
  Buttons get `setRequestFocusEnabled(false)` (a click leaves the caret in the field) except segments; Tab leaves a table unless a cell is edited; a button repeated on every row
  is `setFocusable(false)` and the list has a key for it (step list: arrows, Home, End, Space). Check with `docs/mockups/ui-contract/focus.sh <classes>` (local).
  `ViewRail` is one stop (`keyItem`; names out while focused); `ViewRail.tabViews()` feeds the palette's "Open <view> · <tab>", `show(name)` selects the view's own tab. Dialog buttons are
  `StyledButton`s (`MessageDialogs.okCancel`, `showOptionDialog`): Burp's plain ones show no focus. `WrappedText` is focusable only while pressed with the mouse.
  A closed drawer returns the focus (`OverlayHost.focusContent`; `ChooserPopup.pickedFrom` = the owner before the popup, else the tab's first stop). Burp shows its ring on lists and tables only after Tab, not after a click.
- Painted cards/rows (Authentication lists) have no whole-cell tooltip: the paint code names hot spots via
  `ui.component.PaintedHints` (`add`, `clipped`; `at` re-runs the paint on a scratch image so spots match the screen;
  lists call `PaintedHints.inList`). Hints only where something is not written out (pill detail, chip meaning, clipped
  text, avatar names). Avatar colours: `ActorAvatar.assignColours` (roles, else names, in profile order; first six distinct).
- Painted text: cells in the list's own font (`Font.MONOSPACED` = Courier New on Windows; only for raw messages and patterns), smoothing = `UiTheme.smoothText(g)` before any text is measured or drawn: the same as
  Burp's labels (`VALUE_TEXT_ANTIALIAS_ON` is heavier; `UiContractTest` refuses both a hint of its own and unsmoothed `drawString`). `docs/mockups/ui-contract/shots.sh` uses Linux fonts: judge fonts in real Burp.
- Tooltips holding user/runtime data (values, bodies, URLs, names, errors) go through `ui.component.Tooltips.text` (≤400 chars,
  ≤12 lines of ≤120). Tooltips only where they add something: icon-only buttons, disabled reasons, hotkeys, clipped text, pills. Never echo
  visible text; help for a whole table goes on its header (`getTableHeader().setToolTipText`), not the table or a list.
- Sizes around a kit part come from the part at the current font (`SwitchBox.width(font)`, `getPreferredSize()`, `max(26, line + 6)`), never a pixel constant, also for hit tests
  (`RuleRowRenderer.checkWidth(table)`); rows that may not fit use `WrapLayout`. Check at several Burp font sizes: `docs/mockups/ui-contract/clips.sh <classes>` (local).
  A change of Burp's font size keeps the look and feel: Burp only gives the panels a new font. `ThemeCoordinator.followFontSize` then moves fonts of our own and fixed sizes of parts below; a part whose size or font is worked out once
  refits in `ThemeChanges.onChange`, "built for an older look" compares `ThemeChanges.look()`; no frame = an empty border, never `setBorder(null)` on a text field.
- Flowise step rule tables are one-column lists of `RuleRowRenderer.Row`: one line = check box (toggles via `copyAs`) ·
  `RuleRowText.line` sentence · pill (last-run value / `no match` / `missing x`, `RuleSummaryPanel.showRunHints`, Flowise
  only). Inject over Extract below 620 px. Flow settings rules follow under "⚙ From flow settings" (foldable: `SharedRows`, so rows after the step's own may be hidden; italic, `flow` pill,
  struck through + `overridden`). Every field is in a multi-line tooltip (`ui.component.MultiLineToolTip`); no detail strip.
- Flowise rule editing is an inline page, not a dialog: `RuleSummaryPanel.useInlineEditor()` swaps the Rules tab to
  `ui.flowise.RuleEditorPage` (← Rules · Extract/Inject rule, Enabled switch, Save) around `RuleEditorDialog.build*Form(..., page=true)`
  (one column, `compactPage`: the everyday fields and a one-line `ruleResult`, the rest (name, write strategy, transforms, full live test) folded under
  "▸ More · name · N transforms", which maximizes the column while open; an error on a folded field opens it; hidden OK button `SAVE_BUTTON`, same validation, errors inline; Suggest reads the editor selection on click).
  Saves re-resolve flow/step/rule by id (`RuleEditSession`; deleted → inline problem + "Save as new rule"; `RuleEditSession.Leave.ask` = the one unsaved-rule question, also of
  `TargetRuleForm` and `TriggerPanel`, which veto step changes: a valid Target edit is saved to its own step). Unsaved changes
  (`RuleEditorPage.state` snapshot) ask Save / Discard / Keep editing on ← Rules/Esc, another step/flow (Keep re-selects it)
  or another detail tab; `HotkeyAction.RULE_EDITOR_SAVE` (Ctrl+S). Manual Testing uses the same page (`useInlineEditor`, detail-tab veto). Flow settings shared rules: `FlowSettingsPanel.RulesHost` (same page and questions, flow-change veto) implements `UnsavedChanges`, so the drawer stashes, shows "Not saved" and saves on Ctrl+S. `RuleSummaryPanel`'s dialog path (without `useInlineEditor`) has no production caller left.
- No HTML in Swing text (`<html>` labels render badly in Burp); use `WrappedText` for multi-line guidance.
- Use Burp-native editors, `StyledButton.primary/danger/neutral`, `UiTheme.pick(light, dark)`.
- Network work off the EDT (`SwingWorker`); no business logic in Swing listeners.

## Persistence (`persistence`, `access.persistence`)

Versioned JSON in `extensionData()` (`FlowSerializer` + `PersistenceMigrationService`); unreadable documents go through
`persistence.Quarantine.move` (copy first, log the cause, delete the primary only after the copy succeeded; a copy already
at `<key>.quarantine` moves to `<key>.quarantine.<epoch millis>` first, newest `KEPT_OLDER` kept, `.at` = when the newest was
moved); stored/imported documents are read with `persistence.StoredJson.mapper(what)` (fields from a newer jar are skipped
with a WARN, unknown enum values still fail; the project send mode alone reads an unknown value as Standard);
preferences in `preferences()`; `lastResponseRaw` is Base64. Flows (Flowise, Manual) and the Access document go through
`persistence.BackgroundSave`: memory and views at once, written ≤ 1 s later off every lock and off the EDT, flushed on unload and before
export/import/clean (`ProjectDataMaintenanceService.setPendingSaves`); a failed write stays on screen (`CorestraRootPanel.showSaveProblem`, Retry). Result/evidence texts longer
than `AccessWorkspaceProjectRepository.STORED_TEXT_CAP` (256 K chars) are cut with a marker in the stored JSON only. Project import/export
(`ProjectSerializer`) has one mode: every value as it is, secrets included (user decision 2026-12-23); no secrecy/masking features (user decision
2026-12-21). Import = `ProjectSerializer.readProject`
(per-`ProjectSection` errors, never defaults; section `EXTRAS` = the documents under `ProjectSection.EXTRA_KEYS` — owner-diff, Manual compare and project-wide ignore rules, retest baselines, answer rules, scenario functions and tests — a file can write no other key; Merge merges inside each document by id, else equal content; undo refuses, keeping the snapshot, when a saved section cannot be read) → `persistence.ProjectImportService.plan` (Keep/Merge/Replace per section on
canonical FULL trees; items match by id/map key, `name` for transform groups, `resultId` for evidence; values are written as the
file has them, `<redacted>` placeholders are only counted for a preview warning; a colliding flow with other content becomes a copy and one id map rewrites every equal text in the
file) → `apply` (snapshot of the changed sections to `ProjectDataMaintenanceService.importUndo()` = key `corestra.import.undo`, writes back on failure)
/ `undo`, both off the EDT; `Workspace.inOneStep` = one EDT event that checks idle and changed-since-preview (`ChangedMeanwhile`, 3 tries), then
writes. UI: `ui.project.ImportPreviewPanel`; the panel's `Workspace` writes repositories; bootstrap's idle check refuses
while an Access plan or Manual send runs. Danger Zone "Recovered data" = `ProjectDataMaintenanceService.recovered()`
(Restore → `readStoredSection` → same preview). New enum values are
appended so existing documents keep loading; add round-trip tests for schema changes. Malformed
stored documents are quarantined — don't overwrite valid user data with defaults.

## References

- `AGENTS.md` — detailed workspace guide (more current than `docs/`).
- `USAGE.md`, `guides/*.md` — user documentation (guides are in Vietnamese). Published to the GitHub
  wiki (`nquangit/Corestra.wiki`, parallel EN + `VI-` pages) by hand: update both languages when features change.
- `BUG_REVIEW.md`, `PERFORMANCE_REVIEW.md` — past review reports.
- `docs/` is git-ignored (local only). In force: `UI_CONTRACT.md` (see the first section). The rest: `architecture.md`, `research/montoya-reference.md`,
  `plans/`, `superpowers/`, `burp-suite-montoya-javadoc/` — historical, may be stale.
