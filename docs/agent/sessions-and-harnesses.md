# Sessions And Harnesses

Part of the agent instructions. Index and always-apply rules: [`AGENTS.md`](../../AGENTS.md).

Read this when: working on session lifecycle, session/load, harness identity, working directories or harness quirks.

## Runtime-Stamped Capability Flags

Four `Harness` flags are no longer catalog facts; the wire stamps them per connection
(`ServerProcessLifecycle.deriveSessionFlags` and the initialize stamp):

- `supportsSessionList` ← `agentCapabilities.sessionCapabilities.list` (handshake).
- `supportsSessionSetConfigOption` ← the session response carried a `configOptions` array
  (an agent that reports options accepts the RPC; `config_option_update` re-stamps true).
- `supportsModelSelection` / `supportsAgentList` ← a model / mode row with selectable
  values among the resolved session options (legacy `models`/`modes` convert to rows).
The catalog default (`true` for all four) only fills the window before the wire answers.
Do not re-add catalog overrides for them: gemini and openhands lose `session/list` and
`session/set_config_option` because their responses carry neither, openclaw and jcode
report no mode rows, and a model-backed Muse run reports a real `model` option.

The initialize `clientCapabilities` also declare what the plugin can render: `fs`,
`terminal: false`, `elicitation` (form+url), `sessionCapabilities.compaction = {}`,
`sessionCapabilities.notices = {}`, `sessionCapabilities.configOptions = {"boolean": {}}`,
top-level `plan = {}` for keyed `plan_update`/`plan_removed`, and
`_meta.goose.customNotifications`. Advertising a capability is what makes an agent send
 the matching updates, so never advertise one the dispatcher cannot render
 (rendering rules live in `chat-and-streaming.md`).

The initialize response's `agentCapabilities` also gates outbound content:
`promptCapabilities.embeddedContext`, `.image`, and `.audio` shape attachment blocks
(unsupported media falls back to an embedded resource or `resource_link`), while
`mcpCapabilities.http` and `.sse` filter outbound `mcpServers` entries; stdio is the ACP
baseline and needs no capability. Missing capabilities default to false.

Deliberately still static, because the wire cannot express the difference:
`supportsSessionSetMode` (kilo/grok use `session/set_mode` with no legacy `modes` field,
goose has the field but must switch through its `mode` config option),
`supportsSessionSetModel` (Hermes reports a `model` config option that is a silent no-op),
and `supportsMessageIds` (pi's streaming ids change every chunk; omp's replay ids change
at turn boundaries while the previous bubble still streams). The whisper and Kiro steer
routes key on the handshake advertisement alone (`ProcessControl.supportsWhisperSteering()`
/ `supportsKiroSteering()`); the old id gates are gone.

## Hermes Lost-Turn Attach (`unknown_execution`)

- Hermes 0.23's gateway marks a turn lost when the gateway restarted as a pending admission
  with `status=unknown` in `state.db` (`session_admissions`), and refuses every session
  **mutation** for that session until it is discarded. `session/load` with `mcpServers`
  resumes through an editor-MCP policy mutation, so it answers
  `-32603 Internal error` with `error.data.details = "unknown_execution"` while a plain
  attach (`mcpServers: []`) loads the transcript normally. **MCP on load is supported** —
  the refusal is the lost-turn gate, not a missing capability.
- `SessionManager.loadSessionFromServer` treats `unknown_execution` as a definitive answer:
  `isStartupRetryable` must NOT retry it (waiting never settles it), and the load retries
  **once read-only** (`SessionRpcClient.loadSessionFromServer(..., editorMcp=false)`, empty
  list) so the history loads. The read-only retry skips `closeBeforeLoad` — the first attempt
  already handled cancel/close. Do NOT drop the retry: without it the session cannot open at
  all and every later `session/prompt` answers `not_found`.
- Recovery is the harness's own notice, streamed into the attach: it names
  ``/discard <admission_id>`` (or `hermes sessions discard <session_id>` in a terminal).
  Send the command through `session/prompt` after the read-only attach — the adapter allows
  a text-only `/discard` past the pending turn. The gateway keeps the session's previously
  bound MCP servers, so the read-only attach does not strip the `nb` tools.

## Session Model State May Omit The Current Model

