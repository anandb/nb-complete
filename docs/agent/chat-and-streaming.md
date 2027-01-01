# Chat And Streaming

Part of the agent instructions. Index and always-apply rules: [`AGENTS.md`](../../AGENTS.md).

Read this when: changing message rendering, streaming, steering, plans, scrolling or message ids.

## Notifications & Streaming
- OpenHands' `sendsSystemPromptAsThought` filters `System Prompt:` thoughts; suppress its stdout
  banner with `OPENHANDS_SUPPRESS_BANNER=1`. Route `session/update` through the full pipeline to UI.
- End UI turns on `responding_finished`/`end_turn` or successful current-generation `session/prompt`
  completion; `stopReason` is optional. Session-load completion marks replay ended, not a live turn.
  Never treat `available_commands_update` as turn-end. Ignore stale RPC completions by send generation.
  Call `onUserPromptSent` only when a prompt is actually sent. Steering never starts or ends the
  original turn; Hermes `/steer`'s quick result stays unwired. Flush pending text and finalize via
  `stopStreaming()` → `finalizeStreaming()`.
- `SessionState` tracks session readiness; `TurnState` tracks prompt activity. Inbound updates are
  not gated by either state machine; the current/descendant/null-session-notice routing filters stay.
  A Stop request is honored only for the current session's `RUNNING` turn; the button follows turn
  state and is not enabled for untracked internal prompts.
- `stopReason=max_tokens` drives the truncation notice; do not also inspect goose per-chunk flags.
  Classify prompt failures by `RpcFailure` code/data (goose auth `-32000/turn_failed`, credits
  `-32603/credits_exhausted`), never by message text. Check `MessageType` before adding updates.

## Harness Version Capabilities (OpenCode v1 vs v2)
Capabilities that vary by version belong in `HarnessCatalog.forAgentVersion()` and are applied
after resolution. The steering advertisement wins: OpenCode 2.2.7 and later offer
`_session/steering` again (`_meta.steering.supported`), so they keep the base entry and steer;
a 2.x build that does not advertise it queues (`OPENCODE_V2`) because it rejects a second
`session/prompt`. `OPENCODE_V2` shares the base id/name/binaries and stays out of
`HarnessCatalog.ALL`. An unknown version without the advertisement queues too: delayed
delivery is safe, while steering into a build that cannot steer drops the in-flight prompt.

Antigravity is deliberately NOT version-gated despite its 1.5.0+ second-prompt steering:
the wire has no turn boundary (the running prompt answers `end_turn` before its stream
ends), no `messageId`/read receipt, and `-32603` when a steer races a pending
permission/question. It keeps `requiresMessageQueue` for every version; do not add
`forAgentVersion` handling for it without those gaps being fixed upstream.

## ACP v2 Prompt Lifecycle (crow-cli acp2)
- v2 `session/prompt` responses only acknowledge insertion (`{messageId}`). Do not call
  the v1 `onPromptCompleted` turn-end path for v2; `MessageSender` uses
  `onPromptAccepted` and the queued-send path logs the ack only. Pre-insertion errors
  keep the existing failure/restore path.
- `state_update` with `state: "idle"` ends an active turn in `SessionLifecycleHandler`;
  an initial/repeated idle with no active turn is ignored (new/resume emits one).
  `stopReason: "error"` shows the error bubble from the idle `error` object;
  `max_tokens` shows the truncation notice; `cancelled` ends normally.
- `AcpV2UpdateProjector` maps whole messages to the existing chunk shapes, keeps tool
  call patch semantics, and projects terminal output as sanitized text on the tool
  bubble. It never sends v2 `fs/*` or `terminal/*` methods.

## Tool Call Names (ACP `name`)
- ACP `tool_call` / `tool_call_update` may carry a programmatic `name`
  (`SessionUpdate.toolName()`). Retain it per tool call: `ToolCallData.setName` keeps the
  last non-blank name across updates that omit it; in the v2 projector the name follows
  patch rules (omitted unchanged, `null` clears, value replaces).
