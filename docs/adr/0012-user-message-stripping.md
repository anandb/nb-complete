# ADR 0012: User message stripping policy

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/chat/MessageBubble`, `ui/chat/BubbleFactory`,
  `ui/chat/ChatThreadPanel`, `contract/ProcessControl`,
  `support/ToolDataExtractor`

## Context

Harnesses send user text back with extra blocks attached. Two kinds matter:

- `<metadata>` blocks and HTML comments, added by the harness or by a wrapper.
- `<system-reminder>` blocks, which Kimi Code and Oh My Pi fold into the echoed
  user text (Oh My Pi also replays them as `user_message_chunk` on `session/load`).

Rendering either kind clutters the transcript and makes the user's own message
look different from what they typed. Stripping everything is also wrong: some
harnesses rely on system reminders as part of the turn, and the plugin only sees
the echo.

A second problem follows from stripping: a user message can become empty. User
text renders immediately and user chunks never merge, so there is no finalize
pass that would clean it up.

## Decision

- `<metadata>` and HTML-comment blocks are always stripped.
- `<system-reminder>` blocks are stripped only for a harness whose catalog entry
  sets `stripsSystemReminders` (currently Kimi Code and Oh My Pi). `MessageBubble` takes the
  flag from `BubbleFactory`, which reads `ProcessControl.getCapabilities()`.
- The strip runs through `ToolDataExtractor.stripMessageNoise`.
- A user bubble left empty after stripping is dropped at add time in
  `ChatThreadPanel.addSingleBubble`, because user text renders immediately and
  user chunks never merge.
- `finalizeStreaming` repeats the strip and removes a bubble left empty there.
- Copy uses the same stripping, so the clipboard never contains the noise the
  transcript hides.

## Alternatives considered

- **Always strip `<system-reminder>`.** Rejected: harnesses that need the
  reminder would lose content the model is supposed to see, and the plugin
  cannot tell which echo is which.
- **Never strip.** Rejected: metadata blocks and folded reminders leak
  into every user bubble.
- **Strip only at render time, not on copy.** Rejected: users copy a message and
  get blocks they never saw.
- **Strip in a finalize pass for user bubbles.** Rejected: user text does not
  stream through the merge/finalize path, so the empty bubble would exist on
  screen until something else ran.

## Consequences

- User bubbles show the text the user typed, plus a rendered reminder only where
  the harness treats it as part of the turn.
- The catalog flag is per harness, so a new harness with the same echo behaviour
  adds a flag rather than a code branch.
- Empty user bubbles must be handled at insertion time; a future change that
  makes user text stream must also add the empty-bubble check to finalization.
- Copy, display and finalization must call the same stripping helper, or the
  three drift.
