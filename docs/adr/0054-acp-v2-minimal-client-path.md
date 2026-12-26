# ADR 0054: ACP v2 client path (minimal, crow-focused)

- **Status:** Accepted
- **Date:** 2026-12-27
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/AcpV2UpdateProjector`, `manager/ServerProcessLifecycle`,
  `manager/SessionRpcClient`, `manager/AcpProtocolClient`,
  `ui/components/session/SessionLifecycleHandler`,
  `ui/components/session/PromptCompletion`, `ui/components/plan/PlanPanel`,
  `support/PlanState`, `model/AcpProtocolVersion`, `model/Harness`,
  commits `1892dcc1` (core, in 1.37.0), `749d532b`, `88ac2817`, `df4f4328`,
  `a33faf21`, `9182cf82`

## Context

ACP v2 is in Preview and differs from v1 in wire shape and lifecycle: capabilities and
`info` replace `clientCapabilities`/`agentInfo`, every support marker is an object, client
`fs` and `terminal` APIs are gone, the session baseline (`new | list | resume | close |
prompt | cancel | update`) is mandatory, `session/prompt` only acknowledges insertion
(`{messageId}`), turn completion arrives as `state_update`, updates use uniform
upsert/patch semantics, terminals are agent-owned, and `plan_update`/`plan_removed`,
notices, compaction updates, `subagent_update` and `session_message` are mandatory
baseline updates with no capability flag.

The official ACP Java SDK did not expose v2 when this path was built; the plugin owns its
JSON-RPC wire client (`AcpProtocolClient`). The dispatcher and UI consume v1-shaped
`SessionUpdate` records (`MessageTypeRegistry`, `SessionLifecycleHandler`, `PlanPanel`),
so a separate v2 consumer stack would double every rendering path.

The only v2 target today is crow-cli's `acp2` entry point (`crow-cli 0.1.53`), which runs
a root-session tool loop and does not use subagents, v2 permission prompts or forks. All
other catalog harnesses negotiate v1 and must stay unchanged.

## Decision

- **Negotiation is per connection**, selected from `Harness.protocolVersion()`; only
  `crow` declares `"2"` (it launches `crow-cli acp2`). The v2 `initialize` sends
  `protocolVersion: 2`, `info`, and `capabilities` with only `elicitation` (form + url),
  `session.compaction` and `session.notices`; v2 never advertises `fs` or `terminal`. A
  v2 handshake answering a protocol version other than 2 fails; there is no silent
  downgrade to v1.
- **One projection seam.** Every v2 `session/update` goes through
  `AcpV2UpdateProjector`, which owns per-session v2 state and emits existing v1-shaped
  `SessionUpdate`s into the same dispatcher and UI path. The v1 `SessionUpdateDecoder`
  stays untouched; v2 does not get a parallel UI pipeline.
- **Projected update surface:**
  - `user_message`, `agent_message`, `agent_thought` → existing chunk shapes; the local
    prompt echo is suppressed by the prompt ack `messageId` and expected-echo counting.
  - `tool_call_update` → patch merge (omitted unchanged, `null` clears, value replaces);
    `tool_call_content_chunk` appends; the tool `name` follows the same patch rules
    (survives updates, clears on `null`).
  - `state_update` → `MessageType.state_update`, consumed in `SessionLifecycleHandler`
    before dispatch: only an active turn's `idle` ends it (an initial or repeated idle is
    ignored); `stopReason: error` renders the error bubble from `error`, `max_tokens` the
    truncation notice, `cancelled` ends normally.
  - `terminal_update` / `terminal_output_chunk` → ANSI-sanitized text projected onto the
    referencing tool bubble (snapshot replacement, independently decoded base64 chunks);
    there is no client terminal execution or emulator.
  - `usage_update` patch merge; `compaction_update` / `compaction_summary_chunk` patch
    merge with a bounded retained summary and eviction on terminal status;
    `plan_update` / `plan_removed` keyed plans; `notice`; `config_option_update`
    (accepts `configId`); `_prefill_progress` → status message.
  - Unknown update types are ignored at FINE; `_`-prefixed vendor `state_update` states are
    progress, never a turn completion.
- **Prompt lifecycle.** A v2 `session/prompt` response is an acceptance ack, never turn
  end: `MessageSender` uses `PromptCompletion.onPromptAccepted` (the queued path logs
  the ack only) and never runs the v1 `onPromptCompleted` path. Pre-insertion errors keep
  the existing failure/restore flow.
- **Session baseline.** v2 always uses `session/resume` (with
  `replayFrom: {type: "start"}` when replaying history), never `session/load`; `close` and
  `resume` are baseline capabilities, `delete` and `fork` are gated on the advertised
  `capabilities.session`. Config options use `configId`; `session/set_config_option`
  adds `type: "id"` for select values and sends `type: "boolean"` for toggles. v2 MCP
  servers carry a `type` discriminator, SSE entries are dropped, and stdio commands must
  be absolute. The resume response is treated as replay completion (crow does not send
  `replay_complete`).
- **Envelope.** Top-level JSON-RPC batch arrays and null request ids are rejected with
  `-32600`. Client request handlers are registered with the negotiated version: v1 `fs/*`
  handlers exist only on v1 connections.
- **Advertise only what is rendered.** v2 `session.compaction` and `session.notices` are
  advertised because the projector handles them; `fs` and `terminal` are never advertised
  on v2.
- **Scope limit (explicit):** mandatory v2 baseline features beyond the root-session loop
  are not implemented here: `subagent_update`, child-session tracking/isolation,
  `session_message` / `session_message_chunk`, `state_update.background`, child
  permissions and elicitations, v2 forks and v2 permission prompts. Unknown update types
  are dropped. Subagent baseline support is a separate change; full v2 conformance must
  not be claimed until it lands.

## Alternatives considered

- **Stay v1-only until the official Java SDK exposes v2.** Rejected: blocks crow-cli
  acp2, and the plugin already owns the wire client; version awareness stays confined to
  the negotiation, projector and baseline seams.
- **Project v2 into a parallel update pipeline or UI model.** Rejected: doubles the
  dispatcher/UI consumers and lets the two renderings drift.
- **Implement the whole mandatory baseline, subagents included, before shipping v2.**
  Deferred: larger scope than any shipped harness needs; crow's tool loop runs without
  subagents, and subagent support needs its own isolation and stats design.
- **Fall back to v1 when the agent answers a different protocol version.** Rejected: the
  catalog chose the protocol; a mismatch must fail loudly rather than run the wrong wire
  contract.
- **Emulate a terminal or execute v2 terminal calls locally.** Rejected: v2 terminals are
  agent-owned and display-only; the plugin projects their output as text.
- **Advertise every draft v2 capability (`fork`, `archive`, `options`, ...).** Rejected:
  advertise only what the dispatcher can render; unstable capabilities are not implied by
  `protocolVersion: 2`.

## Consequences

- `crow-cli acp2` works for single-root-session turns (negotiation, prompt ack,
  `state_update` turn end, tool/terminal/usage/plan/compaction projection, resume), and
  all v1 harnesses are unaffected.
- A v2 agent that uses subagents loses child activity, and child permission requests are
  auto-rejected because the child is not a known session descendant; child elicitations
  still display but carry no subagent attribution. Child
  `available_commands_update`/`config_option_update` still reach
  `ProcessManager.notifyListeners` before session routing.
- `replay_complete` is not tracked; an agent that streams replay asynchronously after the
  resume response would need that handling for replayed usage and children.
- v2 client `fs`/`terminal` handlers are gone; tool access comes through MCP servers or
  the agent's own execution.
- `AcpV2UpdateProjector` is the v2 protocol seam: new v2 updates belong there and map to
  an existing `SessionUpdate`/`MessageType` shape (or a new `MessageType` handled in
  `MessageTypeRegistry`).
- Tests: `AcpV2UpdateProjectorTest` (18), `ServerProcessLifecycleRequestRegistrationTest`,
  `SessionRpcClientTest`, envelope cases in `AcpProtocolClientTest`, and the opt-in live
  smoke `CrowLiveAcpSmokeTest` (`-Dcrow.live=true`).
- Behavioural docs: `docs/agent/sessions-and-harnesses.md` (Crow CLI ACP v2 minimal
  path), `docs/agent/chat-and-streaming.md` (ACP v2 Prompt Lifecycle).