- A programmatic name outranks kind/title-derived classification:
  - `ToolDataExtractor.classify` treats an `nb_`-prefixed name as `mcp`.
  - `extractToolTitle` uses the name as the bubble tag where the message id carries no
    tag and `kind` is missing or `"other"`, and as an identifier after path/title; when
    the identifier equals the tag (case-insensitive) the identifier is dropped.
  - `isEditToolCall` matches the name (current or cached) against `EDIT_TOOL_NAMES` when
    `kind` is absent or generic.
  - `isDetailLessToolCall` treats a title that is only the tool name as no added detail;
    a descriptive title, a command, content, a path or raw input keeps the bubble.
  - Permission prompt titles (`PermissionDialogManager.resolveToolTitle`) fall back to
    `kind` or the name when the title is a bare path, and an `"other"` kind yields to the
    name.
- Keep name resolution in `ToolCallData` / `ToolDataExtractor`; `MessageTypeRegistry`
  passes the effective name into classification and title extraction rather than
  re-deriving it in the renderer.

## Inline Images From Agents
- ACP has no client capability for receiving images: `clientCapabilities` carries `fs`,
  `terminal` and vendor `_meta` only, and agents may emit `image` content blocks at any time.
  `promptCapabilities.image` is the opposite direction — the agent accepting images in prompts.
  The handshake flags (`embeddedContext`, `image`, `audio`) are captured by
  `ServerProcessLifecycle.capturePromptAndMcpCapabilities` and exposed through
  `ProcessControl.supportsEmbeddedContext()` / `supportsImagePrompts()` / `supportsAudioPrompts()`.
  `AttachmentManager.buildFileBlocks(embeddedContext, image, audio)` emits `image`/`audio`
  blocks only when the matching capability is advertised; otherwise the attachment falls
  through to an embedded `resource` (when `embeddedContext` is advertised) or a
  `resource_link` (the ACP baseline). Never send an image/audio block without its capability.
- `MessageTypeRegistry.extractMarkdown` turns an `agent_message_chunk` image block into
  `![image](data:<mime>;base64,<data>)`; `Message.ContentPart.toMarkdown` does the same for
  `message` updates. The MIME type and payload are pattern-validated, and a malformed block
  degrades to `[Image: <mime>]`.
- `BubbleContentRenderer` splits those data URLs out of each text run before markdown parsing,
  so the payload never reaches the HTML cache, and renders each with `EmbeddedImagePane`.
  Data URLs inside inline code spans (`insideInlineCode`, matching equal-length backtick runs)
  or fenced code render literally — they are examples, not images.
  Decoding runs on a dedicated `RequestProcessor` at full resolution; the bitmap is fitted to
  the bubble content width on every resize and never upscaled past its raster (10 MB bytes,
  40 MP guards). The full-size raster is kept so the display can rescale without re-decoding.
  SVG and WebP are rasterized by `ExternalRasterizer`, all tools resolved through
  `BinaryResolver.findToolOnPath` (PATH, common install dirs, Windows `.exe` forms): SVG
  tries `rsvg-convert`, `inkscape`, then ImageMagick (`magick`/`convert`); WebP tries
  `dwebp` then ImageMagick. A vector has no raster size of its own, so an SVG rasterizes at
  the size the bubble displays: its root `width`/`height` (or the `viewBox` when those are
  missing or relative), below 256 px on both sides, is enlarged until the shorter side
  reaches 256; a side longer than the bubble then shrinks so the longer side matches the
  bubble width. WebP decodes at its native size, and gnuplot renders at a full 1024×768; the
  bubble does the display scaling. Aspect ratio is
  preserved, every conversion has a 5 s timeout and deletes its temp files; without a working
  converter, or for corrupt or oversized payloads, the text placeholder remains. ImageMagick's
  `ExternalRasterizer` converts SVG (`rsvg-convert`, `inkscape`, or ImageMagick), WebP
  (`dwebp` or ImageMagick), Graphviz DOT, and gnuplot via `BinaryResolver.findToolOnPath`,
  distinguishing a missing optional binary (which shows an actionable install hint in the
  placeholder, while keeping **Open in Browser** enabled for browser-native SVG/WebP) from a
  conversion error. `ExternalToolAvailability` probes the same binaries off the EDT and
  `PreambleSender` inserts a one-line `IDE inline renderers` status summary between critical
  rules and the user preamble so sessions know which optional renderers are installed on the
  IDE host. LaTeX and MathJax are reported as one math capability: when either is present, the
  other is not listed as missing. `ExternalToolAvailability.detect()` also caches a
  per-capability `ToolStatus` list (`cachedTools()`); `StartupInfoBubble` reads it on the EDT
  and shows a count summary in the collapsed card and found/missing lists when expanded.
  `ACPStartup` warms that cache off the EDT; never probe `BinaryResolver` on the EDT from the card. Some distributions block
  ImageMagick's SVG coder in `policy.xml`, so that fallback can fail without affecting the
  others.
  Non-image data URLs also render: `text/vnd.graphviz` (and `text/x-graphviz`) runs Graphviz
  with `-Tpng`, choosing the engine from a `layout=` graph attribute (default `dot`, all eight
  engines supported); `text/x-gnuplot` runs the script under a `pngcairo` terminal at 1024×768,
  falling back to `png`. The IDE writes the gnuplot terminal/output, so a
  script that sets its own output yields no image.
  Right-clicking an image offers **Fit Width**, a toggle that sets the display so the longer
  side is the bubble content width and the other keeps the aspect ratio (the only mode that
  enlarges a small image; toggling it off restores the original dimensions), and **Open in
  Browser**: formats a browser renders (PNG, JPEG,
  GIF, WebP, SVG) are written from the original payload, so SVG stays vector and raster keeps
  full resolution; DOT/gnuplot write the converted PNG. The bytes are cached under
  `<tmpdir>/beanbot-<user>/<harness>/<session>/beanbot-image-<xxHash64>` (via `TempImageDir`)
  and reused across clicks and sessions
  (the user or the OS clears them), and the write plus `Desktop.browse` run on the image
  `RequestProcessor`, never the EDT.
  User bubbles keep the `imageAttachmentMetadata` form because they are plain text areas.
