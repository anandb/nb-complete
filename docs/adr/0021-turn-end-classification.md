# ADR 0021: Turn-end classification and prompt failures

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`,
  `ui/session/SessionLifecycleHandler`, `ui/session/MessageSender`,
  `manager/AcpProtocolClient`

## Context

Harnesses do not agree on how a turn ends. Some send `responding_finished`,
some `end_turn`, some a bare RPC `stopReason`, and some send none of the usual
notifications while a run is active. Cursor permits interleaved prompts, so a
late completion from an earlier prompt can arrive while a newer turn runs.

Prompt failures are equally varied. A harness may report an auth failure or an
out-of-credits condition as an RPC error with a code and a data field, or as
plain text. Classifying by text is fragile and breaks when a harness changes its
wording or the locale.

Getting either wrong is visible: a premature turn end flips Stop to Go while the
agent is still working, and a missed failure leaves the UI waiting forever.

## Decision

End a turn on `responding_finished`, `end_turn`, an RPC `stopReason`, or a load
config-options update, and flush pending text. Never treat
`available_commands_update` as turn end.

- Cursor's interleaved prompts: ignore stale completions by **send generation**.
- Call `onUserPromptSent` only when a prompt is actually sent.
- Finalize through `stopStreaming()` → `finalizeStreaming()`.
- `stopReason=max_tokens` drives the truncation notice. Do not also inspect
  goose per-chunk flags.
- Classify prompt failures by `RpcFailure` code and data — goose auth as
  `-32000/turn_failed`, credits as `-32603/credits_exhausted` — never by message
  text.
- Check `MessageType` before adding an update.
- OpenHands' `sendsSystemPromptAsThought` filters `System Prompt:` thoughts, and
  its stdout banner is suppressed with `OPENHANDS_SUPPRESS_BANNER=1`.
- Route `session/update` through the full pipeline to the UI; do not add a
  shortcut for one harness.

## Alternatives considered

- **Classify failures by message text.** Rejected: fragile, locale-dependent,
  and wrong when a harness rewords an error.
- **Treat `available_commands_update` as turn end.** Rejected: it finalizes the
  bubble while the agent is still producing text.
- **Absolute timeouts per request.** Rejected: kills a stream that is still
  receiving data (see the idle-timeout rule).
- **Let a late completion end the current turn.** Rejected: with Cursor's
  interleaved prompts it tears down the newer turn; the generation check is what
  distinguishes them.

## Consequences

- Turn end has one classification point, so a new harness adds a signal there
  rather than in the UI.
- A stale completion is dropped instead of ending the wrong turn.
- Failures carry their harness's code and data through to the UI, which can show
  the right message without parsing English.
- The truncation notice comes from `stopReason`, so per-chunk heuristics must
  not be added alongside it.
