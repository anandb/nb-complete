# ADR 0027: ACP server working directory (experimental)

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionManager`, `manager/ServerProcessLifecycle`,
  `manager/ProcessManager`, `support/ProjectPaths`

## Context

A harness runs with a working directory, normally the project the user opened.
When the user switches project groups, or opens a session that belongs to
another project, the server may need a different directory.

Harnesses differ: `changeWorkingDirectory` is not universal (currently only
goose supports moving it live). Restarting the server always works but
terminates the sessions it currently serves. Making the preference live would
race with active sessions.

## Decision

`projectSwitchRestart.enabled` is read at **startup**; changing it requires an
IDE restart.

- When on, `session/new` and `session/load` rebind by restarting the server,
  regardless of harness support.
- When off (the default), new sessions do not bind or restart. On
  `session/load`, only harnesses that support `changeWorkingDirectory` (goose)
  move the cwd live before loading; a failed move is logged and the load
  continues.
- Rebind terminates the sessions the server was serving.
- Bind handshakes to their client and generation, compare canonical paths, and
  do not auto-reload during `explicitSessionOps`.
- Manual restarts and preference-driven restarts are independent of this option.

## Alternatives considered

- **Make the preference live.** Rejected: it races with active sessions and can
  restart a server mid-turn.
- **Auto-reload when the path changes.** Rejected: disrupts the user in the
  middle of work.
- **Unconditionally restart on every load.** Rejected: kills served sessions
  even when the directory did not change.
- **Assume every harness can move its cwd.** Rejected: the capability is not in
  the base ACP contract.

## Consequences

- The default keeps the current, compatible behaviour: no restart, live cwd move
  only where the harness supports it.
- Turning the option on is a deliberate restart-on-switch mode; the user accepts
  that served sessions end.
- Canonical path comparison prevents a rebind when the same directory is
  expressed differently.
- The generation check keeps a rebind handshake from binding to a client that
  has already been replaced.
