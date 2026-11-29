# ADR 0022: Session rename and delete capability gating

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionManager`, `manager/ServerProcessLifecycle`,
  `manager/ProcessManager`, `contract/SessionControl`, `model/Harness`

## Context

ACP has no rename method and no delete in its base capability set. Harnesses
differ: goose implements an unstable rename, and `session/delete` exists only
when an agent advertises `sessionCapabilities.delete`. A UI that always offers
both actions produces calls that fail or, worse, a delete that removes the row
before the harness confirms it.

A local archive already exists (`setHidden`), which is reversible and is a
different user intent from delete.

## Decision

Rename:

- `_goose/unstable/session/rename` is exposed as
  `Harness.supportsSessionRename()` (goose only).
- `SessionManager.renameSession` applies the local title first, then tells such
  a harness. A failure is logged and does **not** revert, because the dropdown
  already shows the new name and the next `session/list` would not.

Delete:

- `session/delete` is gated on `agentCapabilities.sessionCapabilities.delete`,
  captured per connection by `ServerProcessLifecycle` exactly like `close`
  (`ProcessManager.isSessionDeleteSupported()`).
- `SessionControl.canDeleteSession()` enables the dropdown's
  "Delete Session…" item.
- `SessionManager.dropSessionLocally` closes the active session, invalidates the
  strategy cache and rebuilds the dropdown.
- A failed or unsupported call keeps the row. Do **not** delete optimistically,
  or the user loses a live session's entry.

Deleting is confirmed and permanent, unlike the local archive (`setHidden`)
flag.

## Alternatives considered

- **Optimistic delete.** Rejected: when the harness refuses, the row is gone
  while the session still exists on the server.
- **An ACP-native rename.** Rejected: the protocol has none.
- **Unconditional cancel/close before rename.** Rejected: breaks an active
  session for a title change.
- **Revert the local title on rename failure.** Rejected: the dropdown already
  shows the new name, and the next list would not restore the old one
  consistently.
- **Treat delete like archive.** Rejected: users expect delete to remove the
  session, and the capability is explicit.

## Consequences

- Rename is a local-first operation with best-effort propagation; a harness that
  does not support it still gets a useful title in the dropdown.
- Delete appears only where the connection advertises it, and a failure leaves
  the UI truthful.
- The strategy cache must be invalidated after a delete, or the next prompt
  resolves a stale harness strategy.
- Both capabilities are per connection, not per harness id, so a reconnect
  re-reads them.
