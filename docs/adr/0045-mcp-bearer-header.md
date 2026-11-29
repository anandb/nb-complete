# ADR 0045: MCP Bearer-header authentication

- **Status:** Proposed
- **Date:** 2026-11-30
- **Deciders:** Anand Balasubramanian
- **Related:** ADR 0029, `model/McpAuthMode`, `model/Harness`, `mcp/McpManager`,
  `mcp/McpServer`, `mcp/MessageServlet`, `manager/ServerProcessLifecycle`,
  `harness-catalog.yaml`, commit `f39da857`

## Context

The embedded MCP server binds to `127.0.0.1` and authenticates every request with
a per-instance random token. The first implementation carried that token in the
URL (`?token=...`), and the only harness capability was a boolean: token or no
token.

A URL token is not how an HTTP request is normally authenticated. It appears in
logs, shell history, browser history, proxy records and any copy of the URL, and
it invites a client to treat the secret as part of the address. The standard
form is the `Authorization: Bearer <token>` header (RFC 6750 on top of RFC 7235),
and the ACP `mcpServers` HTTP entry already carries a `headers` list, so the
transport is available.

Harnesses differ in what they can send. Some can carry a token in the URL but
not in a request header; some, such as the Pi family and Jcode, cannot carry a
token at all. A boolean cannot express that middle case, so the catalog could
only say "token" or "no token", and every token-capable harness was forced onto
the URL form.

## Decision

Authentication transport is a three-value harness capability,
`model/McpAuthMode`:

- `NONE` — no token; the server accepts requests without credentials.
- `QUERY` — the token travels as the `token` query parameter.
- `BEARER` — the token travels in the `Authorization: Bearer` header.

The catalog selects it per harness with `mcpAuth: none | query | bearer`.
`BEARER` is the default; `omp`, `pi` and `jcode` set `none`. `QUERY` remains
available for an adapter that cannot send request headers.

The manager derives both the session configuration and the server check from
that one value:

- `BEARER` hands the harness the plain URL plus
  `{"name": "Authorization", "value": "Bearer <token>"}`.
- `QUERY` appends `?token=<token>` and sends no auth header.
- `NONE` sends neither.

The server verifies exactly the configured mode. The scheme match is
case-insensitive, HTTP whitespace around the scheme is accepted, the comparison
is constant-time, and an unset mode fails closed. The wire vocabulary lives on
the enum (`TOKEN_PARAMETER`, `BEARER_SCHEME`) so the advertised and enforced
credential cannot drift. CORS preflight allows the `Authorization` header, and a
rejected request logs which credential location the mode expected.

## Alternatives considered

- **Keep the URL token only.** Rejected: non-standard, leaks the secret through
  URLs and logs, and the boolean cannot express the header-only case.
- **Run the server without a token.** Rejected: any local process could call the
  IDE tools; loopback is not an authorization boundary.
- **A boolean plus a separate "supports Bearer" flag.** Rejected: two flags
  allow contradictory combinations; an enum makes the three states exhaustive.
- **Accept either the query token or the header in `BEARER` mode.** Rejected:
  it hides a misconfigured client and makes the advertised method impossible to
  verify; strict per-mode checking is what the tests assert.
- **OAuth 2.1 / dynamic client registration.** Rejected for now: there is one
  local client and one per-instance bearer token; OAuth adds discovery and
  registration without changing the trust boundary.
- **A runtime `agentInfo` probe.** Not implemented: no adapter exposes a
  reliable auth-transport capability to probe. The catalog value is explicit,
  and a new adapter that rejects headers is a one-line `mcpAuth: query` change.

## Consequences

- Requests use the standard Bearer header, and the token no longer appears in
  the MCP URL.
- A harness that only accepts the query form keeps working through `QUERY`; no
  shipped entry needs it today, so it is a fallback rather than the normal path.
- The Pi family and Jcode stay tokenless, as before.
- A client that sends the credential in the wrong location gets a 403, and the
  log names the expected location instead of leaving the mismatch unexplained.
- The catalog, not a probe, decides the mode. An adapter that rejects a
  non-empty `headers` list would fall into `SessionManager.withMcpFallback`,
  which disables MCP for the process; retrying with `QUERY` before disabling is
  recorded as deferred work.
- The token still appears in the outbound ACP payload at `FINE`; redacting that
  log is a separate hardening change.
- Verified by the full suite: 2110 tests, 0 failures.
