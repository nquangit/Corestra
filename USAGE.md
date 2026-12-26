# Corestra Usage Guide

Corestra is a Burp Suite extension for building reusable request flows and access-control test plans. It is designed for authorized security testing of applications where a single useful request often depends on login, setup, object creation, token extraction, request mutation, and post-check verification.

This guide explains how to install the extension, configure flows, build Access Testing artifacts, run tests safely, and export evidence.

For step-by-step instructions covering every Access Testing tab, Data Profiles, request selection and Matrix runs, start with [Access Testing: basic to advanced](guides/ACCESS_TESTING.md). Detailed companion guides cover [authentication and actors](guides/ACCESS_AUTH_SETUP.md), [Flow Targets and selecting the request to evaluate](guides/ACCESS_FLOW_TARGETS.md), and [setup, post-checks, teardown, masking, race and imports](guides/ACCESS_ADVANCED.md). Ready-to-copy cookie, bearer, CSRF, API-key, refresh, and anonymous-user configurations are in [Auth recipes](guides/AUTH_RECIPES.md).

## 1. Prerequisites

- Burp Suite with Montoya extension support.
- Java 21.
- Maven for building the extension from source.
- Authorization to test the target application.
- A Burp project file if you want Corestra data to persist with the assessment.

Corestra stores project-scoped data in Burp project persistence. Use a dedicated Burp project per assessment when possible.

## 2. Build and Install

Prebuilt: download `Corestra.jar` from the latest GitHub release (same file name in every release):
https://github.com/nquangit/Corestra/releases/latest/download/Corestra.jar

