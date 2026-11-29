# ADR 0014: Preference migration ordering to the store

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `db/PrefsMigration`, `db/H2UsageStatsStore`, `support/PluginSettings`

## Context

History, session metadata, pins and model lists used to live in NetBeans
preferences. They now belong in the usage store. The migration runs on the
user's existing profile and must survive:

- a crash or disk-full in the middle of the move;
- a value that no longer parses;
- a store that is temporarily unavailable;
- a downgrade that runs an older build without the store.

Deleting a preference before its row is durable loses the data. Writing the same
input-history rows twice duplicates the transcript.

## Decision

`runPrefsMigration()` migrates the four datasets with **separate markers**, one
per dataset, so a failure in one does not block the others.

Ordering is fixed:

1. write the rows;
2. write the marker;
3. delete only the keys that were successfully stored.

If a write fails, the marker stays unset and the migration retries on the next
start. A parse skip is final: the value is kept as-is rather than retried
forever. Unreadable keys are kept and reported without blocking startup.

Do not retry partial input-history inserts: a retry after a partial success
duplicates rows. The marker for that dataset is written only when the whole
insert succeeded.

## Alternatives considered

- **Delete-then-write.** Rejected: a crash between the two loses the user's
  history.
- **One marker for all datasets.** Rejected: one failed dataset would block the
  other three indefinitely.
- **Retry every unparseable value.** Rejected: a permanently malformed value
  would retry on every start and never succeed.
- **Fail startup on an unreadable key.** Rejected: a single bad preference must
  not prevent the IDE from opening.
- **Retry a partial input-history insert.** Rejected: duplicates rows in the
  transcript, which is worse than a delayed migration.

## Consequences

- The migration is resumable per dataset and idempotent when the marker was
  written.
- Preferences remain the fallback for any dataset that has not migrated, so a
  downgrade still reads its data.
- A write failure delays the migration instead of losing it; the cost is a
  repeated attempt on the next start.
- The input-history dataset is the exception to "retry until it works": its
  marker is all-or-nothing and a failed partial insert is reported, not retried.