- A markdown image may reference a local file instead of embedding bytes:
  `![alt](file:///tmp/beanbot-<user>/<harness>/<session>/plot.png)` with a png/jpg/jpeg/gif/webp/svg/bmp suffix. `EmbeddedImagePane`
  reads it on `DECODE_RP` (regular file, 10 MB and 40 MP guards), and **Open in Browser** opens
  that file directly. This keeps large images out of the conversation text; `imageAttachmentMetadata`
  shows the file name for user bubbles, and every other data-URL rule (SVG/WebP conversion,
  fit-to-width, placeholder fallback) applies unchanged.
- The payload never scrolls through the streaming pane: `BubbleStreamer` collapses complete
  data URLs to `[Image: …]` and drops an in-flight tail, then sets the whole visible text
  instead of drip-feeding it (120 chars/80 ms would take minutes for a large image). The real
  image appears when the turn finalizes.

## LaTeX Math

- Assistant markdown renders math when the user has both `latex` and `dvipng` on PATH, or the
  MathJax fallback (`tex2svg` plus an SVG rasterizer); otherwise the dollar notation stays
  plain text, so no
  install is required. `LatexMathPattern` matches `$...$` (one line, not starting with
  whitespace or a digit, so prices stay text) and `$$...$$` (may span lines); an escaped
  `\$` never opens a formula. `BubbleContentRenderer` skips formulas inside inline code, and
  fenced code is split off before matching.
  speaking, if `latex` + `dvipng` are installed they render the formula with LaTeX; when only
  `tex2svg` (from `mathjax-node-cli`) plus an SVG rasterizer are installed, `LatexMathRenderer`
  falls back to MathJax. MathJax receives `--inline` for inline math and an ex size derived from
  the chat font; its SVG is recolored and its `ex` lengths converted to pixels, then rasterized
  through `ExternalRasterizer`. A formula both engines reject is never retried.
- `LatexMathRenderer` renders each formula on `beanbot-chat-math` with an `article` document
  (`amsmath`, `amssymb`), `-no-shell-escape`, `openin_any`/`openout_any=p` and a 5 s
  timeout per tool, then `dvipng -T tight` at a dpi derived from the chat font size and the
  theme foreground colour. `-T tight` removes the page whitespace, so `standalone` is not
  required. `BubbleContentRenderer.mathMarkdown` substitutes a rendered formula with an
  inline `<img align='middle'>` (`<p align='center'>` for display), so it stays inside its
  paragraph; a pending formula keeps its literal text and a finished render re-runs the
  bubble. The PNG is cached under `<tmpdir>/beanbot-<user>/<harness>/<session>/beanbot-math-<xxHash64>` (via `TempImageDir`), keyed by
  formula, style, size, colour, display mode and template version; a formula TeX
  rejects is never retried.
  Inline math renders at body size (display math keeps its slightly larger 1.1× dpi
  rendering), so a tall formula (fractions, stacked scripts) can overflow its line;
  put such formulas in display math.