Update check is off by default. Enable it in **Project > General > Check for Corestra updates on startup**
(saved in Burp's user settings, so it applies to every project, never in project data). When enabled, each load
sends one HEAD request to the GitHub latest-release page (no API, no rate limit) and shows a banner above the Corestra tabs if a newer release exists.
The installed version is recorded in Corestra's **Log** view (icon rail, Ctrl+Alt+N) when the extension loads.

Or build the extension:

```bash
mvn -q package
```

The Burp-loadable shaded JAR is created at:

```text
target/corestra-0.1.0-SNAPSHOT-all.jar
```

Install in Burp Suite:

1. Open Burp Suite.
2. Go to **Extensions > Installed > Add**.
3. Set **Extension type** to **Java**.
4. Select `target/corestra-0.1.0-SNAPSHOT-all.jar`.
5. Confirm the extension loads without errors.
6. Open the **Corestra** tab in Burp's main tab bar.

If Burp cannot load the JAR, confirm Burp is using a compatible Java runtime and rebuild with Java 21.

## 3. Core Concepts

Corestra has three major work areas:

- **Flowise**: Build reusable multi-step HTTP flows.
- **Authentication**: Manage shared login behavior, actors, credentials, and cached auth state.
- **Access Testing**: Build, run, and document authorization test cases.

Important terms:

- **Flow**: A named sequence of HTTP steps.
- **Flow step**: One stored request plus extract/inject rules and execution metadata.
- **Scoped variable**: A placeholder such as `{{auth.accessToken}}`, `{{data.accountId}}`, or `{{scenario.confirmToken}}`.
- **Access template**: A reusable target request template for access testing.
- **Auth Provider**: A configuration that knows how to obtain, refresh, validate, and inject auth state.
- **Auth Profile**: A specific actor identity, such as Alice, Bob or Admin. Every Auth Provider also has a built-in Anonymous profile (sends with the auth removed): always on, not listed, offered wherever you pick an actor. Right-click a provider or profile > **Archive** to set it aside without deleting it: a provider takes its profiles and their sessions along, nothing logs in, live traffic skips it (a request naming it gets a 503), matrix rows of it are skipped, and pickers leave it out. **Restore** it from **Archived (n)** at the end of the same list; every switch is as it was.
- **Data Profile**: A business object or record owned by an actor, such as an account, card, wallet, order, or customer.
- **Matrix row**: One access test case combining a target template, target actor, data object, setup, expected result, and optional post-checks or teardown.
- **Scenario**: Runtime variables produced by setup flows and consumed by a target request.

### Workspace basics

- **Command palette** (Ctrl+Alt+K, customizable in Project > Hotkeys, or the search button at the top of the icon rail): type to go to any tab, flow, profile or settings page, or run an action (run a flow, run auth, validate Access). **Help: …** commands open the matching [wiki](https://github.com/nquangit/Corestra/wiki) page in your browser.
- **Getting started** (checklist icon on the rail, or the palette): three short recipes (capture a multi-step flow; live re-login for an actor; access-control matrix). Each step ticks itself once the project shows it done, and **Go** jumps to where it is done. It opens by itself the first time Corestra is shown on an empty project.
- **Drawers**: Auth Providers, Auth Profiles, Flowise ⚙ Flow settings and Access Testing setup editors open as a panel over the right side of the tab instead of a modal dialog. Changes are saved when you close the drawer (Ctrl+S saves now, Esc or Close closes); a record that cannot be saved asks **Discard and close** or **Keep editing**.
- **Icon rail** (36 px strip in Burp's panel colour, a shade darker, at Corestra's far right edge, on every tab): from the top: Search, **Live traffic** (**Sessions**, **Shadow**, **Global Retry** Ctrl+Alt+G, **Watch** Ctrl+Alt+W), **Diagnostics** (**Log** Ctrl+Alt+N), **Help** (**Getting started**), always in the same place, then the views of the current tab (Flowise: **Target**, **If/Then**, **Trigger** of the selected step; Manual Testing: **Compare**, **If/Then**). Names open over the content while the mouse rests on the rail; the last button, **View names**, switches to always shown or icons only. Click an icon to open its view, click it again to hide it (its state is kept). Every icon is orange on a grey tile; the view on screen has an orange tile with a white icon, a hidden one an orange outline. A neutral number pill at the top-right counts what the view holds for the selected step (e.g. enabled If/Then rules; `9+` above 9); a dot at the bottom-right means news (the Log tooltip counts new errors/warnings), a disc with "!" a state that lasts until you change it. The command palette has **Open Watch / Open Global Retry / Open Log**; the keys are customizable in Project > Hotkeys. A view opens as a drawer from the right edge: drag its left edge (the grip) to resize, **pin** it to dock it (the tab's content shrinks instead of being covered); width and pin are remembered per view. Esc or a click outside hides an unpinned view; Watch, Global Retry and Log stay open when you switch tabs.
- **Drawers**: hiding another drawer (e.g. Flowise ⚙ Flow settings) leaves a temporary icon on the rail, below the views; click it (or **Ctrl+Alt+B**, which brings a waiting drawer back first), or open the same thing again (e.g. click **⚙ Flow settings** again), to bring that drawer back: a feature never has two drawers. One drawer is open at a time; it appears at full width at once.
- **Left column** (Flowise and Manual Testing): the steps on top, the detail tabs below (Flowise: Rules; Manual Testing: Variables · Rules; Target, If/Then, Trigger and Compare are on the icon rail); request | response use the full height on the right. ⤢ maximizes the tabs (a `Step n/N · name ▾ ◀ ▶` selector replaces the step list), ▾ collapses them (Ctrl+Alt+D), double-click a tab to maximize; « hides the whole column; ⧉ pops the tabs out to their own window.
- **Empty tables** show what to do next with one-click buttons; right-click still opens the full menu. Dialogs keep the size you give them. See [Workspace](guides/WORKSPACE.md).

## 4. Recommended Assessment Workflow

Use this order for most access-control testing:

1. Capture important requests into Flowise.
2. Build login, refresh, validation, setup, target, post-check, and teardown flows.
3. Configure shared Auth Providers and Auth Profiles under **Authentication** (its third sub-tab is **Session Handler**). Auth Providers show as cards; Auth Profiles are grouped by provider (click a group heading to fold it) and switch between cards (default) and rows with the **▦ / ☰** button next to **+** / **⋯**: Corestra remembers the last layout and the folded groups. Right-click a profile → **Open session profile**; right-click a linked Session profile → **Open Auth Profile**.
4. Create Data Profiles for owned objects.
5. Convert requests or import OpenAPI/Postman definitions into Access Templates.
6. Generate or manually create Matrix rows.
7. Run Dry Run / Render Only to validate variables and config.
8. Run selected rows or a plan.
9. Review results, evidence, post-checks, and findings.
10. Export project data or Markdown finding drafts.

## 5. Flowise: Build Request Flows

Open **Corestra > Flowise**.

Create a flow:

1. Click **New Flow** or the add-flow control.
2. Give the flow a clear reusable name, for example `Auth - Login`, `Auth - Refresh`, `Create Transfer`, or `Read Account`.
3. Add steps from Burp traffic or manually.

Add a step from Burp:

1. Capture or select a request in Proxy history, Repeater, Logger, or another supported request view.
2. Right-click → **Corestra** → **Add to Active Flow**, **Add to Corestra Flow** > a flow or **New Flowise flow…**, or **Send to Manual Testing** > a manual flow or **New manual flow…** (a name prompt defaults to `METHOD /path`).
3. Review the stored request in Flowise.

**Layout.** A Flowise flow tab has one bar (**Run flow**, **Run step** (**Ctrl+Enter**), **Run from here**, then the run status; **Ctrl+Alt+X** stops a run; **⋯** holds **Render**, **Strict**, **Context** and **Send via**; a setting that is not at its default shows as a chip beside the Run buttons, e.g. `as Bob`, `step 4 via Proxy`, and a click changes it), a left column and the request | response editors at full height. The left column lists the steps as a timeline: a numbered disc per step, joined in run order and coloured by the last run (green 2xx, amber 3xx or running, red 4xx/5xx or failed, plain before any run), then name · host (on the first step and where it changes) · status code and time of the last run (live while a run is going: the list follows the running step until you scroll away from it, and the status counts `step 14 of 200`) over method · endpoint · badges `E`/`I` (extract/inject rules), `If` (If/Then rules, click to open the If/Then view), `⚡` (auto trigger) and `N not applied` (inject rules or extractors that did not apply in the last run; hover lists them). Lines left of the list link the **selected** step to the steps it gets values from and gives values to; those rows say `gives token` or `uses token`. A solid line is a rule, a dashed one a value that matches but has no rule yet (use **Suggest**), an amber ring a variable nothing in the flow sets; hover a line for its details, click it to go to the step. An inject rule shows `from step N`, with **Go to step N** in its menu. Right-click a flow tab → **Copy as Mermaid diagram** copies the flow as a sequence diagram for a report (names of values, never the values; paths as captured, without the query). **⋯** on the row under the pointer or the selected one opens the row menu (also Shift+F10 or right-click). A deleted step or rule comes back with **Undo** (Ctrl+Z) until the next change. From 15 steps a filter field appears above the list. Hover a step for its rule counts and note; right-click → **Clear note** removes it (notes are no longer edited in Flowise). After a run the status names the outcome; when a step failed, click the status to select it. **Run step** and **Run from here** reuse the values the last run of the flow ended with. **Render** shows the request the step builds (target rule, inject rules, SigV4) without sending it; a Session Handler session is added only when Run step sends, so Render does not show it (the Flow Log shows the request as sent). **Strict** refuses to start while a referenced variable has no value and stops at the first inject rule that cannot be applied, instead of sending the request without it. **Stop** takes the place of Run flow while a run is going and sends no further step; Run comes back when the request in flight has ended. Run flow is disabled while the flow has no enabled step; an empty flow shows how to capture requests (right-click › Extensions › Corestra › Add to Corestra Flow, Ctrl+Alt+F; steps keep the order the requests were sent). Below the steps is the **Rules** tab (there is no Execution or Notes tab); **Target**, **If/Then** and **Trigger** of the selected step are views on the icon rail, each with a number badge (Target 1 when a target rule applies to the step, If/Then = enabled rules, Trigger 1 when the auto trigger is on).

**Highlight view.** **Editor | ◉ Highlight** next to the view combos (**Ctrl+Alt+I**, remembered per flow) swaps both Burp editors for a read-only view of the same message that shows where extract rules read (filled, in the variable's colour) and where inject rules write (dashed outline); one colour = one variable across the flow. Rules that add a header, field or parameter show the added text in italics where it would go, a variable without a value is red, and a rule that finds nothing is listed in a banner. JSON is pretty-printed, long lines wrap, the gutter marks highlighted lines (tooltip = details) and the legend lists every variable (click a chip to focus it). Selecting a rule row outlines its spans and hovering a row tints them; clicking a span selects its rule. **Ctrl+F** searches. It follows Template / Last sent / Saved / Last run; bodies over 512 KB are not highlighted. Use **Editor** for Burp's Pretty/Hex views and editing.

**Pop-out window.** ⧉ on the detail tab strip (Flowise and Manual Testing) moves the detail tabs to their own window, together with the step's views from the icon rail (Flowise: Rules · If/Then · Trigger · Target; Manual Testing: Variables · Rules · If/Then; their rail icons jump to the window's tab) (one per workspace, titled `Corestra · flow › Step n: name`), so request | response can use the whole Burp window or a second screen. The window follows the selected step; the column then shows the steps over a **Bring back · Focus** bar. Closing the window (X, Esc) or **Bring back** docks the tabs again with their tab, divider and maximized state; the window position is remembered (moved to the Burp screen if that screen is gone).

The editor shows the stored request **Template** and **Saved** response by default. Use **Last sent** or **Last run** above the editors to inspect the newest retained request/response for the selected step from Flow Log; these views are read-only and do not render, send, or save anything. The selection stays in place while you switch steps or flows, and the preview updates when a new Flow Log entry arrives.

Hotkeys (Burp-wide, configurable in **Project > Hotkeys**, like every other Corestra command key; blank disables): **Ctrl+Alt+F** (Flowise) and **Ctrl+Alt+J** (Manual Testing) open a small chooser at the cursor listing the flows (active one first) plus **New … flow…**; arrow keys + Enter pick. All Corestra choosers: type to filter (every word must match), ↑↓ / PgUp / PgDn move, Enter picks, rows marked `›` open a sub-list (Enter or →; ← or Backspace on an empty filter goes back, or click the `‹` path), typing at the top also searches inside sub-lists; at most 10 rows show at once and the list scrolls. **Ctrl+Alt+O** (Copy credential / TOTP, works in any Burp window) and **Ctrl+Alt+V** (insert session variable, request editors) are described under Session Handler. If Burp refuses a shortcut (clash), the reason is in **Extensions > Corestra > Errors**. On some Windows keyboard layouts Ctrl+Alt acts as AltGr; pick other keys there.

Select several requests (Proxy history, Logger) to add them in one go: each becomes a step, in the order the requests were sent whatever the table is sorted by, then Corestra correlates the new steps against all earlier steps and applies the safe extract/inject pairs automatically. A summary dialog reports how many rules were applied and how many were skipped (conflicts with existing rules, low-confidence matches). Burp does not tell every table's send times, so Corestra then looks the requests up in Proxy history; when one is not there (Repeater or Scanner traffic) or an identical request and response that you did not select was sent in between, the steps stay as listed and the summary says why: check their order first. Review them in each step's **Rules** tab. In Manual Testing, applied inject rules are written into the request as visible `{{variable}}` placeholders (like Copy to Manual Testing), so overwriting a placeholder with a literal still works; regex/path rules that cannot be inlined stay in Rules.

For steps you added one at a time, right-click the flow tab (Flowise or Manual Testing) → **Analyze & apply rules…**. If existing rules would be overwritten or duplicated, Corestra lists each conflict and asks: **Apply new only (skip conflicts)**, **Apply all (overwrite)** or **Cancel**. Correlation covers values from earlier responses and values sent in an earlier *request* (headers incl. `Bearer`, cookies, query, form, JSON, path segments) that reappear later; request-side sources become `REQUEST` extractors, so editing request 1 propagates. It also reads the pages a classic or SSO login goes through: hidden and other named `<input>` fields and `<meta name content>` tags (CSRF tokens, `__VIEWSTATE`, `SAMLResponse`, up to 256 K characters), parameters in a form's `action` URL (Keycloak `session_code`, `execution`, `tab_id`), query and fragment parameters of a redirect's `Location` header (OAuth `code`/`state`, `SAMLRequest`, `RelayState`), and URL-encoded cookies whose decoded value a later header sends (Laravel `XSRF-TOKEN` → `X-XSRF-TOKEN`). Only values a later request really sends are proposed, as ordinary **REGEX** (or cookie) extract rules you can edit; when two forms use the same field name with different values, the rule is tied to its form by the first of `action` path, `id` and `name` that the other form does not share, and if there is none nothing is proposed. A page captured with only one such form gives a rule that is not tied to it, so check the rule if other forms can appear later. Words and plain URLs without a digit (`Login`, a client name), numbers read from a page (`id=100236` may be another row next time) and, under another field name, anything that does not look like a token (dates, versions) are **LOW**: listed but not ticked, never applied automatically. Not covered: ASP.NET UpdatePanel answers (`|hiddenField|__VIEWSTATE|…`), fields sent in a multipart form, values in links, in scripts, in `<select>`/`<textarea>`, after an attribute that contains `<` or `>`, or containing spaces or line breaks; only the first 2 MB of a page are read. Response sources win over request sources; noise (Host, User-Agent, Content-Length, short values, values present in every request) is ignored.

Rename a flow tab or a step inline: double-click the name (or right-click → **Rename…**), type, then Enter or click elsewhere to save; Esc cancels. Record tables offer **Duplicate** in their right-click menu (the copy lands below the source with a unique `(copy)` name); A duplicated Auth Profile drops cached provider tokens and starts disabled; a duplicated Flowise/Manual step stays enabled unless it carries an enabled Auto Trigger. Auth and Data Profiles also offer **Duplicate as blank template**, which keeps every key and setting but clears all values (a Data Profile template also clears its owner) and is saved disabled until you fill it in. Request-sent words without digits (route segments, client names) are only suggested at low confidence and never auto-applied.

**Flow groups:** group related Flowise flows like Burp Repeater tab groups. Right-click a flow tab → **Add to group ▸ New group…** (name it) or pick an existing group; **Remove from group** takes it out. A group shows as a coloured label before its tabs, and its flows take the group's colour. Click the label to collapse or expand the group (a collapsed group still shows the flow you are working on); right-click it for **Add flow…** (a searchable list of the other flows; the pick moves to the end of the group), **Duplicate group** (copies every flow, keeping its name, into a new group named "… (copy)" placed right after it), **Rename…**, **Expand/Collapse**, **Change Color** and **Ungroup** (keeps the flows). Drag a flow tab to reorder it: dropped on a tab it lands before/after that tab and joins that tab's group (or leaves its group on an ungrouped tab); dropped on a group label it becomes the group's first flow; dropped on **+** it goes to the end, ungrouped. Drag a group label to move the whole group before/after another tab or group. A flow belongs to one group at most; **Duplicate** keeps the copy in the same group, and a group disappears when its last flow is removed. Flow pickers and lists elsewhere (Auth Provider login/refresh/validate flows, Session Handler, Matrix setup/teardown, trigger-flow actions, Scheduler, Send to flow) show a grouped flow as **group → flow**, e.g. `dev auth → Login`; a `#n` suffix is added only when that whole label repeats. Groups are saved in the Burp project (and in Project export), not in single-flow export.

**Flow settings:** the pinned **⚙ Flow settings** row above step 1 (Flowise and Manual Testing; the badge counts enabled shared rules plus default variables) opens the flow's settings in a drawer. **Header & rules**: shared inject rules run on every step *before* the step's own rules (a step rule with the same target and selector replaces the shared one for that step, e.g. a step's own `Authorization`); shared extract rules run on every step's response *after* the step's own extractors (a step extractor writing the same variable wins). Right-click for Add / Edit / Paste rules (the same rule clipboard as the step tables), **Exclude steps…** (opens **Steps using '…'** under the table: each untick saves at once, **Done** closes; shown in *Skips steps*), Duplicate and Remove; the *On* checkbox enables a rule. A step's **Rules** tab lists the shared rules that apply to it under **⚙ From flow settings** (italic, `flow` pill; struck through and marked `overridden` when a step rule replaces it). **Default variables**: key/value pairs that are the initial values of every run; a Run Context or Manual Testing lane value (non-blank) wins over a default, and a value extracted during the run wins over both. Flow settings apply on every path that runs the flow: Run / Run step, Manual Testing (a request whose **Apply inject rules** is unchecked also skips shared inject rules), Auto Trigger (prerequisites, the live request, downstream), Auth Provider login/keep-alive flows, triggered child flows, Access Flow Targets, scenario setup and teardown. Project exports include shared inject values and default variable values as they are. See [Flow settings](guides/FLOW_SETTINGS.md).

**Target rules** change where a step connects, its `Host` header and its TLS SNI without recapturing it (e.g. a flow captured on dev, run on prod; a step that must send to a host or presigned URL an earlier step returned; connecting to an origin IP behind a CDN). Flow level: **⚙ Flow settings → Target**, an ordered table where the first enabled rule whose **Match** fits the step's captured host applies (`*`, a case-insensitive glob such as `*.dev.example.com`, `host:port`, or `re:REGEX` with `$1`..`$9` available below); the selected rule is edited in the form below the table, and **Exclude steps…** skips steps. Step level: the **Target** view on the icon rail; tick **Override the target for this step** (the rule starts from the matching flow rule or the captured origin) and edit it right there; unticking asks **Use the flow target instead?** and removes it. A step's own enabled rule wins over the flow's. Both forms save as you go (text fields on leaving the field or Enter, the rest at once) when the rule is valid; the state line shows *Saved* or the error. Fields: **Connect to** (blank = keep the captured origin; an origin or a full URL), **Take path + query from the URL**, **Host header** (follow connect host / keep original / custom), **SNI** (Burp default / same as Host header / custom; https only). Every field renders at send time with `{{var}}`, pipes (`{{uploadUrl | urlOrigin}}`) and `$1`, so a value extracted by step 3 can steer step 4. A render failure (missing variable, bad URL, control characters) stops the step before sending; it never falls back to the captured origin. Target rules run before inject rules (a hand-written `Host` inject rule still wins), and Session Handler / Global Retry see the new host. A custom SNI needs the Montoya send mode (Proxy pipeline refuses it); Global Retry resends and Send to Repeater do not keep it. Manual Testing ignores target rules (use its **Target…** button). The Flow Log summary and an INFO line in the Log view show where each step went. See [Target rules](guides/TARGET_RULES.md).

Choose how an individual request is sent:

1. Select its step in the flow.
2. Use **Send via** at the right of the **Editor / Flow Log** strip (or right-click the step → **Send via**):
   - **Use Project settings** (default): follows the current Project sending mode.
   - **Standard**: sends through Montoya, overriding a Project Proxy Pipeline default.
   - **Proxy Pipeline**: sends through the proxy listener configured in Project, overriding a Standard default.
3. The choice is saved immediately for that request and survives reload and project export/import.

Project proxy host/port remain editable even when the default is Standard, so per-request Proxy Pipeline overrides can use a custom listener without changing the global sending mode.

There is no flow-wide sending setting. To set the route for an entire flow, configure every request separately. A flow can mix Standard, Proxy Pipeline, and inherited requests. Overrides apply to extension-generated flow sends, including login/keep-alive, setup, Access Flow Targets, teardown, retries, and auto-trigger prerequisite/downstream steps. Each nested flow uses its own request settings. Sending to Repeater opens a Burp tab; subsequent Repeater sends and the original live request matched by Auto Trigger remain under Burp's control. Saved Access Flow Targets retain their snapshot's request settings; create a new snapshot to pick up later source-flow edits.

Flow-generated requests recalculate `Content-Length` from the final encoded body after inject rules or Manual Testing template rendering, including Auto Trigger prerequisites and downstream steps. Flow Log records the prepared request with that updated header; the captured template remains unchanged. An explicitly framed body that becomes empty uses `Content-Length: 0` in both sending modes.

Add extract rules:

- Use extract rules when a response or request contains a value needed later.
- **BODY_TEXT** reads the entire body as text. **BODY_RAW** extracts the exact body bytes, without encoding or charset conversion. Then configure transforms explicitly: `base64Encode` followed by `prefix:data:image/png;base64,` produces an image data URL; `hexEncode` or `decodeText:UTF-8` provide other conversions. Leave Selector empty and set a variable such as `imageUrl`. Raw input stays binary until a conversion produces text; the variable store accepts the final text, and an unconverted raw result is rejected. **Test extraction** previews the saved response without sending traffic. See [Raw body → transforms → next request](guides/BINARY_BODY.md) for the complete setup.
- To generate a regex, select the exact value in the native **response** or **request** editor before opening the extract-rule dialog, choose **Regex**, then click **Suggest from editor selection**. The response selection wins when both editors have one. Corestra sets the source side from the editor and the regex input from the selection: start line or headers → `HEADERS`, body → `BODY`, a selection spanning headers and body → `FULL_MESSAGE`. It creates capture group `1` and verifies the match count against the same text the rule searches at runtime.
- For **Regex**, choose whether to search the body, the start line and headers, or the full HTTP message. This works on both sides: a **Request** rule with `FULL_MESSAGE` can read the request line (method, path, query), any header and the body; a **Response** rule with `FULL_MESSAGE` can read the status line, headers and body. `HEADERS` includes the start line. Every runtime path renders the response status line the same way (`HTTP/1.1 200 OK`; HTTP/2 without a reason phrase is `HTTP/2 200`). Capture group `0` returns the full match; positive numbers return a capturing group. **Test regex** runs the rule against the step's stored request or response and shows the matched value or the exact failure.
- Optional transforms run in order after extraction. Put one operation per line, for example `trim`, `substring:0:16`, `stripPrefix:Bearer`, or `base64Decode`.
- Common examples:
  - Extract `accessToken` from login JSON into `accessToken`. Auth Provider stores that unscoped key in Auth State and exposes it as `{{auth.accessToken}}` when consumed.
  - Extract `confirmToken` from a setup response into `scenario.confirmToken`.
  - Extract `transferId` into `scenario.transferId`.

Add inject rules:

- Use inject rules when a later request needs a value from an earlier step.
- For a variable-based Flowise inject rule, the editable selector groups known keys from earlier enabled extractors, Auth Profile credentials/auth state, and Data Profiles. Profile-backed choices store only a reusable key such as `credentials.username`, `auth.accessToken`, or `data.accountId`; they never bind the flow to Alice, Bob, or a particular Data Profile.
- The preview shows stored values raw (credentials, tokens, headers and cookies included); long values wrap. Profile names identify where a known key was found, but the preview profile is not persisted in the flow.
- Enter any custom variable key when it does not exist in the catalog. Context guidance below the selector explains where that key must be supplied.
- Choose **INTERACTIVE** to ask for SMS/OTP or another external value before this request is sent. Configure Input prompt and Timeout (the value is typed in clear); ordinary Target/Selector/Transforms still apply. Cancel or timeout stops execution and never sends the captured value. See [Interactive input setup](guides/INTERACTIVE_INPUT.md).
- Choose **TEMPLATE** as the Value source to combine text and variables. For a refresh request, set Target to `REQUEST_HEADER`, Selector to `Authorization`, and Value template to `Bearer {{auth.refreshToken}}`. Select a key in the variable picker and click **Insert selected variable** to insert its placeholder at the cursor. You can also type templates yourself, including several placeholders.
- **VARIABLE** reads one exact key such as `auth.refreshToken` (without braces). **STATIC** keeps the entered text literal, including any braces. **TEMPLATE** resolves `{{key}}` once against the current execution context; malformed placeholders are rejected when saving. Ordinary Flowise runs skip a missing-variable rule with a diagnostic. Auth Provider flows require all enabled injection inputs: missing or blank values block the request instead of sending captured authentication from the original template.
- For a new `credentials.*` or `data.*` key, click **Save value to profile…**. Choose an existing profile or explicitly create one, enter the value, and confirm. Existing profile state and unrelated values are preserved; saving an existing key replaces that key only. Closing the Inject Rule with **OK** never creates or changes a profile by itself.
- Click **Suggest** above the injection-rule table to scan the current request for header, cookie, query, form, and JSON field names matching earlier extractor variables. Review the suggestions and select only the rules to add.
- A field or cookie issued again by a later response wins over an earlier extractor that only shares its name, and a field that already has an enabled inject rule gets no second one by name. So an ASP.NET postback gets the `__VIEWSTATE` of the last full page before it (`{{__VIEWSTATE}}`, then `{{__VIEWSTATE2}}`). The state in an UpdatePanel answer is not read: such a match by name is listed unticked and names the step that returned the newer value; add that extractor by hand.
- Suggest also lists `[STORED]` rules from Auth Profile credentials, auth state and Data profiles: a field whose name equals the key's last segment (`credentials.Username` ↔ JSON `username`, case-insensitive) or whose literal value equals the stored value. Values shorter than 3 characters and `true`/`false`/`null` are not value-matched; an earlier extractor with the same name wins.
- JSON selectors autocomplete: in an Extract (type `JSON_PATH`) or Inject (target `REQUEST_JSON_PATH`) rule, type in **Selector** or press **Ctrl+Space** to list real paths from the sample body (displayed or last captured response; stored request) with a value preview. Up/Down, Enter or click picks, Esc closes. Plain text gives a dot path (extract paths through arrays become `$.a[0].b`), `$` gives JSONPath, `pointer:` gives JSON Pointer. Keys containing `.`, `[`, `]`, quotes or spaces are not listed.
- Session Handler value-template cells are editable dropdowns. A linked Auth Profile offers `{{auth.key}}`, `{{auth.header.Name}}`, and `{{auth.cookie.Name}}` from the selected provider's flow contract and current actor state. A standalone profile offers `{{session.key}}`. Enabled local extractors are included with the matching namespace.
- Optional transforms run after resolving the variable, static value, or complete template and before writing it into the request. Click **Syntax & test…** in either rule editor for the full syntax and a sample-value tester. **Add Bearer prefix** inserts `prefix:Bearer ` with the required trailing space; this also works with a VARIABLE source. Add that prefix only once.
- **REQUEST_REGEX_REPLACEMENT** replaces regex matches in the body only. **REQUEST_FULL_REGEX_REPLACEMENT** replaces matches across the whole request rendered as `request-line CRLF headers CRLF CRLF body`, so it can rewrite a path segment (`/users/\d+` → `/users/{{data.userId}}` via TEMPLATE), the method/version, any header or the body in one rule. The result must keep the blank-line separator; otherwise the rule is skipped (or fails when required). STATIC and TEMPLATE values use Java replacement syntax (`$1`); **VARIABLE** and **INTERACTIVE** values are inserted literally, so captured values containing `$` or `\` are safe. Like body regex, it is not accepted as a session-binding injection.
- **REQUEST_REMOVE_HEADER** removes every request header with the Selector name (case-insensitive); it takes no value (value fields are hidden). Typical use as a shared Flow settings rule: drop `If-None-Match` or `Accept-Encoding`. Not allowed for session binding.
- **REQUEST_AWS_SIGV4** signs the request with AWS Signature Version 4. Choosing it hides Selector, Value source, Write and Transforms and shows AWS SigV4 fields: Access key, Secret key, optional Session token (use `{{credentials.*}}` placeholders), Region, Service, Signed headers (`all` or a `;` list), Payload (`signed` or `unsigned` = `UNSIGNED-PAYLOAD` for S3) and **Send X-Amz-Content-Sha256** (default on for `s3`). Signing always runs after every other inject rule of the same request, whatever the rule order, so headers, query and body written by earlier rules are signed. It sets `X-Amz-Date`, `X-Amz-Security-Token`, optionally `X-Amz-Content-Sha256`, and `Authorization`, replacing existing ones. `all` skips `Authorization`, `User-Agent`, `Expect`, `Content-Length`, `Connection` and `X-Amzn-Trace-Id`. Non-S3 paths are normalised and encoded again; S3 paths are encoded once. Session Handler accepts the same target on standalone profiles (double-click Value Template to open the form), including session binding; values come from `{{session.*}}` (a `{{credentials.*}}` rule is skipped there). For per-user signing add an **AWS_SIGV4** row to the Auth Provider's **Injection** table (right-click → **Add AWS SigV4 signing…**, **Edit AWS SigV4 signing…** to change it; Target and Mode are unused): its block renders each Auth Profile's `{{credentials.*}}` and `{{auth.*}}`, so every user signs with their own keys on linked Session Handler traffic (including session binding, which signs as the bound user) and Access Testing runs. There it is the last change to the request, after actor auth; a row with an unresolved placeholder is skipped (Session Handler treats the session as unavailable, Access Testing warns and sends unsigned). Hashes use Burp's own string encoding, so they match the bytes Burp sends; a signed `Content-Length` is set to the real body length. Changes made after injection (Access Testing actor auth, a project session added to a flow request, an Auto Trigger rule's inherited session binding) are not signed: harmless when they only add headers, but rewriting a signed header (for example `Authorization` or `Cookie` when signed), the query or the body breaks the signature. Errors and diagnostics never show the secret key or token; project exports include literal credentials as they are. See [AWS SigV4 signing](guides/AWS_SIGV4.md).
- Query injection encodes only the newly written value (and the name when adding a new parameter). Unrelated query text stays unchanged, including raw `/`, percent-escape spelling, duplicate names, flags, and empty segments. `OVERWRITE` updates every matching occurrence in place; `APPEND` adds another occurrence; `SKIP_IF_PRESENT` leaves the request unchanged when the decoded name already exists. The same behavior applies to Auth Provider query injection in Access Testing and Session Handler.
- Common examples:
  - Use TEMPLATE `Bearer {{auth.accessToken}}` for the `Authorization` header.
  - Inject `{{scenario.confirmToken}}` into a JSON body.
  - Inject `{{data.accountId}}` into a request path or body.

To run a parameterized flow manually, open **⋯ › Context** (Auth Profile, Data Profile, **Custom variables…**, **Clear context**; a chip beside the Run buttons shows the current choice):

1. Select an enabled Auth Profile when the flow reads `credentials.*` or cached `auth.*` values.
2. Select an enabled Data Profile when the flow reads `data.*` values. If that Data Profile has an owner, Corestra rejects a different selected Auth Profile.
3. Add optional custom variables as one `key=value` pair per line. A value may contain additional `=` characters. Custom values override values supplied by the selected profiles.
4. Run the flow or selected step. Corestra checks required profile-scoped variables before sending a request. A whole-flow run recognizes values produced by earlier enabled extractors; a single-step run requires those values in Run Context because earlier steps are not executed.

Run Context is local UI state and does not change the flow definition or Access Matrix. Access Testing rows continue to obtain their actor and data bindings from the row configuration.

Supported value transforms are `trim`, `lowercase`, `uppercase`, `urlDecode`, `urlEncode`, `base64Decode`, `base64Encode`, `substring:START[:END]`, `prefix:TEXT`, `suffix:TEXT`, `stripPrefix:TEXT`, `stripSuffix:TEXT`, `replaceRegex:PATTERN=>REPLACEMENT`, `urlOrigin` / `urlHost` / `urlPort` / `urlPath` (parts of an absolute http(s) URL; default ports dropped from the origin, the path keeps `?query`), `hexEncode`, `decodeText[:CHARSET]`, the checksums `md5`, `sha1`, `sha256`, `sha512` and `crc32` (lowercase hex of the bytes or UTF-8 text), `hmac:ALG:KEY` / `hmacBase64:ALG:KEY` (ALG `md5`, `sha1`, `sha256`, `sha384`, `sha512`; hex or Base64 signature; in inject rules KEY may be a placeholder such as `{{credentials.api_secret}}`), `pkceS256` (PKCE code_verifier → code_challenge), `base64UrlEncode` / `base64UrlDecode`, `jwtHeader` / `jwtPayload` (decoded JSON, signature not checked) and `jwtClaim:PATH` (e.g. `jwtClaim:sub`, `jwtClaim:realm_access.roles[0]`), `htmlDecode` / `htmlEncode` (named, decimal and hex entities; unknown entities unchanged), `jsonEscape` / `jsonUnescape` (body of a JSON string without the quotes; `\uXXXX` and surrogate pairs), `unicodeUnescape` (`\uXXXX` and `\xHH` in any text), `gunzip` and `inflate[:raw]` (zlib, or raw deflate with `:raw`; raw bytes in and out, 16 MiB output limit, e.g. `base64Decode` → `gunzip` → `decodeText`, or `BODY_RAW` → `gunzip` → `decodeText`), `qrDecode` / `qrDecode:all` (reads a QR code from image bytes, a `data:image/...;base64,` URI or plain Base64 image data and returns its text exactly as encoded, whatever it is; `:all` returns every QR code, one per line; no QR → "no QR code found"; raw bytes that are Base64 text are accepted too; images are capped at 10 MB and 4096×2048 pixels, enough for a 4K screenshot), `group:NAME`, and `totp[:DIGITS[:PERIOD[:ALGORITHM]]]` (inject only; extract rules reject it because a stored code expires).

**Transform groups:** a chain you use in many rules can be saved once per Burp project. In a rule's transform editor choose **Groups ▾ > Save these lines as group…**: the lines become a named group and the rule now holds the single line `group:NAME`. Elsewhere use **Groups ▾ > Insert group**, or type `group:NAME` (also inside Session Handler transform cells and Manual Testing `{{key|group:NAME}}`). Editing a group changes every rule that uses it. Manage groups from **Groups ▾ > Manage groups…** or **Project > Transform groups…** (right-click: new, edit with tester, duplicate, copy reference, delete). Groups may use other groups (up to 5 levels, no cycles); a missing group fails the rule with an error naming it. Groups are saved in the project and in Project export, not in single-flow export. Rules refer to a group by name, so renaming or deleting it breaks those references.

**Dynamic values:** `{{runtime.*}}` placeholders are generated when the request is sent: `uuid`, `timestamp` (ms), `epoch` (s), `isoTime`, `nonce`, `randomAlnum` / `randomAlnum.N`, `randomHex.N`, `randomDigits.N`, `randomInt.MIN.MAX` (N up to 256). They work in Flowise inject templates, Manual Testing requests, Access Testing templates, and Repeater requests sent through a session. The same placeholder repeated in one request gets one value (a UUID in a header and in the body match); add a label for a different value, e.g. `{{runtime.uuid.a}}` and `{{runtime.uuid.b}}`. Example unique e-mail: `user+{{runtime.randomAlnum.6}}@example.test`.

**Pipe transforms in placeholders:** append transforms to any placeholder with `|`; they run in order after the value is looked up: `{{runtime.randomHex.16|uppercase}}`, `{{credentials.password|urlEncode}}`, `{{session.token|prefix:Bearer }}`, `{{runtime.uuid|sha256|substring:0:12}}`, `{{credentials.user|group:SignedUser}}`. Every transform of the transform editor works, including `group:NAME`. Spaces around a transform name are ignored; an argument keeps its spaces; write `\|` for a literal pipe in an argument. A repeated placeholder still shares one base value (`{{runtime.uuid}}` and `{{runtime.uuid|uppercase}}` are the same UUID). Works in Repeater requests sent through a session, Manual Testing, Flowise inject templates and Access Testing templates. A failing or unknown transform is treated like a missing variable (Repeater leaves the placeholder and logs it as unresolved; Flowise and Manual Testing stop; Access reports `TRANSFORM_FAILED`); errors never contain the value.

**JSON types (`number`, `bool`, `json`):** a placeholder that fills a whole JSON string and ends with one of these transforms is sent without its quotes, so the template stays valid JSON (Burp's Pretty view keeps working) while the request carries a typed value: `{"userId":"{{data.id|number}}","admin":"{{data.admin|bool}}","filter":"{{data.f|json}}"}` sends `{"userId":1024,"admin":true,"filter":{"a":[1]}}`. The value is validated first (a JSON number; `true`/`false`; valid JSON); an invalid value is an error, never sent. Elsewhere (query, header, inside a longer string) they only validate. A JSON path inject rule whose transform chain ends with `number`/`bool`/`json` writes that type even over a string or into a new field (without a cast it keeps the type of the value it replaces). Copying a flow to Manual Testing picks the cast from the original field (`"{{id|number}}"` for numbers, `|bool`, `|json` for objects/arrays, `|jsonEscape` for strings). Flowise Suggest shows each proposal as current value → `{{variable}}` = new value and adds the cast when the field is typed.

**PKCE:** `{{pkce.verifier}}` and `{{pkce.challenge}}` (S256) are generated once per **flow run**, so the authorize step (`code_challenge={{pkce.challenge}}&code_challenge_method=S256`) and the token step (`code_verifier={{pkce.verifier}}`) of the same run match, and every new run (login, retry, triggered flow) gets a fresh 43-character verifier. They work in Flowise flows, Auth Provider and Session Handler auth flows, Auto Trigger and Manual Testing runs, not in Repeater requests.

**TOTP / 2FA codes:** store a Base32 secret or `otpauth://` URI in an Auth Profile's **TOTP** tab (live code preview only while the tab is open), then inject `{{totp:credentials.otp}}` or apply the `totp` transform. Typical 2FA use: the Auth Provider login flow injects `{{totp:credentials.otp}}`. `{{totp:key}}` also works in Manual Testing, Access Testing templates (secret from a Data Profile: `{{totp:data.x}}`) and Session Handler injection rules (`{{totp:session.x}}`, from session state); Auth Profile credentials are not visible in those last two. Repeater request templates sent through a linked session can use `{{totp:credentials.otp}}` directly, and **Ctrl+Alt+O** copies a current code from anywhere in Burp. To enroll from a QR code, right-click the TOTP table → **Import QR image…** (PNG/JPEG/GIF/BMP) or select the table and press **Ctrl+V** with a screenshot on the clipboard: the decoded text goes into the selected row (or a new row named after the issuer). Text that is neither an `otpauth://totp` URI nor a Base32 secret (a payment QR, a link) is shown in a selectable box for copying and is never stored; the row keeps its secret. Below the table, the selected row is inspected: issuer, account, digits, period and algorithm ("Base32 secret" for a bare secret, the error for an invalid one); the secret itself is never shown. In flows, an MFA enrollment response that returns the QR as an image or Base64 field can be extracted with the `qrDecode` transform and stored, e.g. as `credentials.otp`. Project exports include them as they are. Servers accept each code once (RFC 6238 §5.2), so when a code for a secret was already sent in the current 30 s window (an earlier send, a session re-login, or a Ctrl+Alt+O copy), Corestra waits for the next code before sending and logs the wait in **Extensions > Corestra > Output**; Access Testing race runs and previews never wait. Turn this off in **Project > General** ("TOTP: wait for a fresh code…") to resend the same code on purpose, e.g. to test OTP replay. Per target system, an Auth Profile's **TOTP** tab has **Code reuse**: *Project default*, *Wait for a fresh code* (even when the project switch is off) or *Allow reuse* (never waits, for servers that accept a code again within its window); it applies to that profile's secrets everywhere. While a Manual Testing run waits, the status bar shows how long and a **Send now** button sends with the current code instead. Render-only runs (Manual Testing **Render**) never wait and do not use up a window. Codes use the system clock (Unix time, so time zones do not matter). If a target rejects valid codes because its clock is off, set **Project > General > TOTP clock offset** to the number of seconds the target is ahead (negative if behind); it applies to every code, including previews and Ctrl+Alt+O. See [TOTP setup](guides/TOTP.md).

See [Injection templates and transform syntax](guides/TRANSFORMS.md) for step-by-step Bearer setup, examples for every operation, whitespace handling, and error behavior.

Keep flows small and purpose-specific. It is usually better to have separate login, refresh, setup, target, post-check, and teardown flows than one large flow that does everything.

Use the compact **Editor / Flow Log** toggle above the right workspace to browse actual sent requests and received responses at full height. The log has a resizable exchange table, readable request/step labels, side-by-side or stacked viewers, and an **All flows (incl. child flows)** option. It keeps the newest step exchanges in memory, bounded by 1,000 entries and a 32 MiB raw HTTP text budget (estimated at two bytes per character). Older entries are evicted when either limit is reached. A single exchange larger than the payload budget retains its timing/status metadata with a visible “payload omitted” marker; its raw messages are omitted from the log copy only. Actual execution, binary extraction, and persisted capture data are unchanged. The log is searchable, updates its viewers when visible, and is cleared when the extension unloads or when cleared manually.

**Organizer evidence.** Every request a Flowise run you start (toolbar Run flow / Run step / Run from here) or any Manual Testing run sends is also copied, with its response, to **Burp Organizer**, so the evidence survives a Burp restart and Burp Search finds it. Auth Provider login flows, Access setup/teardown, Burp session-rule flows and Auto Trigger are never copied. The request is the one Corestra handed to Burp, before extensions loaded below Corestra rewrite it. Montoya cannot choose a collection, so items land in Organizer's **Inbox**; the first Notes line is a flow tag such as `[Corestra Flowise #7c2e91ab] Checkout · Pay as user B · run 3f9a1c2e`. The key is the first 8 hex digits of SHA-256(`corestra:` + area + `:` + flow id): a rename keeps it, a duplicate gets a new one, Flowise and Manual never share one. Search for `#7c2e91ab` to list every run of that flow. Switches: **Project > Organizer evidence** (on by default, saved in the project, not in Burp settings); **⚙ Flow settings → Organizer log** (Full / Omit response body / Off for steps without their own); right-click a step → **Organizer log** (Same as flow / Full / Omit response body / Off; non-Full steps show `Org: no body` / `Org: off`). Requests are still sent and still appear in Burp's Logger. The project file grows by about the raw message size (no compression), so use Omit response body or Off for steps that download large images or files. See [Organizer evidence](guides/ORGANIZER_EVIDENCE.md).

### Edit and test a flow manually

Open **Manual Testing** beside Flowise, or right-click a **Flowise flow tab → Copy to Manual Testing**. The independent **Manual flow** supports editable native request templates (`{{token}}`, `{{id|urlEncode}}`), preserved extractors, editable runtime variables, selected-step/range/full-flow runs, and project Session Handler scope/selection or a fixed session for the whole runtime. There is no Save button: edits are saved when you leave the request editor, switch request/flow, or press Run; **Ctrl+S** saves immediately. **Target…** (top right of the request side) edits the origin the request actually connects to, independent of `Host`; **Send via** is in the **⋯** menu as in Flowise. Each side has a view dropdown: left **Template / Rendered**, right **Response / Rendered** (remembered; Rendered is on one side at a time, picking it on one side resets the other; **Ctrl+Alt+L** cycles Template│Response, Template│Rendered, Rendered│Response). **Rendered** is the actor's latest prepared request: every `{{variable}}`, inject rule and session injection applied, labelled *Sent HH:mm:ss · status* or *Rendered, not sent*. **Render** (**Ctrl+Alt+R**) sends the earlier enabled requests, then prepares the selected one without sending it and, unless one side already shows Rendered, switches the left side to Rendered; variables and session binding carry over to the next real run, but send-time values (`{{totp:…}}`, `{{runtime.*}}`) are recomputed then. **Toolbar.** **▶ Run ▾** runs the selected request; while a run is active the same button is **■ Stop**, then **Stopping…** (disabled) until the request in flight returns. Clicks in the 0.7 s after a run ends are ignored, so a late Stop never starts a new run. Its ▾ menu holds **Run selected request** and **Render**. **⋯** at the right end holds **Render**, **Reset runtime…** (asks first), **Send via** and **Options…**. Settings that are not at their default show as chips on the bar (`Selected actor only`, `2 breakpoints`, `step 4 via Proxy`…); a click changes them, and those that do not fit are named in a `+N` chip. **⏩ Run all ▾** runs a range: pick **Run all / Run from / Run to** in its ▾ menu to set what the button runs (picking sends nothing; click the button to run); the choice stays on the button (remembered across Burp sessions); with two or more actors the same menu also sets how actors run. **Variables** rows carry a source badge (C credentials, A auth, D data, S session, V other) and are ordered by source; the Variable column fits the longest key until you drag it; **Filter variables** matches names and values; the pane on the right shows the selected value in full with its source and a decoded JWT payload or JSON; a yellow bar marks values the last run changed. Keys in the tab: **Ctrl+Enter** run selected, **Ctrl+Shift+Enter** run from selected, **Ctrl+Alt+Shift+Enter** run from the first request to the selected one (▶|), **Ctrl+Alt+Enter** run all, **Ctrl+Alt+X** stop, **F9** breakpoint, **Ctrl+Alt+←/→** previous/next actor. During a run you can still select requests to view them and switch the response Actor; reorder, enable, add/delete and flow switching stay locked. A template that cannot be parsed is reported in the status bar and not saved. Safe inject rules become inline templates; retained rules remain visible. Static rules with a send-time-only transform (`totp`) become `{{static.<rule>|chain}}` placeholders backed by a `static.<rule>` default variable, and static chains whose arguments contain placeholders (directly or inside a transform group) stay in Rules so they run at send time. After the copy a dialog lists the static rules written into the request, the `static.*` defaults created and the rules retained in Rules. Uncheck **Apply inject rules for this request** to pause them, then check it to restore execution of individually enabled rules. The per-request gate is saved with the manual flow; it does not change rule Enabled flags or stop inline templates, extraction or session injection. Copying does not send traffic or enable triggers. Manual flow configuration is saved/exported separately; runtime variables and HTTP history stay in memory. **Manual flows are tabs**, like Flowise: click a tab to open the flow, double-click to rename, drag to reorder, right-click for **Rename…**, **Duplicate** (unsaved editor text included; runtime variables and session binding are not copied), **Add to group ▸**, **Analyze & apply rules…**, **Delete…**. Groups work as in Flowise (coloured label, collapse, **Add flow…**, **Duplicate group**, **Ungroup**) and are saved in the project. The **+** tab opens **New flow…**, **Copy from Flowise…** and **Copy Flowise group…** (copies every flow of a Flowise group, plus the flows they trigger, once, into a new Manual Testing group); the Flowise group label menu has the same **Copy group to Manual Testing**, and selecting several requests in Burp → **Corestra → Send to Manual Testing → One flow per request, in a new group…** makes one manual flow per request. With no flow, a start card offers the same choices. While a run is active the other tabs cannot be selected or edited (the tab snaps back and the status line says why). The left column has the request list over **Variables · Rules**; **If/Then** and **Compare** are on the icon rail. Right-click a request (or the empty area below the requests) for **Add request** and **Promote to Access Testing…**. **⚙ Options…** opens Rule tool, Extra origins, Keep variables and Breakpoint opens on, applied on OK (changing tool or origins clears every actor's session binding). The dot shows the flow's last run in this session (green done, red failed, yellow running, gray not run/stopped). **Ctrl+Alt+P** anywhere in the Manual Testing tab opens a quick flow switcher. See [Manual Testing: step-by-step setup and session behavior](guides/MANUAL_TESTING.md).

**Actors (lanes).** The toolbar shows one chip per actor after the run buttons: colour, name, session and, after a run, a summary (`3✓ 1✗`, `2/5` while running; red when a request failed). The selected chip has a bold name and an orange bar along its bottom edge (**default** = Session Handler scope/selection, **ask once**, **no session**, or the fixed Session Profile's name); chips stay on one line and shrink, then fold into a `+N ▾` menu when there are many. **Ask once** opens a chooser at the actor's first send listing every enabled Session Profile, with a note next to ones that are expired, not logged in, have an Auth Profile disabled or an injection rule without a value; an expired session that still has values can be picked and sends its last values, the others cannot be picked (no login is run — use Auth Now). The pick stays with that actor until you reset it or change its session. Click a chip to select it; double-click (or Enter, or right-click → **Edit actor…**) sets its name, Auth Profile, Data Profile and session (the lists are re-read when the editor opens). Data Profiles owned by another Auth Profile are listed last as `— data of <owner>`: pick one to send another actor's `data.*` with this actor's identity (cross-actor/IDOR test). Right-click a chip for **Duplicate actor** and **Reset this actor** (clears only that actor's runtime); **×** or Delete removes it (**⋯ › Undo** brings it back with its variables, session and responses). **＋** adds an actor (up to 8): with several unused Auth Profiles it opens a menu (Auth Profiles, then each provider's **Anonymous** profile, then **Actor without Auth Profile**); the actor is named after its Auth Profile (otherwise A1, A2…) and uses its linked Session Profile. On an untouched flow (only the default A1, never run) the first **＋** replaces A1. When the linked Session Profile is disabled Corestra asks **Enable & use** or **Add, strip captured identity**, since an actor without its own session would send the capturer's cookies. **Strip captured identity** (Edit actor) removes the captured Authorization header, token query parameters and session-like cookies before the actor's session is applied (CSRF and other cookies stay). Right-click a request → **Test as the other actors** (or a Compare cell → **Test this step as the other actors**) lends the selected actor's data variables to every other actor for that send only, runs that request for all actors and opens Compare; afterwards every actor has its own variables again. An actor's profile values (`credentials.*`, `auth.*`, `data.*`) follow the profile after a new login or edit, unless you changed them in the table. Actors are saved per manual flow (profile and session ids only). Each actor needs its own session: two actors cannot share the scoped/ask session or one Session Profile, and a new actor that would collide starts with no session injection (stripping the captured identity) until you pick one. With two or more actors the **Run all ▾** menu also offers **All actors · one by one**, **All actors · in parallel** and **Selected actor only** ( each actor runs the whole range; Stop cancels all), a **Response of** switch, request rows (tint, state, HTTP status) that follow the **selected actor**, one pill per actor under each request (actor colour, name when it fits, HTTP status or ✗/…/—; the selected actor's pill is emphasised; with 4+ actors pills use two lines, and when they still do not fit they drop names, then fold into `+N`), a worst-of dot per flow, an actor filter in Flow Log, and **Copy variables to ▾**, which copies data values but never `credentials.*`/`auth.*`. Each actor keeps its own variables, session binding and responses. A flow with one actor works exactly as before. Two actors using the same TOTP secret wait for each other's code (about 30 s). Corestra never judges the result: compare the actors' responses yourself.

**Breakpoints and swapping values between actors.** Click the small dot left of a request (or right-click → **Toggle breakpoint** / **Clear all breakpoints**) to pause before it; breakpoints live only while Burp runs. When a run reaches it, every actor stops and a dialog lists the variables the next request uses (filters: only used variables, include `auth.*`), one column per actor (with 3+ actors pick the left/right pair). **→** / **←** copy one value across, **⇄** swaps one value, **⇄ Swap all** swaps every shown value; cells are editable and changed cells are highlighted; **Undo changes** restores them. **Swap sessions** makes the two actors use each other's session for the rest of the run. The **Request** tab shows the next request of the left/right pair side by side in Burp's HTTP editor, prepared without sending when the tab opens; a request you edit there is sent exactly as edited on **Continue** (variables, inject rules and session are not applied again; AWS SigV4 rules re-sign it; **↺ Re-render** discards the edit), an unedited one is prepared again at send time. Edits apply to that send only. The **Body** tab shows only each request's body (empty when it has none) in Burp's raw editor; it is the same request as the Request tab, so a body edit is a request edit and Content-Length follows the new body when sent. **⋯ › Options… → Breakpoint opens on** picks the tab the dialog opens on: Variables (default), Request, Body or *Last used* (the tab open at the previous pause); it is a user preference for every project. **Continue** sends the next request, **Skip step** skips it for every actor, **Stop** sends nothing more. With one actor a breakpoint simply lets you edit values before a request. Retry/jump actions do not cross a breakpoint. Confirmed swaps are remembered for **Promote to Access Testing**.

**Compare actors and promote to Access Testing.** The **Compare** view (icon rail, Manual Testing) shows every actor at once: rows are requests, columns are actors (with their last run time). Each cell shows status · size · group letter: actors with the same letter got the same status and body after ignore rules, and the **Reference** actor is always A. 3xx cells show the redirect target. **⚑n** means n of the reference actor's values (its variables and identifiers from its own responses) appear in that actor's response; values the actor sent itself (echoes) are not counted and stay grey in the detail. `A*` = equal to A only because an ignore rule left something out; a cell without an answer says why (`not sent: csrf missing`). Click a cell for the pair detail (reference ↔ that actor): facts (status, size, time, field counts), a JSON field diff (Changed / Same / Ignored; arrays matched by `id`/`uuid` when present), non-noise headers, the reference values seen and where, and whether Authorization, session cookies and token parameters really differ between the two requests (catches an actor that still carries another actor's session). **Ignore rules…** lists the built-in volatile fields (`*At`, timestamps, requestId/traceId/nonce, csrf, iat/exp/jti; Date, ETag, Set-Cookie, X-Request-Id, Content-Length) and your project rules (JSON key, JSON path, header, body regex) with hit counts; ignored fields stay visible, struck through, and only stop counting for grouping. Right-click a cell to compare with another actor, send that step's responses of every actor to Burp Comparer, ignore a JSON path, or promote. **Your mark** (— / Vulnerable / OK / Note) and the note are your own judgement and are saved in the project. **Export summary…** writes Markdown (matrix, marks, notes, seen values) with raw values. Corestra never sets a verdict. **Promote to Access Testing…** (request right-click menu or Compare) creates, only when you press Create and without sending anything, a disabled Flow Target that renders the manual `{{var}}` templates at send time plus one disabled matrix row per actor that has an Auth Profile (actors without one are listed with the reason). Choose the expected result per actor (default REVIEW); swaps confirmed at breakpoints become flow overrides; variables only the manual run knew (e.g. a value you typed) must be mapped to a Data Profile key or a static value before Create. The target step's mark/note is added to the row name. `{{pkce.*}}` is not generated in Access runs and shows up as a variable to map.

**Watch Board and Configure.** The **Watch** view (icon rail, Ctrl+Alt+W) switches between **Board** and **Configure**. **Board** (the default once a watch exists) shows one row per enabled watch: a header cell (name, status `OK` / `N failed` / `error` / `not run yet`, last run time and triggering request such as `POST /api/transfer (alice)`, **▶** Check now and **⟳** auto refresh Off / 5 s / 30 s / 1 min, off by default, one watch at a time), then one tile per observation with a line per account (value after the last request and that request's own change `▲ +3` / `▼ -50` / `=`, `➜` marks the account that sent the request; a later poll that reads a different value adds `now X`; a value that could not be read says `not read`, never `0`), a sparkline of the last ~30 values, a green/red left edge from the expectations of that key and a short amber flash when the value changed; collections show their item count. Above the tiles, chips show the last request's parameters (`amount = 10`, `currency = KHR`, `to = bob`, `target_currency = USD`: request variables first, then query/body parameters, cookies left out), so you can compare what was asked with what each account gained or lost. Corestra never converts currencies or judges the transfer itself. Click a row to open, under it: **Console**, **Run** (the newest request, or the History row you picked: one line per account with before, after and Δ for each observation, decimals aligned, the sender in bold), **Transfers** (one line per request, newest first: time, request, sender, parameters, then a signed Δ per account and observation such as `alice Δ balance_khr -10`, `bob Δ balance_usd +0.0024`; **Hide unchanged columns** is on by default; sort by any column; right-click **Copy all as CSV**) and **History**. Read a transfer as "what the request asked" (the parameters) against "what each account lost and gained" (the Δ columns): a lost unit, a fee nobody asked for, money landing on the wrong account or a double debit shows up as numbers that do not match the request. **Configure** has one tab per watch (dot: green enabled, red last run failed an expectation, grey disabled; + new, double-click rename, drag to reorder, right-click Duplicate / Delete) above the General · Probe · Request variables · Observations · Expectations · Display & timing editor. Without watches the view shows **+ New watch**.

**Watch several accounts.** General › **Accounts** ticks up to 8 Auth Profiles: each run then probes once per account, in turn, before and after the request, with the session of the account's linked Session profile (enable it in Session Handler), exactly like a fixed Manual Testing lane. No account = the probe copies the live request's inherited headers, as before. The account that sent the request is recognised from its `X-Corestra-User` header or the session the Session Handler applied. Expectations have **Applies to**: **All accounts**, **Triggering account** or **Other accounts**, e.g. `balance DELTA_EQUALS -50` for the triggering account and `balance UNCHANGED` for the others: if carol's balance also drops, the `carol · balance` row fails and its explanation names carol. Without a recognised sender (Check now, Poll) the triggering/other expectations are skipped with a note; one account failing only fails its own rows.

**Watch console.** In the Console of an open Board row, **Snapshot baseline** records the current probe, **Check now** (F5) probes again, and **Poll** repeats every 5 s, 30 s or 1 min; compare **vs baseline**, **vs previous** or **pick 2** points on the timeline. The Observed keys table shows Baseline / Now / Δ / Expect / Result; the probe response diff (JSON or Raw) lists every changed path (watches with accounts: pick whose response, accounts that changed are marked), and **Watch this JSON path** turns a diff row into an observation. Probes reuse the headers of the last live request the Watch saw. Results from Manual Testing sends appear here with the source `Manual · <actor>`.

**Watch on manual sends.** In the Watch view's **Console**, tick **Run on manual sends** (off by default, not saved) to run your existing Watch definitions around Manual Testing requests: and the first enabled Watch whose scope matches takes a BEFORE probe, the request is sent, then an AFTER probe. **Probe as** chooses whose headers the probe inherits: the sending actor, or the last request an owner actor sent to the same origin, so you can watch the victim's state while another actor acts. Results land in the Console with the source `Manual · <actor>`; PASS/FAIL come only from the expectations you wrote. Probe problems appear as notes and never block the manual request. AFTER waits for the Watch settle time, so Stop takes effect after the probe finishes.

Manual request rows show live execution progress: yellow **Running**, green **Done**, red **Failed**, and gray **Not run / Skipped / Stopped**. Progress resets per Run and is kept separately per manual flow in memory. Running rows scroll into view without changing the selected request or unsaved editor content; tooltips show attempts and HTTP status. **Done** describes step execution, not application/authentication success.

In both workspaces, **Extract Rules → Auto…** analyzes only the displayed response. Review cookie/header/JSON/status/text candidates in a checkbox table, edit variable names and **Apply selected** to create ordinary extract rules. Nothing is selected initially and analysis sends no traffic. Nested JSON, arrays and unusual keys use `JSON_PATH` selectors such as `pointer:/data/items/0/id`; existing dot-path rules remain supported. Existing sources and conflicting variable names are checked before applying. Analysis is bounded and runs in the background. Cache, CDN and browser-policy headers (`Cache-Control`, `CF-*`, `X-Cache*`, `Server`, HSTS, CSP, CORS `Access-Control-*`, `Cross-Origin-*`, …) are hidden; the notes list them, and a HEADER rule can still be written by hand. See the [Auto extraction walkthrough](guides/MANUAL_TESTING.md#tự-gợi-ý-extractor-từ-response).

**Rule lists.** Flowise **Rules** shows **Inject** above **Extract**, one line per rule: check box · what it does (`AccessToken ← JSON pointer:/AccessToken`, `Header Authorization = Bearer {{auth.AccessToken}}`, `Remove header X-Foo`) · a pill with the last run's result (the value, `no match` or `missing x`). Shared rules follow under **⚙ From flow settings**. Hover a row for every field (name, side or value source, transforms, write strategy). Tick the box (or press Space) to enable or disable a rule in place. Add, double-click or Enter opens the rule on an **inline editor page** inside the Rules tab (**← Rules**, **Enabled**, **Save** / **Ctrl+S**; the page shows the everyday fields and a one-line **Result**, while name, write strategy, transforms and the full live test are under **▸ More**, which uses the whole column while open; the rest of the workspace stays usable, Suggest reads your current editor selection). Leaving the page with unsaved changes (← Rules, Esc, another step, flow or tab) asks **Save / Discard / Keep editing**; if the rule or step was deleted meanwhile, **Save as new rule** keeps your work. Manual Testing and Flow settings use the same page. On the icon rail, **If/Then** lists condition/action rules as sentences with the last run's result (`fired ×N`); **Target** shows the step's effective target in one line with **Override…**; **Trigger** shows a summary card (when, runs, as whom, problems) with **Edit…** for the full form (two columns when the drawer is wide) and the step's "include in live response" box; **⚙ Flow settings → Aggregation** lists every step with a check box (`n · METHOD · name`, "k of N steps included"), so you pick exactly which steps' responses are aggregated; it is the same setting as the step's box.

**Enabled in record tables.** On Auth Provider cards and Auth Profile cards/rows, click the switch (or press Space); in Data Profiles, Templates and Flow targets, click the Enabled cell (or press Space). Turning a record on saves at once; turning it off asks first and lists what stops working (profiles that can no longer log in, linked Session profiles that stop injecting, Matrix generation that skips it, enabled Matrix rows that still use it). Auth Provider and Auth Profile drawers have one Enabled checkbox, in the header.

**Copy rules between steps and through the clipboard.** Both rule tables (Flowise and Manual Testing **Rules**) select several rows with Ctrl/Shift-click; Edit still opens one rule, Delete removes every selected rule. Right-click → **Copy rule(s) to steps…** opens a dialog listing the rules, **All steps (except source)** and a checklist of the flow's other steps; pick what happens when a step already has a rule with the same target + selector (inject; header names ignore case) or the same target variable (extract): **Skip that rule** (default), **Replace the existing rule**, or **Add anyway as "(copy)"**. A preview line ("Adds to 3 steps, skips 1 on 1 step (Get orders)") updates as you change the choice; OK applies everything at once. Copies get new ids, keep the source rule's Enabled flag, and a name already used in the target step gets `(copy)`. This is also how to add one rule to every step. **Copy rule(s) to clipboard** (**Ctrl+Alt+C**) writes the selected rules as readable JSON (`{"corestra": "rules", "version": 1, "extract": […], "inject": […]}`, no ids, non-ASCII text kept as is) that you can keep in a note or send to someone; **Paste rules** (**Ctrl+V**, also on an empty table) adds them to the selected step: the Extract table takes only `extract`, the Inject table only `inject` (the rest is reported), and the step list takes both. On the step list, right-click a request → **Copy all rules of step** / **Paste rules** (same keys while the list has focus). Paste accepts text with a leading BOM or a ```` ```json ```` block, ignores unknown fields, adds every valid rule and lists the invalid ones by name with the reason; text that is not valid JSON (for example with curly quotes “ ” from Word or Slack) is rejected with its line and column and nothing is added. Values are copied raw: when an inject rule holds a STATIC literal or an AWS SigV4 block, Corestra asks before putting it on the clipboard. The keys only work while a rule table or the step list has focus, so Burp editors keep their own Ctrl+V.

**Context menus** are grouped by kind, without titles and separated by lines: Create (Add…, Duplicate), Edit (Edit, Rename, Enable/Disable, Move, Send via), Copy/Paste, Run/Send, Suggest/Convert, Delete (Remove, Delete…, Clear all…). Only Delete items are coloured (red text).

**Undo, questions and filters.** Removed rules, steps, rows and conditions go at once and come back with **Undo** (in the message at the bottom right, or Ctrl+Z in the list) until the next change. Corestra asks first only when something cannot be brought back (results, evidence, stored session values, log entries) or is still used elsewhere; the buttons say what they do, e.g. **Delete 3 rows** · **Keep**. Lists with 15 or more items have a filter; it says how many items it hides.

**JSON_PATH extraction** accepts three selector formats: legacy `data.token` (no `$`), `pointer:/data/token`, and Jayway JSONPath `$.data.token` (also `$[...]`, `$..token`). Rooted queries support filters, regex and wildcards. **JSONPath results** explicitly selects Require one match (default), First match, or All matches as a JSON array. **Test / Preview JSON** runs off the EDT against the displayed response or saved snapshot and shows the full extracted/transformed value without sending HTTP. See [JSON selector formats, preview and query examples](guides/JSON_EXTRACTION.md).

**One JSON selector everywhere.** Every place that picks a value out of JSON uses the same selector: extract and inject rules (Flowise, Manual Testing, Session Handler), Flowise condition/action rules, Auth Provider and Session Handler success/failure/keep-alive rules (`JSON_PATH`: Expression = path, Expected Value = optional exact value, blank = path exists), Access Evaluation Profiles, Sensitive Fields, Masking Rules and post-check assertions, Global Retry conditions, the `jsonPath` transform, Watch collections, Manual Testing compare ignore rules, Auto Trigger match rules and Session Handler scope (`JSON_PATH` condition). Simple paths (`data.token`, `items.0.id`, `items[*].id`, `$.a.b`) keep their old meaning; anything else is standard JSONPath (`$..id`, filters `[?(@.x=='y')]`, `['a.b']`, `[-1]`, `[0,1]`, slices), and a path written without `$` is rooted automatically. Injection with a JSONPath query writes every existing match and never creates fields. Conditions that compare one value use the first match.

### Choose an existing session for a live request

Open **Authentication > Session Handler > Send with session…** to enable a project-wide prompt for selected Burp tools and request conditions. The preset asks on Repeater requests carrying `X-User-Selection`, then strips that header before sending. Only enabled, locally unexpired sessions with complete OVERWRITE injection rules are offered; selection is rechecked before sending. Cancellation, timeout, no usable session, or mutation failure drops the request. See [Send with session: complete setup](guides/SEND_WITH_SESSION.md) for multiple actors, scope behavior, and troubleshooting.

### Bind the triggering session across a flow

In a selected request's **Trigger** view (icon rail), tick **Use the session of the triggering request for the whole run** (section **As whom**). When it is off and one of the step's inject rules would replace a field the request's session put there (for example the `Authorization` of another login), the request is stopped with the reason instead of leaving as another user; turn on **Let this step's rules replace that session** when that is what you want. Prerequisites, the live request, downstream steps and triggered child flows inherit the prepared Session Profile and original tool. Authentication is applied after ordinary step injection; missing/expired/changed sessions and injection failures stop execution. The default permits only the initiating request's exact origin. Declare additional exact HTTP(S) origins when needed; login/refresh invalidates the run while keep-alive with unchanged auth may continue. Existing triggers remain unbound until enabled. **Session from** picks the source: the Session profile applied to the request (default), or **Own cookies/headers · (Auth Provider name)**, which needs no Session profile: the provider's enabled Header/Cookie/Query injection rules say where the session sits in the live request, the values are read before the first step and pinned on every step, and the placeholders (`Bearer {{auth.accessToken}}`) become variables for the flow. A missing or differently shaped field stops the request and the Log names every one. See [Trigger session binding: complete setup and limits](guides/TRIGGER_SESSION.md).

### Auto Trigger match rules

In a request's **Trigger** view (the form shows directly), right-click the match rule list to add, edit, duplicate, remove or clear rules (double-click edits, Delete removes); the rule opens in a card under the list (**Apply**/Enter, **Cancel**/Esc). Ticking **Enable auto-trigger for this step** on a step without rules adds exact **Method**, **Host** and **Path** rules from its request (shown as `Host is x`); **↻ From request** adds the ones missing. Captured steps start with the same rules. Each rule matches one part of the live request with a regex: **Method** (tick GET/POST/PUT/PATCH/DELETE/HEAD/OPTIONS, or type a custom regex), **Host**, **Path**, **Query string**, **URL** (path + `?query`), **Header**, **Cookie** and **Parameter** (query or urlencoded form field; by name), **Content-Type**, **Body**, or **JSON body (JSONPath)** (a JSON path such as `$.user.role`, `$..id` or `$.items[?(@.type=='admin')]`; the regex runs on each selected value and any match counts). **GraphQL operation** matches the operations of a GraphQL request (JSON body, batch array, `application/graphql` or a GET `?query=`), each written `mutation UpdateUser` (anonymous: `query user,viewer`; persisted query: `operation Name`); empty = any GraphQL request. An empty pattern on Header/Cookie/Parameter/JSON means "present"; a missing cookie, parameter or JSON value (or a non-JSON body) never matches. **NOT** inverts a rule (e.g. `NOT Path ~ ^/logout`), **Ignore case** makes the regex case-insensitive. **Requests must match:** **All rules** (default) or **Any rule**; no rules matches every request from the selected tools (the header shows a warning). Invalid regexes are rejected in the editor.

### Add step outputs to the live response (per trigger)

Each trigger has its own **Live response** section: tick **Add the output of these steps to the live response**, pick **Raw responses**, **Summaries** or **Extracted variables** (optionally only the listed variables), and tick the steps of this trigger's run range to include ("k of N steps included"; the first enable ticks them all). When the trigger fires, Burp receives the live response with those outputs appended; it waits for downstream steps only when one of them is included. Three triggers in one flow can each aggregate differently. There is no flow-wide Aggregation page any more: an old flow-level aggregation is moved into the triggers it applied to when the project loads.

### Supply profile inputs to Auto Trigger

In **Flowise > select the target request > Trigger (icon rail)**, section **As whom**, choose optional **Auth Profile** and **Data Profile** sources. Auth Profile supplies credentials and existing unexpired Auth State; **Same user as the session** (offered, and preselected when nothing is chosen, once the trigger uses the request's session) finds that profile on every run: the one linked to the applied Session profile or, with own cookies/headers, the only enabled profile of the provider whose stored values equal those in the request. An unknown user stops the request only when the flow needs a profile value. Data Profile supplies `data.*`. Neither selection logs in automatically or changes Session Handler configuration. **None** is valid when no profile inputs are required or earlier extractors provide them. **Check inputs…** previews dependencies without exposing values. Missing/blank required variables, deleted/disabled selected profiles, and failed required injections stop the request instead of silently using captured values. The tool that sent it (Repeater, Proxy, Intruder…) then shows a Corestra `503` with the flow, step and detailed reason (header `X-Corestra-Blocked`); Scanner and other extensions get a dropped request, so they never take it for a server response. Each trigger run has an isolated snapshot; extracted outputs do not update shared profiles.

Use **Target inject rules…** to skip injections that would overwrite Scanner payloads on the live target. Saved flow rules, Auth Provider runs, prerequisites and downstream steps remain unchanged. See [Auto Trigger profile inputs, None behavior, validation and scanning examples](guides/AUTO_TRIGGER_INPUTS.md).

Enable **Extensions / Extender** explicitly in Auto Trigger's source tools to accept traffic from other extensions. Corestra's own Standard/Proxy Pipeline sends remain excluded across callback threads. Existing all-tools filters keep their previous scope; clearing all checkboxes disables matching. With session inheritance, allow `EXTENSIONS` on the session injection rules. See [Extension traffic setup](guides/AUTO_TRIGGER_INPUTS.md#6-auto-trigger-từ-extension-khác-ví-dụ-active-scan).

Condition sources **REQUEST_FULL_MESSAGE** and **RESPONSE_FULL_MESSAGE** expose the whole rendered request or received response (start line, headers, blank line, body) so `MATCHES_REGEX`/`CONTAINS` can span sections, e.g. `RESPONSE_FULL_MESSAGE MATCHES_REGEX (?s)302.*Location: /login`. The response source is absent when nothing was received.

For flow-generated requests, condition sources **EXECUTION_FAILURE**, **FAILURE_TYPE**, and **ERROR_MESSAGE** distinguish send failures from HTTP statuses. For example, `FAILURE_TYPE IN TIMEOUT,CONNECTION_ERROR,NO_RESPONSE,TRANSPORT_ERROR` followed by Sleep and a bounded retry can recover prerequisite/downstream sends. Input/session/cancellation safeguards remain terminal; the live Scanner/extension target is not automatically replayed after a connection error. See [Execution failure categories, setup and limits](guides/EXECUTION_FAILURES.md).

### Reuse an Auth Profile in Session Handler

Use one parameterized login flow for Access Testing and normal Burp traffic:

1. Build a generic login flow whose request reads `credentials.*` and whose response extracts auth variables.
2. Configure that flow under a shared Auth Provider in **Authentication**.
3. Create one Auth Profile per real actor and put username, password, device ID, or other stable login inputs in **Credentials**.
4. Open **Authentication > Session Handler**, add or select a Session Profile, and set **Authentication** to **Linked Auth Profile**.
5. Select the actor. Use **Reload** if the actor was created while the Session Handler sub-tab was already open.
6. Configure scope and scheduler. Provider injection rules are reused automatically. **Auth Profile = None — no user** is allowed: the profile still matches its scope but does nothing (no login, injection, extraction or scheduler; requests pass through unchanged) until you bind it to a user, which makes a handy always-on General slot. It shows a grey **no user** chip next to its name; it can be a bind source, never a target.

**On-demand session actions.** **Run Auth Now** runs the auth policy now (validate → refresh → login as the provider's fallback policy says), even when the state is still fresh. The **▾** button next to it (also right-click a Session profile, or a row in **Authentication > Auth Profiles**, → **Auth actions…**) runs one step on demand: **Login**, **Refresh**, **Validate** and **Keep-alive** each run only that flow, with no fallback: a failed refresh does not log in, a failed validation only reports and changes nothing, and a keep-alive that finds the session expired does not log in (it also ignores the scheduler's backoff). **Auto (provider policy)** is the same as Run Auth Now. **Expire now** keeps the stored values but marks them expired, so the next matching request authenticates again (handy to test re-login). **Clear state** deletes the stored values. Actions that cannot run stay in the menu, greyed, with the reason (for example `Auth Provider 'X' has no refresh flow`, `Keep-alive is not enabled`, `No auth state yet: log in first`). A standalone profile only has its login flow; link an Auth Profile to use refresh, validate or keep-alive.

**Edit session state by hand.** The **State** tab lists every stored value with its **Type** (`value` for a standalone profile; `variable`, `header` or `cookie` for a linked Auth Profile) and shows when it expires. Right-click: **Add value…**, **Edit…** (double-click / Enter; change the key, value or type), **Delete**, **Copy placeholder** (Ctrl+C, e.g. `{{auth.header.X}}`) / **Copy value** (Ctrl+Shift+C), **Set expiry…** (in N seconds, never, expired now) and **Undo last edit** (one step). A linked profile's state is the Auth Profile's state, so an edit also applies to that actor's Access Testing runs. If a login, refresh or live extract changed the state while you were editing, the save is refused and the table reloads. Edited values last until the next login, refresh or extraction overwrites them.

**Saving a Session profile.** Changes in Session Handler reach live traffic only after **Save** (Ctrl+S). Until then the bar at the bottom names what is not saved and says that live traffic still uses the saved version; **Revert** drops the edits. Save marks every value it refuses and goes to the first one. These act at once: the Enabled switch, **⇄ Session**, login actions, the **State** tab and the list order. Import and Danger Zone clean wait until the edits are saved or dropped.

The Session profile list order is the match priority: the first enabled profile whose scope matches wins, and General (always on top) is the fallback. Drag profiles to reorder them, or use **Alt+↑/↓** / right-click **Move up/down**. Linked profiles have no Injection or Extraction tabs and keep no local rules: switching a profile to **Linked Auth Profile** deletes its local rules after a confirmation, and local rules stored on linked profiles by older versions are dropped when the project loads. Put per-user injection in the Auth Provider / Auth Profile. Two provider features replace what linked local rules used to do: an **AWS_SIGV4** Injection row (per-user SigV4 signing) and the **Live extract** tab (live responses update the user's `auth.*` state).

Creating a new Auth Profile (form, Flowise credential editor, Duplicate or blank template) also creates a disabled Session Profile named after it (`Name (2)` if taken), linked to it, with a CUSTOM scope of one condition: HEADER `X-Corestra-User` matching `^<session profile name>$` (accents folded to ASCII, e.g. `Quản trị` → `Quan tri`, because Burp sends header bytes as Latin-1), where each regex metacharacter `\ ^ $ . | ? * + ( ) [ ] { }` in the name is escaped with one backslash (`Alice` gives `^Alice$`, `a.b` gives `^a\.b$`). Enable it and send requests with `X-Corestra-User: <name>` to use that actor. Nothing is created when a Session Profile already links the Auth Profile, on edits, or on project import. Renaming the Auth Profile renames that Session Profile and rewrites its `X-Corestra-User` condition, as long as you have not changed them yourself (an edited name or condition is left alone). An Auth Profile backs at most one Session Profile: the Session Profile's Auth Profile list hides ones already in use, saving a second link is refused with the name of the profile that has it, and **Duplicate** of a linked Session Profile gives a copy with no Auth Profile (an idle slot). Corestra removes `X-Corestra-User` after choosing the session profile, so the target never receives it. Press **Ctrl+Alt+H** in an editable request editor (or right-click → **Add session selection header**) to insert one of the header values configured in Session Profile scopes or **Send with session…** (plain literal values only). With a single configured value it is inserted directly; with several, a chooser opens.

**Use for live traffic…** (Auth Profile right-click menu and drawer, **Live traffic…** on its row in the **Sessions** view) does the setup in one dialog: it enables the Auth Profile's linked Session profile (creating it when missing) and sets which requests get the session — **every request in Burp's target scope**, **requests to the hosts of the provider's login flow** (case-insensitive), or **only requests with `X-Corestra-User: <name>`** (the generated default) — keeping **Requests from** as it is. When the Auth Provider has no failure rules, it offers the "session lost" rule status 401, so live traffic logs in again and resends once (403 is not offered: on most apps it is a correct denial; add it in the provider only when it means an expired session). **Apply and send test** saves, then sends one request picked from recent Proxy history (filtered by the scope choice) as that user, the way live traffic would go (login on demand, injection rules), through Corestra's own transport: the result names the rules injected and the ones that changed nothing, the status, and shows the sent request and the response in Burp editors. A session that is not ready (login failing, backing off) is not sent and the reason is shown. INFO is logged for the setup and the test send.

**Take session for ▸ user** (right-click one HTTP request in Burp › **Corestra**) stores the session that request carries as an Auth Profile's current one: log in with the browser, pick a request it sent, choose the user. Corestra runs the enabled injection rules of the Auth Provider backwards (header, cookie, query parameter) and also reads the headers and cookies the profile stores itself (this is how a manual profile works). The dialog lists each value with the one it replaces and where it was read, the expiry, and warnings: a value equal to another profile's (the browser may be logged in as someone else), an expired JWT, values that are stored already. It also warns when the request asks for another user (`X-Corestra-User` or a PwnFox colour) or carries another credential than the profile's. **OK** stores all of them at once, for Session Handler, Manual Testing, Flowise, Access Testing, Shadow replay and WebSocket as actors. A Manual actor that is already pinned to its session needs **▾ → Reset runtime…** first. If a needed value is missing, has two different values, is still a `{{placeholder}}`, or a rule cannot be read backwards (a transform, a SigV4 secret, a templated name) and the profile does not hold its value yet, nothing is stored and the message names each one with what to do. A missing value that **Live extract** brings with the next response is only a warning; when nothing logs the user in, that holds for CSRF tokens only (`csrf` or `xsrf` in the variable's name or in the header, cookie or parameter that carries it). Values a request does not show (a refresh token) are kept.

The Auth Provider needs no login flow for this. Without a login or refresh flow (and without keep-alive) its TTL is not applied: the session is used until a JWT in it passes its `exp` or until you replace it. Add a failure rule such as status 401 to be told in the Log, once per session, when the target refuses it; the session is kept, as a 401 may be a correct denial. A JWT past its `exp` stops requests with a message to take the session again. Any other stored expiry that passed (such as the TTL of an earlier validation) does not stop them: the Log warns once, and **Session Handler > State > Expiry > Never** removes it. Values edited by hand with the expiry left as it was get the expiry of the new values (JWT `exp`, else not known). Two places differ: an Auto Trigger with a chosen Auth Profile does not use a session whose stored expiry passed, whatever set it, and Access Testing still sends a manual profile's session after its JWT ended. If stopping requests also blocks the browser's own login, pause **Live session handling** in the **Sessions** view meanwhile. The browser and Corestra then share one session: logging out in the browser ends it for both, and if the Auth Provider does have a login or refresh flow, a later re-login or refresh by Corestra may end the session in the browser. Nothing is synchronized afterwards: after a new login in the browser, take the session again.

**Copy credential anywhere** (**Ctrl+Alt+O** in any Burp window, including dialogs and the Corestra tab; or right-click → **Corestra → Copy credential**, one submenu per user) opens a picker at the pointer listing the Auth Profiles as users (`name (role)`, value count). Enter or → opens a user and lists its non-blank credentials: plain values (username, password, …) are shown and copied raw; TOTP secrets show the current code and seconds left, refreshed every second, and copy a code computed at that moment (a warning when 3 seconds or less remain; the TOTP secret itself is never copied). Typing at the user list searches every user's values, e.g. `alice pass`. A toast names what was copied. For 5 minutes after a copy, Ctrl+Alt+O opens straight into that user, so a browser login is: Ctrl+Alt+O → pick user → username, paste; Ctrl+Alt+O → password, paste; Ctrl+Alt+O → OTP, paste. With a single Auth Profile the picker opens inside it.

**Repeater request templates.** When a request is sent through a session (a Session Profile scope match, including the `X-Corestra-User` header, or **Send with session…**), placeholders written anywhere in the request line, headers or body are rendered from that session before its injection rules run: `{{auth.<key>}}`, `{{auth.header.<name>}}`, `{{auth.cookie.<name>}}` and `{{credentials.<key>}}` for a linked Auth Profile, `{{session.<key>}}` for a standalone profile, and `{{totp:<any of those>}}` for the current TOTP code of a stored secret (e.g. `{{totp:credentials.otp}}`). Nothing else needs setting up, except for Proxy traffic, where **Project > Variables > Render variables in Proxy traffic** must be on. Placeholders the session does not have are sent unchanged and listed in **Extensions > Corestra > Errors**; other `{{...}}` text is never touched. Requests that no session handles are not rendered. Repeater keeps showing your template; the rendered request is in **Logger**. To write one without typing, press **Ctrl+Alt+V** in the request editor (or right-click → **Corestra → Insert session variable**): the picker lists the variables of the session that already matches the request (the first 8 characters of each value previewed, TOTP with its live code; the generated `{{runtime.*}}` templates sit in a **Runtime values ›** sub-list), or every profile's variables when none matches yet; the pick is inserted at the caret or replaces the selection.

**Select session** (**Ctrl+Alt+S** in an editable request editor, or right-click → **Select session**) lists every Session Profile, disabled ones marked **(off)**. Picking one sets the headers its scope needs: each HEADER condition with a plain literal value (blank value → `1`), replacing a same-name header; for alternative scope rules the one needing the fewest headers is used. It never changes Host or any host, port, protocol, path, method or body condition: a profile whose such condition the request does not meet is listed but cannot be picked, with the reason (e.g. `host mismatch: needs ^admin\.example\.com$`). Profiles in Burp target-scope mode need the request in scope. A note such as `Bob matches first` means an earlier enabled profile would still win. Deleting the Auth Profile keeps the Session Profile; it then shows **Missing Auth Profile**.

For a simple scope, select **Scope > Custom > Shared conditions (all rules)** and add the required conditions; no scope rule is needed. Without alternative rules, all shared conditions alone select the profile. If both lists are empty, Custom scope matches **ALL requests**, as shown in the preview. Removing the last alternative returns to shared-only matching. For multiple hosts, use **Scope > Custom > Add scope rule**. Select a rule on the left and use **Add condition** on the right. All conditions in that rule must match; any one rule may match. Put shared requirements such as `HEADER / X-User / ^Alice$` in **Shared conditions (all rules)**, or attach different header/path/port requirements to individual rules. `HOST`, `PORT`, `PROTOCOL`, `PATH`, `METHOD`, `HEADER`, `BODY`, `JSON_PATH` (Selector = JSON path in the request body; the regex runs on each selected value) and **GraphQL operation** (the regex runs on each operation of a GraphQL body, written `mutation UpdateUser`; empty = any GraphQL request; this parses the body of every live request the condition is checked against) use Java regex; anchor exact values with `^…$`. Header criteria require the named header to exist. Existing flat scopes keep their AND semantics; move alternative HOST conditions out of Shared into separate rules. **Rename rule** changes the whole group; **Move condition to…** relocates a selected condition. The configuration preview summarizes the requirements, and examples under the table explain the selected condition type. Check **Saved** before enabling the profile. See [Session Handler scope: multiple hosts and header conditions](guides/SESSION_SCOPE.md) for full examples and migration steps.

**Requests from** (top of **Scope**, applies in both scope modes) picks which live traffic the profile handles: **All Burp tools** (the default, kept by existing profiles) or **Only:** Proxy, Repeater, Intruder, Scanner, Other (Target, Sequencer, Organizer, Burp AI, Recorded login replayer). **Also requests sent by other extensions** is a separate opt-in: tick it so requests from another extension (a fuzzer, for example) get this session. Burp reports only that a request came from an extension, not which one, so keep the scope narrow (for example the `X-Corestra-User` header): every extension's matching requests get the session, including tools such as Autorize that send another user's session on purpose. A source that is not ticked makes the profile not match, so the request falls through to the next profile and finally to General. The Preview's first line repeats the choice. Corestra's own sends (Flowise, Manual Testing, Access runs) are never filtered. On a standalone profile the **Tools** column of each injection/extraction rule still narrows further: a rule limited to a tool the profile excludes never runs. **Select session** (Ctrl+Alt+S) shows a profile that does not take Repeater requests as not selectable (`not applied to Repeater requests`).

Everything a linked profile injects comes from its Auth Provider's injection rules rendered with the actor's state (`{{auth.<key>}}`, `{{auth.header.Header-Name}}`, `{{auth.cookie.CookieName}}`); Repeater request templates can still use those placeholders and `{{credentials.*}}` directly.

**Debug response headers (off by default).** Project > General > *Debug: add X-Corestra-Session headers to live responses*
(a Burp preference, all projects). Every live response Session Handler saw then carries, in Proxy history, Repeater and Logger:
`X-Corestra-Session` (the profile whose session was used, or `none (no session profile matched)`), `X-Corestra-Session-Bound`
(`General -> Alice` when the selected profile is bound) and `X-Corestra-Session-Detail` (`tool=…; selected-by=scope|choice;
generation=…; rules=N applied, M skipped (names); templates=rendered; relogin=…`). Only the response Burp shows changes; the
request sent to the target is untouched. Corestra's own sends (flows, Access runs) get none.

**Profile list colours.** Each row starts with a dot: green = enabled, blue = disabled but on because an enabled profile is bound to it, hollow grey (grey name) = off. Hover the avatar for its state in words; the rest of the row has no tooltip.

**Temporarily use another user's session (bind).** Select a profile in **Linked Auth Profile** mode and pick another linked profile in the **⇄ Session** strip above the editor tabs (visible on every tab; right-click → **Bind to session…** opens the same selector), for example General → Alice. The strip is highlighted while bound; pick **None** or press the ↺ button to go back. Viewing a target shows **⇄ Used by** with **Release**. The bound profile keeps its own scope, so the same Proxy/Repeater/Flowise/Manual Testing traffic is still selected by it, but from then on every request it handles is processed exactly as the target's: the target's injection, `{{auth.*}}`/`{{credentials.*}}`/`{{session.*}}` values, on-demand login, live re-login and state updates. The bound profile's own state is not touched, so going back to **None** is instant, without **Run auth now**. Linked profiles created for Auth Profiles start disabled; they can still be bind targets (a target counts as enabled, scheduler and keep-alive included, while an enabled profile is bound to it). Rules: the source must be in Linked Auth Profile mode and the target must have an Auth Profile, one hop only (a target cannot itself be bound, a bound source cannot be a target), at most one target per profile (several profiles may share one target). Binds are runtime only: they are not saved in the project and disappear on unload or Burp restart; deleting a profile or switching it to standalone removes its binds. While bound, the bound profile's name shows its target everywhere it appears: Session Handler list (an amber `→ Alice` chip after `General`; the target `Alice` gets no chip, only its own ⇄ strip lists who uses it), **Ctrl+Alt+S**, **Send with session…** choices, **Ctrl+Alt+H**, **Ctrl+Alt+V**, and Manual Testing (actor chips, session choices). Requests already prepared when you bind or unbind finish with the session they were prepared with. A shared session is shared: a re-login caused by traffic through General refreshes Alice's Auth Profile state for Access Testing and Manual Testing actors too. Manual Testing refuses to run two actors that end up on one session (for example a scoped actor while General → Alice plus an actor fixed on Alice). Access Testing is unaffected: it never goes through Session Handler.

TTL and Scheduler solve different problems. The provider TTL marks Auth State stale; it never sends a request by itself. With Scheduler disabled, matching traffic checks stale authentication on demand. With an optional **Keep-alive Flow** configured in the linked Auth Provider, Scheduler maintains the actor's current session and extends local TTL on success. Without that flow, scheduled runs retain the previous behavior of forcing the provider's auth policy. Set the interval safely below the server timeout without sending excessive traffic.

**JWT expiry.** When an auth flow (Session Handler standalone flow or Auth Provider login/refresh/validate/keep-alive) extracts a JWT, raw or as `Bearer <jwt>`, Corestra reads its `exp` claim and treats the state as expired shortly before it: 30 s early, or 20% of the remaining lifetime for short tokens. `iat` corrects a server clock that runs ahead. Only a JWT stored in a variable that an enabled injection rule uses counts (for example `Bearer {{auth.accessToken}}`); an extracted id_token or CSRF JWT is ignored. This only shortens the TTL / extracted expiry, never extends it. A standalone Session TTL of 0 (no expiry) lets the JWT set the expiry; an Auth Provider TTL of 0 keeps meaning "authenticate every target". A token due in less than 10 s (already expired, clock skew, a server returning a cached token) is ignored, so a JWT can never cause a login loop. Turn it off in **Project > General** ("Re-authenticate shortly before an extracted JWT expires").

**Re-login when live traffic shows the session was lost.** TTL alone cannot notice a token revoked early. The Session Handler checks each live response against conditions you configure, and nothing is hardcoded — with no conditions it does nothing:

- **Linked profiles** use the linked Auth Provider's enabled **Failure Rules** (those with **Applies to** `ANY` or `TARGET`) and its **Target Retry Policy**. `REFRESH_AND_RETRY_ONCE`, `LOGIN_AND_RETRY_ONCE` and `REFRESH_THEN_LOGIN_AND_RETRY_ONCE` re-authenticate and then may resend the failed request once with the new session; Burp receives the resent response. `NO_RETRY` leaves the response untouched.
- **Standalone profiles** set **Live re-login on failure match:** and their own Failure Rules on the General tab.
- **Live traffic** (Auth Provider drawer → **Re-login & resend**; the re-login section of a standalone Session profile) decides what may be replayed. **Re-login on live failure**: Off / Re-login only / Re-login + resend (Off sets the Target retry policy to No retry, which Access Testing and race runs also use). **Resend after re-login**: click the method chips (quick sets: Safe methods, All, Never); default GET, HEAD, OPTIONS. **Never re-login or resend for these paths**: one pattern per row (Regex · case-insensitive, Contains, Prefix, Advanced regex), matched against path + query, each row with its own on/off box and ⚗ Test; **Reset to defaults** restores the logout/sign-off/revoke rows. Type a path in **Test path** to see which pattern matches. A matching request never triggers a re-login and is never resent, and the Session Handler logs a WARN when it injects a session into one. Replaying a POST or a logout can change server state or end the session you just obtained; add POST only if your reads use it (for example GraphQL). The policy covers live traffic handled by the Session Handler, not Access Testing runs. The Auth Provider validator warns when a retry policy is on and the methods go beyond GET/HEAD/OPTIONS or no path pattern is left.

Only one re-authentication runs per session: other in-flight responses from the same lost session are resent with the new session (if their method is allowed) without logging in again. After a failed automatic login (login on demand, live re-login, scheduled), further attempts wait 30 s, then 1, 2, 4 and at most 5 minutes, so a wrong password cannot flood (and lock) the login endpoint from Intruder or Scanner. A useless re-login counts as a failure too: the resent request still matches a failure rule (for example a rule matching an ordinary 403), or more than 5 re-logins happen within a minute. After 5 failures in a row the profile is **paused**: no automatic login until you press **Retry now** in the **Sessions** view, whose pill reads `Login failing · retry in 27 s` or `Paused after 5 failed logins` (hover for the last problem) and whose rail icon gets an alert dot. A manual login that works, Clear state, Expire now, a state edit or saving the profile also clears the backoff (runtime only). Live extraction updates values but not the expiry: login on demand still runs when the login's TTL ends. Several profiles matching one request log one WARN per set of profiles.

**When the session is not ready** (Live traffic, Auth Provider and standalone profile): a profile that can log in is not ready when its login on demand failed, logins are backing off or paused and the stored session has expired, or an injection rule has no value. Default **Corestra response**: Burp gets `HTTP/1.1 503` with `Corestra: session 'Alice' not ready (login failed: …)` and an `X-Corestra-Blocked` header, and nothing reaches the target, so the captured or stale identity is never sent. **Drop** drops the request; **Send anyway** sends it as it is (the old behaviour) with a WARN. Profiles without authentication (plain injection/extraction, e.g. General picking a token up from Proxy traffic) are never stopped. A session still valid by its expiry keeps being used while re-logins back off.

**`X-Corestra-User` never falls back to General.** A request naming a user is served only by that user's profile, even when another profile's scope (e.g. Burp target scope) also matches. If preparing its session fails, the not-ready policy applies (default 503) instead of sending it with the captured identity. A live request naming a user that no enabled profile matches gets the same Corestra 503 (`no session for X-Corestra-User: Bob (session 'Bob' is off …)`, or `does not take INTRUDER requests`, or `no Session profile matches …`) and a WARN with the value. Flowise runs and Manual Testing actors on **Session Handler scope / selection** stop the same way: the request is not sent, the run fails with that reason and the Log has it (an Auto Trigger whose prerequisite step names such a user stops the live request). Requests naming nobody are not affected. They also stop when that user's profile is on but its session is **not ready** (login failed, Auth Profile or Provider off), whatever the provider's live-traffic choice is; a Flowise request naming nobody is then still sent, with a WARN. When it names a disabled profile, the **Sessions** view offers **Enable** for it. Every copy of the header is removed before a request leaves.

**PwnFox colours.** **PwnFox colours…** (Session Handler, next to **Send with session…**) maps each PwnFox container colour (blue, cyan, green, yellow, orange, red, pink, magenta) to an Auth Profile. A request from a mapped container (`X-PwnFox-Color`) uses that Auth Profile's linked Session profile (found by link, so a renamed profile such as "admin (2)" still works) and never falls back to General (same 503 when that user is off or has no linked profile). A container sends the colour to every site it opens, so the session is added only when the request is in Burp's target scope or matches the profile's own non-header conditions (e.g. its login hosts); other hosts get no session (DEBUG line). An explicit `X-Corestra-User` wins. An unmapped colour is logged once at WARN and the request uses the normal scope. `X-PwnFox-Color` is always removed before a request leaves. Stored per project.

**Why this session.** The **Sessions** view (rail) has a **Sessions | Why this session** switch. **Why this session** lists the last 200 live requests Session Handler looked at, newest first (runtime only, never saved; **Clear** empties it): time, tool, request, the session used (`Source ⇄ Target` when bound, `none`), why (`X-Corestra-User: Bob`, `PwnFox green → X-Corestra-User: Bob`, `scope: Host ~ ^api$ · rule 'Admin'`, `General (no other profile matched)`, `Send with session: chosen in the dialog`, `no session profile matches this Proxy request`, `live session handling is paused`) and the outcome (`sent with session`, `stopped: Corestra 503 (…)`, `dropped (…)`, `sent anyway: session not ready (…)`), plus the response side (`session lost, re-login, resent`). **Show** filters by session (or **No session**). Selecting a row shows the reason, the injection rules that ran and the ones that changed nothing (with why), and the request as Corestra sent it and the response in Burp editors. Corestra's own sends (Flowise, Manual Testing, Access, resends) are not listed.

**Strip captured identity** (Auth Provider → Live traffic, off by default): before a linked user's session is injected, cookies, headers and query parameters the request was captured with (the names the provider's rules set plus usual session names such as `PHPSESSID`, `token`, `Authorization`, and the login cookies of common platforms: `.ASPXAUTH`, `.AspNetCore.Cookies` with its `C1`, `C2`… chunks, `.AspNet.ApplicationCookie`, `FedAuth`, `rtFa`, `LtpaToken`/`LtpaToken2`, `MYSAPSSO2`, `wordpress_logged_in_*`, `wordpress_sec_*`; CSRF, load-balancer, WAF and preference cookies stay) are removed, so a request captured as Alice and sent as Bob does not keep Alice's cookies. Provider rules that inject into Body JSON, Body form or Path (old data) change no request, in Access Testing either; Session Handler logs one WARN per such rule and sends with the other rules (Manual Testing and bound sessions included). Every step is recorded in the **Log** tab under the live request's trace (`L-<message id>`): the failure rule that matched, the re-login and its auth flow, and whether the request was resent or why not. When this re-login breaks a running Manual Testing lane, the lane's error names it as the cause. A failure page is never used as a source for session extraction rules. The resend goes directly (not through the Proxy pipeline send mode) and, because it is Corestra-origin traffic, it is not processed again by the Session Handler or Auto Trigger. Proxy/Repeater history still shows the original request; the delivered response is the resent one.

Configure keep-alive's independent **Success** and **Session Expired** rules in the provider's **Keep-alive** tab. Timeout/network/unknown failures keep state unchanged and retry with backoff; only an explicit expiry match permits re-authentication. The keep-alive step needs its own `auth.*` injection rules. **▾ → Keep-alive** runs the keep-alive flow immediately (it never logs in); **Run Auth Now** continues to run the original authentication policy. See [Keep-alive setup for one or multiple actors](guides/KEEP_ALIVE.md).

**Live extract** (Auth Provider tab): extract rules (side, type, selector, `auth.` key) run on every response the Session Handler handles for a linked user of that provider, after the failure rules, and store matches as `auth.<key>` of that user, for example a cookie or token the server rotates in ordinary responses. No match or an empty value keeps the old value. Only responses of the current authentication generation are used, so a response sent before a re-login cannot overwrite the new token. Live extract is not used by Access Testing runs. Right-click the table to add a cookie, header or JSON path rule.

**CSRF tokens** (Auth Provider drawer → Live traffic, off by default): turn on **Keep CSRF tokens fresh** and check **Token fields** (field and header names; **Add common names** adds the usual ones). Corestra then remembers the tokens each linked user's session receives (HTML inputs and meta tags, JSON, response headers, the `XSRF-TOKEN` and `csrftoken` cookies) and puts them into that session's live and Manual Testing requests, only where the field already exists (query, form, JSON, multipart, header). A received token that was not sent yet stays, and a browser request (Proxy) keeps any token this session received; otherwise the token of the form that posts to the same path (best with the same query and `_method`) comes first, then a page-wide token, then another form's token (a guess: not for browser requests, nor when the app uses a token per form or action), then the cookie. When the same token was seen in several places it is one token for the whole session, and the newest one is used; a token that came back after another one is reusable, so it stays until its own page has a new one. The CSRF cookie of the token's page (`csrftoken`, `XSRF-TOKEN`, `.AspNetCore.Antiforgery.*`…) replaces the one in the request; a missing cookie is never added. An injection rule on the same field or cookie wins. Corestra never requests a page: open the page or run the step that brings the token first. Without a known token the field goes out as written, with a WARN in the **Log** and, for live traffic, `1 not applied` in **Why this session**. **To test a wrong or another user's token**, add the request header `X-Corestra-Csrf: keep`: the fields go out as written and the header is removed. An empty value, a deleted field, or a field that is there twice in one place (query, body) with different values is left alone. A token in the query of a browser request stays as the browser wrote it. Burp and Manual Testing show the request as typed, so when a token was replaced the response gets the header `X-Corestra-Csrf: replaced _token from /form; …` (Repeater, Intruder and Manual Testing also show why a field was left; Scanner gets none). Intruder and Scanner payloads in a CSRF field are overwritten without `keep`. Not used by Flowise, steps run by Auto Trigger, Access Testing (including **Test this request as other actors…**), Shadow replay, WebSocket as actors, or standalone profiles: there a request keeps the captured user's token, so a 403/419 may be the CSRF check, not access control. Tokens inside a `<script>` or a `data-*` attribute, built by JavaScript, placed in the path, or given by a page of another host are not used. Tokens are kept per host and port (80 and 443 count as one), and forgotten when the session changes (login, refresh, Take session for, Clear, Expire now, edited state, failed keep-alive) and on Burp restart. See [CSRF tokens (Vietnamese)](guides/SESSION_RENEWAL.md#csrf-token-tự-cập-nhật).

During a Session Handler renewal, matching requests wait until authentication finishes, then render all injection rules from the latest state. Linked provider rules and local overrides use the same Auth Profile snapshot, so cookies such as `JSESSIONID` and `token` are injected together. Internal login traffic through Proxy Pipeline is excluded from live session extraction even after its internal marker header is removed. Responses from requests sent before renewal cannot overwrite the new state. Responses without a tracked outgoing request (including expired or evicted tracking entries) are forwarded without extracting session values.

Refreshing authentication does not rebuild application form or transaction context. A queued request can still contain page IDs, processor IDs, or hidden fields from the previous session even when its cookies are correct. Use a setup flow to obtain those fields with the current authentication before sending the target. See [Session renewal and stale form context](guides/SESSION_RENEWAL.md) and [Auto Trigger profile inputs](guides/AUTO_TRIGGER_INPUTS.md).

Linked mode shares credentials, token/cookie state, provider login/refresh/validate flows, TTL, and injection rules with Access Testing. **Clear State** clears the linked actor's auth state while preserving credentials. **Standalone Flow (legacy)** remains available for existing projects and specialized session-only flows.

### Retry rate-limited or WAF-blocked live requests

The **Global Retry** view (icon rail, Ctrl+Alt+G) retries or flags responses on live Burp traffic from Proxy, Repeater, Intruder and Scanner. It is disabled by default; tick **Enable global retry** and **Save** (or Ctrl+S). While the form holds edits not saved yet, the view shows a **Not saved** pill and Esc or a click outside only hides it, keeping the edits.

- **Profiles** (left list) are tried top to bottom; the first enabled profile that covers a request handles it. Coverage: tools, Burp target scope, host regex (full match), path regex (searched, includes the query) and methods. Each profile also has its own waiting limits: max retries, backoff (`base × multiplier^attempt`, capped per wait), Retry-After, a per-request wait budget and host cooldown. Put host- or path-specific profiles above a catch-all one.
- **Rules** in a profile are tried top to bottom on every response, including each resent one. The first match decides: **RETRY** waits and resends; **STOP** delivers the response as-is (for example a permanent application 403 or a WAF signature block). No match delivers the response unchanged. A rule can override the delay (fixed ms) and max retries, and can set a Burp highlight colour.
- **Conditions** in a rule: conditions with the same group number are AND-ed; groups are OR-ed; **Not** inverts one condition. Sources: status, response header, status line + headers, body, full response, JSON path, body length, request method, path and request header. Operators match Flowise conditions (equals, contains, regex, IN, numeric comparisons, exists). Text and regex ignore case unless **Case** is ticked. The rule editor shows the combined expression, e.g. `(status = "403" AND header[Server] contains "cloudflare") OR (status = "403" AND json[error.code] = "FORBIDDEN")`.
- **Presets** add starting-point rules: 429/503, Retry-After present, Cloudflare rate limit (fixed 10 s), Cloudflare challenge, Cloudflare WAF block, AWS WAF / CloudFront, Akamai, Imperva, F5 ASM, 502/504 and an application-403 catch-all. Block and challenge presets STOP and highlight, because resending returns the same page. Signatures vary between deployments, so check them in **Test**.
- **Test** evaluates a pasted raw response against the current form (saved or not) and explains which profile and rule would apply and how long the first wait would be. Nothing is sent.

The Burp tool receives the final response; history still shows the original request, and the response notes record what happened, e.g. `Corestra retry [API]: 2 resends (rule 'Rate limited'), waited 3.0s, final status 200 - recovered` or `Corestra retry [API]: rule 'Cloudflare WAF block' - stop, not retried`. Resends go directly (not through Proxy Pipeline) and are Corestra-origin traffic, so Session Handler and Auto Trigger do not process them again; they appear in Logger as Extensions traffic. Global retry runs before the Session Handler, so a session-lost response after retrying still triggers re-login. The configuration is stored with project settings (export/import carries it); projects saved with the earlier single-policy format are migrated into one "Default" profile.

Limits: requests that get no response at all (timeouts, dropped connections) cannot be retried. Scanner is excluded by default because retry waits add to measured response time and can cause false positives in time-based checks. Retrying non-idempotent methods on `5xx` can repeat a side effect — restrict methods or use a separate profile. See [Global retry](guides/GLOBAL_RETRY.md).

### Profile variables: read any profile in any request

`{{profile.<name>.<key>}}` reads the stored value of the profile with that name, whatever session the request uses, so one request can mix several users: `{{profile.alice.auth.token}}`, `{{profile.alice.credentials.password}}`, `{{totp:profile.alice.credentials.otp}}` (Auth Profile), `{{profile.alice-card.data.cardId}}` (Data Profile "Alice card"), `{{profile.api.session.token}}` (standalone Session profile). Names are lower case with `-` for every other character. It never logs in and never writes; an expired session's value is sent with a WARN in the Log. A missing value, a disabled profile or two profiles with the same name stop the send: the step fails in Flowise and Manual Testing, live requests get a Corestra `503`.

Flowise and Manual Testing always fill them. **Project > Variables** controls live traffic. Repeater and Intruder are on. **Render variables in Proxy traffic** is the master switch for every `{{variable}}` in Proxy requests, `{{credentials.*}}`, `{{auth.*}}`, `{{session.*}}`, `{{totp:…}}` and `{{runtime.*}}` included. It is **off** by default (they are sent as written); when on, you pick the kinds (Profile, Credentials, Auth, Session, Runtime) and limit it to Burp's target scope or a host list, because any page or app using the proxy can write a placeholder into its own request. `{{profile.alice.credentials.password}}` needs both Profile and Credentials. Injection rules are not affected. The **Sessions** view has a quick switch and tells you when and why Proxy left a placeholder unfilled. Percent-encoded placeholders in URLs and forms work too (in Repeater and Intruder only `{{profile.…}}`). Proxy history shows the request as received; Logger shows what was sent. Access Testing and Auth Provider login flows do not support them. In Repeater, **Ctrl+Alt+V > Any profile** lists them. See [Transforms](guides/TRANSFORMS.md).

### Shadow replay (replay live traffic as other actors)

The **Shadow** view (icon rail, two-person icon) replays requests you make through Burp as other actors and lines up the responses, like Autorize but with Corestra's Auth Profiles. It is **off** by default.

1. **Settings**: tick the actors to replay as (Auth Profiles; **Add Anonymous ▾** adds an Auth Provider's Anonymous profile, which sends the request with the auth removed), the tools (default **Proxy** only), the scope (**Burp's target scope** or a host list, `*.example.com` also matches `example.com`), the methods (default GET, HEAD, OPTIONS; ticking POST/PUT/PATCH/DELETE asks first, because every captured request of that method is sent again once per actor), skip rules (extensions and response content types of static assets), compare ignore rules (Manual Testing Compare format, built-ins always apply) and the throttle: the same method + path template + body is replayed once per window (ids in the path and query values do not count), queue size (a full queue drops new requests and counts them), concurrency and a delay between two sends to one host. **Save** (Ctrl+S); unsaved edits show **Not saved**.
2. Turn the **Shadow replay** switch on and browse.

Each replay logs the actor in when its state is missing or stale (as Access runs do), removes the captured identity (the provider's header/cookie/query names, the actor's own state names and well-known ones such as `Authorization`, `X-Api-Key`, session cookies), applies the actor's auth (provider rules, manual headers/cookies, AWS SigV4 last) and removes `X-Corestra-User` and `X-PwnFox-Color`; when that changed the body, `Content-Length` is recomputed. Replays go straight to Burp (never through Proxy Pipeline), as Corestra traffic: Session Handler, Auto Trigger, Watch and Shadow itself never process them; Logger lists them as Extensions traffic. Live traffic is never changed or delayed.

**Results**: one row per original request, newest first: method, URL, original status · length, then one column per actor: `=` same status and equal body after the ignore rules, `≈` same status class but another body, `≠` another status class, `!` not sent (the reason is in the tooltip and the detail line), `…` waiting. There is no automatic verdict and no Burp issue: an `=` for a user who should not see the data is what you check. Filters: host, actor, **Only same as original**. Selecting a row shows the original and the chosen actor's request/response side by side in Burp editors. Right-click: **Send to Repeater…** (original or any actor's request), **Send to Manual Testing…**, **Remove**, **Clear all**. The header shows queued, running, replayed and dropped counts and **Pause/Resume** (paused replays wait in the queue). The rail count is the number of rows added since you last looked.

If Burp's "Authentication required" prompt appears while replaying (a `401` asking for Basic/NTLM credentials), see [Troubleshooting](#24-troubleshooting): the replay waits until it is closed. Memory only: at most 1,000 rows and 64 MB, oldest removed first; bodies are stored up to 256 KB each (the length column still shows the full size). Nothing is saved with the project; the settings are saved with project settings. A project import never switches Shadow on: imported settings land switched off, and the preview warns when they replay methods beyond GET/HEAD/OPTIONS or tools other than Proxy. See [Shadow replay](guides/SHADOW_REPLAY.md).

### Open a WebSocket as actors

Right-click a WebSocket upgrade request (Proxy HTTP history, Repeater…) or a message in **Proxy > WebSockets history** → **Corestra → Open this WebSocket as actors…**. A drawer opens (it stays when you switch tabs): tick the actors (enabled Auth Profiles; Anonymous profiles start unticked) and press **Connect**. For each actor the upgrade request is prepared like a Shadow replay (login if needed, captured identity removed, the actor's auth added, `X-Corestra-User` removed) and Burp opens one socket with it (`createWebSocket`, the whole request including headers and cookies). Type a message and **Send to all**: it goes as one text message to every open socket. Placeholders are filled with **each actor's own value** when it is sent: `{{auth.token}}`, `{{credentials.user}}`, `{{totp:credentials.otp}}` (a code already used waits for the next one, usually up to 30 s; actors are sent one after another, so those sharing a secret, or all using the same `{{totp:profile.<name>.…}}`, wait one period each: 3 actors, up to 3 periods), `{{runtime.uuid}}`, `{{profile.<name>.<key>}}` (a named profile: the same value for every actor), all with pipe transforms such as `{{auth.token | jsonEscape}}`; **Insert variable…** (or the insert-variable hotkey, Ctrl+Alt+V) lists them. So for an app that logs in with the first message, type `{"type":"auth","token":"{{auth.token}}"}` instead of pasting one user's token. The box keeps the placeholders, each column shows the text really sent. An actor with a missing value or a failed transform is not sent the message: its column says which placeholder and what to do, the others still get it, and the line under the box counts both (Anonymous has no `auth.*` or `credentials.*`). Values are read at that moment, so a new login is used; an expired one is sent with a note. A value with a quote or line break in a JSON message breaks the JSON: the message is still sent, with a note in that column; write `"{{credentials.name | jsonEscape}}"`. Text starting with `{{auth.`, `{{credentials.`, `{{runtime.`, `{{profile.`, `{{data.`, `{{session.` or `{{totp:` is always read as a placeholder (`data.*`/`session.*` only through `{{profile.<name>.…}}`), so one that cannot be read is not sent; other `{{…}}` text (e.g. `{{7*7}}`) goes out as typed. One column per actor lists what was sent (→) and received (←) with the time; binary frames show as hex. A socket that did not open shows why (login failed, `Burp could not open the WebSocket: connection failed (server answered 403 Forbidden)`, …; the column title tooltip shows the request sent). **Reconnect** closes and reopens, and the log goes on below a `reconnected` line; a click outside only sets the drawer aside while sockets are open; **Close sockets** or **Close** ends them all. Memory only (2,000 messages per actor), nothing is judged. Limits: Burp attaches Corestra's message handler right after the socket opens, so a message pushed in that instant can be missed; only text messages are sent. See [GraphQL and WebSocket](guides/GRAPHQL_WEBSOCKET.md).

### Log

The **Log** view (icon rail, Ctrl+Alt+N) is Corestra's single runtime log. Nothing goes to Burp's Extensions output any more.

- **Levels:** ERROR, WARN, INFO, DEBUG. **Record:** sets the lowest level kept (saved in Burp's user preferences, default **Info**). Info records what Corestra did: live re-logins and resends (or why not), auth flow runs with their purpose and trigger, Manual Testing lane runs and refused sends, Global Retry resends, Auto Trigger runs and stopped requests, Watch probes, scheduled refreshes, Access runs and failed flow runs. **Debug** adds every Session Handler decision per request (profile chosen or why skipped, rules applied, generation, live-extract keys), per-step flow details and stack traces; turn it on while you reproduce a problem.
- **Traces** link a cause to its effects: `L-<message id>` for a live Burp request, `M-n` Manual Testing run, `F-n` Flowise run, `A-n` Access run, `S-n` scheduler job, `T-n`/`W-n` Auto Trigger/Watch. A re-login started by a live request, and its auth flow, carry that request's trace. Right-click a row → **Show trace <id>** filters to the whole chain; **Copy trace** copies it oldest first as text.
- Columns: time, level, area, source, message, trace, **×N** (identical consecutive entries collapse). Filter with **Show**, **Area**, **Search** (message, source, details, trace) or the trace chip. The pane below shows the details: tool, method and URL, message id, profile/actor, matched rule, generation, injected values.
- A dot on the Log icon marks new ERROR and WARN entries; its tooltip gives the count. Values are shown raw, like the rest of the UI.
- In memory only: the newest 5,000 entries (16 KB per message, 32 KB of details), never saved with the project; **Clear** empties it (asks first).

See [Log](guides/LOG.md).

## 6. Scoped Variables

Corestra uses scoped placeholders:

```text
{{env.baseUrl}}
{{auth.accessToken}}
{{data.accountId}}
{{scenario.confirmToken}}
{{runtime.uuid}}
{{legacy.someOldVariable}}
```

Recommended scopes:

- `env.*`: Environment values such as `baseUrl`, tenant, region, or application version.
- `auth.*`: Tokens, CSRF values, session identifiers, and auth state.
- `data.*`: Stable business object values owned by a Data Profile.
- `scenario.*`: Runtime values produced by setup flows.
- `runtime.*`: Generated values such as `uuid`, `timestamp`, `epoch`, `isoTime`, `nonce`, `randomAlnum.N`, `randomHex.N`, `randomDigits.N` and `randomInt.MIN.MAX` (one value per request; see Dynamic values above).
- `legacy.*`: Compatibility fallback for imported or older unscoped names.

Prefer explicit scoped placeholders. They make test rows easier to debug and avoid ambiguous substitutions.

To get a placeholder without typing it, select a row and press **Ctrl+C** (Cmd+C on macOS); **Ctrl+Shift+C** copies the row's value. This works in Auth Profile credentials (`{{credentials.key}}`), state variables/headers/cookies (`{{auth.key}}`, `{{auth.header.key}}`, `{{auth.cookie.key}}`), TOTP (Ctrl+C = current code, Ctrl+Shift+C = `{{totp:credentials.key}}`), Data Profile values (`{{data.key}}`), the template preview Env/Scenario/Legacy tables, Manual Testing Variables (`{{key}}`), and Flowise extract rules (Ctrl+C = `{{targetVariable}}`, Ctrl+Shift+C = selector). Both commands are also in the right-click menu. While a cell is being edited, Ctrl+C copies the editor's selected text instead.

## 7. Authentication: Auth Providers

Open **Corestra > Authentication > Auth Providers**.

An Auth Provider defines how Corestra obtains and applies authentication material.

Shortcut: right-click a flow tab in **Flowise** > **Create Auth Provider from Flow…**. The same editor opens with that flow selected as the **Login Flow** and the flow name as the provider name; finish the remaining fields and save. The item is disabled while an Access plan is running.

### New provider from template (OAuth 2.0 / OIDC)

**+** (or right-click the list) > **New provider from template…** generates a ready provider and its Flowise flows; nothing is sent until a login runs. Fill **Token endpoint**, **Client id**, **Client secret** (empty for a public client), **Scope**, **Audience** (optional) and **Client authentication** (`HTTP Basic header` or `in the body`). **Issuer** + **Discover** sends one GET to `<issuer>/.well-known/openid-configuration` and fills the token and authorization endpoints; an endpoint on another host than the issuer's shows a warning naming both hosts (check it before logging in).

Every template creates: a login flow (one token request whose parameters are Flowise inject rules), extractors `access_token → accessToken`, `refresh_token → refreshToken`, `id_token → idToken`, `expires_in → expiresIn` (the expiry of the Auth State), the injection `Authorization: Bearer {{auth.accessToken}}`, the success rule "`accessToken` extracted" and the failure rule 401 (tick **Session lost on … also 403** only when the API answers 403 for an expired token: a correct 403 denial would otherwise log in again and resend). The client id/secret, scope, audience and redirect URI are the flows' **default variables** (Flow settings > Variables); an Auth Profile credential with the same name (`client_id`, `client_secret`, …) overrides them for that actor. Everything stays editable afterwards.

| Template | Flows | Auth Profile credentials |
| --- | --- | --- |
| Client credentials | Login (`grant_type=client_credentials`) | none, or `client_id` / `client_secret` to log in as another client |
| Resource owner password | Login (`grant_type=password`) + Refresh | `username`, `password` |
| Refresh token (rotating) | Login (`grant_type=refresh_token`) | `refreshToken` = the first token; each login stores the newest one in Auth State and uses it next time |
| Authorization code + PKCE | Login + Refresh | Cookie mode: `idpCookie` (the IdP session cookie); Paste mode: none |

Authorization code + PKCE also asks for the **Authorization endpoint** and **Redirect URI**, and how to get the code:
- **IdP session cookie**: step 1 sends the authorize request (`response_type=code`, `state`, `code_challenge={{pkce.challenge}}`, `S256`) with `Cookie: {{idpCookie}}` and reads `code` from the `Location` header; step 2 exchanges it with `code_verifier={{pkce.verifier}}`. The IdP must redirect straight back (session and consent already exist); redirects are not followed. To log in to the IdP first, capture those steps before step 1 and extract the cookie into `idpCookie`.
- **Paste the redirect URL**: each login shows a prompt with this run's authorize URL; open it in a browser, sign in, then paste the address you land on (or only the code). The refresh flow keeps you from being asked again until refreshing fails.

Request bodies may contain literal `}}` (nested JSON such as `{"user":{"meta":{}}}`); only real `{{...}}` placeholders are checked, so such login flows save and run exactly as they do in Flowise.

When adding or editing a provider:

1. Enter a provider name.
2. Enable or disable the provider.
3. Select the **Login Flow** from the dropdown.
4. Select the **Refresh Flow** from the dropdown if refresh is supported.
5. Select the **Validate Flow** from the dropdown if Corestra should check auth state before refreshing or logging in.
6. Choose a fallback policy.
7. Choose a target retry policy.
8. Set **Auth State TTL**. This fallback lifetime prevents login from running for every target when the server does not return expiry metadata. Extracted `expiresAt` (epoch milliseconds), `expiresIn`, or `expires_in` takes priority.
9. Review **Flow Contract**. It lists required inputs, the Auth State keys produced by enabled extractors, and configuration errors or warnings. Extractor outputs should be unscoped (`accessToken`); their provider form is shown as `{{auth.accessToken}}`.
10. Configure injection rules. The editable **Value Template** selector is populated from selected-flow extractors. **Generate from flow** adds conservative Bearer, Cookie, and CSRF suggestions without replacing existing rules; review their variable and cookie/header names.
11. Configure success and failure rules.

The Login, Refresh, and Validate controls list flows already created in Flowise. Use **None** when a policy does not need that flow.

**Produced Auth State** is the declared contract derived from enabled extractor rules. It does not mean that every extractor matched the latest live response. Only successful runtime extractions are written to the selected Auth Profile's State.

Corestra accepts legacy extractor names such as `auth.accessToken` and normalizes them to `accessToken` when Auth State is updated. Flow Contract reports these names as warnings. **Fix auth.* extractor names** performs an explicit atomic cleanup on the selected auth flows and updates later Flowise injection references; ambiguous collisions are skipped. If both forms are returned together at runtime, the canonical unscoped name takes precedence.

Typical provider setup:

- Login Flow: a flow that sends credentials and extracts unscoped Auth State keys such as `accessToken`, `sessionId`, and `csrfToken`.
- Refresh Flow: a flow that uses `auth.refreshToken` or cookies to obtain a new access token.
- With REFRESH_THEN_LOGIN, missing refresh inputs skip the refresh flow before any request is sent and fall back to login. Outputs listed by Flow Contract are declarations, not acquired state. Login must extract the exact key consumed by refresh; `refresh_token` is different from `refreshToken`.
- Validate Flow: a low-impact request that confirms the current auth state is still valid.
- Injection rule: inject `Bearer {{auth.accessToken}}` into the `Authorization` header.
- Rules: each row has **Group**, **Type** (`STATUS_CODE`, `HEADER`, `BODY`, `JSON_PATH`, `FULL_RESPONSE`, `BODY_LENGTH`, `VARIABLE` = a value the auth flow extracted), **Selector** (header name, JSON path or variable), **Operator** (`EXISTS`, `NOT_EXISTS`, `EQUALS`, `NOT_EQUALS`, `CONTAINS`, `NOT_CONTAINS`, `MATCHES_REGEX`, `IN` comma list, `NUMERIC_GT/GTE/LT/LTE`), **Value**, **NOT** and **Aa** (pressed = match case, off = ignore case). Group `alone` rows count by themselves; rows sharing a number 1-20 must all match (AND); any lone row or whole group matching counts (OR). Failure rules also have **Applies to**: `ANY`, `AUTH_FLOW` (only the login/refresh/validate response) or `TARGET` (only target/live responses). Rules from older versions keep their meaning and are stored unchanged until edited; an invalid rule never matches and is listed in the run warnings.
- Success rule: status code is 200, or body contains a success marker; better, one group of status `IN 200,201` + `VARIABLE auth.accessToken MATCHES_REGEX ^.+$`.
- Failure rule: status code 401, or body contains an auth error code (403 only when the app uses it for expired authentication; new rows and the "session lost" offers default to 401). Failure rules are checked against Access Testing/Race target responses and, for Session Handler profiles linked to this provider, against live traffic; the Target Retry Policy decides what happens next. Every type except `VARIABLE` works on target/live responses (a `VARIABLE` row never matches there); use **Applies to** `AUTH_FLOW` for login-page errors such as "Invalid password" so they are not checked on API traffic.

Provider injection currently supports headers, individual cookies, and query parameters. Put auth values required in a JSON/form body or path directly in an Access Template as `{{auth.variableName}}`, or use a Flow Target with Flowise injection rules.

Use `403` as an auth failure signal only when the application truly uses it for expired authentication. If `403` means a correct authorization denial, adding it as an auth failure rule can cause an unnecessary refresh/login and retry. When the final target response (after the retry, or with `NO_RETRY`) still matches a failure rule, the row verdict is `REVIEW` "Actor session invalid": a dead session never counts as a correct deny. A manual actor that gets `401` on a DENY row is `REVIEW` too. On a DENY or READ_ONLY row a `403` that only a status-code rule matches is taken as the expected deny, not a dead session; a body or header rule that also matches (e.g. "token expired") still makes it `REVIEW`.


**Whoami check (Check > Whoami).** An optional raw request (e.g. `GET /api/me HTTP/1.1` plus headers) and **Target** (`https://host[:port]`; empty = the full URL on the first line or the `Host` header). It is sent as the actor: this provider's injection and the actor's Auth State are applied, `{{auth.*}}` / `{{credentials.*}}` are rendered. **Whoami succeeded** cards work like success rules; with no card any 2xx passes. When set, the Access pre-run actor check sends it instead of the validate flow (logging in again once when it fails). **▶ Check now as** an Auth Profile saves the provider, logs that profile in when needed, sends the request and shows the status, the reason and the start of the body (also in the Log). Clear the request to remove the check.
Do not store real production credentials in shared exports: a project export contains every value.

## 8. Authentication: Auth Profiles

Open **Corestra > Authentication > Auth Profiles**.

Create one Auth Profile per actor:

- `alice-user`
- `bob-user`
- `branch-manager`
- `tenant-admin`
- `anonymous`

For each profile:

1. Select a provider, or use manual auth.
2. Set the role label.
3. Put per-user login inputs such as username, password, device ID, or login hash in **Credentials**. Auth flows read them as `credentials.username`, `credentials.password`, and similar keys.
4. Use **Auth Variables**, **Headers**, and **Cookies** for existing cached/manual auth state. Editing a profile preserves its credentials and cached expiry.
5. Keep profiles enabled only when they should be considered by matrix generation and plan runs.

Role labels are used by matrix generation strategies such as owner-vs-others, maker-checker, cross-role, cross-tenant, and cross-branch.

## 9. Access Testing: Data Profiles

Open **Data Profiles**.

Create Data Profiles for owned objects:

```text
Owner auth profile: alice-user
Values:
accountId = acct-alice-001
customerId = cust-alice
tenantId = tenant-a
branchId = branch-01
```

Create equivalent objects for other users and roles. This allows Corestra to generate comparisons such as:

- owner accessing own data
- same-role peer accessing another user's data
- cross-tenant actor accessing data outside their tenant
- cross-branch actor accessing another branch's data
- admin access requiring review

Use stable values. Avoid values that expire quickly unless a setup flow refreshes them.

## 10. Access Templates

Access Templates are target requests used by Access Testing.

Create templates in several ways:

- Convert a FlowStep to an Access Template.
- Add a FlowStep directly as a Matrix Target.
- Import OpenAPI 3.x or Swagger/OpenAPI 2.0 (JSON or YAML).
- Import Postman Collection v2.1 JSON.
- Add a manual template.

Imported templates are disabled by default and must be reviewed before use.

Template review checklist:

- Confirm method, scheme, host, port, path, headers, and body.
- Confirm placeholders use the correct scopes.
- Remove or replace hard-coded secrets.
- Mark operation metadata correctly:
  - `READ_ONLY` for safe reads.
  - `STATE_CHANGING` for create, update, delete, transfer, approve, submit, or similar actions.
  - `CONSUMABLE` for one-time or irreversible operations.
- Preview with representative auth and data profiles.

**GraphQL templates.** Corestra reads GraphQL over HTTP (JSON `{query, operationName, variables}`, a JSON array batch, `application/graphql`, GET `?query=`) wherever it decides which request this is: Session Handler scope and Auto Trigger rules (**GraphQL operation**), the Manual Testing Compare step column (`POST /graphql · mutation UpdateUser`, plus a "GraphQL operation identical/differs" line in the pair detail) and Insights (a mutation is state-changing, a query read-only; ids in `variables` are found, also when variables are a JSON string or in a GET query). Right-click a template:

- **Split GraphQL batch into one template per operation**: a batch body becomes one template per operation, added after it (`<name> · mutation X`); the batch template is kept.
- **GraphQL alias variants…**: pick a root field and one of its arguments, then values (one per line, or pick a Data Profile key to list that key's value from every Data Profile). One template is added: the field stays first, then one aliased copy per value (`v1: user(id: 7) { … } v2: user(id: 8) { … }`), the classic GraphQL IDOR / rate-limit bypass in a single request. Whole numbers are written as numbers unless the argument was a string literal.

Both keep `{{placeholders}}` (also unquoted ones such as `{"id": {{data.userId}}}`), the HTTP version and headers, and send nothing. See [GraphQL and WebSocket](guides/GRAPHQL_WEBSOCKET.md).

## 11. Import OpenAPI or Postman Templates

Open **Access Testing > Templates** and click **Import Templates**.

Supported formats:

- OpenAPI 3.x JSON or YAML
- Swagger/OpenAPI 2.0 JSON or YAML
- Postman Collection v2.1 JSON
- Auto-detect for all of them

OpenAPI: local `$ref`s (`#/components/...`, `#/definitions/...`) are followed; external ones (`other.yaml#/...`) are listed as warnings and left out. Header parameters become headers and cookie parameters one `Cookie` header, all as placeholders (`Accept`, `Content-Type` and `Authorization` parameters are ignored: the auth provider sets auth). The body uses JSON when the operation offers it, else a urlencoded form, else the first content type; with no example it is built from the schema (recursive schemas stop at the repeated `$ref`). JSON number and boolean fields get typed placeholders such as `"{{legacy.amount|number}}"`, which render without quotes (`100`, not `"100"`).

Import steps:

1. Choose the import format or use Auto Detect.
2. Select the source file.
3. Set default scheme, host, port, and optional base path.
4. Keep **Disabled by default** enabled unless you have a controlled reason not to.
5. Choose placeholder generation options.
6. Confirm to parse.
7. Review the preview table.
8. Leave unsafe or unclear templates unchecked.
9. Save selected templates.

Variable mapping examples:

- A `{{baseUrl}}` (or any variable) in the URL host is resolved from the collection's own variables (`variable` array); a base URL value brings its scheme, port and base path. With no value, the import defaults are used and a warning names the host. `url.port` is kept.
- `{{token}}` becomes `{{auth.accessToken}}`.
- `{{accountId}}` becomes `{{data.accountId}}`.
- `{{requestId}}` becomes `{{runtime.uuid}}`.
- Postman path variables (`/accounts/:accountId`) become placeholders (`{{data.accountId}}`).
- Unknown variables become `{{legacy.name}}` with a warning.

Postman pre-request scripts, tests, and auth helpers are not executed. Corestra records warnings instead.

## 12. Matrix Rows

Open **Matrix**.

A matrix row combines:

- target template
- target auth profile
- target data profile
- setup config
- expected result
- optional evaluation profile
- optional post-checks
- optional teardown

Expected results:

- `ALLOW`: the actor should be allowed.
- `DENY`: the actor should be denied.
- `MASKED`: the actor may access the response, but sensitive fields must be hidden.
- `READ_ONLY`: the actor may read but should not cause mutation.
- `REVIEW`: policy is uncertain and requires manual review.
- `CUSTOM`: use custom assertions or an evaluation profile.

Generated rows are suggestions. They are not run automatically.

## 13. Generate Matrix Rows

**Shortcut from Burp: Test this request as other actors….** Right-click one or more requests anywhere in Burp > Corestra > **Test this request as other actors…** (or, for an existing template, palette Ctrl+Alt+K > **Test a template as other actors…**). Pick the **Owner** (preselected when the request carries an `X-Corestra-User` header naming an Auth Profile, otherwise you must choose) and the actors to test as (every enabled Auth Profile ticked by default, plus one **Anonymous** row for the owner's provider, which you can change). On OK, Corestra reuses the template captured from the very same request (same source hash) or creates one (without `X-Corestra-User`, enabled), replaces literal object ids with `{{data.*}}` values in a Data Profile owned by the owner (an empty one when the request has no ids), generates Owner vs Others rows for the owner and the chosen actors (owner ALLOW as baseline; same-role peers and Anonymous DENY; admins and other roles REVIEW), runs them one by one exactly like **Run Selected** (request throttle applies) and opens a drawer in Access Testing: one line per actor with HTTP status, body length, verdict and reason; double-click opens that result in **Results**. The template, Data Profile and rows stay for later plans.

Use **Generate Matrix** for suggested rows.

Basic strategies:

- Owner vs Others
- Anonymous Access
- Role Escalation

Advanced strategies:

- Maker Checker
- Cross Tenant
- Cross Branch
- Cross Role
- Object Ownership Variants

Before saving generated rows:

1. Review every row.
2. Edit expected results when policy differs.
3. Confirm setup configuration.
4. Keep generated rows disabled until reviewed.

Duplicate detection uses template, target auth profile, data profile, scenario instance, and setup config.

## 14. Setup and Scenario Variables

Some targets require runtime state, such as a confirmation token or object ID created earlier.

Use setup config:

- `NONE`: no setup.
- `RUN_PREFIX`: run steps before the target step.
- `RUN_SETUP_FLOW`: run a separate setup flow.
- `REUSE_SCENARIO`: reuse an existing Scenario Instance.

Use **Suggest Setup from Flow** when a target uses `scenario.*` variables. Corestra can inspect flow dependencies and suggest a prefix setup when earlier steps produce the required variables.

Scenario variable convention:

- Extract `scenario.confirmToken` to create `confirmToken` in the scenario variable map.
- Target templates can render `{{scenario.confirmToken}}`.

## 15. Evaluation Profiles

Use Evaluation Profiles when status codes are not enough.

Examples:

- HTTP 200 with body error code `ACCESS_DENIED` should count as expected DENY.
- HTTP 200 with body `success: true` should count as ALLOW.
- MASKED responses must not leak sensitive JSON fields.

Indicator types include:

- status code sets
- body contains or does not contain
- header exists
- header value contains
- JSON path equals
- JSON path exists or does not exist
- regex on the body, a header value or any JSON match (`BODY_MATCHES_REGEX`, `HEADER_VALUE_MATCHES_REGEX`, `JSON_PATH_MATCHES_REGEX`; the regex goes in Expected Value and is searched, not anchored)

Deny indicators take precedence over allow indicators.

Bodies are read the way the application sends them: a `Content-Encoding: gzip`/`deflate` body is decoded, and JSON behind an XSSI prefix (`)]}'`, `while(1);`, `for(;;);`) or a JSONP callback is found. When the profile has JSON indicators (or sensitive-field rules on a MASKED row) and the body still is not JSON, a JSON value never counts as "absent": unless a text indicator decides, the verdict is `REVIEW` ("Response body is not JSON").

Row assertions stored on a matrix row (`assertions` in the project JSON) are checked against the target response too: a failed one makes a DENY/READ_ONLY/MASKED row `SUSPICIOUS` and other rows `REVIEW`, like a failed post-check assertion. `CUSTOM` assertions are not checked automatically (a warning says so).

## 16. Post-checks

Use post-checks to confirm whether a side effect happened.

Examples:

- Expected DENY but response is 200: read the object again and verify it was not modified.
- Transfer attempt: verify balance or transaction history.
- Delete attempt: verify the object still exists.
- Create attempt: verify the object was not created.

Post-checks run after the target request only when the target was sent successfully. JSON assertions look at every match: `JSON_PATH_EQUALS` passes when any match equals the expected value, `JSON_PATH_NOT_EQUALS` when none does (a missing path fails both). Regex types: `BODY_MATCHES_REGEX`, `HEADER_VALUE_MATCHES_REGEX`, `JSON_PATH_MATCHES_REGEX`.

## 17. Teardown Flows

Use teardown when setup or target execution creates temporary objects.

Teardown can run after success, failure, or both depending on row configuration. Teardown warnings are added to the result, but teardown should not hide the main target verdict. Once setup has run, teardown also runs (as a failure) when the row stops before or after its target request: auth failure, unresolved variables, or an unexpected error. The teardown actor (`DATA_OWNER` or a fixed profile) is read again and logged in if needed, and its requests carry the provider's injection rules and AWS SigV4 signing like the target request. Post-check actors other than the target actor are read again the same way.

Dry-run mode renders teardown requests but does not send them.

## 18. Dry Run and Plan Safety

Before sending requests to sensitive systems, use **Dry Run / Render Only**.

Dry run:

- renders setup, target, post-check, and teardown requests
- reports unresolved variables
- reports missing auth/data/template/scenario config
- sends zero HTTP requests

Before starting a plan, Corestra shows a safety summary:

- enabled row count
- rows with setup
- rows with post-checks
- state-changing or consumable templates
- invalid diagnostics

Treat state-changing and consumable operations with extra care. Use limited test accounts and non-production data whenever possible.

## 19. Running Tests

Run one row:

1. Select a matrix row.
2. Click **Run Selected**.
3. Review verdict, response details, warnings, and evidence.

Run a plan:

1. Enable the rows you want to run.
2. Optionally enable Dry Run first.
3. Click **Start Plan**.
4. Review the confirmation summary.
5. Start the run.
6. Use **Stop** if needed.

Before the first row of a live plan (not a dry run), Corestra checks each actor of the selected rows once: it logs in when needed, then sends the provider's **whoami** request when it has one (Auth Provider > Check > Whoami), else runs its validate flow, logging in again once if the check fails. Anonymous and manual actors are not checked. An actor that still fails gets a warning toast and a log entry before any row runs, and its rows are recorded `SKIPPED` / `NOT_RUN` with the reason ("actor \"Bob\" failed the pre-run check (login failed: …)") instead of being sent with a dead session. These rows never trip stop-on-first-error.

Plan runs use a snapshot of configuration captured at start. Mid-run edits do not alter queued rows.

**Request throttle.** **Project > Sending & evidence > Request throttle** limits requests per target host: **Max concurrent requests per host** and **Minimum delay between requests (ms)** (time between the starts of two requests to the same host); 0 = no limit, both off by default. It applies to Access Testing rows (setup flows excepted: target, post-checks, teardown), race runs and Manual Testing sends; Flowise, auth/login flows and live Burp traffic are not throttled. Races keep only the concurrency limit, never the delay; a race with more workers than the limit cannot go as one single-packet batch and says so in its warnings ("the request throttle allows N concurrent request(s) per host"). In the **Start Plan** confirmation, **Throttle this run differently** sets other limits for that plan only. While requests wait, the Matrix run bar and Manual Testing's status line show **throttled: N waiting**. The setting is saved in the project.

## 20. Race / Parallel Testing

Use Race Run only for authorized testing of race-condition hypotheses.

Race runs can send multiple target requests with configurable concurrency. Use dry-run first, configure teardown where needed, and avoid production systems unless explicitly authorized.

Each race batch has a worker-completion deadline. Workers that do not finish before the deadline are cancelled and reported as failed, so a stalled HTTP request cannot block the race coordinator indefinitely.

**Send** (race dialog) picks how workers go out. **Single packet** (default): once every worker's request is rendered, each iteration is sent as one parallel batch through Burp's `http().sendRequests` - the single-packet attack on HTTP/2 (all requests complete in one TCP packet, so network jitter does not spread them); on HTTP/1 Burp still sends the batch in parallel (Repeater uses last-byte sync there; the Montoya API does not document how its batch send synchronises HTTP/1). It is used only when all requests go to the same scheme/host/port, **Synchronize start** is on and the project send mode is not *Proxy pipeline*; otherwise the iteration falls back to threads and the race warnings say why. **Threads**: one thread per worker, released together by a start gate; each request is sent on its own, so client-side timing does not mean the server receives them together. Batched requests are marked as Corestra traffic like any other Access send, so the Session Handler never injects the project session into them. The completion deadline applies to the whole batch.

A race is saved as **one result** in Results: the aggregate verdict, a reason with the 2xx count, and one evidence part per worker ("Worker 3 · iteration 1", request and response) under **Race workers**, followed by the post-check and teardown evidence of the after-batch hooks.

**At most N successful (2xx) request(s)** (race dialog; ticked with N = 1 when the template is marked consumable) decides the aggregate verdict: more 2xx responses than N is **Suspicious** ("possible race condition"), whatever each response's own verdict says, so ten redemptions of a one-time coupon on an ALLOW row no longer show OK. Within the limit the race is OK (Error when a worker got no response). Without a limit the race takes the worst worker verdict (Suspicious, then Error, Review, OK).

Teardown runs for **every scenario the race set up**: with the fresh scenario modes each worker's scenario is torn down (post-checks run once, with the first scenario), and scenarios already set up are torn down when a later setup or an iteration fails.

## 21. Results and Evidence

The Results panel shows:

- expected result
- actual verdict
- evaluation reason
- warnings
- request evidence
- response evidence
- post-check evidence
- teardown evidence

Evidence is redacted by default. Raw evidence export should be treated as sensitive and only used when explicitly required.

Access Testing data is written to the Burp project about one second after the last change (a plan or race that saves many times writes once per burst, off the UI) and when the extension unloads. In the project file each result/evidence text (raw request, response, summary) is kept up to 256 KB (262,144 characters) and then cut with a `[Corestra: truncated when saved to the project; …]` marker; the full text stays on screen until the project is reopened. Templates and other configuration are never cut.

The table lists the latest run of each matrix row. Re-running a row keeps earlier runs: **Run** (next to the filter) lists the kept runs of the selected row, newest first (`#3 · time · verdict (latest)`), and shows that run's evidence; the finding draft follows the run shown. The last 5 runs per row are kept, plus the run a saved finding draft was written for, so a re-run never deletes a draft you edited. Deleting the matrix row deletes its runs, evidence and draft.

**Vs owner.** A row's *owner* is the ALLOW row with the same template (or flow target) and Data Profile. The **Vs owner** column compares a result's response with the owner's latest response: `same as owner` or `differs in N fields` (JSON leaves added, removed or changed, headers, status; a non-JSON body counts as one field). DENY rows that got a 2xx are compared automatically; for any other row pick **Vs owner** under the editors and click **Compare with owner**. The view lists every difference (status, body hash, JSON path, header) with the owner's and this result's values; ignored ones stay listed, struck through, and do not count. **Ignore rules…** edits the project's rules (same format and built-ins as Manual Testing Compare, stored separately). **Learn noisy fields** sends the owner's request 3 more times (its setup, post-checks and teardown run too; the runs are not kept as results) and adds every field or header that changed between those identical requests to the ignore rules. The comparison is a fact for you to read: it never changes a verdict.

**Back to Burp** (right-click a result; it acts on the run shown in **Run**):

- **Send to Repeater as…** picks an actor (the row's own first) and opens the row's request, rendered with that actor's current auth state, its provider's injection and AWS SigV4 signing and the row's Data Profile, in a Repeater tab named `Corestra · <row> · <actor>`. Nothing is sent and no login runs: log the actor in first if its session expired. Request-template rows only (flow-target rows run several steps).
- **Add to Organizer** copies the run's evidence (and each race worker or flow step part) to Burp Organizer's Inbox, Notes `[Corestra Access #<key>] <row> · <actor> · run <id>`; the key is the first 8 hex digits of SHA-256(`corestra:access:` + row id), so every run of a row shares it. Sent whatever the project's Organizer evidence switch says, because you asked for it.
- **Create Burp issue…** (Suspicious and Review results only; Burp Professional) asks for name, severity and confidence and adds one issue to the site map: detail = row, actor, expected result, verdict, reason, warnings and post-checks, with the evidence request/responses attached. Corestra never creates issues by itself.

**Retest.** **Retest ▾** (next to Finding draft) → **Save results as baseline…** keeps, under a name, the newest result of every row that ran: verdict, response status and Vs owner summary. Baselines are saved in the Burp project and never edited or deleted (append-only). After a fix, **Retest ▾ → Retest “name”** reruns that baseline's rows one by one (deleted rows are skipped; refused while a plan runs) and opens a drawer listing only the rows that moved: **Fixed** (verdict better: Suspicious → Review → OK), **Regressed** (worse), **Changed** (same verdict but another status class such as 2xx → 4xx, another Vs owner summary, or Error/Not run). Retest checks each DENY row against its ALLOW baseline as a plan run does: a denial whose owner row failed in the same retest is Review, not OK. In a finding draft, **Retest this finding** reruns the owner row, then the draft's row, and appends a `## Retest <time>` section (outcome, verdict, status, Vs owner before → after) to the draft, then saves it.

## 22. Finding Drafts

Use **Create Finding Draft** from a selected result to generate Markdown evidence.

The draft includes:

- suggested title
- affected endpoint/template
- target auth profile
- data profile and owner
- expected vs actual outcome
- evaluation reason
- raw request and response evidence in the Results tab (finding drafts stay redacted; project exports keep every value)
- reproduction steps
- placeholders for impact and remediation

Review and edit before delivering to a client or internal team.

## 23. Project Import and Export

**Export Project** and **Export Flow(s)** write every value as it is: tokens, cookies, credentials, auth state, captured requests and responses. Treat the file as sensitive and share it only with people authorized to receive those secrets. Files are written to a temporary file first and then moved into place, so a failed write never leaves half a file.

**Import Project** and **Import Flow(s)** (either accepts a project file or a flow-only file) open a preview with one row per section: Flowise flows, Manual Testing flows, Authentication and Access Testing, Session Handler profiles, Watches, Project settings. Each row has **Keep** (leave it as it is), **Merge** (add new items, update items with the same id) or **Replace** (the file's items become the only ones), and says what that choice does (new / updated / unchanged / removed counts). Settings Merge keeps your send mode, proxy and switches and merges transform groups, flow groups and Global Retry profiles by name/id. A section the file does not have, or cannot read, is shown with the reason and kept. Values are written as the file has them: when the items a section writes contain `<redacted>` placeholders (a file exported as sanitized by an older version), the preview warns with their count. A Flowise or Manual flow whose id already exists here with other content is added as a copy with a new id, and every reference to it in the file follows the copy (trigger actions, flow groups, Auth Provider login/refresh/validate flows, Access flow targets, Session Handler login flows); an identical flow is skipped. Import is refused while an Access Testing plan or a Manual Testing send runs.

Before writing, Corestra keeps a copy of the sections the import changes in the project: **Undo last import** (Import / Export page) puts them back; changes made since in those sections are lost. If writing fails half-way, the previous data is written back at once.

Access Testing sends actor-prepared authentication directly through the selected project transport. Project-wide Session Handler rules are not applied again to Access auth, setup, target, post-check, race, or teardown requests, which prevents an overlapping session profile from replacing the selected actor's credentials.

**Project > Scheduler** shows Session Handler maintenance jobs, actor/flow names, current phase, interval, last start/end, duration, last outcome, and estimated next run including backoff. Worker and queue counts help explain delayed runs. The monitor refreshes once per second only while Project is visible; hiding it does not stop scheduling. It keeps only runtime metadata in memory, adds no job history to Burp project persistence, and shows no HTTP messages or auth values. Manual or traffic-triggered authentication can move the next due time without appearing as a scheduler attempt. See [Keep-alive guide](guides/KEEP_ALIVE.md) for setup and state explanations.

The **Danger Zone** displays **Current Corestra data**: UTF-8 bytes of the currently stored string documents, including auth checkpoints and recovery quarantine, plus the number of extension project entries. It measures in the background on opening Project; use **Refresh size** for a new measurement. The label shows **(partial)** if a read fails or any non-string entries cannot be measured; the tooltip reports these counts. This is a logical current-data measurement, not the physical Burp project size: it excludes container overhead, prior writes, and Burp traffic/history/Logger data. A small Corestra snapshot therefore does not establish why a Burp project is large. **Clean Burp Project Data** removes all project-scoped Corestra flows, Authentication and Access Testing configuration/results/evidence, Session Handler profiles/state, metadata, settings, and quarantine data. Export anything needed before confirming. UI preferences stored outside project data are preserved. Cleaning waits for a running login without blocking Burp; when a login does not end in time nothing is deleted.

**Recovered data** (Danger Zone) lists saved data Corestra could not read and moved aside, for example a document written by a newer Corestra with a value this version does not know (fields this version does not know are skipped with a warning in the Log and no longer cause this). Each kind keeps its newest copies (the latest plus 5 older). Right-click a row: **Restore…** opens the same import preview for that section (Keep / Merge / Replace), **Export to file…** saves the text, **Delete** removes the copy. Kinds without a section (Manual Testing lanes, marks, Auth Profile state checkpoints) can be exported or deleted only.

## 24. Troubleshooting

Burp shows "Authentication required" and a Shadow replay, Access run or re-login probe stalls:

- A request Corestra sends that gets a `401` with `WWW-Authenticate: Basic`/`NTLM`/`Negotiate` makes Burp ask for platform credentials, and the sending thread waits until the prompt is closed (Shadow shows "running N" that never drops). This is typical when replaying as Anonymous or as a logged-out actor.
- Before replaying as other actors, untick **Burp > Settings > Network > HTTP > Platform authentication > Prompt for credentials on platform authentication failure**, or tell the prompt not to ask again for that host. Montoya offers no per-request option to suppress the prompt.

No flows appear in Auth Provider dropdowns:

- Create the flow in Flowise first.
- Reopen the Auth Provider editor.
- If an existing provider references a deleted flow, the dropdown shows a missing-flow option so you can fix it.

Unresolved variables in Dry Run:

- Check placeholder spelling and scope.
- Confirm the selected Auth Profile and Data Profile provide required values.
- Confirm setup produced required `scenario.*` variables.

Auth retry does not happen:

- Confirm the Auth Profile uses a non-manual provider.
- Confirm failure rules match the target failure response.
- Confirm login or refresh flow is selected and enabled.

Proxy Pipeline reports a connection failure:

- Confirm **Project > Sending & evidence > Proxy host/port** points to an active Burp Proxy listener. The default is `127.0.0.1:8080`.
- For HTTPS targets, Corestra opens an HTTP CONNECT tunnel and then negotiates TLS through Burp. Current builds keep that CONNECT socket open and mark the CONNECT request so Corestra's own Session Handler/auto-trigger rules cannot process it recursively.
- The error includes both the configured listener and target authority. A connection-refused error indicates the listener address, while a CONNECT status or TLS-handshake error occurs after reaching the listener.
- Hover over the failed-run summary to see the complete error when the label is wider than the available panel space.

Unexpected ALLOW or DENY verdict:

- Review evaluation profile indicators.
- Check whether a business-deny response uses HTTP 200.
- Add post-checks for state-changing operations.

Imported template looks wrong:

- Review default scheme/host/base path.
- Check warnings for external or unresolved `$ref`s and hosts with no collection value.
- Check import warnings for unsupported scripts, auth helpers, missing servers, or unknown variables.

## 25. Safety Notes

- Only test systems where you have permission.
- Prefer dry-run before sending real requests.
- Keep generated matrix rows disabled until reviewed.
- Mark state-changing and consumable templates accurately.
- Use post-checks for denied state-changing attempts.
- Use teardown for dynamic test data.
- Project exports contain secrets: keep them in trusted storage.
