# ADR 0028: goose custom notifications

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/ServerProcessLifecycle`, `manager/strategy/StrategyRegistry`,
  `manager/AcpProtocolClient`, commits `7d1a87c4`, `8e8892f3`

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

- Advertise that opt-in **only when this connection launched goose**. The gate is the
  spawn-time snapshot: the harness resolved at spawn (`launchedHarness`, from
  `configuredHarness()`) or, when that is `UNKNOWN` (an explicit `unknown` stored id),
  the resolved binary name (`launchedBinaryName`, matched by `HarnessCatalog.GOOSE`).
  Never send another harness's vendor `_meta` namespace, and never advertise the goose
  flag to a harness that is not goose.
- Take the snapshot at spawn, never from live preferences at handshake time. The agent
  start wait can span a preference flip; the process being started is the one the spawn
  resolved. (`launchedHarness`/`launchedBinaryName` are set before `initializeProtocol`
  and are also what names the wire log from the first write.)
- The v2 `initialize` sends no goose `_meta` capability (the plugin's v2 path is
  crow-focused; see ADR 0054).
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
- **Advertise the goose flag for every harness (rely on others ignoring it).** Rejected:
  it sends a foreign vendor namespace to adapters that never asked for it and may reject
  or misinterpret unknown `_meta`; advertise only what the agent can render.
- **Read the live harness/preferences at handshake time.** Rejected: a preference change
  during the start wait would advertise (or drop) the channel for the wrong process.

## Consequences

- Usage is complete without double counting, and the token panel can show the
  model that actually ran.
- Live status stays in the status area and never becomes a message.
- LOADING replay is skipped; a reloaded session gets its usage from the standard
  path.
- Compaction rows without ids are kept, so a compaction event is not lost.
- Non-goose initialize requests carry no `_meta.goose` block; only a goose launch
  receives the custom channel.
- Restarting onto a different harness re-evaluates the gate from the new spawn snapshot,
  so a stale advertisement cannot leak across a harness switch.
