# ADR 0029: MCP tool naming and OpenHands gating

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `mcp/McpTools`, `mcp/FileSystemToolProvider`, `mcp/ProjectPathGuard`,
  `support/FileAccessGuard`, `manager/ServerProcessLifecycle`, `support/BinaryResolver`,
  `model/Harness`

## Context

The internal MCP server exposes IDE tools to the harness. Its clients are not
equal: OpenHands truncates long tool names, and its adapter does not yet accept
the headers shape the server requires. Handing every adapter an authenticated
MCP URL is a security decision, not a convenience.

`run_command` needs its own policy: the file guard covers file paths, not
arbitrary shell commands.

## Decision

- Keep MCP tool names short. OpenHands must not receive the internal MCP server
  until its adapter accepts the expected headers shape.
- `Harness.mcpAuth()` selects the MCP auth mode: `NONE`, `QUERY` (token in the
  URL) or `BEARER` (the default, `Authorization: Bearer <token>`). Resolve the
  harness before `toolExecutor.start()`.
- Never hand an authenticated MCP config to the Pi adapter or Jcode sessions;
  their catalog entries use `NONE`.
- `ServerProcessLifecycle` reads **only** that catalog value. Do not add
  binary-name exceptions or sets in `BinaryResolver`; the YAML `binaryNames`
  already drive harness resolution.
- Every filesystem, git and hg tool must use `ProjectPathGuard` /
  `FileAccessGuard`. Never bypass `RunCommandPolicy.rejection`.
  `run_command` is confined by working directory and command policy.
- Return tool errors as `{status:"error", message:...}`. Set `fatal:true` only
  for service failures, failed writes or updates, or timed-out/nonzero VCS
  commands. Do not throw for ordinary validation.

## Alternatives considered

- **Long, descriptive tool names.** Rejected: OpenHands truncates them, so the
  agent cannot call the tool by name.
- **Hand authenticated URLs to every adapter.** Rejected: leaks the token to
  adapters that do not need it and cannot use it safely.
- **Binary-name exceptions in `BinaryResolver`.** Rejected: duplicates the
  catalog and drifts when a harness is renamed.
- **Let file tools skip the guard because they are internal.** Rejected: the
  harness calls them, and the guard is the policy boundary.
- **Throw on validation errors.** Rejected: a tool error is data the agent can
  act on; an exception ends the call without structure.

## Consequences

- Tool names stay callable on every adapter, including OpenHands.
- Authentication is decided by one catalog flag; a new harness declares it
  rather than adding a code path.
- File and command access share one policy, so a new tool cannot quietly bypass
  it.
- Error responses are uniform: recoverable validation is non-fatal, service and
  write failures are fatal.
