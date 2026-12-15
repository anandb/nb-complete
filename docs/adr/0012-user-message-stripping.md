# ADR 0012: User message stripping policy

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`, `ui/chat/MessageBubble`,
  `ui/chat/ChatThreadPanel`, `ui/session/StatusController`,
  `support/ToolDataExtractor`

## Context

Harnesses send user text back with extra blocks attached. Two kinds matter:

- `<metadata>` blocks and HTML comments, added by the harness or by a wrapper.
- `<system-reminder>` blocks, which Kimi Code and Oh My Pi fold into the echoed user text
  (Oh My Pi also replays them as `user_message_chunk` on `session/load`).

Rendering a reminder clutters the transcript and makes the user's own message
look different from what they typed. A reminder is harness-internal replay state
and can be discarded.

An inline `<system-notice>` block folded into echoed text is no longer stripped either:
ACP notices are first-class `notice` updates (see ADR record and
`docs/agent/chat-and-streaming.md`) rendered as their own notice bubble; an inline
notice block that a harness still folds into user text is left in the text rather than
dropped together with reminders.

A second problem follows from stripping: a user message can become empty. User
text renders immediately and user chunks never merge, so there is no finalize
pass that would clean it up.

## Decision

- `<metadata>` and HTML-comment blocks are always stripped.
- `<system-reminder>` blocks are always stripped from user text. There is no
  per-harness capability flag: the block is protocol noise whichever harness folds
  it in.
- `<system-notice>` blocks are not stripped: standard ACP notices are first-class
  `notice` updates rendered as notice bubbles, and the old inline notice-to-status
  path was removed.
- The split runs in `StrategyRegistry` before display, through
  `SystemReminderPattern`, so the displayed bubble and the exported transcript see
  the same text.
- A turn that is nothing but reminders produces no bubble.
- A user bubble left empty after stripping metadata is dropped at add time in
  `ChatThreadPanel.addSingleBubble`, because user text renders immediately and
  user chunks never merge.
- `finalizeStreaming` repeats the strip and removes a bubble left empty there.
- Copy uses the same stripping, so the clipboard never contains the noise the
  transcript hides.

## Alternatives considered

- **A per-harness `stripsSystemReminders` catalog flag.** Rejected: the blocks are
  never legitimate user text, and the flag silently broke for any harness that
  replays them without being listed.
- **Always strip `<system-reminder>`.** Accepted (see Decision): a reminder is
  replay state, not something the model needs the client to preserve.
- **Strip `<system-notice>` too and show its body on the status line.** Reversed: notices
  became first-class ACP updates and a notice block is no longer dropped with reminders.
- **Never strip.** Rejected: metadata blocks and folded system blocks leak
  into every user bubble.
- **Render the blocks as a collapsed tool bubble.** Rejected: system noise does
  not belong in the transcript at all; a notice belongs on the status line, and a
  reminder is dropped.
- **Strip only at render time, not on copy.** Rejected: users copy a message and
  get blocks they never saw.
- **Strip in a finalize pass for user bubbles.** Rejected: user text does not
  stream through the merge/finalize path, so the empty bubble would exist on
  screen until something else ran.

## Consequences

- User bubbles show only the text the user typed; a reminder never reaches the
  screen. Standard ACP notices are rendered as notice bubbles by their own path; an
  inline `<system-notice>` block is no longer dropped with reminders.
- The stripping policy is harness-independent, so a new harness that echoes these
  blocks needs no catalog change or code branch.
- Empty user bubbles must be handled at insertion time; a future change that
  makes user text stream must also add the empty-bubble check to finalization.
- Copy, display and finalization must call the same stripping helper, or the
  three drift.
