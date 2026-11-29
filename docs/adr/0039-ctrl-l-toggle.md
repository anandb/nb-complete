# ADR 0039: Ctrl+L toggle and shortcut registration

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/assistant/AssistantTopComponent`, `ui/assistant/ToggleAssistantAction`,
  `layer.xml`

## Context

Ctrl+L toggles the assistant sidebar. NetBeans has two ways to wire that: a
shortcut on the `TopComponent` annotation, or a layer registration of an
`Action`. In RELEASE220 the annotation does not support shortcut registration.

The generated open action is also not the right target: it opens the panel but
does not close it, so a toggle registered against it only ever opens.

## Decision

The assistant's registration annotations must stay together:

- `@TopComponent.Registration`
- `@ActionID(id="github.anandb.netbeans.ui.AssistantTopComponent")`
- `@TopComponent.OpenActionRegistration(preferredID="AssistantTopComponent")`

Register `ToggleAssistantAction` in `layer.xml`. Both
`Menu/Window/Assistant.shadow` and `Shortcuts/D-L.shadow` (Ctrl+L) must target
it, not the generated open action.

The action uses `AssistantTopComponent.findInstance().toggleVisibility()`:
close only when `isOpened() && isShowing()`; otherwise open if needed and
activate. Do not intercept Ctrl+L in a `KeyEventDispatcher`.

## Alternatives considered

- **Shortcut on the `TopComponent` annotation.** Rejected: not supported in
  RELEASE220.
- **Bind Ctrl+L to the generated open action.** Rejected: it only opens, so the
  shortcut cannot toggle.
- **`KeyEventDispatcher` interception.** Rejected: fragile, fires for other
  components, and conflicts with editor bindings.
- **Two actions (open and close).** Rejected: two menu items for one toggle and
  a state to keep in sync.

## Consequences

- Ctrl+L works as a true toggle and appears in the Window menu.
- The three annotations must stay on the class; removing one breaks the
  association the layer expects.
- The action's close condition distinguishes "open but not showing" (in another
  mode) from "visible", so it opens rather than closing in that state.
- A future NetBeans release that supports annotation shortcuts can change the
  wiring, but not the toggle semantics.
