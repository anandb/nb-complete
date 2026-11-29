# ADR 0006: Project-event coalescing with SlidingTask

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `support/SlidingTask`, `project/ACPProjectManager`,
  `ui/platform/DefaultPlatformBridge.ProjectContextImpl`, `manager/FileCacheManager`,
  `manager/SessionManager`, `manager/ModelListStore`, `manager/PinnedMessageStore`,
  `tasks/TaskQueryProvider`, commit `6aa490c6`, issue #5

## Context

`OpenProjects` fires `PROPERTY_OPEN_PROJECTS` and `PROPERTY_MAIN_PROJECT` once per
project during startup and again on project-group switches. A listener that fans
out, rescans the filesystem or refreshes a remote list therefore does one full
run per event: with ten projects open that is ten session-list RPC calls, ten
cache rebuilds and ten EDT fan-outs.

The first fixes were hand-rolled `RequestProcessor.Task.schedule(delay)`
coalescers, one per site, each with its own delay and its own shutdown handling.
That pattern is easy to get wrong: a fresh `RP.post(...)` per event (the bug in
issue #5) still queues one run per event, and a synchronous `syncActiveProject()`
in the listener blocks the event thread and repeats the diff for every project.

Two constraints shape the fix:

- The work must not run on the EDT, and Swing work produced by it must still
  reach the EDT.
- The first read after startup cannot wait for the window: session restoration
  and the project dropdown read the cache immediately.

## Decision

One helper, `support/SlidingTask`, wraps a single `RequestProcessor.Task`. Every
`schedule()` restarts the window, so a burst runs the body once, `delayMs` after
the last trigger. `scheduleNow()` runs on the next processor turn for an
immediate first build; `cancel()` drops a pending run.

The burst-prone sites go through it:

- `project/ACPProjectManager` — `syncTask`, 250 ms. `start()` still calls
  `syncActiveProject()` directly so startup readers see the project list without
  waiting for the window.
- `ui/platform/DefaultPlatformBridge.ProjectContextImpl` — `notifyTask`, 250 ms;
  the fan-out still marshals to the EDT, now once per burst.
- `manager/FileCacheManager` — `rebuildTask`, 1000 ms; `scheduleNow()` covers
  the initial build.
- `manager/SessionManager` — `projectRefreshTask`, 250 ms, so a project switch
  refreshes the session list once instead of once per project.
- `manager/ModelListStore` and `manager/PinnedMessageStore` — preference flush
  tasks.
- `tasks/TaskQueryProvider` — per-query reload and push slots.

Rules that follow from this:

- Do not reintroduce a bare `RP.post(...)` or one
  `SwingUtilities.invokeLater(...)` per event in these listeners.
- A listener registered late must replay current state:
  `ACPProjectManager.setProjectOpenListener()` replays the already-open projects,
  otherwise the burst it missed is lost for good and the session dropdown stays
  empty.
- Register and unregister the listener symmetrically; `stop()` removes it from
  the IDE singleton.

`UpdateCheckerService` is deliberately not converted: it schedules a
variable-delay cycle and gates `start()` on `isFinished()`, which `SlidingTask`
does not model.

## Alternatives considered

- **Post one runnable per event.** Rejected: queues one full run per event; this
  is the behaviour issue #5 reported.
- **Handle the event synchronously in the listener.** Rejected: blocks the event
  thread and repeats the diff or scan for every project.
- **Keep per-site hand-rolled tasks.** Rejected: copies of the same coalescer
  with drifting delays, shutdown handling and test coverage.
- **One shared task for every site.** Rejected: the sites need different delays
  and unrelated bodies; one task would serialise unrelated work and let a slow
  cache rebuild delay a project switch.
- **Convert `UpdateCheckerService`.** Rejected: a variable delay plus
  `isFinished()` is a different scheduling model.

## Consequences

- A burst of N events costs one run per site per window. Duplicate scans, RPCs
  and EDT fan-outs disappear.
- Reads can lag by up to the window (250 ms for project state, 1000 ms for the
  file cache). Startup avoids the lag with the direct first sync and
  `scheduleNow()`.
- The body runs off the EDT. Any Swing work must marshal itself; the project
  fan-out does so once per burst, not once per event.
- `SlidingTaskTest` covers burst coalescing, the window, `cancel()` and
  reschedule. New sites should reuse it rather than adding another task.
- Coalescing does not replace the event diff: `syncActiveProject()` still
  compares old and new directories, so a coalesced run reports the net change of
  the whole burst.