## OpenCode `session_info_update` metadata

- A rename arrives as `session_info_update.title`; `SessionManager` applies it to the cache and
  fires `sessionRenamed` (do not re-fetch the list for it).
- `_meta["opencode/retry"]` (`attempt`, `nextRetryAt`, `error{type,message}`) is a scheduled
  provider retry; `_meta["opencode/retry"]: null` means it cleared and the turn is live again.
  `MessageTypeRegistry` forwards both to `UIHandler.showRetryStatus`; a retry object without a
  positive `attempt` is malformed and ignored, never treated as cleared.
- `_meta["opencode/compaction"]` (`status` = started/completed/failed) feeds the in-thread
  compaction entry through the same renderer as the standard updates; see Compaction
  Reporting below.
- Failable prompts answer `-32603` with `data.errorName` (`provider.*` with a limit-like word),
  `data.status` (numeric or numeric string) and `data.retryAfterMs`; classify those, never the
  message text.

## goose Mid-Turn Steering (`_goose/unstable/session/steer`)

- Goose rejects a second `session/prompt`; keep `requiresMessageQueue=true` as fallback and
  `supportsSessionSteer()` enabled. Read `_meta.goose.activeRunId` from raw notifications into
  `ActiveRunTracker`, clear it on cancel/server stop, and send it as `expectedRunId`. If goose
  returns `error.data.actualRunId`, retry once with that id; propagate other failures.
- `MessageSender.trySteer()` takes a steer route only when the turn is in flight and no
  permission request is pending; the route depends on the harness: goose needs a known run id,
  Hermes takes `/steer`, and the `_session/steering` extension needs the handshake capability
  (no run id). Otherwise the queue branch handles it. A failed steer restores the text *and*
  the attachments and drops its echo bubble (`ChatThreadPanel.removeMessageBubble`),
  so a resend does not draw a second identical bubble.
  While the original turn is still running, the failure handler also re-asserts Stop, the
  input and the run watchdog, because a harness can answer a failed steer with its own
  end-of-turn and otherwise leave the panel on Go with no way to stop the run that is still
  going (`keepTurnAliveAfterFailedSteer`).
  The same restore runs on the prompt path: `PromptPayload` carries the attachments it
  cleared, and `restoreAttachments()` puts them back through `AttachmentManager.restore()`,
  which honours the caps and reports whatever no longer fits (`STATUS_AttachmentsDropped`).
  A failed queued flush (`sendQueuedMessage`) drops its combined echo the same way. All
  three paths restore through `restoreComposerText()`, which keeps text typed while the
  send was in flight — the failed message is already in the Alt+Up history.
  A failed mid-turn send keeps the turn alive only while the turn is still running
  (`isMidTurn()` is re-read, the watchdog re-armed); if the turn ended in between it
  tears the turn down like a turn-starting failure. Local slash commands are intercepted
  BEFORE the mid-turn routing —
  they are UI actions and must never be steered or queued. Only the interception is early:
  the permission guard sits below it so local commands still work while a permission prompt
  is open, but every decision re-reads `isPermissionPending()` live (the request can arrive
  while a command popup is up), and a *forwarded* command (`/compact`, `/dcp`) draws its
  echo only once the send is accepted — never before the guard can drop it. A null session
  short-circuits `sendMessage()` above all of it: with no session the history, the interceptor,
  the attachments and the queue are skipped, and the status shows `STATUS_NoSession`.
- A **failed mid-turn send must not end the turn UI**, for any harness. When the send
  happens while a turn is in flight (OpenCode v1's second `session/prompt`, or goose's
  steer call), the harness's first turn keeps running, so the `exceptionally` branch in
  `MessageSender.sendMessage()` keeps Stop enabled and the stall watchdog armed, leaves
  the streaming bubble alone, skips `onMessageDoneCallback`/`onTurnEndedCallback`, and
  hands the turn-end claim back to the original prompt
  (`compareAndSet(gen, prevGen)` on `sendGeneration`). Only a failed turn-starting send
  tears the turn down. Symptom of the old behaviour: `RPC exceptionally fired:
  AcpRpcException: Invalid params` on a mid-turn send flipped Stop to Go while the
  server was still working, leaving no way to cancel.
