# ADR 0015: Mini assistant coexists with the main sidebar

- **Status:** Superseded by ADR 0052
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/assistant/MiniAssistantDialog`, `ui/assistant/ToggleMiniAssistantAction`,
  `ui/assistant/AssistantTopComponent`

## Context

The plugin has a docked sidebar (`AssistantTopComponent`) and a small floating
dialog. The toolbar's "Launch Mini Assistant" button used to minimize the
sidebar, and the Alt+L toggle did the same. That behaviour assumed the user
wanted only one panel at a time, but it discards the main context: the thread,
the input and the plan all disappear when the mini dialog opens.

A modal dialog was the other option, and it blocks the rest of the IDE.

## Decision

- The toolbar "Launch Mini Assistant" button opens `MiniAssistantDialog`
  **without** closing the main sidebar. The old `minimizeToDock()` call is
  removed so both panels coexist.
- `ToggleMiniAssistantAction` (Alt+L) does **not** close the sidebar either. It
  only toggles the dialog's visibility and focus.

Both panels are views over the same session; opening one does not end, replace
or minimize the other.

## Alternatives considered

- **Minimize the sidebar when the dialog opens.** Rejected: the user loses the
  main context and has to reopen it after using the mini assistant.
- **Modal dialog.** Rejected: blocks the IDE and defeats the purpose of a small
  helper panel.
- **Hide the sidebar and restore it on close.** Rejected: the same context loss,
  only with more state to restore.
- **Separate session for the dialog.** Rejected: the mini assistant is meant to
  act on the current conversation.

## Consequences

- Both panels can be open at once; the toolbar button and Alt+L must not assume
  the sidebar is closed.
- `minimizeToDock()` must not be reintroduced in the launch path; doing so
  recreates the bug this ADR fixes.
- The dialog does not own the session lifecycle; closing it leaves the session
  and the main panel intact.
