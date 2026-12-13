# ADR 0051: URL-mode elicitation is consent-gated browsing

- **Status:** Accepted
- **Date:** 2026-12-13
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/AcpRequestRouter#parseUrlElicitation`, `ui/permission/ElicitationCard`, `support/BrowserUtils`, ACP `elicitation/create` (`mode: "url"`)

## Context

ACP offers a second elicitation mode: instead of a form, the agent supplies a URL for the user
to open, for flows that cannot happen inside the editor — OAuth consent, credential entry,
payment. The contract is explicit that `accept` means *consent to open the URL*; it says
nothing about the out-of-band interaction having finished, and the answer carries no content.

That makes the client the trust boundary. Any agent (or MCP server forwarding through it) can
ask for any address, and the request arrives in the middle of a turn where the user is
expecting the editor to keep working, not to be led somewhere.

## Decision

1. **Never open a browser automatically.** The address is shown, and opening it is an explicit
   click: `Open` opens and answers `accept`, `Copy link` copies and answers `accept` (for
   headless or remote sessions where the local browser is not where the user is), `Decline`
   answers `decline`. Dismissal, Stop and a superseded turn answer `cancel`.
2. **Only absolute `http`/`https` URLs with a host and no user info** are shown as openable.
   `javascript:`, `file:`, `data:`, relative targets and addresses carrying credentials cancel
   the whole request, because the alternative is a panel offering a one-click browser launch
   of a `file:` or script URL.
3. **The address is visible in full, before the click**, in a selectable monospace block, and
   the `Open` tooltip repeats it. The origin is therefore readable at the point of decision.
4. **Accept omits `content`** for this mode (the spec says clients normally do), so the wire
   answer cannot be mistaken for a submitted form.

## Alternatives considered

- **Open immediately on receipt.** Fastest, and wrong: it lets any agent navigate the user's
  browser without a decision, and there is no way to tell a legitimate OAuth endpoint from a
  phishing page at that moment.
- **Origin allowlist.** Rejected: the capability carries no such field, and a local list would
  reject every legitimate provider the user has not previously used, which is exactly when the
  prompt matters.
- **A separate URL prompt window.** Rejected: the existing permission panel and mini strip
  already queue, animate and record answers, and the shared `ElicitationCard` keeps both
  surfaces identical without new routing.
- **Wait for the out-of-band flow to complete before answering.** Rejected: the client has no
  callback channel, and the spec is explicit that `accept` is consent, not completion.

## Consequences

- The agent learns only whether the user consented to open the link. It must still handle the
  case where the user never finishes the external flow, as the spec requires.
- A URL prompt blocks the composer while it is open, exactly like a form, because the agent is
  awaiting the answer; break mode never answers one, since opening a link is a user decision.
- `URL` mode is advertised in the handshake (`elicitation.url = {}`), so agents may rely on it;
  a request the client cannot honour is still answered `cancel`, never ignored.
- Only `BrowserUtils` launches the browser (`Desktop`/clipboard), so both surfaces share one
  place to bound that I/O.
