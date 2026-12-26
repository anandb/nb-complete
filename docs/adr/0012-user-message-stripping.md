# ADR 0012: User message stripping policy

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/strategy/StrategyRegistry`, `ui/chat/MessageBubble`,
  `ui/chat/ChatThreadPanel`, `ui/session/StatusController`,
  `support/ToolDataExtractor`, `pattern/EditorContextSelectionPattern`,
  `ui/components/chat/SessionReplayCoordinator`, `ui/components/chat/SessionLoadBuffer`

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

The plugin's own editor-context injection is a third case. When editor context is
enabled for a harness, the prompt carries a `<metadata>` part plus a
``Selection from `file`:`` part: a fenced block whose fence uses a backtick run longer
than the longest run inside the selection (`EditorContextSelectionPattern.fenceFor`), so
a selection that itself contains code fences is closed only by the injected fence.
Harnesses echo both parts back on session replay/load, which would show the user's
selection again in the reloaded thread.

## Decision

- `<metadata>` and HTML-comment blocks are always stripped.
- `<system-reminder>` blocks are always stripped from user text. There is no
  per-harness capability flag: the block is protocol noise whichever harness folds
  it in.
- `<system-notice>` blocks are not stripped: standard ACP notices are first-class
  `notice` updates rendered as notice bubbles, and the old inline notice-to-status
  path was removed.
- Editor-context blocks injected by this plugin (the `<metadata>` block and the
  ``Selection from `file`:`` block) are stripped from user messages. The selection strip
  captures the opening backtick run and requires the same run to close the
  block, so a selection containing shorter backtick runs cannot leak its tail into the
  transcript, and a fenced block inside the selection cannot close it early.
- `ToolDataExtractor.stripEditorContext` applies the metadata + selection strip
  (trimming leading whitespace left behind). It runs in `StrategyRegistry` on user
  chunks, in `SessionLoadBuffer`/`SessionReplayCoordinator` on replayed user messages,
  and through `stripMessageNoise` for display, copy and export.
- A replayed user message that was nothing but editor context produces no bubble.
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
- **Strip editor context only on replay.** Rejected: the same echo arrives as a live
  `user_message_chunk`; stripping on both paths keeps one rule and one helper.
- **A fixed three-backtick fence around the injected selection.** Rejected: a selection
  containing a three-backtick line closes the block early and the tail leaks into the
  transcript; the fence is sized to the content and the strip matches the same run.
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
- The injected selection never reappears after a reload; the fence builder
  (`EditorContextSelectionPattern.fenceFor`) and the strip pattern must stay paired on
  the same backtick run.
- Editor-context injection itself remains the catalog's `injectsEditorContext` flag
  (Hermes was enabled with this change).
- Empty user bubbles must be handled at insertion time; a future change that
  makes user text stream must also add the empty-bubble check to finalization.
- Copy, display and finalization must call the same stripping helper, or the
  three drift.
