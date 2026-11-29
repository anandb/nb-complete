# ADR 0041: User messages are a wrapping JTextArea

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/chat/MessageBubble`, `ui/chat/BubbleFactory`,
  `support/ToolDataExtractor`

## Context

User messages are short, plain text. They are rendered twice: while the user's
message is being placed in the thread (the local echo) and at finalization. The
assistant side needs `FitEditorPane` for Markdown, but using the same HTML
renderer for user text pays for parsing and layout that user text does not use.

Harness noise still has to be stripped at finalization, and the stripping must
also apply to the streaming path.

## Decision

- User bubbles are a wrapping `JTextArea`, for both streaming and finalization.
- Do not use `FitEditorPane` or HTML for user text.
- `MessageBubble.finalizeStreaming` strips harness noise via
  `ToolDataExtractor.stripMessageNoise`, then refreshes the `JTextArea`.
- The one-argument overload must delegate to the two-argument overload.

## Alternatives considered

- **`FitEditorPane`/HTML for user text.** Rejected: heavy and unnecessary for
  plain text.
- **No stripping.** Rejected: harness noise leaks into the bubble (see ADR
  0012).
- **A separate strip method for the user path.** Rejected: duplicates the
  stripping rules and drifts from copy and finalization.
- **Render user text only at finalization.** Rejected: the user expects to see
  their message immediately.

## Consequences

- User text renders cheaply and wraps without HTML layout.
- The same stripping runs on the visible path and on copy.
- The overload delegation keeps one implementation of the finalize logic.
- A future need for rich user text (links, code) would require a renderer change
  and an explicit decision, not a silent switch.
