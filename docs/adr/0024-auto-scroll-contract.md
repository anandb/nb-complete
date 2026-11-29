# ADR 0024: Auto-scroll contract for the chat thread

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/chat/ChatThreadPanel`, `ui/chat/MessageBubble`

## Context

The thread grows while the user reads. Auto-scrolling on every change is
hostile: a user who scrolled up to read an earlier message is pulled back to the
bottom on the next chunk. Never scrolling is also wrong: a user sitting at the
bottom misses new text.

Streaming makes this harder because one assistant turn arrives as many small
mutations: text chunks, thought bursts, tool blocks, flush and finalization.
The scroll decision must survive all of them without sticking.

## Decision

Capture `wasAtBottom` **before every content mutation** and scroll only when the
view was anchored.

- Keep the 150 px sticky zone: a view within that distance of the bottom counts
  as anchored.
- `followStreamBottom` stays set through flush, finalize and stop, so a stream
  that continues after a tool block still follows.
- Clear `followStreamBottom` on turn end or when the user scrolls away.
- Apply the same rule to thought/tool bursts as to assistant text.

## Alternatives considered

- **Scroll on every mutation.** Rejected: jumps the viewport while the user is
  reading earlier content.
- **Never auto-scroll.** Rejected: a user at the bottom misses new content.
- **Clear `followStreamBottom` only on turn end.** Rejected: after the user
  scrolls up mid-turn the view would stay stuck and follow later chunks.
- **Use one scroll-to-bottom call after the turn.** Rejected: the user sees
  nothing arrive during a long turn.

## Consequences

- Reading earlier content is stable; staying at the bottom follows the stream.
- The sticky zone is a visible threshold: a view just outside it does not
  follow, which is the intended behaviour.
- Thought and tool panes share the contract, so a tool burst does not yank the
  thread differently from text.
- Any new mutation site must capture `wasAtBottom` before it changes content, or
  it will scroll unconditionally.