- ACP does not require `currentModelId` to appear in `availableModels`, and the list
  may be absent entirely. `ConfigOptionConverter` always emits a row for the current
  model. Keep that rule generic: without the row the combo falls back to the first
  listed model and displays it as active while the session runs the omitted one.
  Observed trigger: Hermes 0.23.2+ leaves a discovery-gated Codex model (Astra /
  GPT-6.2) out of the list.
- Hermes 0.23.1+ replays a safety-refused turn as a `user_message_chunk` tagged
  `_meta.hermes.contentRefused`, followed by the harness's refusal notice as an
  agent message. `SessionUpdate` ignores unknown `_meta` on purpose (the pair still
  renders: the user's ask plus the notice). Do not start filtering that chunk out.

## Fork On A Harness Without session/list

- Jcode advertises `session/fork` but not `session/list`. `SessionManager.forkSession`
  calls `registerForkedSession` before `refreshSessions()`: it writes the fork to the
  local metadata store and cache. Without that row the next local-list rebuild drops
  the fork and `onSessionListUpdated` switches the user to another session. Keep the
  registration ahead of the refresh, and keep the synthetic title (`LBL_ForkTitle`)
  localized.

## Harness Identity For Custom Binaries And Containers
- `acpHarnessId` is written only by onboarding (`AssistantTopComponent.onHarnessSelected`)
  and `ACPOptionsPanel.store()`. The Options **Harness** combo
  (`support/HarnessSelection`) lets the user pin a catalog harness when the binary name
  cannot identify it — the normal case for a container launcher (`docker`, `podman`,
  `nerdctl`, `finch`) or a wrapper script. It also offers **Generic ACP** (`unknown`) for a
  binary the catalog cannot identify.
- Precedence: an explicit choice wins; `Auto-detect` derives the id from the binary
  basename via `HarnessCatalog.byBinaryName`. A stored id the path cannot explain is an
  explicit choice and must survive `load()` and later path edits; a conflict is surfaced
  with a one-click switch, never auto-corrected. An explicit `unknown` is kept even when the
  binary name matches a catalog harness.
- `store()` must persist `HarnessSelection.harnessId/displayName`, not re-derive the id
  from the basename when a harness is selected, and the combo must not copy a harness's
  `launchArgs()` into Process Arguments — with a container launcher those arguments belong
  to `docker`/`podman` and rewriting them corrupts the command.
- Runtime resolution: `ServerProcessLifecycle.initializeProtocol()` reads `acpHarnessId` →
  `byId`; an explicit `unknown` stays `UNKNOWN`. A blank or unrecognized id falls back to
  `byBinaryName`, then `UNKNOWN`.

## session/close Before session/load (Do Not Break)

Capture `sessionCapabilities.close` per connection and reset it on process start. Before loading,
cancel/close only when the target is already loaded by this server generation; gate on the
capability and swallow close failures so load continues. A plain session switch must not cancel
the target load. Do not make cancel/close unconditional.

## Failed session/load Is Reported, Not Silently Completed

`SessionManager.loadSessionFromServer` still completes with `null` when `session/load` (or
`session/resume`) fails after the MCP and startup retries — the agent may keep the session open —
but it MUST emit `SessionListener.onSessionLoadFailed(sessionId, reason)`. Without that event the
UI rendered an empty thread as a successful load. `reason` is `rootMessage(ex)`, which appends the
harness's `error.data.details` (Hermes `unknown_execution`, an unrestorable model, goose's
textual `error.data`). `SessionLifecycleHandler.onSessionLoadFailed` only announces it — an
`info` notice bubble (`createInfo`, grey italic on the sunken background, NOT `error_response`'s
red fill), plus `STATUS_Error` in the status label and loading off. It must never tear down the
thread, clear `currentSessionId` or set `turnEnded` the way `onSessionError` does.
`AcpProtocolClient` logs `error.data` with the error response for the same reason.

OMP's model catalogue is populated a few seconds after `initialize`, so a `session/load` issued
before it settles answers `Could not restore model <id>`. `SessionRetryCoordinator.withModelRestoreRetry`
retries that answer for OMP only, across ~10 s ({2,3,5} s delays) inside a 60 s chain budget,
before the failure reaches `onSessionLoadFailed`. Do not re-add the blanket "unrestorable models
are permanent" exclusion: it made a load that succeeds seconds later fail immediately. Do not
extend the retry to other harnesses without re-measuring — so far only OMP has shown this
transient; the lost-turn (`unknown_execution`) and `-32601` exclusions are unchanged.

