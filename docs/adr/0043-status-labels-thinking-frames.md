# ADR 0043: Status labels and thinking frames

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/assistant/AssistantTopComponent`, `ui/chat/MessageBubble`

## Context

The status label and the thinking indicator sit in the toolbar next to each
other. Status text can be long (a harness name, a model, an error detail), and
the thinking indicator animates. If either changes size while a turn streams,
the toolbar shifts on every update: buttons move under the user's cursor.

The model dropdown has a related problem: replacing its model with a shorter
list while a session is open makes the combo shrink.

## Decision

- Status labels are length-capped.
- Thinking frames keep a constant width and update through the status helper.
- Merge incoming model options; do not replace the model, so an open session's
  dropdown does not shrink.

## Alternatives considered

- **Uncapped labels.** Rejected: the toolbar shifts as status text changes.
- **Variable-width thinking frames.** Rejected: visible jitter during
  streaming.
- **Replace the model options on every update.** Rejected: the dropdown shrinks
  and the selected item can jump.
- **A fixed-width label.** Rejected: wastes space for short statuses; capping is
  enough.

## Consequences

- The toolbar geometry is stable during a turn.
- Long status text is truncated rather than resizing the toolbar; the full value
  remains available where it is set.
- Model updates add to the existing list, so a session's dropdown does not
  collapse.
- New status text must go through the helper, not set the label directly.
