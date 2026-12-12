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
- `<system-reminder>` and `<system-notice>` blocks, which Kimi Code and Oh My Pi fold into
  the echoed user text (Oh My Pi also replays them as `user_message_chunk` on
  `session/load`, including `<system-notice id="...">` for MCP-instruction updates).

Rendering either kind clutters the transcript and makes the user's own message
look different from what they typed. A system block is never text the user typed,
so it never belongs in the transcript. A reminder is harness-internal replay state
and can be discarded; a notice carries information the user may care about, so it
needs a place to be read that is not the chat.

A second problem follows from stripping: a user message can become empty. User
text renders immediately and user chunks never merge, so there is no finalize
pass that would clean it up.

## Decision

- `<metadata>` and HTML-comment blocks are always stripped.
- `<system-reminder>` and `<system-notice>` blocks are always stripped from user
  text. There is no per-harness capability flag: the blocks are protocol noise
  whichever harness folds them in.
- The split runs in `StrategyRegistry` before display, through
  `SystemReminderPattern`, so the displayed bubble and the exported transcript see
  the same text.
- A turn that is nothing but blocks produces no bubble. A reminder is dropped. A
  notice body goes to the composer status line through `UIHandler.showStatus`;
  `StatusController.show` caps the label to the row width and puts the full
  message in the label tooltip (`UIUtils.wrapTooltip`), so nothing is lost.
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

- User bubbles show only the text the user typed; a notice is readable on the
  status line and in its tooltip, and a reminder never reaches the screen.
- The stripping policy is harness-independent, so a new harness that echoes these
  blocks needs no catalog change or code branch.
- Empty user bubbles must be handled at insertion time; a future change that
  makes user text stream must also add the empty-bubble check to finalization.
- Copy, display and finalization must call the same stripping helper, or the
  three drift.