- Echo: goose repeats the steer as a `user_message_chunk` carrying the `messageId` the
  steer returned (docs: "with `_meta.goose.steer`"). The local bubble already holds
  the text, so that echo would render it twice.
  `support/SteerEchoes` registers the id from the steer response (only when the local
  echo was drawn) and `MessageTypeRegistry` consumes it after `captureMessage`, before
  `displayMessage`. Do NOT use `seenMessageIdsBySession` for this: it is the
  stale-pin-cleanup set, it is removed by `retainActivePins()` after every flush, and it
  never receives live user inserts. Do NOT skip the echo when `localEchoEnabled` is
  false — then the harness chunk is the only renderer.
- An accepted steer is not instantly part of the turn: goose announces it on
  `session_info_update` as `_meta.goose.queuedSteer {messageId, runId}`.
  `MessageTypeRegistry.notifyQueuedSteer` forwards that to `UIHandler.onSteerQueued(...)` →
  `ChatThreadPanel.setMessageQueued(id, true)` (amber accent + hourglass via
  `BubbleActionBar.setQueued`), and the matching `user_message_chunk` echo clears it before
  `SteerEchoes.consume` returns. Do NOT treat a steer as landed on acceptance: the run may
  finish before it is consumed.
- ACP v2 `session/inject` is the eventual standard replacement; keep the goose call
  behind `supportsSessionSteer()` so it can be swapped without touching the UI.

## Hermes Slash Steering (`/steer <guidance>`)

- Hermes has no steering extension: `Harness.supportsSlashSteer()` (id `hermes` only) routes a
  mid-turn send through `MessageSender.trySlashSteer`, which posts `/steer <guidance>` as a plain
  `session/prompt`. That send MUST NOT bump `sendGeneration` or the permission epoch and MUST NOT
  wire completion handlers onto its future.
- Wire-verified (ACP logs): Hermes answers the steer prompt within ~20 ms with
  `{"id":N,"result":{"stopReason":"end_turn"}}` — an RPC **result**, not a `session/update`
  notification — and it emits no turn-end `session/update` while a run is active. The
  unhandled result is exactly why the original turn's UI survives; do NOT "harden" the route
  by wiring turn-end suppression onto `SessionLifecycleHandler`'s `end_turn` branch for it.
- Attachments and non-`/steer` slash commands fall back to the normal queue.

## ACP Steering Extension (`_session/steering`)

- Agents advertise it per connection at the **top level** of the `initialize` response —
  `_meta.steering.supported`, a sibling of `agentCapabilities` — so `ServerProcessLifecycle`
  captures it beside `sessionCapabilities.close` and `ProcessManager.supportsSessionSteering()`
  reports it. Do NOT add a `Harness` id flag: the same adapter ships with and without the
  extension. It is implemented by `claude-agent-acp` (our Claude harness), by `omp`'s `acp`
  mode (our Oh My Pi harness) and by the `svkozak/pi-acp` (`pi-acp`), `@automatalabs/pi-acp`,
  `@openma/pi-acp`, `@gugu-acp/pi-acp` and `jetbrains-pi-acp` adapters; `@geohar/pi-acp`
  (a fork), the original `pi-acp` pre-steering releases, `@regadas/pi-acp` and `codex-acp`
  do not have it.
- omp answers `outcome: "failed"` when the injection itself breaks; that is surfaced as
  `STATUS_Error`, while only `promptRequired`/`startedNewTurn` get the benign
  `STATUS_SteerTurnEnded` "turn already ended" restore. Do NOT collapse every non-`injected`
  outcome into one branch.
- `MessageSender.trySteer` order is goose extension → Hermes `/steer` → this extension → queue →
  second prompt. It must stay **before** the queue: an agent that advertises steering must not
  have its mid-turn input parked until turn end just because its catalog entry says
  `requiresMessageQueue` (pi still does, as the fallback for adapters without the extension).
  It must also stay before the second-prompt path: otherwise the text waits for the running
  turn to end instead of joining it. omp used to cancel the running turn on a mid-turn
  `session/prompt`; 19.4.1 and later queue it instead (its catalog entry has no
  `requiresMessageQueue`, so the fallback is reachable only on old builds).
- `support/SteeringRequest` owns the wire shape (`{sessionId, prompt, _meta}`, no `expectedRunId`)
  and the reply. The request MUST carry `_meta.steering.idleBehavior = promptRequired`:
  claude-agent-acp otherwise starts a detached turn when the steer loses the race to turn end,
  which the plugin would not own while it restores the text. Only `outcome: "injected"` means the
  message joined the turn; `promptRequired` and `startedNewTurn` mean the turn was already gone,
  so the text, attachments and echo bubble are restored/removed (`STATUS_SteerTurnEnded`).
