# ADR 0034: session/cancel is a notification without an id

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/ProcessManager`, `manager/AcpProtocolClient`,
  `ui/assistant/AssistantTopComponent`

## Context

The Stop button has to cancel the running turn. ACP specifies `session/cancel`
as a **notification**: it has no `id` and the server sends no response.

Sending it as a request makes the client wait for a response that never comes,
and some agents reject the id outright. Either way, Stop can leave the toolbar
in a state where the turn looks finished but the server is still running.

## Decision

`session/cancel` **must** be sent as a notification without an id, through
`ProcessManager.sendNotification("session/cancel", Map.of("sessionId", ...))`.

Stop must restore all toolbar controls and the input, not only the stop button.

## Alternatives considered

- **Send it as a request with an id.** Rejected: protocol violation; the client
  waits for a response that the spec does not define.
- **Use `session/prompt` with a cancel flag.** Rejected: not in the ACP spec and
  not implemented by the harnesses.
- **Rely on the turn-end notification to restore the toolbar.** Rejected: a
  cancelled harness may not emit one, leaving Stop stuck.

## Consequences

- Stop is fire-and-forget on the wire, and the UI restores itself immediately.
- The server may still be finishing cancellation when the UI is ready for the
  next prompt; the session state machine handles the transition.
- Any new cancellation path must use the notification form, not a request.