OMP also folds harness-injected `<system-reminder>` blocks into the user turn and replays
them as `user_message_chunk` on `session/load`. Those blocks are stripped from every
harness's user text: a mixed echo keeps only the typed text and a reminder-only turn is
dropped. Inline `<system-notice>` blocks combined with user or assistant messages are
split out at `AcpProtocolClient` (`SystemNoticeSplitter`) into separate `notice` updates
and render as notice bubbles.

## ACP Server Working Directory (Experimental)

- `projectSwitchRestart.enabled` is read at startup; changing it requires IDE restart. When on,
  `session/new` and `session/load` rebind by restarting the server, regardless of harness support.
  Do not make this preference live.
- When off (default), new sessions do not bind/restart. On `session/load`, only harnesses supporting
  `changeWorkingDirectory` (currently goose) move cwd live before loading; log a failed move and
  continue. Preserve this compatibility behavior.
- Rebind terminates served sessions. Bind handshakes to their client/generation, compare canonical
  paths, and do not auto-reload during `explicitSessionOps`. Manual and preference-driven restarts
  are independent of this option.

## Connection & Lifecycle
- Every spawned harness gets a post-spawn warm-up wait (`processWarmupSeconds`, default 5 s)
  before the `initialize` handshake is written: a runtime that boots its own CLI (Node-based
  Dirac takes a few seconds) may not have attached stdin yet. The reader starts immediately,
  so nothing is lost, and the delayed task captures the client/ready future and skips a
  process that was stopped or superseded during the wait. Do NOT replace it with a blocking
  sleep in `startServer()` — that holds the lifecycle monitor and delays stop/restart.
- Read and write loops catch `IOException` themselves: pending futures are failed with that
  exception, and `notifyConnectionError`/`notifyDisconnection` run their handlers. A write
  failure triggers reconnection unless the client is closing; do not add a second reconnection
  path or block the reader thread in a callback.
- `close()` fails every remaining future with `IOException("Client closed")` and notifies
  disconnection before clearing the maps, so handlers can still read connection state.
- `@OnStart` (`ACPStartup.java`) posts all heavy work (preference and store migration, project
  manager start, update check) to one background `RequestProcessor`. The sidebar opens through
  `WindowManager.invokeWhenUIReady`, never directly from the startup runnable.

## Startup Session/List Optimization
- Only `deferStartupSessionLoad()` calls `session/list` at startup (after
  `SESSION_LOAD_STARTUP_GRACE_MS`). Do NOT re-add `refreshSessions()` to `initChat()` or the
  immediate `componentOpened()` path — that caused three duplicate RPC calls at startup.
- Session titles can change without a `session/list`: OpenCode sends a live rename as
  `session_info_update.title`, which `SessionManager` writes into the cache and
  `SessionLifecycleHandler.onSessionRenamed` repaints. A harness that renames only through
  `session/list` still needs `DefaultSlashCommandInterceptor`'s `refreshSessions()` after the
  `/title`-without-arguments turn — that turn is what produces an LLM-chosen name. Do NOT remove
  it, and do NOT move it to a timer (that is the refresh storm this optimization removed).
- A `session/list` row may carry its parent in `_meta["opencode/child-session"]` (OpenCode lists
  subagent sessions as roots and puts the hierarchy there). `SessionCatalog.parseSessionPage`
  lifts `parentID` so descendant updates route; the dropdown keeps root sessions only and the
  20-row cap counts roots, not subagents.
- `session/list` loads the **first page only**, filters rows to the queried directory via
  `retainSessionsForDirectories` (canonical/native-form path comparison, plus WSL mount paths on
  Windows) and sorts by `updatedAt` descending (`SessionTimestamps.parseNanos`) **before**
  truncating to `SESSION_LIST_LIMIT` (20) rows:
  `SessionCatalog.getSessionsOnce` calls `rpcClient.getSessions(directory, null)` once,
  `distinctById` drops a duplicate id, `rootSessionsOnly` drops subagents, directory filtering
  drops off-project rows from harnesses that ignore `params.cwd`, `sortByUpdatedAtDesc` orders
  newest-first, and `limitSessions` truncates.
  `getSessionsForDirectories` deduplicates and sorts again across directories.
  `nextCursor` is deliberately not followed — loading every page floods the dropdown with the
  user's whole history. Do NOT reintroduce cursor pagination.
