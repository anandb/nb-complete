# ADR 0023: Live context report

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/stats/TokenUsageDialog`, `contract/ContextReportQuery`,
  `manager/SessionManager`, `manager/SessionRpcClient`, `model/Harness`

## Context

The token panel shows stored usage history, but users also want to know how full
the model's context window is right now. Only some harnesses can answer that,
and only goose measures it locally with its own tokenizer. Asking a model to
count its own tokens would be slow, costly and inaccurate.

The panel must still work when the live report is unavailable: a harness may not
support it, the RPC may fail, or the server may be busy. A live failure must not
take down the stored-history tables.

## Decision

The token panel's CONTEXT WINDOW block is the only place that reads the harness
live:

- `TokenUsageDialog.readContextReport()` runs on the stats worker, never the
  EDT.
- It asks `contract/ContextReportQuery` → `SessionManager.reportContext` →
  `SessionRpcClient.reportContext`.
- The report makes no model call; goose measures with its local tokenizer.
- `Harness.supportsContextReport()` (goose only) gates it.
- `SessionManager` is registered under both `SessionControl` and
  `ContextReportQuery` via `@ServiceProviders`; NetBeans' `@ServiceProvider` is
  not repeatable in RELEASE220, so the second service needs the container.

A failed or unsupported report yields `null`, and the block is simply absent.
The panel's stored-history tables must never fail because the live RPC did.
`providerManagesContext` (Claude Code, Gemini CLI) shows "Provider-managed"
instead of an empty segment list, and `autoCompactionPending` is called out
rather than looking like an oversized context.

## Alternatives considered

- **Call it on the EDT.** Rejected: blocks the UI on an RPC.
- **Fail the panel when the RPC fails.** Rejected: the stored history is still
  useful and must remain visible.
- **Guess the segment list from message sizes.** Rejected: inaccurate, and it
  presents a guess as a measurement.
- **Ask the model to self-report.** Rejected: costs a model call and is not
  comparable across providers.

## Consequences

- The context block appears only when the harness can measure it; its absence is
  not an error.
- A slow or failed report cannot block the panel or the IDE.
- The panel has a clear state for provider-managed context instead of showing an
  empty list.
- The second service registration depends on the `@ServiceProviders` container
  while RELEASE220 lacks repeatable annotations.
