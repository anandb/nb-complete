# ADR 0052: Mini assistant removed in favour of one sidebar with a collapsible header

- **Status:** Accepted
- **Date:** 2026-12-20
- **Deciders:** Anand Balasubramanian
- **Supersedes:** ADR 0015 (Mini assistant coexists with the main sidebar)
- **Related:** `ui/assistant/AssistantTopComponent`, `ui/components/assistant/ChatLayoutBuilder`

## Context

ADR 0015 recorded that the floating mini-assistant dialog coexists with the
docked sidebar: opening one panel must not minimize or replace the other.

Since then the mini assistant has been removed entirely. The permission and
elicitation surfaces it duplicated now render only in the main sidebar, and
the space it saved is recovered differently: the sidebar header (session
dropdown, working-directory row, toolbar buttons) collapses to reclaim
vertical space, via a chevron button or the **Toggle Toolbars** tab action,
and re-expands from a down-arrow control at the top of the sidebar.

Keeping two panels meant every interactive surface — permission requests,
elicitation forms, input — needed two hosts and two focus/activation paths.
The sidebar alone removes that duplication.

## Decision

- There is no mini assistant. `MiniAssistantDialog` and
  `ToggleMiniAssistantAction` are deleted; no code path may reference a
  second assistant surface.
- Space recovery is the collapsible sidebar header instead: chevron button
  or **Toggle Toolbars** collapses it; hovering the top of the collapsed
  sidebar reveals the control that brings it back.
- Permission requests and elicitations therefore have exactly one host: the
  sidebar permission panel (see ADR 0049 and ADR 0051 for the elicitation
  behaviour itself).

## Alternatives considered

- **Keep the mini assistant alongside the collapsible header.** Rejected:
  the header collapse already provides the compact mode, and two surfaces
  double the host and focus-path maintenance for permission/elicitation.
- **Hide and restore the sidebar on mini open.** Rejected by ADR 0015 and
  still rejected: context loss plus restore state.
- **Keep the mini dialog as the only surface.** Rejected: the full sidebar
  (thread, plan, session controls) is the primary workspace; a floating
  dialog cannot replace it.

## Consequences

- ADR 0015 is superseded. Its rules (never minimize the sidebar on launch,
  no `minimizeToDock()` in the launch path) no longer apply because there
  is no launch path.
- `AssistantTarget` routing decisions that chose between the mini dialog
  and the sidebar are gone; send-to-assistant actions target the sidebar.
- Guide passages and agent docs must not describe a mini strip; elicitation
  and permission behaviour is documented once, for the sidebar.