- The last viewed session id per harness is persisted in the H2 `harness_state` table via
  `SessionStore` (loaded into memory at startup by `H2UsageStatsStore.load()` so EDT reads never
  touch disk). `SessionOptionsCoordinator.notifySessionLoaded` records it, `dropSessionLocally` clears it on
  explicit deletion, and `closeSession()` preserves it so IDE shutdown does not wipe it. On
  startup (`currentSessionId == null`), `SessionLifecycleHandler.onSessionListUpdated` restores
  that session if it is visible in the dropdown before falling back to index `0`.
- `onSessionRenamed` must capture `wasSelected` BEFORE replacing the dropdown
  item: the replacement removes the object that was selected, which clears the
  combo selection, and the closed dropdown then renders blank or the old title.

## Client-Provided System Prompt Transports

Three handshake-advertised transports carry the constructed preamble as a system prompt; the
plugin never guesses from the harness id (all are per-connection, reset on restart):

| Transport | Advertisement | Request |
|---|---|---|
| Standard | `agentCapabilities.sessionCapabilities.systemPrompt` (v1) or `capabilities.session.systemPrompt` (v2) | `params.systemPrompt = {mode:"append", content:[{type:"text", text}]}` |
| Antigravity vendor | `agentCapabilities._meta.antigravity.systemPrompt.append: true` | `params._meta.antigravity.systemPrompt.append = <text>` |
| Bare meta (Pi, claude-agent-acp) | `result._meta.systemPrompt: {append?, replace?}` | `params._meta.systemPrompt = {append: <text>}` |

- `_meta.systemPrompt` is the shape `@automatalabs/pi-acp` reads on `session/new`,
  `session/load`, `session/resume` and `session/fork`: an object with `append` and/or `replace`
  strings (a bare string means replace; unknown keys are rejected as `-32602
  invalid_system_prompt`). Do not send the standard `systemPrompt` parameter to a bare-meta
  agent — Pi reads only `_meta`, and `jetbrains-pi-acp` rejects the standard parameter.
- Precedence when a build advertises several: standard, then Antigravity, then bare meta. The
  legacy fallback (`supportsSystemPrompt()` true with no specific transport) keeps the standard
  parameter.
- Attachment happens only on non-read-only session setup, and `lastCreateAttachedSystemPrompt()`
  is what tells `PreambleSender` to skip the prompt-turn preamble.

## Dirac ACP Quirks

- `dirac --acp` advertises no MCP capability and its `newSession` ignores `mcpServers`, so the
  catalog sets `sendsMcpServerConfig: false` and `supportsMcpServer: false`. Do not send the
  embedded server; Dirac uses its own tools.
- A second `session/prompt` during a turn throws `Session is busy with another operation`, so
  `requiresMessageQueue` stays true. The running build advertises `dev.dirac/whisper` at
  `agentCapabilities._meta`; `WhisperRequest.advertised` gates the notification and
  `MessageSender.tryWhisperSteer` sends it. Whisper is text-only and has no reply; Dirac confirms
  acceptance on `dev.dirac/steering_status` (`queued`, then `sent`), which
  `ServerProcessLifecycle.decodeDiracSteeringStatus` turns into a session-scoped `status_message`
  shown on the composer status bar. Because nothing answers the
  notification itself, a turn that ends in the gap loses the guidance and BeanBot cannot restore
  the draft — the local echo is the only record. Attachments, and builds without the flag, keep
  the queue route.
- Before Dirac 0.6.4, Auto-approve and YOLO also carried `category: "mode"` beside Plan/Act.
  `ConfigPanelController` resolves the primary mode from the option list (id `mode`, else the
  first mode-category entry) and skips the rest in `updateConfigControls`,
  `applyPreSelectedConfigValues` and `sendCurrentSelections`; without that, a boolean control is
  sent with the mode value or the mode value as `true`/`false`. Resolve it from the list, not
  from `modeConfigId`: pre-selection runs before the queued populate sets that field.
- Modes are Plan/Act through `session/set_mode`; provider, model, reasoning effort and thinking
  budget arrive as config options. Both `reasoning_effort` and `thinking_budget` share
  `category: "thought_level"`, so `ConfigPanelController` binds to the primary option
  (`primaryThinkingOption`) and skips secondary `thought_level` options in `updateConfigControls`,
  `applyPreSelectedConfigValues`, `sendCurrentSelections` and `refreshThinkingComboForOptions` —
  sending a numeric thinking budget to `reasoning_effort` is rejected by Dirac. `session/list`
  respects `cwd`.

