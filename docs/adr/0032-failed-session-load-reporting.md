# ADR 0032: Failed session/load is reported, not silently completed

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `contract/SessionListener`, `manager/SessionManager`,
  `manager/AcpProtocolClient`, `ui/session/SessionLifecycleHandler`

## Context

`session/load` and `session/resume` can fail after the MCP and startup retries
are exhausted. The agent may still keep the session open, so
`SessionManager.loadSessionFromServer` completes with `null` rather than
throwing. Without a separate event, the UI rendered an empty thread as if the
load had succeeded.

Two failures need specific handling:

- Hermes `unknown_execution`, a lost-turn refusal (see ADR 0020);
- OMP's `Could not restore model <id>`, answered because its model catalogue
  settles a few seconds after `initialize`.

## Decision

When the load fails after retries, `loadSessionFromServer` still completes with
`null` but **must** emit
`SessionListener.onSessionLoadFailed(sessionId, reason)`. `reason` is
`rootMessage(ex)`, which appends the harness's `error.data.details` (Hermes
`unknown_execution`, an unrestorable model, goose's textual `error.data`).
`AcpProtocolClient` logs `error.data` with the error response for the same
reason.

`SessionLifecycleHandler.onSessionLoadFailed` only announces the failure:

- an `info` notice bubble (`createInfo`: grey italic on the sunken background,
  **not** `error_response`'s red fill);
- `STATUS_Error` in the status label;
- loading off.

It must never tear down the thread, clear `currentSessionId`, or set
`turnEnded` the way `onSessionError` does.

OMP retry: `SessionManager.withModelRestoreRetry` retries "Could not restore
model" for **OMP only**, across about 10 s (`{2, 3, 5}` s delays) inside a 60 s
chain budget, before the failure reaches `onSessionLoadFailed`. Do not re-add the
blanket "unrestorable models are permanent" exclusion — it made loads that
succeed seconds later fail immediately. Do not extend the retry to other
harnesses without re-measuring. The lost-turn and `-32601` exclusions are
unchanged.

## Alternatives considered

- **Silent completion.** Rejected: the UI shows an empty thread as a successful
  load.
- **Tear down the session on failure.** Rejected: loses the session context and
  prevents a retry.
- **Blanket "unrestorable model is permanent".** Rejected: OMP populates its
  catalogue late, so the same load succeeds seconds later.
- **Extend the OMP retry to every harness.** Rejected: unmeasured; only OMP has
  shown this transient, and extra retries delay real failures.

## Consequences

- A failed load is visible and distinguishable from an empty session.
- The thread and the session id survive the failure, so the user can retry.
- OMP gets its late-catalogue grace; other harnesses fail fast.
- The notification is informational, not an error state: it does not flip the
  toolbar into a failed turn.
