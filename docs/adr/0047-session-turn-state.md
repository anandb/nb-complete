# ADR 0047: Separate session readiness from prompt activity

- **Status:** Proposed
- **Date:** 2026-12-12
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionManager`, `manager/SessionStateMachine`, `manager/TurnStateMachine`,
  `ui/session/MessageSender`

## Context

`SessionState.STREAMING` means the session is loaded and can accept messages; it does not mean a
prompt is running. Using that state to enable Stop exposes Stop while idle and makes cancellation
change session readiness. The JSON-RPC reader already dispatches notifications continuously; the
service routes `session/update` by session identity, not by prompt state.

Steering has an additional constraint: some steering paths use a real `session/prompt` request
(Hermes `/steer`) but only add guidance to the original turn. Treating every prompt-shaped request
as a new turn would make Hermes' immediate steer result end the original prompt.

## Decision

- Keep `SessionState` for session readiness: `IDLE`, `LOADING`, `STREAMING`.
- Add `TurnState`: `IDLE`, `RUNNING`, `STOPPING`. `SessionManager` tracks its session id
  separately from the lifecycle state.
- `canStopMessage()` is true only for a `RUNNING` turn belonging to the current, ready session.
  Stop transitions the turn to `STOPPING` and sends `session/cancel` for that turn's session id;
  it never changes `SessionState`. The cancel is tied to the turn it was requested for: one still
  queued when a newer prompt starts is dropped rather than cancelling that prompt. The 5 s safety
  timeout clears the turn state only, never the transcript-capture admission marker.
- Turn-end callbacks carry a session id and only clear the matching turn. Loading any session resets
  the old tracked turn; a late end from that session cannot clear a later session's turn. Deferred
  Stop work also carries a turn epoch, so an old cancel or recovery timeout cannot touch a newer turn
  in the same session.
- `session/update` and vendor notifications remain independent of both state machines. Keep the
  current/descendant/null-session notice routing rules in `SessionManager.handleSseUpdate`.
  `refreshSessions` remains global.
- Mark turns at prompt-origin call sites, not in the transport. Steering joins an existing turn
  and never starts or ends it. `_session/steering` `promptRequired`/`startedNewTurn` clears the
  old tracked turn; the draft is restored. Hermes `/steer`'s quick result remains unwired.
- The UI Stop card follows turn-state events. Displaying an inbound message alone does not enable
  Stop. A Stop click does not immediately call the turn-end callback while cancellation is being
  dispatched; that race could clear the turn before `session/cancel` is sent.

## Consequences

- Message sending and session loading depend on session readiness; mid-turn steering/queue routing
  depends on turn activity.
- Session switches hide Stop for the new session and reset the old tracked turn when the load starts.
  A late RPC completion or end signal from the old session is ignored once another session owns the
  turn state.
- Transcript capture continues to use its separate admission flag and also refuses while the
  current session has an active prompt.
- The plugin cannot distinguish a stale same-session `end_turn` notification from the current
  turn because ACP supplies no run/turn id on that notification. RPC completions are guarded by
  `MessageSender`'s send generation.

## Alternatives considered

- **Keep one `SessionStateMachine` for session and prompt state.** Rejected: `STREAMING` means the
  session is ready, so Stop would remain enabled between prompts and cancellation would block
  unrelated session operations.
- **Gate inbound notifications on `TurnState`.** Rejected: session updates and notices may arrive
  outside a prompt. Receipt stays independent; routing remains session-scoped.
- **Start a turn for every `session/prompt` call in `ProcessManager`.** Rejected: Hermes `/steer`
  uses `session/prompt` but is not a new turn.
