# ADR 0028: goose custom notifications

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/ServerProcessLifecycle`, `manager/strategy/StrategyRegistry`,
  `manager/AcpProtocolClient`

## Context

goose has a private notification channel, `_goose/unstable/session/update`, that
carries two things the standard ACP updates do not:

- `message_usage`, with the resolved model and token counts for an execution;
- `status_message`, a live status line.

It also sends a standard `usage_update` for the same execution. Taking both
double-counts usage. Taking `status_message` as transcript pollutes the history
with lines that are not messages. The resolved model can differ from the
dropdown value when a provider alias or a sub-agent is in use.

## Decision

Enable the channel through
`clientCapabilities._meta.goose.customNotifications=true`.

- Decode `message_usage` and `status_message`. Ignore the channel's duplicate
  `usage_update`, because goose also sends the standard update.
- `UpdateData.status` is a `JsonNode` and may be text or an object; both are
  handled.
- Capture `message_usage` per execution, dedupe by message id, skip LOADING
  replay, and retain compaction rows that have no id.
- Treat `status_message` as live status, never transcript. Do not reset Ready
  during a turn.
- Attribute usage from `_meta.goose.inference.resolvedModel`, then the
  requested/session model. Never use the dropdown value when a provider alias or
  a sub-agent may differ.

## Alternatives considered

- **Process the duplicate `usage_update` as well.** Rejected: double-counts the
  same execution in the usage tables.
- **Treat `status_message` as a transcript entry.** Rejected: pollutes history
  with status lines and survives a reload as a fake message.
- **Attribute with the dropdown model.** Rejected: wrong when the harness
  resolves an alias or a sub-agent runs a different model.
- **Ignore the custom channel and rely on standard updates.** Rejected: the
  resolved model and the live status line exist only here.

## Consequences

- Usage is complete without double counting, and the token panel can show the
  model that actually ran.
- Live status stays in the status area and never becomes a message.
- LOADING replay is skipped; a reloaded session gets its usage from the standard
  path.
- Compaction rows without ids are kept, so a compaction event is not lost.
