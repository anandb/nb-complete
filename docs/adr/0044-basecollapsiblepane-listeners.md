# ADR 0044: BaseCollapsiblePane listener retention

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/BaseCollapsiblePane`, ADR 0005, ADR 0037

## Context

`BaseCollapsiblePane` adds mouse listeners to its own header to toggle
expansion. A common cleanup pattern is to remove the listeners when the pane is
collapsed or removed, then add them again on the next expansion. With this
pane's self-only listeners, that doubles the callback: the toggle fires twice
and the pane immediately reopens.

The pane also measures its content. Without a size cache, every layout pass
recomputes the preferred and maximum size, which shows up as layout thrashing in
the thread.

## Decision

- `BaseCollapsiblePane` intentionally retains its self-only mouse listeners.
  Removing and re-adding them duplicates callbacks.
- It caches preferred/maximum size and clears the cache on `invalidate()`.
- After expand or collapse, repaint the enclosing viewport after layout.
- UI components stop their timers in `removeNotify()`.

## Alternatives considered

- **Remove and re-add listeners on toggle.** Rejected: duplicate callbacks and
  double toggles.
- **No size cache.** Rejected: recomputes size on every layout pass.
- **Revalidate on `invalidate()`.** Rejected: can feed the layout loop described
  in ADR 0005.
- **Leave timers running after removal.** Rejected: callbacks fire against a
  component that is no longer in the hierarchy.

## Consequences

- A toggle fires once per click.
- Expansion does not trigger a full re-measure of the pane.
- The enclosing viewport is repainted once, after layout, rather than per child.
- Timer cleanup stays in `removeNotify`; listener cleanup is deliberately not
  part of it.
- This ADR is an addendum to ADR 0005 and ADR 0037; where they overlap, they
  describe the same mechanism.
