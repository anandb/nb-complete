# MCP And File Access

Part of the agent instructions. Index and always-apply rules: [`AGENTS.md`](../../AGENTS.md).

Read this when: adding or changing MCP tools, file guards, ignore files or run_command policy.

## File Access Policy Is Shared By ACP And MCP Tools
- `FileAccessGuard.check(...)` is the shared ACP/MCP enforcement point. `ALLOW` reads/writes within
  the project; `READ_ANY_WRITE_PROJECT` reads anywhere but writes only within; `READ_ONLY` allows
  project reads and rejects writes. The IDE/system temp directory (`java.io.tmpdir`, plus `/tmp` on
  Unix-like systems) is readable and writable outside any project; the temp allowance does not
  override `READ_ONLY`, `SecretPaths` or `ProtectedPaths`. Missing ACP session directory denies
  access to non-temp paths.
- Every ACP and MCP filesystem path must use `FileAccessGuard`; MCP filesystem/git/hg tools also use
  `ProjectPathGuard`. Containment uses canonical paths with separator boundaries; never use bare
  `startsWith`. `search_project` stays limited to open projects. `run_command` is separately guarded
  by working directory and `RunCommandPolicy`, not the file policy.
- The guard denies credentials on reads and writes and `.git`, `.hg`, `.mvn` writes. Extend
  `SecretPaths`/`ProtectedPaths` rather than bypassing checks. The harness permission prompt remains
  active; this is an additional IDE-side policy, not a sandbox.
- One-step escalation in Regular mode (`!PermissionAutoAllow.isEnabled()`) is governed by
  `FileAccessGuard.isEscalatable(policy, denial, write, breakMode)` and backed by
  `manager/FileAccessEscalationCache` (exposed to MCP via `contract/ProcessControl`):
  - `ALLOW`: project R/W allowed; external reads escalatable; external writes blocked.
  - `READ_ONLY`: project reads allowed; all writes blocked (`WRITE_DENIED`); external reads escalatable.
  - `READ_ANY_WRITE_PROJECT`: project R/W and external reads allowed; external writes escalatable.
  - Break mode (`PermissionAutoAllow.isEnabled()`): zero escalation — every out-of-policy access is
    denied immediately without consulting or populating the cache.
  - `SECRET_FILE`, `PROTECTED_PATH`, `WRITE_DENIED`, and missing session project roots
    (`ERR_FsNoProjectDirectory`) are never escalatable.
  - Handshake flow: an escalatable denial records a 30-second `PENDING` entry and returns a
    confirmation-required error asking the harness to send `session/request_permission` and retry.
    Arriving `session/request_permission` requests claim matching pending entries immediately so slow
    user deliberation does not expire the 30-second window; user approval records a 30-second one-shot
    `APPROVED` grant (including pre-approved flows where the harness prompts before calling `fs/*`),
    while rejection clears pending/approved entries. If no permission request arrives within 30 seconds,
    the pending entry expires and the next call resends the confirmation-required error.
- Agent-driven file access must not steal focus. Open/write in the background; use `FOCUS` only for
  an explicit user navigation request. `EditorCookie.openDocument()` is suitable for background
  writes; do not activate editors through `open()`, `requestActive()` or equivalent.

## fs/read_text_file Line Windows
- `AcpRequestRouter.selectLines(content, startLine, limit)` slices content from both the editor document and
  disk. `line` is 1-based (absent → 1, clamped to ≥1); `limit` absent means to EOF, and a non-positive limit
  returns an empty string. The slice keeps the trailing newline of the last selected line; a start line past
  EOF returns empty. The whole file is read before slicing — do not "optimize" that without preserving CRLF
  and trailing-newline semantics.

## .bbignore Display Policy
- `manager/BbIgnoreStrategy` implements `VcsIgnoreStrategy` over a project-root `.bbignore` (gitignore syntax).
  When the file exists it replaces `.gitignore`/`.hgignore` entirely; `FileCacheManager.detectStrategy` checks
  it first.
- An empty `.bbignore` listing is authoritative: `scanProject` must NOT fall back to `walkFileSystem` for
  `BbIgnoreStrategy`, otherwise an exclude-everything policy resurrects every file.
- Invalid patterns (bad character class) are skipped per line and must never abort the scan. Containment uses a
  separator boundary, so a sibling root sharing a string prefix is outside the project.

## Composer Project Support
- `support/ComposerManifest` parses `composer.json` plus `composer.lock` (tolerant: missing, unreadable or
  malformed JSON yields `Optional.empty()` with a `fine` log; never throws). `isComposerProject(root)` is the
  single file-existence check other code should use; it needs no NetBeans PHP module.
- `composer_info` (mcp/ComposerToolProvider) exposes that manifest: packages with constraint and installed
  version, `php`, PSR-4 maps, `vendor/bin`. A blank `path` resolves the single open project; several open
  projects are an error naming the argument. An explicit `path` goes through `ProjectPathGuard.isInOpenProject`
  like the other filesystem tools, and it needs no NetBeans PHP module.
