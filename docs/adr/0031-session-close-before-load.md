# ADR 0031: session/close before session/load

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionRpcClient`, `manager/SessionManager`,
  `manager/ServerProcessLifecycle`, `manager/ProcessManager`

## Context

Before loading a session, the plugin may need to cancel or close it so the
server releases whatever it holds. Doing that unconditionally is destructive:
a plain session switch would cancel the load it is about to perform, and a
session that this server generation never loaded is unknown to it.

`session/close` is also not universal: it exists only when the agent advertises
`sessionCapabilities.close`, and that capability is per connection, not per
harness id.

## Decision

- Capture `sessionCapabilities.close` per connection and reset it on process
  start.
- Before loading, cancel/close only when the target is **already loaded by this
  server generation**.
- Gate the call on the capability, and swallow close failures so the load
  continues.
- A plain session switch must not cancel the target load.
- Do not make cancel/close unconditional.

## Alternatives considered

- **Unconditional cancel/close.** Rejected: kills in-flight work on every
  switch and can cancel the very load that follows.
- **Skip close entirely.** Rejected: leaves stale sessions bound to the server,
  which then answers `not_found` or refuses a new load.
- **Gate on harness id instead of capability.** Rejected: the same harness can
  advertise `close` on one connection and not another.
- **Fail the load when close fails.** Rejected: close is best-effort cleanup;
  the load is still worth attempting.

## Consequences

- A switch does not destroy the session it is switching to.
- A session this generation loaded is cleaned up before a reload.
- An agent without `session/close` still loads, with the stale-session risk
  accepted.
- The capability must be reset with the rest of the per-connection state, or a
  reconnect inherits the previous connection's answer.
