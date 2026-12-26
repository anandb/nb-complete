# ADR 0013: Plan slideout placement

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/MessageTypeRegistry`, `contract/UIHandler`,
  `ui/components/session/SessionLifecycleHandler`, `ui/components/plan/PlanPanel`,
  `ui/assistant/AssistantTopComponent`, `support/PlanState`, `manager/AcpV2UpdateProjector`

## Context

A harness can send a plan: an ordered list of entries, each pending, in progress
or done. Rendering the plan as a Markdown chat bubble puts it in the transcript,
where it scrolls away and is repeated on every update. The user needs the current
plan visible while the turn runs, not buried between messages.

The plan also needs somewhere to live that does not steal space from the input.
The chat thread is the natural owner of the space, because the plan describes
what the thread is doing.

ACP v2 can publish several plans at once: `plan_update` is keyed by `planId` and
carries either `items` or a `markdown` body, and `plan_removed` deletes one by id. A
session reload can replay plans, including cancelled ones, and a live cancellation must
stay visible while the session keeps running.

## Decision

Plan updates (`case "plan"` in `MessageTypeRegistry`) do **not** render as a
Markdown chat bubble. They call `UIHandler.updatePlan(entries)` with a
priority-sorted `PlanEntry` list. `SessionLifecycleHandler` forwards the entries
with the same session-race guard as `displayMessage`.

Keyed plans (`plan_update`/`plan_removed`, forwarded by `AcpV2UpdateProjector`) travel a
separate contract: `updatePlanItems(planId, entries)` for `type: items`,
`updatePlanMarkdown(planId, content, path)` for `type: markdown`, and
`removePlan(planId)` for `plan_removed`. `PlanPanel` keeps them in a per-plan map
(`PlanState`) for the current session and clears the map on a session change; the legacy
`plan` update keeps the `LEGACY_KEY` entry. Unknown plan types and blank ids are ignored.

`ui/components/plan/PlanPanel` docks at the **SOUTH** of the thread window, inside
`AssistantTopComponent`'s `threadWindow` wrap. It squeezes `ChatThreadPanel`'s
viewport and never the input textbox.

Panel behaviour:

- collapsed by default;
- the header shows the first unfinished entry plus done/total;
- clicking the header toggles it;
- it clears on session start and on `onSessionLoading(true)`. Harness replay can
  re-populate it while LOADING, so `updatePlan` is deliberately **not** gated by
  `shouldCapture`.

Multi-plan behaviour:

- With more than one plan held, the expanded panel shows a tab strip above the rows
  (both item and markdown plans; the label is the markdown heading, its source basename,
  the plan key, or `Plan n`). The collapsed header keeps the active plan's next
  unfinished entry and adds a `position/N` indicator. Overflow tabs scroll horizontally;
  keyboard focus on a tab survives a tab-strip rebuild.
- Selection without a user-pinned choice: stay on the visible plan while it is in
  progress; switch to another in-progress plan only when the visible one stops being in
  progress; with no plan in progress show the newest non-cancelled plan, or the newest
  plan overall when every plan is cancelled. A tab click pins the choice
  (`userSelectedPlan`) until that plan is removed or cancelled. Concurrent in-progress
  plans must not make the view jump between them.
- Live `plan_removed` marks the plan cancelled and keeps it visible with cancelled
  styling (title suffix/icon/progress hidden), selecting the newest in-progress or
  non-cancelled replacement. While a session load replay is running
  (`PlanPanel#setReplaying`, driven by `SessionLifecycleHandler`), `plan_removed` removes
  the plan outright, and when replay finishes every cancelled plan is pruned so a
  reloaded session never shows a cancelled plan. A reload that only replayed completed
  plans selects the newest completed one.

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
- **Show only the newest plan and discard the rest.** Rejected: concurrent plans
  (e.g. a workflow plus a sub-plan) are real, and a user who switched tabs must keep
  their choice.
- **Jump to whichever plan updated last.** Rejected: concurrent in-progress plans would
  make the view flicker between them.
- **Drop cancelled plans as soon as `plan_removed` arrives.** Rejected for live
  sessions: the user should see that the plan was cancelled; only a load replay prunes
  them.
- **Offer the legacy `plan` path for keyed plans.** Rejected: a single unkeyed slot
  cannot hold multiple plans or address one by id for removal.

## Consequences

- The plan is visible for the whole turn and collapses when not needed.
- The thread loses vertical space while the panel is expanded; the input keeps
  its size.
- Session start and LOADING must clear the panel, or a new session inherits the
  old plan.
- The panel is owned by the thread window, so moving the thread moves the plan
  with it.
- Multiple plans add a tab strip (expanded) and a `position/N` indicator (collapsed);
  plan state is keyed per plan and cleared on a session change, so a new session never
  shows another session's plans.
- A cancelled plan stays visible live and disappears on the next replay; anything that
  relies on `removePlan` without the replay flag will keep cancelled plans on screen.
- `UIHandler` plan methods are additive defaults, so a test double that only implements
  `updatePlan` keeps compiling and ignores keyed plans.
