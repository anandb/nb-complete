# ADR 0038: Config combo enabled state

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/session/ConfigPanelController`, `contract/ProcessControl`

## Context

The model, agent and thinking combos are enabled only when the harness reports
the field as available and the plugin is not processing a turn. Storing one
combined "enabled" flag conflates those two conditions: a processing toggle can
overwrite a capability flag, and the combo then stays disabled after the turn
ends.

Calling `combo.setEnabled()` directly at each update point makes the last writer
win, which is how the capability flag gets lost.

## Decision

`ConfigPanelController` stores the model/agent/thinking capability flags
**separately** from `processing`. `applyEnabledState()` computes
`field && !processing` for each combo, and is the only place that enables or
disables them.

Update capability flags from options, toggle processing on the EDT, and reapply
when the options panel becomes visible without overwriting those flags.

## Alternatives considered

- **Direct `combo.setEnabled()` calls.** Rejected: overwrites capability flags
  and depends on call order.
- **One combined flag.** Rejected: loses the distinction between "harness does
  not report this field" and "a turn is running".
- **Recompute on every keystroke.** Rejected: unnecessary work and more places
  that can write the wrong state.
- **Disable everything while processing and re-enable everything after.**
  Rejected: re-enables fields the harness does not support.

## Consequences

- A combo is enabled exactly when its field is supported and no turn is running.
- Toggling processing cannot clobber a capability flag.
- The options panel can become visible mid-turn and still show the right state.
- Any new config field adds a capability flag, not another `setEnabled` call.