- The reply carries no message id, but claude-agent-acp streams the injected message back as a
  `user_message_chunk`, so the local echo is registered by text (`SteerEchoes.expectText`) and
  `MessageTypeRegistry` drops the matching echo. Do NOT key this on `seenMessageIdsBySession`, and
  do NOT skip the local echo — adapters without the echo (the pi forks) would then render nothing.
- An agent can withdraw one of its own pending client requests with the `$/cancel_request`
  notification (`params.requestId`). `AcpProtocolClient` completes that inbound request's future
  with its internal cancellation marker and answers `-32800`; do not treat it as a user decision.
  `PermissionDialogManager` must skip queued requests whose response is already done, or a
  cancelled permission dialog would be surfaced after the tool call is gone. omp sends this when
  steering supersedes an open permission dialog.
- The extension answers with an outcome, not a stop reason: this route must never bump the send
  generation or wire turn-end handlers, or the original prompt's completion would be lost.
- `/steering` (the pi-adapter slash command) is unrelated: it only sets pi's queue-drain mode.

## Elicitation (`elicitation/create`)

- Advertise both modes: `clientCapabilities.elicitation = { "form": {}, "url": {} }`. A present
  `{}` is what advertises a mode; omission would mean the mode is unsupported. The router
  parses the requested JSON Schema into `model/ElicitationRecords` and cancels an unknown mode
  or malformed schema instead of leaving the agent blocked forever.
- `PermissionHandler.handleElicitationRequest` defaults to cancel; `AssistantTopComponent`
  overrides it. `PermissionDialogManager` shares the permission FIFO, and break mode never
  auto-answers a form: it asks for information, so there is no safe default. A required single
  select of at most six options renders as 1-click buttons; every other schema renders a
  validated form with Submit disabled until it passes.
- The sidebar renders the form from `ui/components/permission/ElicitationCard`, putting
  the fields and buttons in its own hosts. (The mini assistant that once rendered the same
  card in its own strip was removed; see ADR 0052.)
- `AcpProtocolClient` suspends the idle watchdog for `elicitation/create` exactly as for
  `session/request_permission`: a user filling in a form is not a dead connection.
- `$/cancel_request` completes the **derived** future the router returned (`response.thenApply(...)`),
  never the decision future the UI holds. Both `handleRequestPermission` and
  `handleCreateElicitation` therefore watch their own derived future and push the withdrawal back
  into the decision (`"reject"` / `ElicitationOutcome.cancel()`): without that the dialog or form
  stays on screen, `isPermissionPending()` blocks every send, and a withdrawn request still queued
  behind it gets surfaced. Do not rely on upstream propagation — `CompletableFuture` has none.
- The client enforces `required`, `minLength`/`maxLength` and `format` only. It never compiles or
  matches the schema's `pattern` (agent-supplied regex on the EDT is a freeze), and a property it
  cannot render — an unsupported type, an array without a choice list, a scalar carrying
  `enum`/`oneOf`, contradictory bounds, a non-scalar `const` — cancels the whole request rather
  than answering `accept` with a field missing. See ADR 0049.
- **URL mode** (`mode: "url"`, `url` + `elicitationId`, no schema) is rendered by the same
  card: the address in a selectable monospace block, then `Open` / `Copy link` /
  `Decline`. Nothing opens on its own; `Open` and `Copy link` both answer `accept` without
  `content`, because accept means consent to open the URL and the flow itself is out of band.
  Only an absolute `http`/`https` address with a host and no user info is accepted; every other
  scheme, a relative target or credentials in the authority cancels the request. See ADR 0051.

## Compaction Reporting (`compaction_update`)

- Advertise `clientCapabilities.sessionCapabilities.compaction = {}`; without it a compliant
  agent never reports compaction. Reporting only: the agent compacts, the plugin renders.
- Two sources, one entry: the standard `compaction_update` (keyed by `compactionId`) and
  opencode's id-less `_meta["opencode/compaction"]` (a per-session counter mints
  `compaction:opencode:<n>`). Both synthesize a tool-role `ProcessedMessage` with
  `messageId = "compaction:" + id`, so a run is one bubble; `ChatThreadPanel` intercepts
  compaction messages before the streaming path and replaces the bubble's title/body in place
  (`MessageBubble.replaceCompaction`), because this entry is state, not a delta stream.
