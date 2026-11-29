# ADR 0040: Connection and lifecycle handling

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `project/ACPStartup`, `manager/AcpProtocolClient`,
  `manager/ServerProcessLifecycle`

## Context

Plugin startup runs inside the IDE's start sequence. `@OnStart` runnables execute
on the EDT while the plugin is being installed, so any file I/O, database open
or project access performed there blocks installation and shows up as a hang.

The ACP connection has a similar failure mode: a dead server leaves the reader
blocked on a pipe, and a caller waiting on a request future must not hang
forever. At the same time, a reconnect must not fire during an intentional
shutdown.

## Decision

Startup:

- `@OnStart` (`ACPStartup`) posts all heavy work to one background
  `RequestProcessor`: preference migration, store migration, project manager
  start and the update check. The EDT only schedules.
- The sidebar opens through `WindowManager.invokeWhenUIReady`, never directly
  from the startup runnable.

Connection:

- Read and write loops catch `IOException` themselves. Pending request futures
  are failed with that exception; `notifyConnectionError` and
  `notifyDisconnection` run their handlers.
- A write failure notifies the connection-error handler, which triggers
  reconnection unless the client is closing. Do not add a second reconnection
  path or block the reader thread in a callback.
- `close()` fails every remaining future with `IOException("Client closed")` and
  notifies disconnection before clearing the maps, so handlers can still read
  connection state.
- Request timeouts are idle timeouts against `lastDataTime`, not absolute
  deadlines; a stream that keeps receiving data is never killed by its timeout.

## Alternatives considered

- **Run startup work on the EDT.** Rejected: blocks plugin installation and IDE
  startup.
- **A blocking connection-error callback.** Rejected: the reader is already in a
  failure path; a blocking callback can deadlock the pipe.
- **Absolute per-request deadlines.** Rejected: kills a request that is still
  receiving data.
- **Leave pending futures to complete on their own.** Rejected: callers hang
  after the server dies.
- **Reconnect on every exception, including shutdown.** Rejected: intentional
  close would start a new server.

## Consequences

- Plugin installation finishes without waiting for file or database work.
- A dead server fails pending requests instead of hanging the UI.
- Reconnection happens once, on the write-failure path, and respects shutdown.
- The sidebar appears when the UI is ready, not while the IDE is still
  installing.
