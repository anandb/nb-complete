# ADR 0046: Merge Cursor into Grok Build as one harness

- **Status:** Accepted
- **Date:** 2026-12-05
- **Deciders:** Anand Balasubramanian
- **Related:** ADR 0004, ADR 0030, `model/HarnessCatalog`,
  `model/Harness`, `ui/session/ConfigPanelController`,
  `harness-catalog.yaml`, `support/HarnessSelection`,
  `support/BinaryResolver`

## Context

On 30 November 2026 Cursor's coding products were folded into the Grok Build
brand. Cursor's agent harness became the engine inside Grok Build 2.0, whose CLI
is a single executable exposed as `grok` and, when the name is free, as
`cursor-agent`. `grok`, `agent` and `cursor-agent` can all launch the same
process.

BeanBot previously described Cursor and Grok as separate harnesses because their
ACP surfaces differed:

- the legacy Cursor CLI (`2026.12.04`) advertised only `session/list`, exposed
  modes through config options, did not advertise `embeddedContext`, and accepted
  interleaved prompts;
- the legacy Grok CLI (`1.0.104`) advertised `list`/`close`/`resume`, exposed no
  modes, advertised `embeddedContext`, and queued mid-turn messages;
- the unified Grok Build (`2.0.13`) advertises `list`/`close`/`resume`,
  `embeddedContext`, modes via the session `modes` field and `session/set_mode`,
  reports usage in the prompt result and `_x.ai/session_notification`, and queues
  mid-turn prompts (no `x.ai/interject`).

Keeping a separate Cursor entry would therefore keep a product that no longer
exists as an independent target, while the surviving entry had to describe two
Grok generations.

## Decision

BeanBot has one Grok Build harness entry, `grok`:

- Binary names are `grok` and `cursor-agent`. The generic `agent` name is not
  claimed: it can belong to another tool, and `grok` is always present while
  `cursor-agent` is created only when that name is free.
- The catalog profile is the union the handshake can support: queueing,
  `session/set_mode`, the agent/mode selector, embedded context and token usage.
- Version differences come from the ACP handshake rather than a second catalog
  entry. Grok Build 2.x reports modes and switches them through
  `session/set_mode`; Grok 1.0.x reports none, so the selector stays empty and
  disabled. Config options (models, reasoning effort) are consumed generically.
- The Cursor catalog entry, `HarnessCatalog.CURSOR`, and the standalone Cursor
  docs page are removed. `Cursor` is documented as a migration target only.
- The legacy `cursor` harness id resolves to `grok` in
  `HarnessCatalog.byId()`, so stored preferences and historical session
  attribution keep working without a preference rewrite.
- Cursor users migrate the CLI with `cursor-agent update --channel grok` (or
  `grok update --channel unified`), then sign in with `grok login`.

## Alternatives considered

- **Keep Cursor and Grok as separate entries.** Rejected: Cursor is no longer a
  separate product; two entries would keep drifting capability profiles for the
  same unified binary and would mis-handle whichever alias the user launched.
- **Version-gated internal legacy variants.** Rejected: both generations agree
  on queueing, close/resume, embedded context, usage and interjection; only mode
  presence differs, and the empty selector can be handled in the UI. The catalog
  entry stays one, and the handshake remains authoritative.
- **Keep `agent` as a binary alias.** Rejected: it is generic, not guaranteed,
  and makes onboarding/detection claim a name another program can own.
- **Keep a hidden Cursor entry under the old id.** Rejected: the id alias in
  `byId()` preserves migration without advertising a harness that no longer
  exists.
- **Rewrite stored preferences on upgrade.** Rejected: `byId()` already gives a
  null-safe, lazy migration; no startup write or one-shot flag is needed.

## Consequences

- A user still running the legacy Cursor CLI continues to launch through Grok
  profile settings; they must migrate the CLI for a fully supported setup.
- `byBinaryName("agent")` answers `UNKNOWN`; users must configure `grok` or
  `cursor-agent`.
- Legacy Grok 1.0.x shows a disabled, empty mode selector instead of hiding it.
- Historical sessions and usage rows stamped with the `cursor` id resolve to
  Grok Build.
- The Cursor passage remains only as migration documentation and is no longer
  listed among supported harnesses.