- `ToolThoughtCombiner` must skip compaction bubbles (message id prefix `compaction:`), and
  `MessageTypeRegistry.invalidateSession` clears the per-session summary and opencode id caches.
  Usage stats skip these updates (`captureMessage` is not called) and nothing is persisted —
  a reload rebuilds the entry from replay updates. Transcript export replays the same updates
  through the dispatcher, so the entry, including the retained summary, appears in exports.
- Status: missing means `in_progress`; a `summary` array replaces accumulated chunks, `null`
  clears them, and a failed update carries its `error` text. `usage_update` remains the only
  source of meter numbers — compaction carries no token counts and must not move the meter.

## goose Custom Notifications (`_goose/unstable/session/update`)

- Enable this channel through `clientCapabilities._meta.goose.customNotifications=true`.
  Decode `message_usage` and `status_message`; ignore its duplicate `usage_update` because goose
  also sends the standard update. `UpdateData.status` is a `JsonNode` and may be text or object.
- Capture `message_usage` per execution, dedupe by message id, skip LOADING replay, and retain
  compaction rows without ids. Treat `status_message` as live status, never transcript; do not
  reset Ready during a turn.
- Attribute usage from `_meta.goose.inference.resolvedModel`, then requested/session model; never
  use the dropdown value when a provider alias or sub-agent may differ.

## Plan Slideout (do not reintroduce the chat bubble)
Plan updates (`plan`, `plan_update`, `plan_removed` in `MessageTypeRegistry`) do NOT render as a
markdown chat bubble. Legacy `plan` calls `UIHandler.updatePlan(entries)`; keyed
`plan_update` calls `updatePlanItems(planId, entries)` or `updatePlanMarkdown(planId, content,
path)`, and `plan_removed` calls `removePlan(planId)`. The client advertises
`clientCapabilities.plan = {}` for keyed updates, and never advertises it until
`PlanPanel` can render both types. `SessionLifecycleHandler` forwards with the same session-race
guard as `displayMessage` to `ui/PlanPanel`, which docks at the SOUTH of the thread window
(inside `AssistantTopComponent`'s `threadWindow` wrap, squeezing `ChatThreadPanel`'s viewport,
never the input textbox). Item plans show priority-sorted entries; keyed plans are stored by
`planId` and the latest changed non-empty plan is visible, falling back after an empty update or
removal; markdown plans render the content in a `FitEditorPane` with the first heading in the
header. The panel is collapsed-by-default, shows the first unfinished entry + done/total in the
header, toggles on header click, clears on session start and on `onSessionLoading(true)` (the
harness replay can re-populate it while LOADING — plans are deliberately NOT gated by
`shouldCapture`). Do NOT reintroduce a plan `displayMessage` call, and do NOT move the panel
between the split divider and the input area (it must borrow space from the thread only).

## Boolean Config Options
- `clientCapabilities.sessionCapabilities.configOptions.boolean = {}` advertises that boolean
  (`type: "boolean"`, `currentValue: true|false`) ACP config options can be rendered.
- `SessionConfigOption.isBoolean()` / `currentBooleanValue()` read the typed option.
  `ConfigPanelController` renders every boolean option as a checkbox in its own row inside the
  config panel; the checkbox sends `session/set_config_option` with `type: "boolean"` and a JSON
  boolean `value` (`SessionOptionsCoordinator.setSessionConfigOption(..., boolean)`) — never through
  `session/set_model` and never as a `"true"`/`"false"` string.
- Server `config_option_update` replaces the toggle state without sending; a failed send
  restores the previous checkbox. Boolean options are skipped as mode/model/thinking primaries,
  presets skip them, and `sendCurrentSelections` includes their current toggle state.

## Standard ACP Notices
- `clientCapabilities.sessionCapabilities` advertises both `compaction` and `notices`.
  A compliant agent sends `notice` (`severity`, `title`, `description`) as a live
  `session/update`; `MessageTypeRegistry.renderNotice` renders it as a collapsible
  `MessageType.notice` card (`CollapsibleNoticePane`) — the notice tint from `colors.json`,
  no avatar, full width, left accent capsule by severity (info = `accent`, warning = `yellow`,
  error = `noticeErrorAccent`). Unknown severities render as info; a notice with no
  severity (plugin-authored `ProcessedMessage.createNotice`) keeps the plain tint.
