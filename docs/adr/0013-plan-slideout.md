# ADR 0013: Plan slideout placement

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`, `contract/UIHandler`,
  `ui/session/SessionLifecycleHandler`, `ui/chat/PlanPanel`,
  `ui/assistant/AssistantTopComponent`

## Context

A harness can send a plan: an ordered list of entries, each pending, in progress
or done. Rendering the plan as a Markdown chat bubble puts it in the transcript,
where it scrolls away and is repeated on every update. The user needs the current
plan visible while the turn runs, not buried between messages.

The plan also needs somewhere to live that does not steal space from the input.
The chat thread is the natural owner of the space, because the plan describes
what the thread is doing.

## Decision

Plan updates (`case "plan"` in `StrategyRegistry`) do **not** render as a
Markdown chat bubble. They call `UIHandler.updatePlan(entries)` with a
priority-sorted `PlanEntry` list. `SessionLifecycleHandler` forwards the entries
with the same session-race guard as `displayMessage`.

`ui/chat/PlanPanel` docks at the **SOUTH** of the thread window, inside
`AssistantTopComponent`'s `threadWindow` wrap. It squeezes `ChatThreadPanel`'s
viewport and never the input textbox.

Panel behaviour:

- collapsed by default;
- the header shows the first unfinished entry plus done/total;
- clicking the header toggles it;
- it clears on session start and on `onSessionLoading(true)`. Harness replay can
  re-populate it while LOADING, so `updatePlan` is deliberately **not** gated by
  `shouldCapture`.

Do not reintroduce a plan `displayMessage` call. Do not move the panel between
the split divider and the input area: it must borrow space from the thread only.

## Alternatives considered

- **Render the plan as a chat bubble.** Rejected: clutters the transcript and
  repeats the whole plan on every update.
- **Place the panel above the input.** Rejected: steals input space and pushes
  the composer down as the plan grows.
- **Place it between the split divider and the input area.** Rejected: it would
  compete with both panes instead of belonging to one.
- **Gate `updatePlan` on `shouldCapture`.** Rejected: the harness replay during
  LOADING would be dropped and the panel would stay empty until the next update.

## Consequences

- The plan is visible for the whole turn and collapses when not needed.
- The thread loses vertical space while the panel is expanded; the input keeps
  its size.
- Session start and LOADING must clear the panel, or a new session inherits the
  old plan.
- The panel is owned by the thread window, so moving the thread moves the plan
  with it.