## Kiro ACP Quirks

- The catalog pins `kiro-cli acp --agent-engine=v3`. Kiro 3.0+ already defaults ACP to V3,
  but an explicit engine keeps capability flags deterministic: V2 uses `session/set_model`,
  has no `session/list`, and settles turns with a `TurnEnd` update, none of which this
  catalog entry declares.
- V3 initialize advertises `loadSession`, `sessionCapabilities`
  `{list,close,delete,fork}`, prompt `image` + `embeddedContext`, MCP `http` + `sse`, and
  vendor methods under `agentCapabilities._meta.kiro.extensionMethods`. Session modes and
  config options (`mode`, `model`, `effortLevel`, `autopilot`, …) are the authority for
  switching; there is no `session/set_model`.
- Chunks carry no top-level `messageId`; Kiro puts `messageId`, `turnId`, `executionId` and
  `replay` in `_meta.kiro`. Keep `supportsMessageIds: false` so streaming chunks merge, and do
  not treat `_meta.kiro.messageId` as a replay bubble id.
- A plain second `session/prompt` mid-turn steers the running turn but its RPC answers
  `end_turn` immediately. Do not route it as an interleaved send: the panel would show the
  turn as finished while Kiro keeps streaming. `requiresMessageQueue: true` keeps mid-turn
  input honest. Kiro also has a text-only `_session/steer` notification
  (`{sessionId, message}`, no id): `MessageSender.tryKiroSteer` uses it for text-only
  messages when the build advertises the method in
  `agentCapabilities._meta.kiro.extensionMethods` (`KiroSteerRequest.advertised`,
  per-connection flag like Dirac whisper); attachments and unadvertised builds queue.
- `_kiro/terminal/shell_type` is an agent-to-client request sent before `session/new` when
  the client does not advertise terminal support. The router answers `-32601`, which Kiro
  tolerates; do not advertise `terminal: true` without implementing the terminal methods.
- `session/update` reuses `session_info_update` for vendor state (`turn_start`, `turn_end`,
  `context_usage`, `turn_completion`, `session_usage` in credits, `focus_update` titles).
  Only the standard `title` field drives a live rename; unknown `_meta.kiro.kind` values must
  be ignored. Credit usage is not token usage, so the token panel stays empty.
- `_kiro/system/notify` (`{level, message}`) reports account-level pauses such as a rate-limit
  wait. `ServerProcessLifecycle.decodeKiroSystemNotice` turns it into a synthetic
  `system_notice` update with no session id; `SessionManager` routes a session-less one to the
  active panel (a wire-sent `system_notice` carrying a session id goes through the ordinary
  filter), `MessageTypeRegistry` calls `UIHandler.onSystemNotice`, and the thread renders the
  message as the info bubble, or the red error bubble when the level is `error`. The
  notification itself resets the connection idle watchdog (`handleMessage` touches on any
  inbound JSON), so the retry window restarts when it arrives; a pause longer than the session
  idle timeout still closes the connection. Do not treat the following stream silence as a
  retry signal or drop the notice: the prompt stays open while Kiro waits, and this bubble is
  the only explanation the user gets.

## Antigravity ACP Quirks

- `agy acp` advertises `loadSession`, session capabilities `{list,close,load,resume,fork}`
  (no `delete`), prompt `image` + `embeddedContext`, MCP `http`, and vendor state under
  `agentCapabilities._meta.antigravity`; there is no top-level `_meta.steering`.
- `session/new` returns `models` with `currentModelId`, modes
  `default`/`accept-edits`/`auto`/`plan`, and config options
  `{model, thought_level, mode}`. `session/set_mode`, `session/set_model` and
  `session/set_config_option` all work; the model dropdown uses the `model` config
  option, and `thought_level` is the reasoning effort.
