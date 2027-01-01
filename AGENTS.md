<!-- Verified 2026-12-26 against 03c553ab. Managed by bmad-project-context. -->

# beanbot

NetBeans IDE plugin (Java 17, Maven, NetBeans RELEASE220) that wraps harness CLIs as ACP agents: chat,
streaming, sessions, MCP tools, usage stats. Detailed rules live in `docs/agent/`, one file per area — read
only the ones the task touches.

## Policy

- Never commit, push, tag or force-push without explicit permission in the conversation; show the diff and stop.
- `main` is the integration branch; topic branches merge back into it and are then deleted. Conventional subjects (`type(scope): imperative summary`), one purpose per commit.
- Version and changelog move together: `pom.xml` carries the next `X.Y.Z-SNAPSHOT`, `CHANGELOG.md` gains its
  `## vX.Y.Z` section. A `0.x` version is a test build and is never tagged.
- Releases are tags: `.github/workflows/release.yml` fires on `v*`, running `./mvnw -B deploy -P release`.
- Deferrals go to the `beanbot_todo.txt` backlog (todo.txt format, gitignored) — `TODO`/`FIXME`/`HACK`
  comments fail the build. `tasks/` holds per-topic notes, also gitignored.
- `docs/` is part of the codebase (tracked). Planning output, specs and working notes go in `_bmad-output/` (gitignored); never write generated notes into `docs/` and never commit or cite `_bmad-output/` as a repo artifact.
- Specs carry `title/type/created/status` frontmatter; `done` and `superseded` go to `archive/`, and
  `index.md` follows.
- Edit bundle strings only under `src/main/resources/`; `target/generated-sources/bundles` is generated.
- Conversation is plain, literal English — no idioms or figurative phrasing.

## Where things are

- `docs/agent/`: `architecture.md` (layers, accepted debt), `coding-rules.md`, `chat-and-streaming.md`,
  `sessions-and-harnesses.md`, `mcp-and-file-access.md`, `ui-and-swing.md`, `usage-and-data.md`,
  `user-guide.md`, `memory.md`.
- `docs/agent/architecture.md` holds the debt registry `LayerDependencyTest` enforces — update it in the same
  change as an accepted edge or file.
- User-guide prose is `docs/passages/`, compiled by `docs/stitch.py`; decisions are ADRs in `docs/adr/`.
- Harness quirks are long-form in `docs/agent/sessions-and-harnesses.md` — read it before touching an adapter.

## Running and verifying

- Always `./mvnw` (pinned 3.9.14); system Maven gets 3.10 staging metadata wrong.
- `./mvnw -B verify` is the pre-handoff check and the only run executing `*IT` Failsafe tests; `test` skips them.
- Add `-P random-test-order` locally (it prints the seed); CI keeps default order on purpose.
- Checkstyle gates `process-classes` over **main and test** sources: 150 columns hard (120 target), no TODO
  comments, no `sun.*`. Target `--release 17`; no preview features.
- JUnit 5, Mockito and Awaitility only — no JUnit 4, `NbTestCase` or `NbModuleSuite`.
- The test JVM pins `-Dnetbeans.user=target/test-userdir`; keep it, and never let a test resolve the
  production store — inject a double at the `SessionStore` seam instead.
- Coverage on `contract/`, `support/` and `manager/`, with `ui/` excluded, is measured with JaCoCo;
  96% is the eventual goal, not a build gate — the current level is lower. Do not record numbers here.
  The JaCoCo report is generated only at `verify` (`target/site/jacoco/`), merging unit and
  integration-test execution data; a `test`-phase run writes `jacoco.exec` only, so never quote
  coverage from it.
- User-guide stitch needs `python3` and `tweego` (vendored Harlowe 3.3.9 via `TWEEGO_PATH`);
  `-DskipUserGuide=true` skips it. Bump `FORMAT_VERSION`, the vendored files and `StoryData.format-version`
  together.

## Conventions that differ from defaults

- Never do I/O on the EDT — files, pipes, `sendRequest`/`sendNotification`. Use a `RequestProcessor` or
  executor owned by the calling class, never the shared common pool.
- Background UI changes go through `SwingUtilities.invokeLater()`; when already on the EDT, mutate inline —
  `invokeAndWait` from the EDT deadlocks.
- Parse JSON-RPC with Jackson `JsonParser`, never `readLine()`. Echo ACP `id` nodes verbatim; they may be strings.
- `ui/` reaches services through `contract/` ports via `Lookup`, never `Manager.getInstance()`.
- Preferences go through `PluginSettings` accessors; hold one immutable snapshot per `static volatile` cache and
  deregister the listener on close.
- Log with `{0}` placeholders, the exception last, `LOG.log(Level...)` — there is no `warning()`.
- `Locale.ROOT` for protocol ids, JSON keys, file names and log messages. Never log prompts, file contents or
  MCP arguments/responses above FINE.
- Edit with parser-aware tooling — refactorings, `ast-grep`/`ast_edit`, the `nb_*` MCP tools. Never `sed -i`,
  heredoc rewrites or `python -c` on tracked files.
- For IDE-facing actions — showing the coverage report, opening files, running project commands — use the `nb`
  MCP tools (`show_coverage_report`, `open_file`, `run_command`) first; do not fall back to shell or inline
  rendering without checking the MCP tool list.
- Regex: precompile `static final Pattern`, `Pattern.quote()` interpolated fragments, never hold a `Matcher` in
  a field, bound untrusted input before matching.
- Tests run headless: mock the UI, never construct windows or dialogs.
- A bug fix ships with a failing-then-passing test, or records what manual smoke proved.
- Protocol tests replay `src/test/resources/acp/*.jsonl` through the streaming parser. Wait on conditions
  (Awaitility or a latch), never a new `Thread.sleep`.

## Known pitfalls

- Mockito `mockStatic` is thread-local: when the code under test runs on the EDT, create the mocks, the
  component and the assertions inside `invokeAndWait` blocks, or the stub silently misses.
- `PlatformBridge.createDummy` returns `null` for any return type that is not primitive/String/List/Map/
  CompletableFuture — null-check every capability probe.
- Invisible components still mutate state: gate grouping side effects on visibility, or filtered messages
  break bubble grouping.
- `addPermissionResult` defers via `invokeLater` — flush the EDT queue before asserting component counts.
- `mcp/` must never write to stdout or stderr; stdout is the MCP JSON-RPC transport.
- `MessageBubble` extends `JPanel` — count labels by text, not panels, when asserting on the message container.
- Preference writes deliver their change event asynchronously — a setter must update its volatile
  snapshot inline (see docs/agent/coding-rules.md), or a write-then-read races the stale cache.
- Never assert on the output of unawaited async work: await the API's settle hook (`isReady`),
  or compare content semantics (parsed JSON) rather than text an async formatter may rewrite.

## Wire logs

- The wire log location resolves in order: the Developer setting (System › General), the
  `ACP_WIRE_LOG` system property, then the `ACP_WIRE_LOG` environment variable (empty at every
  level disables logging); only its directory is used and the file is
  always `wire_<yyyyMMdd>-<harnessId>.log`, so `ACP_WIRE_LOG=~/.acp/wire_15_12122026.log` writes
  `~/.acp/wire_20261212-omp.log`, with `unknown` before the harness is identified. Each line is
  `<yyyy-MM-dd HH:mm:ss.SSS> <json>` in local time with no zone; both directions share the file and carry
  no direction marker, so tell requests (`id` + `method`), responses (`id` + `result`/`error`) and
  notifications (`method`, no `id`) apart by shape.
