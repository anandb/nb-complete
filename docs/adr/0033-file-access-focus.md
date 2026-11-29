# ADR 0033: Agent-driven file access must not steal focus

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/AcpRequestRouter`, `mcp/FileSystemToolProvider`,
  `ui/editor/EditorContextCapture`

## Context

The agent reads and writes files while the user is working. Opening a file in
the editor is useful, but activating it moves the user's cursor, closes their
popup and interrupts typing. A write is not a navigation request.

NetBeans offers both: `EditorCookie.openDocument()` opens a document in the
background, while `open()`, `requestActive()` and their equivalents activate the
editor.

## Decision

- Open and write in the background.
- Use `FOCUS` only for an explicit user navigation request.
- `EditorCookie.openDocument()` is suitable for background writes.
- Do not activate editors through `open()`, `requestActive()` or equivalent
  from an agent-driven file operation.

## Alternatives considered

- **Activate the editor on every write.** Rejected: steals focus and disrupts
  the user on each agent edit.
- **A modal file open.** Rejected: blocks the UI for a background operation.
- **Use `FOCUS` for all writes.** Rejected: same focus theft, with more code.
- **Do not open the file at all.** Rejected: the user often wants to see the
  change; background opening preserves that without the interruption.

## Consequences

- Agent edits do not move the user's focus; the file is open when they look for
  it.
- A user-initiated "open this file" action still uses focus, because that is the
  explicit request.
- Any new file tool must call the background open path; using `open()` is a
  regression even if it looks simpler.