- Steering is OFF until tested on a newer build. It exists in `agy acp` 1.5.0+ as a
  plain second `session/prompt`, but it resolves the **running** prompt's RPC with
  `end_turn` immediately while its chunks keep streaming,
  and the steer's own answer arrives after the first stream ends. Chunks carry no
  `messageId`, no read/absorption event marks where the steer joined, and a steer sent
  while a permission or question is pending is rejected with `-32603`. The catalog therefore
  keeps `requiresMessageQueue: true` and does NOT version-gate or interleave `agy`; do not
  add a second-prompt steer route unless the harness starts flushing the running turn's
  notifications before its response, ids its chunks and reports the steer boundary.
  Verified against 1.5.27; run `AgyLiveAcpSmokeTest` on a newer build before enabling it.
- `_session/steering` and `x.ai/interject` answer `-32601`, and the `_session/steer`
  notification is ignored.
- Chunks carry no top-level `messageId` (the deterministic fallback ids them), and usage
  arrives both as `usage_update` and in the prompt result.
- `session/new`'s `cwd` is honored by the agent's file tools; the Antigravity project
  concept stays inside the CLI.
- `session/list` ignores the `params.cwd` filter and returns sessions from every workspace
  (`/tmp`, `~/.gemini`, etc.); `SessionCatalog.getSessionsOnce` filters rows back down to the
  queried open project directory before applying `SESSION_LIST_LIMIT`.

## Muse ACP Quirks

- `muse acp` advertises `loadSession`, session capabilities `{list,resume}` (no
  `close`, `fork` or `delete`), prompt `image` + `embeddedContext`, MCP `http`, and
  no `_meta.steering`. Verified against Muse Code 1.4.28 with `--provider echo`.
- `session/new` returns approval modes
  `allowAll`/`promptUnmatched`/`onRequest`/`denyUnmatched` with a matching `mode`
  config option, and no `models` block: the model is fixed per process
  (`muse acp --model`) or in the CLI settings. `session/set_mode` and
  `session/set_config_option` work; `session/set_model` answers `-32601`.
  `supportsModelSelection` is runtime-stamped from the session response, and a
  model-backed run (wire log 2026-12-10, Muse 1.4.28) reports a real `model`
  config option with options — the model dropdown enables there. The echo probe
  saw no model row, which is why the catalog once pinned it false.
- The queue is the conservative default: with no steering extension and no observed
  mid-turn second prompt (echo answers instantly), `requiresMessageQueue: true` keeps
  mid-turn input honest. Re-probe with `MuseLiveAcpSmokeTest` (`-Dmuse.live=true`):
  before enabling any interleave, verify a second prompt into a running
  model-backed turn (needs `muse login`) steers instead of racing it.
- Chunks carry stable top-level `messageId`s, usage arrives as standard
  `usage_update` frames (with `_meta.dev.muse`), and `session/load` replays history
  updates. `session/list`, `session/resume` and `session/load` accept the standard
  `mcpServers` array; Muse's own embedded server stays attached alongside the
  plugin's (`sendsMcpServerConfig`).
- Tool calls and permission requests are untested: the echo provider never calls
  tools, and a model-backed run needs a `muse login` sign-in.

## Junie ACP Quirks

- `junie --acp=true` advertises `loadSession` inside `agentCapabilities`, session capabilities
  `{fork,list,resume,delete,close}`, prompt `image` + `embeddedContext`, MCP `http` + `sse`,
  `_meta.steering.supported`, and one `authMethods` entry (`jetbrains-account`, type `agent`).
- `session/new` may omit the `model` config option while the JetBrains AI entitlement is not
  confirmed; prompts then answer `-32002 No models are currently available for submission`.
  `session/set_model` with `junie-lite` (the free tier included with every JetBrains account)
  initializes the provider, and the server then pushes a `config_option_update` with the grouped
  `model` option reflecting the account's confirmed access. The row is named `Lite` under the
  `JetBrains AI` group ("Junie Lite" is the tier name). `SessionConfigOption` flattens the
  provider groups into leaf rows. The catalog therefore carries a **bootstrap** model
  (`bootstrapModelId: "junie-lite"`, `bootstrapModelName: "Lite"`, not a session default);
  `SessionOptionsCoordinator.withBootstrapModel` synthesizes that row only when the server reports none and
  no model was already selected, and `SessionManager` sends `session/set_model` immediately so a
  loaded session can prompt without failing. The server's list replaces the synthetic row, so a
  paid account sees its own models. `--model junie-lite` at launch is accepted but does not
  select a model for ACP.