- Notice cards start collapsed under the common `System Notice` header (with an explicit
  title when present, or a compact line count for multiline bodies and a hover tooltip preview),
  materialize their wrapping plain-text `JTextArea` lazily on expand, respond to Expand/Collapse
  All (`toggleAllBlocks`), and always start collapsed on session reload just like tool and
  thought panes. Copy text stays available while collapsed and carries the unescaped plain text.
- Notices are not captured into usage counts, excluded from export by the `notice` role,
  and not merged — two identical notices open two bubbles.
- Kiro's `_kiro/system/notify` still maps to the synthetic `system_notice` bubble path
  (`UIHandler.onSystemNotice`), not the standard notice route.

## User Message Display
- User bubbles are a wrapping `JTextArea` (stream and finalize). Do not use
  `FitEditorPane` or HTML for user text.
- `MessageBubble.finalizeStreaming` strips harness noise via
  `ToolDataExtractor.stripMessageNoise` then refreshes the `JTextArea`.
- `<metadata>`/HTML-comment blocks and harness `<system-reminder>` blocks are always
  stripped from user text — no harness flag. `MessageTypeRegistry` splits the echoed
  `user_message_chunk` first, so display and export agree and the blocks never reach the
  bubble. Inline `<system-notice>` blocks folded into user or assistant messages
  (`user_message_chunk`, `agent_message_chunk`, `message`, including across streaming
  chunks) are split out right at `AcpProtocolClient` (`SystemNoticeSplitter`) into
  separate `notice` updates before decoding so each notice renders in its own notice
  bubble (see "Standard ACP Notices").
- A turn that is nothing but harness blocks produces no bubble. A reminder is dropped.
- A user bubble left empty after stripping metadata is dropped at add time in
  `ChatThreadPanel.addSingleBubble` (user text renders immediately, so this needs no
  finalize); `finalizeStreaming` repeats the strip and removes a bubble left empty there,
  and copy uses the same stripping.
- A reload may replay one user message as several `user_message_chunk` updates. Streaming
  user chunks merge into the previous user bubble; any other role in between starts a new
  one (`ChatThreadPanel.processMessageSections`). Non-streaming user messages never merge.

## Assistant MessageId Generation
- Assistant messages from the server may lack a `messageId`. For pinning support, we generate
  deterministic IDs using `MessageIdGenerator.generate(sessionId, body)`. The body is
  `strip()`ped so live stream text and reloaded history produce the same hash.
- **During streaming**: messageId remains null (or from server) so `canMergeMessages(null, null)`
  returns true and chunks merge into one bubble.
- **After finalization**: `assignMissingMessageIds()` runs in `stopStreaming()` after
  `sweepStreamingBubbles()`, assigning SHA-256 IDs to assistant bubbles that lack one.
- **Non-streaming messages**: messageId is generated in `addSingleBubble()` when
  `messageId == null && !streaming`.
- **One message id, one bubble, across interleaved blocks**: `processMessageSections` resolves an
  assistant chunk whose immediate predecessor is not mergeable to the bubble that already owns
  its message id (`findAssistantBubble`, bounded to the current turn), so text that continues
  after a tool/thought block appends to its message's bubble instead of opening a second one.
- **Only harness ids merge**: a bubble whose id came from `MessageIdGenerator` is flagged
  (`MessageBubble.setGeneratedMessageId`) and is never an owner — that hash is the same for any
  two messages with equal text.
- **Dot-only assistant text is a placeholder**: a chunk whose whole text is dots and that has no
  owning message bubble is dropped, and `removeBlankBubbles` sweeps a dot-only assistant bubble
  like a blank one. omp emits one between tool calls; a dot that ends real text still merges into
  that text (same id), so a sentence period is never lost.

## Renderer Selection

- `MarkdownStyledRenderer` bypasses the Swing HTML engine entirely by inserting text ranges
  with `SimpleAttributeSet` into a `JTextPane`. Fast and lightweight; use for streaming
  collapsible activity/thought panes.
- `FitEditorPane` renders complete HTML/CSS via Swing's native rendering engine. Heavy and
  complex; reserved for main chat bubbles needing full list, link, and nested styling support.

## Auto-Scroll Contract
Capture `wasAtBottom` before every content mutation; scroll only when anchored. Keep the 150px
sticky zone and `followStreamBottom` through flush/finalize/stop, but clear it on turn end or user
scroll. Apply it to thought/tool bursts as well as assistant text.
