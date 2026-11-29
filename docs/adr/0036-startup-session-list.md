# ADR 0036: Startup session/list optimization

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/SessionManager`, `manager/SessionRpcClient`,
  `manager/DefaultSlashCommandInterceptor`, `ui/assistant/AssistantTopComponent`

## Context

The session dropdown needs the session list at startup. Calling
`session/list` from more than one place produced three duplicate RPCs on every
IDE start, and each full listing could return the user's entire history.

Session titles are also not fully event-driven. A harness may rename a session
itself and send no title in `session_info_update`; `session/list` is the only
source.

## Decision

- Only `deferStartupSessionLoad()` calls `session/list` at startup, after
  `SESSION_LOAD_STARTUP_GRACE_MS`. Do not re-add `refreshSessions()` to
  `initChat()` or the immediate `componentOpened()` path.
- Load the **first page only** and cap the dropdown at `SESSION_LIST_LIMIT`
  (20) rows: `getSessionsOnce` calls `rpcClient.getSessions(directory, null)`
  once, `distinctById` drops a duplicate id and `limitSessions` truncates.
- Do not follow `nextCursor`: loading every page floods the dropdown with the
  user's whole history.
- `DefaultSlashCommandInterceptor` calls `refreshSessions()` when the
  `/title`-without-arguments turn completes, because that turn produces an
  LLM-chosen name. Do not remove it, and do not move it to a timer or to
  `session_info_update` (that is the refresh storm this optimization removed).
- `onSessionRenamed` must capture `wasSelected` **before** replacing the
  dropdown item: the replacement removes the selected object, which clears the
  combo selection, and the closed dropdown then renders blank or the old title.

## Alternatives considered

- **Refresh on `initChat()`.** Rejected: duplicate RPCs at startup.
- **Follow `nextCursor`.** Rejected: floods the dropdown and slows startup.
- **Refresh on `session_info_update`.** Rejected: a refresh storm for harnesses
  that emit it often.
- **Refresh on a timer.** Rejected: polls when nothing changed and still misses
  the `/title` completion moment.
- **Drop the `/title` refresh.** Rejected: the dropdown keeps the old title
  until the IDE restarts.

## Consequences

- Startup issues one list call, and the dropdown shows at most 20 rows.
- Older sessions are reachable by another means, not by paging the whole
  history into the dropdown.
- A rename shows immediately; the selection is preserved across the item
  replacement.
- Any new refresh path must go through the same single call site, or the
  duplicate RPCs return.
