# ADR 0008: Usage stats store

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `db/H2UsageStatsStore`, `contract/ToolCallRecorder`,
  `contract/SessionQuery`, `db/schema.sql`, `db/queries.sql`, `db/Sql`

## Context

The token panel needs durable per-message usage, model lists and pin state. Three
kinds of data arrive at different times and from different places:

- usage attribution, when a message arrives (`message_usage`, the standard
  `usage_update`, and the harness's own model report);
- tool usage, per execution, including ACP `fs` requests and MCP calls made by
  the harness;
- model lists, reported by a harness after `initialize` and not always complete.

The IDE is a Swing application: a database call on the EDT freezes the UI, and
a full pipe or a slow disk can deadlock the reader that is supposed to deliver
the next event. The store also outlives a single session, so schema changes must
be survivable across upgrades and downgrades, and a half-open database must not
take the plugin down with it.

## Decision

`H2UsageStatsStore` is a **single-executor** store: every database operation
runs on one background executor, never on the caller thread and never on the
EDT. Reads are served from memory-backed caches for pins and model lists;
writes persist deltas. Startup writes are preserved rather than dropped.

The data rules:

- Model lists expire entries that a harness stops reporting one hour after its
  latest report. Pruning happens only when a new report arrives, so a slow
  harness does not lose its list between reports.
- `SCHEMA_VERSION` is bumped for semantic changes and a migration is added;
  there is no destructive reset. Only an absent schema-version row means legacy;
  an invalid value fails safely.
- Model ids are canonicalised at attribution. Never fall back to the global
  dropdown model, which is wrong when a provider alias or sub-agent differs.
- Usage is attributed when messages arrive, not at turn end.
- Tool usage is recorded per execution through `ToolCallRecorder`, attributed
  through `SessionQuery`. Do not add turn-end counters, and do not drop calls
  that have no session.
- ACP `fs/read_text_file` / `fs/write_text_file` requests and external MCP
  executions from goose, codex-acp, opencode and omp are recorded as
  `server/tool`. The internal `nb` server is never recorded here — `McpTools`
  already records it, and double counting follows.
- If the store fails to open, it is marked unavailable and only an explicit user
  retry may open it again, at most twice. Do not retry automatically.
- Catch executor rejection after shutdown. Close the store from `ACPShutdown`;
  flushing does not release the H2 file lock.

SQL lives in `db/schema.sql`, named statements in `db/queries.sql`. `db/Sql`
slots own controlled identifiers: do not inline SQL and do not rebind a
slot-owned parameter.

## Alternatives considered

- **SQLite.** Rejected: H2 is already on the plugin class path and its embedded
  mode is adequate; adding a second native dependency buys nothing.
- **In-memory only.** Rejected: usage and pins must survive an IDE restart, and
  the token panel shows stored history.
- **Synchronous database calls on the EDT.** Rejected: freezes the IDE and can
  deadlock on the pipe or the file lock.
- **Turn-end counters for tool usage.** Rejected: a turn can be cancelled or
  lose its end event; per-execution recording does not.
- **Automatic reopen on failure.** Rejected: a corrupt or locked store would
  retry in a loop and flood the log; an explicit retry is visible to the user.

## Consequences

- Every caller can use the store without knowing about the executor; the cost is
  that reads may lag the latest write by one executor turn.
- A schema change requires a migration and a version bump in the same commit;
  downgrades keep the store readable because an absent row is treated as legacy.
- Model lists drop a harness's stale entries after an hour of silence, which
  keeps the dropdown current without pruning on every read.
- The internal `nb` MCP server must stay out of the external capture path; that
  exclusion is load-bearing for the tool counts.
- Tests must not resolve the production store from Lookup; inject a double
  through the `SessionStore` seam or `SessionManager.setStoreForTest`.
