# ADR 0010: Renderer selection for chat content

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/rendering/MarkdownStyledRenderer`, `ui/rendering/FitEditorPane`,
  `ui/chat/MessageBubble`

## Context

The chat has two very different rendering jobs:

- streaming activity and thought panes, which receive many small appends and are
  collapsed most of the time;
- final assistant bubbles, which need full Markdown: lists, links, nested
  styling, code blocks.

Swing's HTML engine (`JEditorPane` with an `HTMLEditorKit`) supports the second
job but is heavy: every document change re-parses and re-lays out the view tree.
Using it for streaming appends makes the CPU cost grow with the length of the
transcript and produces visible jank.

## Decision

Two renderers, chosen by job:

- `MarkdownStyledRenderer` bypasses the Swing HTML engine entirely. It inserts
  text ranges with `SimpleAttributeSet` into a `JTextPane`. Use it for streaming
  collapsible activity and thought panes.
- `FitEditorPane` renders complete HTML/CSS through Swing's native engine. Use
  it for main chat bubbles that need lists, links and nested styling.

The split is deliberate: lightweight streaming, full fidelity at rest.

## Alternatives considered

- **`FitEditorPane` everywhere.** Rejected: too heavy for streaming; each append
  re-parses the document and the cost grows with transcript length.
- **`MarkdownStyledRenderer` for final bubbles.** Rejected: attribute ranges
  cannot express lists, links or nested block styling.
- **A third renderer (custom layout).** Rejected: two jobs, two established
  implementations; a third adds maintenance without a new capability.
- **Plain text everywhere.** Rejected: loses formatting the final transcript
  needs.

## Consequences

- Streaming cost stays proportional to the appended text, not to the transcript.
- Final rendering keeps full Markdown fidelity but is not used on the hot path.
- A component that needs both must switch renderers at finalization rather than
  trying to make one behave like the other.
- New content kinds must pick a side explicitly; mixing them in one pane
  reintroduces the cost this decision avoids.
