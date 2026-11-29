# ADR 0007: File-access guard as the shared ACP/MCP enforcement point

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `support/FileAccessGuard`, `support/AcpFsPolicy`,
  `support/SecretPaths`, `support/ProtectedPaths`, `mcp/ProjectPathGuard`,
  `manager/AcpRequestRouter`, `mcp/FileSystemToolProvider`, commit `e1e3f184`

## Context

The agent reaches the filesystem through two paths:

- ACP `fs/read_text_file` and `fs/write_text_file` requests from the harness,
  handled by `AcpRequestRouter`.
- The internal MCP filesystem tools (`read_file`, `list_directory`,
  `write_to_file`, `replace_lines`, `insert_in_file`, `delete_lines`,
  `apply_patch`) and the git/hg tools.

Before this decision each side had its own check. The MCP tools enforced only
project containment, so the user's file-access policy (`READ_ONLY`,
`READ_ANY_WRITE_PROJECT`) applied to ACP requests but not to MCP tools.
`apply_patch` carried its own `ProtectedPaths` check. The rules drifted: a new
MCP write tool could be added without the policy, and a fix on one side did not
reach the other.

The threats are concrete:

- Prompt-driven reads of credential files end up in the model provider's prompt.
- Writes to `.git`, `.hg` or `.mvn` run code on the user's next git or build
  action, a write that is code execution by proxy.
- `../` traversal and symlinks escape the project root.
- Writes outside the project modify files the user did not open for the agent.

The harness permission prompt is not enough. It is the harness's policy, some
harnesses auto-approve tools, and MCP tools are called by the harness with no
prompt at all.

## Decision

`support/FileAccessGuard.check(policy, path, write, inProject)` is the single
decision point. It returns a `Denial`:

- `SECRET_FILE` — a credential path, refused for reads and writes.
- `PROTECTED_PATH` — VCS or build metadata, refused for writes.
- `WRITE_DENIED` — a write under `READ_ONLY`.
- `ALLOWED` — otherwise, after the policy's containment rule.

Containment is `FileAccessGuard.isInsideProject(projectDirectory, path)`: both
sides canonicalised, and the path must equal the root or start with root plus a
separator. An unresolvable path is outside. `READ_ANY_WRITE_PROJECT` lifts
containment for reads only; the secret check still runs first.

Callers supply only their containment predicate and their message:

- `manager/AcpRequestRouter.checkFsAccess()` uses the session's project
  directory. A missing or blank session directory denies access
  (`ERR_FsNoProjectDirectory`).
- `mcp/FileSystemToolProvider.checkAccess()` covers every filesystem tool,
  including `apply_patch`, so a tool cannot be added without the policy.

MCP filesystem and git/hg tools additionally use `mcp/ProjectPathGuard` to stay
inside the open projects; `search_project` is limited to open projects.
`run_command` is guarded separately by working directory and `RunCommandPolicy`,
not by this policy.

New path classes extend `SecretPaths` or `ProtectedPaths`; do not add a check at
a call site. The policy is `AcpFsPolicy`, stored as a plain string preference
with an unknown value falling back to `ALLOW`, so a downgrade to a build without
the setting still reads and writes inside the project.

## Alternatives considered

- **Keep separate checks per surface.** Rejected: this is what produced the
  drift, and MCP tools silently ignored the user's policy.
- **Rely on the harness permission prompt.** Rejected: MCP tools are not
  prompted, some harnesses auto-approve, and the IDE-side policy must hold
  regardless of harness behaviour.
- **Enforce in the MCP tools only.** Rejected: ACP `fs` requests write the same
  files and would bypass it.
- **Check secret and protected paths at each call site.** Rejected:
  `apply_patch` already showed how that drifts; the sets belong in one place.
- **Bare `startsWith` containment.** Rejected: `/repo-other` shares the `/repo`
  prefix and would pass.
- **Deny reads of VCS metadata as well.** Rejected: git and hg tools must read
  repository state; only writes are dangerous.
- **Rely on OS permissions or a sandbox.** Rejected: the plugin runs in-process
  with the IDE's privileges; it can apply policy, not isolate.

## Consequences

- One place decides file access; a new ACP or MCP file tool must call the guard.
- The user's policy now applies equally to ACP and MCP tools. `READ_ONLY` makes
  agent writes fail everywhere, not only in the harness's own prompt flow.
- Each caller keeps its own bundle message by mapping the `Denial`; the guard
  returns a reason, not user-facing text.
- `SecretPaths` and `ProtectedPaths` are name heuristics, not a sandbox: a
  non-standard credential filename, or `run_command` printing a secret, remains
  possible. New conventions extend the sets.
- Canonicalisation failure denies access, so an unreachable symlink target is
  treated as outside the project.
- Tests cover the guard decisions and the two callers' mappings; adding a tool
  without the guard is a test gap to close.
