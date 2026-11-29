# ADR 0020: Hermes lost-turn attach (`unknown_execution`)

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionManager`, `manager/SessionRpcClient`,
  `manager/ProcessManager`, `model/Harness`

## Context

When the Hermes 0.23 gateway restarts during a turn, it records the interrupted
turn as a pending admission with `status=unknown` in `state.db`
(`session_admissions`). Until that admission is discarded, the gateway refuses
every **mutation** for the session.

`session/load` with `mcpServers` counts as a mutation, because it resumes
through an editor-MCP policy update. The gateway answers `-32603 Internal error`
with `error.data.details = "unknown_execution"`. A plain attach
(`mcpServers: []`) loads the transcript normally. MCP on load is supported —
the refusal is the lost-turn gate, not a missing capability.

Waiting does not settle this: the admission stays pending until someone
discards it.

## Decision

`SessionManager.loadSessionFromServer` treats `unknown_execution` as a
definitive answer:

- `isStartupRetryable` must **not** retry it;
- the load retries **once read-only** (`SessionRpcClient.loadSessionFromServer(
  ..., editorMcp=false, List.of())`) so the history loads;
- the read-only retry skips `closeBeforeLoad`, because the first attempt already
  handled cancel and close.

Do not drop the retry. Without it the session cannot open at all, and every
later `session/prompt` answers `not_found`.

Recovery is the harness's own notice, streamed into the attach. It names
`/discard <admission_id>` (or `hermes sessions discard <session_id>` in a
terminal). Send that command through `session/prompt` after the read-only
attach; the adapter allows a text-only `/discard` past the pending turn. The
gateway keeps the session's previously bound MCP servers, so the read-only
attach does not strip the `nb` tools.

## Alternatives considered

- **Retry the load with MCP.** Rejected: every attempt is a mutation and fails
  the same way; no number of retries discards the admission.
- **Drop the read-only retry.** Rejected: the session cannot be opened, and the
  user sees every later prompt fail with `not_found`.
- **Treat it as a permanent failure.** Rejected: the notice gives the user a
  recovery path; hiding it leaves the session unusable.
- **Discard automatically.** Rejected: discarding is the harness's decision
  about a lost turn and is destructive; the user must choose.
- **Wait and retry.** Rejected: a pending admission does not expire.

## Consequences

- A lost-turn session opens read-only with its history, and the user can recover
  it by sending the harness's discard command.
- The session's MCP binding survives the read-only attach, so recovery does not
  lose the IDE tools.
- `unknown_execution` must stay out of the startup-retry list; adding it back
  turns a clear refusal into a retry loop.
- The retry is one-shot and specific to this error; other load failures still go
  through the normal retry and reporting paths.
