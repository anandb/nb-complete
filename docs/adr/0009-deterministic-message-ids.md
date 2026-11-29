# ADR 0009: Deterministic message IDs for pinning

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `support/MessageIdGenerator`, `ui/chat/MessageBubble`,
  `ui/chat/ChatThreadPanel`, `manager/strategy/StrategyRegistry`

## Context

Pinning a message needs an id that survives a reload. Assistant messages from
the harness may carry no `messageId` at all, and the same message arrives twice:
once as live stream chunks and once when the session history is reloaded. A
random id makes those two copies unrelated, so a pin on the live bubble does not
match the reloaded one.

Streaming adds a second problem. Chunks must merge into one bubble while the
text is still arriving, but a message can also be interrupted by a tool or
thought block and then continue. If the continuation opens a new bubble, the
transcript shows one message as two.

## Decision

Generate ids deterministically with `MessageIdGenerator.generate(sessionId,
body)`. The body is `strip()`ped so live stream text and reloaded history produce
the same SHA-256 hash.

Lifecycle:

- **During streaming**, `messageId` stays null (or keeps the server's id), so
  `canMergeMessages(null, null)` returns true and chunks merge into one bubble.
- **After finalization**, `assignMissingMessageIds()` runs in `stopStreaming()`
  after `sweepStreamingBubbles()`, assigning ids to assistant bubbles that lack
  one.
- **Non-streaming messages** get an id in `addSingleBubble()` when
  `messageId == null && !streaming`.

One message id, one bubble, even across interleaved blocks:
`processMessageSections` resolves an assistant chunk whose immediate predecessor
is not mergeable to the bubble that already owns its message id
(`findAssistantBubble`, bounded to the current turn), so text continuing after a
tool or thought block appends to its message's bubble.

Only harness ids may own a merge target. A bubble whose id came from
`MessageIdGenerator` is flagged with `setGeneratedMessageId` and is never an
owner, because the hash is the same for any two messages with equal text.

Dot-only assistant text is a placeholder. A chunk whose whole text is dots and
that has no owning message bubble is dropped, and `removeBlankBubbles` sweeps a
dot-only assistant bubble like a blank one. omp emits one between tool calls. A
dot that ends real text still merges into that text (same id), so a sentence
period is never lost.

## Alternatives considered

- **Random ids.** Rejected: a reloaded message would not match its live pin.
- **Server-only ids.** Rejected: many harnesses omit `messageId`, so most
  assistant messages could not be pinned.
- **Hash the raw text without stripping.** Rejected: trailing whitespace and
  chunk boundaries differ between the stream and the reloaded history.
- **Let generated ids own merges.** Rejected: two distinct messages with equal
  text would collapse into one bubble.
- **Keep a dot-only chunk as a bubble.** Rejected: omp's separator dot would
  render as an empty assistant turn.

## Consequences

- A pin survives reload because both copies produce the same id.
- Equal-text messages in the same turn share a hash, so they must never be merge
  owners; the generated-id flag is the guard.
- The id is assigned after streaming, so code that needs an id while text is
  still arriving must handle null.
- Changing the hash input (session id or body normalisation) breaks existing
  pins; treat it as a data migration, not a refactor.
