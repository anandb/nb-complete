# ADR 0053: Preamble as a system prompt through handshake-advertised transports

- **Status:** Accepted
- **Date:** 2026-12-27
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionRpcClient`, `manager/ServerProcessLifecycle`,
  `manager/ConnectedSession`, `manager/PreambleSender`, `manager/SessionManager`,
  `docs/agent/sessions-and-harnesses.md` (Client-Provided System Prompt Transports),
  commits `977ca595`, `c0ace0cf`, `3740c7be`

## Context

The constructed session preamble (critical rules, the IDE inline-renderers line, and
the user preamble; `PreambleSender.fullPreamble()`) used to be posted as the first
assistant-only `session/prompt` turn. That costs a turn, echoes into the transcript as
a user message (until replay stripping removes it), and reaches the model as user text
rather than as instructions.

Harnesses that accept client-supplied system prompts advertise it in three incompatible
shapes, and one adapter can carry a different shape in a different release:

- **Standard ACP** `systemPrompt`: `agentCapabilities.sessionCapabilities.systemPrompt`
  (v1) or `capabilities.session.systemPrompt` (v2), an object marker; the request carries
  `systemPrompt: {mode: "append", content: [{type: "text", text}]}`.
- **Antigravity vendor block**: `agentCapabilities._meta.antigravity.systemPrompt.append:
  true`; the request carries `params._meta.antigravity.systemPrompt.append = <text>`.
- **Bare `_meta.systemPrompt`**: the initialize result carries
  `_meta.systemPrompt: {append?, replace?}`; the request carries
  `params._meta.systemPrompt = {append: <text>}`. `@automatalabs/pi-acp` reads this shape
  on `session/new`, `session/load`, `session/resume` and `session/fork` (a bare string
  means replace; unknown keys are rejected as `-32602 invalid_system_prompt`), and
  claude-agent-acp shares it.

Coverage is a property of the build, not of the harness id: `@automatalabs/pi-acp` 0.9.4
advertises the bare shape, while `@geohar/pi-acp` 0.4.0, `jetbrains-pi-acp` and the
original `pi-acp` advertise nothing, and `jetbrains-pi-acp` rejects a `systemPrompt`
parameter outright. Sending a transport that was not advertised is therefore not merely
ignored — it can fail the call.

The preamble toggle can also change while the config-confirmation dialog is open, after
`session/new` has already been issued on the wire.

## Decision

- Capture the three transports **per connection** from the `initialize` response, reset at
  every spawn: standard (v1 `agentCapabilities.sessionCapabilities.systemPrompt`, v2
  `capabilities.session.systemPrompt` object marker), Antigravity
  (`agentCapabilities._meta.antigravity.systemPrompt.append: true`), bare meta (an object
  `result._meta.systemPrompt`). Never infer a transport from the harness id or the catalog,
  and never send one the agent did not advertise.
- Attach the preamble in **append** mode on session setup: `session/new`, and
  `session/fork`/`session/resume`/`session/load` when the attach is not read-only. Never
  use replace mode. Forms are the three above; a blank preamble attaches nothing (no
  empty `_meta` block).
- Precedence when one build advertises several transports: **standard, then Antigravity,
  then bare meta**. A legacy aggregate `supportsSystemPrompt()` flag with no specific
  transport keeps sending the standard parameter.
- Skip the prompt-turn preamble **only when `session/new` actually attached** a non-blank
  preamble (`SessionRpcClient.lastCreateAttachedSystemPrompt()`). `PreambleSender` then
  fires `preambleStarted`/`preambleDone` and the startup card as before, but posts no
  prompt chunks. If the preamble is blank, disabled, the transport is unadvertised, or the
  toggle became empty during the config-confirm window, post it as the regular prompt
  turn — never lose it silently.
- The config-confirmation gate and the startup card lifecycle are unchanged.
- An adapter that advertises no transport keeps the regular prompt-turn preamble and gets
  no `systemPrompt` parameter and no `_meta` block.

## Alternatives considered

- **Always post the preamble as a prompt turn.** Rejected: costs a turn, appears as a user
  message, and delivers instructions as user text.
- **Send the standard `systemPrompt` parameter whenever the harness is `pi`.** Rejected:
  the Pi adapter family disagrees on the wire (`jetbrains-pi-acp` rejects the parameter,
  others advertise nothing); only the handshake can decide.
- **Encode the transport in `harness-catalog.yaml`.** Rejected: it is a per-build wire
  fact already advertised at `initialize`; catalog flags go stale across adapter releases
  and binary aliases (`pi-acp`, `jetbrains-pi-acp`, `openma-pi-acp`).
- **Use replace mode.** Rejected: it would wipe the adapter's own system prompt and coding
  instructions.
- **Decide the skip from the preamble setting at send time.** Rejected: the setting can
  flip while the confirm dialog is open, after `session/new` already carried (or omitted)
  the text; the wire outcome must drive the skip.
- **Probe an adapter with one transport and fall back on error.** Rejected: adapters
  reject malformed or unsupported system-prompt input with `-32602` and may leave no
  session behind; advertisement is the contract.

## Consequences

- Where a transport is advertised, the preamble reaches the model as system instructions
  without a first prompt turn; everywhere else behaviour is unchanged.
- Adding an adapter with a new transport is a capability-capture plus request-builder
  pair, not a harness-id branch.
- Tests cover each capture shape, the non-advertising `_meta` shape and a non-object
  `_meta.systemPrompt` value (`ServerProcessLifecycleTest`), transport precedence and
  blank handling (`SessionRpcClientTest`), and the delivery-gated skip
  (`PreambleSenderTest`).
- Live smoke against `@automatalabs/pi-acp` 0.9.4 (2026-12-27): the model echoed a canary
  passed via `_meta.systemPrompt.append` on `session/new` and a new canary after
  `session/resume`.
