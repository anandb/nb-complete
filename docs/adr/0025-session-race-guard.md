# ADR 0025: Session race guard between stream and EDT

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`,
  `ui/session/SessionLifecycleHandler`, `contract/SessionControl`

## Context

`session/update` notifications arrive on a reader thread and are marshalled to
the EDT with `invokeLater`. Between the capture and the EDT run, the user can
switch sessions. The queued update then belongs to the session that is no
longer active.

Applying it to the new session corrupts the visible thread: messages, plans and
status from one session appear in another. Blocking session switches while a
stream runs avoids that but makes the UI feel frozen and can deadlock on a
permission prompt.

## Decision

Capture the update's session id before `invokeLater`. On the EDT, drop the
update if it no longer matches `SessionControl.getCurrentSessionId()`.

The guard is applied at the same point as the display path, so every update type
(message, plan, status, thought, tool) shares it.

## Alternatives considered

- **Apply the update regardless.** Rejected: it corrupts the active session's UI
  with another session's content.
- **Block session switching during streaming.** Rejected: poor UX and a
  deadlock risk when a permission request is pending.
- **Buffer updates per session and replay on switch.** Rejected: unbounded state
  and it still renders content the user did not ask to see.
- **Trust the harness to stop sending after a switch.** Rejected: the update may
  already be in flight; the client must decide.

## Consequences

- A switch mid-stream is safe: late updates for the old session are discarded.
- The session id must be captured before the EDT hop, not read inside it, or the
  guard compares the new id with itself.
- Updates that are dropped are not replayed; the session's own reload/attach is
  the source of truth when the user returns to it.
- Any new asynchronous UI update must capture the id the same way.