- `manager/BaselineIgnoreStrategy` decorates the resolved `VcsIgnoreStrategy` for Composer projects to hide
  vendor/ and framework caches. It is applied in `FileCacheManager.detectStrategy` only when the root has
  `composer.json` and no `.bbignore`, and it still delegates `isIgnored` to the VCS strategy. `walkFileSystem`
  consults `excludesByBaseline` so a fallback walk does not resurrect those directories.
- `php_test_report` reads a PHPUnit JUnit XML and never executes anything: running PHPUnit stays with
  `run_command`, so the command policy is the only execution gate. A relative `path` resolves against
  `SessionQuery.getCurrentSessionDirectory()` (where `run_command` executed) and falls back to the single open
  project; with several projects open a relative path is an error, and the absolute path must pass
  `isInOpenProject`. Reports above `JUnitXmlReport.MAX_REPORT_BYTES` are refused before parsing, and a file
  that starts with `<` but does not parse is reported as still being written, not as a foreign file.
- `support/JUnitXmlReport` treats the report as untrusted input: DOCTYPE declarations and external entities are
  refused, counts come from `<testcase>` elements rather than aggregate attributes (a testcase carrying both
  `<failure>` and `<error>` contributes to both counts), and a trace is capped at `MAX_TRACE_CHARS`.
- `find_php_type` (mcp/FindPhpTypeToolProvider) must not reach into `php.editor` internals: the PHP cluster's
  symbol index is not API. It builds `support/PhpSourceIndex` from `FileCacheQuery.getFiles(projectName)`, caches
  one snapshot per project (LRU-bounded) keyed on `getCacheVersion()`, and re-resolves the project name through
  `getProjectName(root)`; an unready index or a project the cache does not know is an explicit error or an
  `unindexedProjects` list, never a silent empty answer. `support/PhpSourceParser` blanks comments, strings,
  heredocs and attributes in place (same length, newlines kept) before scanning; keep that property, or
  declaration line numbers drift. Its `type` filter input and each match's `type` field mean the same thing;
  `kind` is the match mode. `support/PhpSourceIndex` skips a `vendor` directory and caps the files it parses
  per build (`MAX_FILES`), whatever the ignore rules do.
- `RunCommandPolicy.PHP_PRESET` + `withPreset(...)` back the "Add PHP tools" button. `withPreset` keeps the
  user's own tokens verbatim and dedupes case-insensitively by executable name; it must not be reimplemented
  with `parse(...)`, which lowercases and drops path prefixes.

## MCP Server Receipt
- `SessionManager.publishMcpStatus` fires `SessionEventBus.mcpServersStatus` after `notifySessionLoaded`
  and before the preamble. `manager/McpSessionStatusBuilder` is pure (plain inputs, no Lookup) and owns the
  row rules; `ui/components/welcome/McpStatusText` is pure too and owns the copy behind `INFO_Mcp*` bundle keys.
- The receipt renders from the **accepted** request (`getServerConfig()` after `session/new`), never from the
  preference; the rejection flag is set only by the session/new fallback (`reportRejection`) because
  `ToolExecutor.isDisabled()` is a process latch, which is why a later session shows the "disabled after
  an earlier rejection" line instead of a false "rejected" footer.
- Outbound `mcpServers` are filtered by the handshake's `agentCapabilities.mcpCapabilities.http` and
  `.sse` through `SessionRpcClient.filterMcpServersByTransport`: HTTP and SSE entries (including the
  embedded `nb` HTTP server) are omitted unless the matching capability is advertised; stdio entries
  remain because stdio is the ACP baseline. `SessionManager.publishMcpStatus` uses the same filtered list
  for the receipt so the UI never claims an unaccepted transport is attached.
- `McpManager.embeddedServerStatus()` must strip the URL query, fragment and userinfo: auth modes
  can carry the token in any of them. An accepted `nb` entry surfaces the embedded server's own
  state (a failure is shown, not flattened to attached), and the rejected layout keeps the failure
  reason. Rows are built from `name` and `type` only; headers and URLs never reach the model.

## MCP Tools

- Keep MCP tool names short. OpenHands must not receive the internal MCP server until its adapter
  accepts the expected headers shape.
- `Harness.mcpAuth()` selects how MCP requests authenticate: `NONE` (Pi family and Jcode),
  `QUERY` (token in the URL) or `BEARER` (the default, `Authorization: Bearer <token>`). Resolve
  the harness before `toolExecutor.start()`. A harness that accepts MCP but cannot send request
  headers uses `QUERY`; no shipped entry needs it today, so it is a fallback for such an adapter.
  `ServerProcessLifecycle` reads only that catalog value — do not add
  binary-name exceptions or sets in `BinaryResolver`; the YAML `binaryNames` already drive harness
  resolution.
- Every filesystem/git/hg tool must use `ProjectPathGuard`/`FileAccessGuard`; never bypass
  `RunCommandPolicy.rejection`. `run_command` is confined by working directory and command policy.
- Return tool errors as `{status:"error", message:...}`; set `fatal:true` only for service failures,
  failed writes/updates, or timed-out/nonzero VCS commands. Do not throw for ordinary validation.
- When an empty `grep`/`rg` result is expected in harness shell calls, neutralize its exit code or
  use the command tool's separate `exitCode` field.
- For connected IDE tools, use `find_type`/`find_file` for indexed Java types and known filenames;
  other language searches use `search_project`.
