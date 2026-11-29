# ADR 0035: OpenHands system prompt as thought

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`, `model/Harness`

## Context

OpenHands sends its system prompt as a thought update. Rendered as-is, it
appears in the chat as an assistant thought: a long instruction block that the
user did not write and cannot act on. It also prints a banner to stdout when it
starts.

The harness is otherwise normal, so suppressing all of its thoughts would lose
genuine reasoning.

## Decision

- Filter thoughts whose text begins with the system-prompt marker
  (`System Prompt:`) from display.
- Suppress the stdout banner with `OPENHANDS_SUPPRESS_BANNER=1`.
- Route `session/update` through the full pipeline to the UI; do not add a
  display shortcut for OpenHands.

## Alternatives considered

- **Show the system prompt as a thought.** Rejected: clutters the transcript and
  confuses the user about who wrote it.
- **Suppress every OpenHands thought.** Rejected: loses useful reasoning.
- **Broad text-pattern stripping.** Rejected: a pattern that matches more than
  the marker removes genuine thoughts that quote it; the prefix is the harness's
  own marker.
- **A separate OpenHands display path.** Rejected: duplicates the pipeline and
  drifts from the other harnesses.

## Consequences

- The system prompt stays out of the transcript while genuine thoughts render.
- The filter is a narrow prefix match, so a thought that merely mentions "System
  Prompt:" later in its text is kept.
- The banner is suppressed at the process level, before it reaches the log or
  the UI.
- The pipeline stays shared, so OpenHands gets the same turn-end and rendering
  behaviour as every other harness.
