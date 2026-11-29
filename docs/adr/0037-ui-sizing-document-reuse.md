# ADR 0037: UI sizing and document reuse

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/rendering/FitEditorPane`, `ui/chat/MessageBubble`,
  `ui/chat/ChatThreadPanel`, `BaseCollapsiblePane`

## Context

The chat thread has to stay responsive while content grows: long transcripts,
large tool outputs, deep paths in headers. Two costs dominate: re-measuring
components that cache nothing, and rebuilding HTML documents for every
finalized bubble.

Header truncation has a second constraint: a path cut at a fixed character count
loses its tail, which is the part that identifies the file.

## Decision

- `BaseCollapsiblePane` caches preferred/maximum size and clears the cache on
  `invalidate()`. After expand/collapse, repaint the enclosing viewport after
  layout.
- Keep streaming lightweight (`JTextArea`) and finalize to HTML after the
  cooldown; reuse the HTML document and retain the content LRU cache.
- Fit or elide headers in pixels during layout and preserve path tails. Do not
  truncate by a fixed character count.
- Draw welcome accents as icons; do not put emoji glyphs in UI bundle strings.
- Assistant bubbles span the thread width; constrain the right-aligned user
  bubble in `MessageBubble.AlignedRow`.
- Keep flat themed cards, left pin/queue accents, the left user avatar and the
  current thread grouping/gap behaviour. Do not restore shadows, full-height
  stripes or alternating avatars.
- UI components stop timers in `removeNotify()`. `BaseCollapsiblePane`
  intentionally retains its self-only mouse listeners; removing and re-adding
  them duplicates callbacks.

## Alternatives considered

- **Revalidate inside `getPreferredSize()`.** Rejected: infinite layout loop
  (ADR 0005).
- **Fixed character-count truncation.** Rejected: cuts the path tail that tells
  files apart.
- **Emoji glyphs in bundle strings.** Rejected: rendering and font differences
  across platforms.
- **Rebuild the HTML document on every finalize.** Rejected: the document and
  the content cache are what keep long transcripts responsive.
- **Remove and re-add the collapsible pane's listeners on toggle.** Rejected:
  duplicates callbacks.
- **Shadows, stripes, alternating avatars.** Rejected: visual noise and extra
  painting on the hot path.

## Consequences

- Long threads repaint and measure with bounded work.
- Path headers stay identifiable at any width.
- The visual language stays flat and theme-driven.
- Timers do not fire after a component leaves the hierarchy.
- New components that measure their own content must follow the caching and
  revalidation rules in ADR 0005.