- The agent mode (`default`/`plan`) and Brave Mode (`off`/`brave-auto`/`on`) also arrive as
  config options. The `mode` option carries no `category` (the id is the only signal), and
  `session/set_mode` answers `-32601` with a hint to use `session/set_config_option`; the
  catalog keeps `supportsSessionSetMode: false`. `SessionConfigOption` infers a blank category
  from the ids `mode`/`model`; `brave_mode` stays secondary so the agent dropdown binds the
  agent mode.
- An unauthenticated session opens fine; the first prompt answers `No models are currently
  available for submission`. Sign-in happens in the CLI (`junie` once, or `JUNIE_API_KEY`):
  the plugin does not implement ACP `authenticate`.
- `_session/steering` is real: a steer into a running turn answers `outcome: injected` and its
  text reaches the model's final answer (verified on 26.12.1). Chunks carry stable message ids
  and turns end with standard `usage_update` frames. A second `session/prompt` into a running
  turn is unverified, so `requiresMessageQueue` stays true as the fallback.
- Reproduce the model/steering behavior with
  `scripts/probe_acp.py --model-id junie-lite --prompt ... --steer ...`.

## Crow CLI (ACP v2, minimal path)

- `crow-cli acp2` is the v2 stdio server; the catalog entry launches `acp2` with
  `protocolVersion: "2"`. `crow-cli acp` (v1) is compatibility-only upstream and is not
  the catalog target.
- v2 negotiate uses `initialize` with `protocolVersion: 2`, required `info`, and
  `capabilities` (`elicitation.form`/`url` only; no `fs`/`terminal`). Capability markers
  are present objects, not booleans; `capabilities.session` provides the baseline
  `session/new`, `list`, `resume`, `close`, `prompt`, `cancel`, `update` methods.
- `session/prompt` is an acceptance ack `{messageId}`, never turn end. Turn completion
  comes from `state_update` (`running`, `requires_action`, `idle` + `stopReason`); the
  prompt response only suppresses the matching local `user_message` echo.
  `state_update` is handled in `SessionLifecycleHandler` before strategy dispatch; its
  error stop reason renders an error bubble and `max_tokens` reuses the truncation notice.
- `AcpV2UpdateProjector` (manager) owns the v2 upsert/patch state: message chunks and
  whole-message upserts, tool-call patch merging and content chunks, usage patches,
  and terminal state (base64 chunks decoded independently, snapshot replacement, ANSI
  sanitized). Agent-owned terminal output is projected into the referencing tool bubble
  as a text transcript; there is no client terminal execution or terminal emulator.
- v2 session loading always uses `session/resume` (with `replayFrom: {type:"start"}`
  when replaying history), never `session/load`. Crow's Python SDK alpha.7 does not
  send `replay_complete`; the resume response is treated as replay completion.
- v2 session/new and resume configOptions use `configId`; `SessionConfigOption` accepts
  it as an alias of `id`. `session/set_config_option` sends `configId` and
  `type: "id"` for select values (boolean sends `type: "boolean"`). MCP servers in v2
  always carry `type`; SSE is dropped and stdio commands must be absolute.
- Unknown v2 updates and `_`-prefixed vendor states are ignored. Forks, subagents,
  background-work lists, and v2 permission prompts are not implemented in this minimal
  path; crow's v2 agent does not require the latter for its built-in tool loop.

## Session Rename And Delete
- ACP has no rename. goose implements `_goose/unstable/session/rename`, exposed as
  `Harness.supportsSessionRename()` (id `goose` only). `SessionManager.renameSession` applies
  the local title first, then tells such a harness; a failure is logged and does not revert,
  because the dropdown already shows the new name and the next `session/list` would not.
- `session/delete` is gated on `agentCapabilities.sessionCapabilities.delete`, captured per
  connection by `ServerProcessLifecycle` exactly like `close`
  (`ProcessManager.isSessionDeleteSupported()`). `SessionControl.canDeleteSession()` enables
  the dropdown's "Delete Session…" item; `SessionManager.dropSessionLocally` closes the active
  session, invalidates the strategy cache and rebuilds the dropdown. A failed or unsupported
  call keeps the row — do NOT delete optimistically, or the user loses a live session's entry.
- Deleting is confirmed and permanent, unlike the local archive (`setHidden`) flag.

## SSE → EDT Session Race Guard
Capture the update's session id before `invokeLater`; on the EDT, drop it if it no longer matches
`SessionControl.getCurrentSessionId()`.
