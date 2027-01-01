# Development

## Prerequisites

- JDK 17+
- Apache NetBeans (built and tested against RELEASE220)
- `python3` and `tweego` on `PATH` to build the bundled user guide (the Harlowe 3.3.9 story
  format is vendored in `docs/storyformats`, so tweego's bundled format is not used)
- One supported coding harness installed and authenticated for manual testing

## Build

Use the pinned Maven wrapper, never a system Maven:

```bash
./mvnw package -DskipTests     # quick package
./mvnw package                 # full build with tests and the user guide
./mvnw clean                   # clean
```

The generated NBM lands in `target/nbm/`. Installing it through
*Tools → Plugins → Downloaded* is the normal end-to-end check.

## Tests

- Surefire runs `*Test`; Failsafe runs `*IT` during `verify`.
- `./mvnw test` does **not** run the integration tests — use `./mvnw verify`.
- Local test suites must use the randomized order profile: `./mvnw test -P random-test-order`.
  CI intentionally uses the default order.
- Test health is reported as tests run, not coverage percentages: 2006 unit tests plus one failsafe IT, all run headless by `./mvnw verify`.
- The build pins `-Dnetbeans.user=target/test-userdir` for the test JVM so no test can reach the
  production stats store.

The user guide is stitched by `python3 docs/stitch.py` into
`target/generated-guide/UserGuide.html.gz`; stitching failures fail the build, and
`-DskipUserGuide=true` skips it. Release verification requires the output, so keep the pinned
`tweego` step in CI.

## Dependency Security Scan

The `check-cvss` profile runs [OWASP Dependency-Check](https://jeremylong.github.io/DependencyCheck/)
against the resolved dependencies:

```bash
export NVD_API_KEY=<your key>    # free from https://nvd.nist.gov/developers/request-an-api-key
./mvnw verify -Pcheck-cvss
```

The key is read from the `NVD_API_KEY` environment variable (or `-Dnvd.api.key=...`). Without a key
the NVD feed is rate-limited heavily, so the first run is slow either way — it downloads the NVD
dataset into the local Maven repository and caches it. Reports land in
`target/dependency-check-report.html` and `.json`; accepted false positives belong in
`scripts/dependency-check-suppressions.xml`.

## Source Organization

All source lives under `src/main/java/github/anandb/netbeans/`:

| Package | Files | Role |
| --- | --- | --- |
| `contract/` | 27 | Service interfaces — the ports (UI callbacks, session & process control, permission & request handlers, pinned message control, usage/session stores, tool execution) |
| `db/` | 8 | H2 persistence layer (usage-stats store, session store, pinned-message and model-list caches, SQL loader, preference migration) |
| `manager/` | 34 | Core orchestration, protocol clients, session management, process lifecycle (includes `strategy/`, file cache, VCS ignore) |
| `mcp/` | 49 | MCP server integration (editor, filesystem, VCS, task and project tool providers, tool input records, message servlet) |
| `model/` | 34 | ACP-compliant data models (session, messages, updates, config options, colour tokens, usage records); `harness-catalog.yaml` holds the harness definitions |
| `pattern/` | 43 | Compiled regex patterns (pure constants, no dependencies; consumed by all layers) |
| `project/` | 13 | NetBeans lifecycle hooks, project manager (includes `mdproject/`, the markdown project type) |
| `stereotype/` | 4 | Dependency-free marker annotations (`@HexagonalPort`, `@Boundary`, `@McpToolInput`, `@McpToolProvider`) |
| `support/` | 49 | Utilities (logging, JSON mapping, text scanning, constants, browser helpers, shortcut utils, binary resolution, steering requests) |
| `tasks/` | 17 | todo.txt task repository integration (bugtracking providers, issue cache, task editors) |
| `ui/` | 148 | Swing components, platform integration, markdown project UI (chat, bubbles, theming, options, stash diff, file search, export, send-to-assistant actions) |

Counts are recursive and current; adjust the row when you add or remove a class.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the package layout, layer rules and connection flow.

## Code Reading Path

For a guided walkthrough mapped to the plugin's execution flow, read files in this order:

### Phase 1: Entry & Lifecycle
1. [`project/ACPStartup.java`](../src/main/java/github/anandb/netbeans/project/ACPStartup.java) — NetBeans `@OnStart` hook
2. [`project/ACPShutdown.java`](../src/main/java/github/anandb/netbeans/project/ACPShutdown.java) — `@OnStop` cleanup
3. [`src/main/resources/github/anandb/netbeans/ui/layer.xml`](../src/main/resources/github/anandb/netbeans/ui/layer.xml) — NetBeans registration (window menu/shortcuts, editor popup, BeanBot toolbar); the Options panel is registered by annotation in `ui/components/options/ACPOptionsPanelController.java`

### Phase 2: Server Process
4. [`manager/ProcessManager.java`](../src/main/java/github/anandb/netbeans/manager/ProcessManager.java) — Owns the ACP server subprocess and acts as the central request-dispatch hub; spawn itself is in `manager/ServerProcessLifecycle.startServer()`, launching the harness binary the user selected (19 supported)
5. [`support/BinaryResolver.java`](../src/main/java/github/anandb/netbeans/support/BinaryResolver.java) — Locates the binary on PATH
6. [`manager/AcpProtocolClient.java`](../src/main/java/github/anandb/netbeans/manager/AcpProtocolClient.java) — JSON-RPC over stdin/stdout, SSE read loop, pending request tracking

### Phase 3: Session Management
7. [`manager/SessionManager.java`](../src/main/java/github/anandb/netbeans/manager/SessionManager.java) — Session CRUD,
   separate session/turn state, and SSE routing
8. [SessionStateMachine](../src/main/java/github/anandb/netbeans/manager/SessionStateMachine.java) —
   session readiness; [TurnStateMachine](../src/main/java/github/anandb/netbeans/manager/TurnStateMachine.java) —
   prompt activity and Stop
9. [`model/Session.java`](../src/main/java/github/anandb/netbeans/model/Session.java) — Session data record
10. [`model/SessionUpdate.java`](../src/main/java/github/anandb/netbeans/model/SessionUpdate.java) — SSE notification payload model
11. [`model/Message.java`](../src/main/java/github/anandb/netbeans/model/Message.java) — Message model (prompts, tool calls, results)
12. [`manager/PreambleSender.java`](../src/main/java/github/anandb/netbeans/manager/PreambleSender.java) — Posts the startup preamble for a new session, one chunk at a time

### Phase 4: Strategy Dispatch (SSE handler chain)
13. [`contract/UIHandler.java`](../src/main/java/github/anandb/netbeans/contract/UIHandler.java) — Callback interface for rendering
14. [`manager/strategy/StrategyRegistry.java`](../src/main/java/github/anandb/netbeans/manager/strategy/StrategyRegistry.java) — Sole dispatch class: type switch routes `SessionUpdate` → extraction logic, eliminating the strategy interface hierarchy

### Phase 5: UI Rendering
15. [`ui/components/assistant/AssistantTopComponent.java`](../src/main/java/github/anandb/netbeans/ui/components/assistant/AssistantTopComponent.java) — Main chat window (NetBeans TopComponent)
16. [`ui/components/assistant/ComponentLifecycleHandler.java`](../src/main/java/github/anandb/netbeans/ui/components/assistant/ComponentLifecycleHandler.java) — Wires lifecycle events → managers
17. [`ui/components/session/SessionLifecycleHandler.java`](../src/main/java/github/anandb/netbeans/ui/components/session/SessionLifecycleHandler.java) — Glue: receives SSE updates, calls `StrategyRegistry.handle()`, invokes UI
18. [`ui/components/chat/ChatThreadPanel.java`](../src/main/java/github/anandb/netbeans/ui/components/chat/ChatThreadPanel.java) — Thread of message bubbles with streaming animation
19. [`ui/components/messagebubble/MessageBubble.java`](../src/main/java/github/anandb/netbeans/ui/components/messagebubble/MessageBubble.java) — Individual message turn (thought, tool, code segments)
20. [`ui/components/session/MessageSender.java`](../src/main/java/github/anandb/netbeans/ui/components/session/MessageSender.java) — Send/cancel logic (mid-turn steering, queueing, local echo)
21. [`ui/components/session/StatusController.java`](../src/main/java/github/anandb/netbeans/ui/components/session/StatusController.java) — Status label, Go/Stop/Thinking animation, composer enablement and the new-session config-gate lock

### Phase 6: Supporting
22. [`model/ProcessedMessage.java`](../src/main/java/github/anandb/netbeans/model/ProcessedMessage.java) — The rendered output model consumed by UI
23. [`mcp/McpManager.java`](../src/main/java/github/anandb/netbeans/mcp/McpManager.java) — MCP server integration layer
24. [`contract/RequestHandler.java`](../src/main/java/github/anandb/netbeans/manager/RequestHandler.java) — Interface for incoming RPC requests from the server

## System Properties

The plugin reads the following system properties and environment variables:

| Property | System | Description |
|---|---|---|
| `user.dir` | System | **Not used.** `SessionManager` deliberately fails fast instead of falling back to the IDE launcher directory (`createSession` requires an explicit project `cwd`) |
| `user.home` | System | Default folder for Markdown Project creation (`MdProjectPanelVisual`) |
| `java.io.tmpdir` | System | Temp directory for pasted images (`ImagePasteTransferHandler`) |
| `os.name` | System | Detect Windows for binary resolution and platform-specific launching (`BinaryResolver`, `ProcessTerminator`, `ACPOptionsPanel`) |
| `beanbot.roundedPanels` | System (`true`) | Toggle rounded panel corners (`RoundedPanel`) |
| `beanbot.color.*` | System (varies) | Override any UI color. Read by `model/ColorRegistry` (resolution order: system property → Options setting → `UIManager` key → built-in light/dark fallback), not by `ColorTheme`, which only loads `colors.json`. The four bubble backgrounds have Options settings under *BeanBot → Appearance* |
| `beanbot.font.family` | System | Chat font family for all chat text (`ui/common/UIUtils`, `ui/rendering/IconResourceManager`); the *BeanBot → Appearance → Chat font family* setting is used when the property is absent |
| `beanbot.update.url` | System | Override the update metadata URL fetched by the update checker (`support/AppLinks`); defaults to `https://repo1.maven.org/maven2/io/github/anandb/beanbot/maven-metadata.xml` — lets a fork or self-hosted deployment serve its own `maven-metadata.xml` |
| `beanbot.nbm.base` | System | Base for the update dialog's download link, default `https://repo1.maven.org/maven2/io/github/anandb/beanbot`; the checker appends `/<version>/beanbot-<version>.nbm`, so it does not guess release-asset URLs |
| `beanbot.changelog.url` | System | Target of the "View Release Notes" link, default `https://github.com/anandb/beanbot/blob/main/CHANGELOG.md` — points at the changelog so the link works before a release is tagged |
| `beanbot.releases.base` | System | Base for the version label's release-notes link, default `https://github.com/anandb/beanbot/releases/tag`; the label appends `/v<version>`, so a self-hosted deployment can serve its own release pages |
| `beanbot.support.url` | System | Override the funding link in the Welcome Screen footer (`support/AppLinks`), so a fork can point at its own page |
| `beanbot.issues.url` | System | Issue tracker behind Help ▸ Report an Issue (`support/AppLinks`); defaults to `https://github.com/anandb/beanbot/issues/` |
| `beanbot.user.guide.url` | System | Override the user-guide URL opened from the help menu when the bundled guide cannot be served (`support/AppLinks`); unset means no remote fallback |
| `beanbot.admin.prefs` | System | Explicit path to the enterprise admin prefs file (`support/AdminPrefs`); overrides `netbeans.dirs`/`netbeans.home` files but is overridden by the well-known global path. See [Enterprise admin preferences](#enterprise-admin-preferences-beanbotproperties) |
| `nb.dark.theme` | UIManager (Boolean) | Boolean dark-theme flag used for icon resolution (`IconResourceManager`); when absent, theme is inferred from `Panel.background` luminance |
| `ACP_WIRE_LOG` | System | Fallback wire-log location when the Developer setting is blank; only its directory is used |
| `ACP_WIRE_LOG` | Env | Last-resort wire-log location (`WireLogger`); blank at the setting, property and env levels disables logging. Only the directory is used, and the file is always `wire_<YYYYMMDD>-<harness>.log` there, so successive days and harnesses do not share one file. Every entry is one line: `<local time, no time zone> <json message>` |
| `PATH` | Env | Search path for the harness binary; every catalogued harness binary name is probed (`BinaryResolver`) |

The color properties are declared in [`colors.json`](../src/main/resources/github/anandb/netbeans/ui/rendering/colors.json) and cover: background, foreground, selection, accent, sunken background, bubble (user/assistant), code, table, header, thinking, tool, permission, and error colors. Most entries define both light and dark variants; the ones resolved straight from a `UIManager` key or a single fallback (`foreground`, `sunkenBackground`, `codeBackground`, `codeForeground`, `codeSelection`) do not.

## Enterprise admin preferences (`beanbot.properties`)

An enterprise can lock security-relevant settings with a read-only
`beanbot.properties` file provisioned outside the NetBeans installation:
`/etc/beanbot/beanbot.properties` on Unix, or `%ProgramData%\BeanBot\beanbot.properties`
(usually `C:\ProgramData\BeanBot\beanbot.properties`) on Windows. No NetBeans
configuration is needed. Discovery order (first existing file wins): that global
path, then `-Dbeanbot.admin.prefs=<path>`, then `etc/beanbot.properties` under
each `netbeans.dirs` cluster and `netbeans.home`. Locked values win over user
preferences and `-D` system properties, the matching Options controls are
disabled, and changes apply at the next IDE restart. If the file exists but
is invalid, the plugin fails closed (read-only file access, no commands, MCP
server off, updates off, no harness selectable) until IT fixes it.

Example `beanbot.properties` (values use `PreferenceKeys` names; in paths use
forward slashes or doubled backslashes):

```properties
# File access and command execution
acp.fs.policy=read_only
runCommand.allowlist=git, mvn, java, javac
runCommand.denylist=

# Embedded MCP server and extra (user-supplied) MCP servers
mcpServer.enabled=false
mcpServer.port=0
mcpServer.extra=

# Updates: internal mirror only, checks off unless IT mirrors them
update.checkForUpdates=false
beanbot.update.url=https://artifacts.internal.example/beanbot/maven-metadata.xml
beanbot.nbm.base=https://artifacts.internal.example/beanbot
beanbot.changelog.url=https://artifacts.internal.example/beanbot/CHANGELOG.md
beanbot.changelog.raw.url=https://artifacts.internal.example/beanbot/raw/CHANGELOG.md
beanbot.releases.base=https://artifacts.internal.example/beanbot/releases/tag
beanbot.project.url=https://artifacts.internal.example/beanbot
beanbot.issues.url=https://artifacts.internal.example/beanbot/issues
beanbot.support.url=https://artifacts.internal.example/beanbot/support
beanbot.user.guide.url=https://artifacts.internal.example/beanbot/guide

# Harness restriction (Generic ACP is disallowed in managed mode unless
# allowGenericAcp=true or "unknown" is listed). Only keys present in this
# file are locked against user preferences and -D properties; absent keys
# keep the normal fallback. Lock acpExecutablePath/processArguments only
# when deploying a single harness: one locked path cannot serve both
# claude and codex below, so the path line is commented out here.
beanbot.harness.allowlist=claude,codex
beanbot.harness.allowGenericAcp=false
#acpExecutablePath=C\:/ProgramData/BeanBot/bin/claude.exe
#processArguments=acp

# Permissions and outbound conveniences
beanbot.permissions.breakMode.enabled=false
actions.searchWeb=false

# Diagnostics: empty (locked) also suppresses the ACP_WIRE_LOG fallback
developer.wireLogPath=
```

## Contributing

Development follows standard NetBeans Platform patterns. Keep changes consistent with existing
styling and logging conventions, and validate new components against both light and dark IDE themes.
See [AGENTS.md](../AGENTS.md) for the index of the project's coding rules and architectural
constraints; the detail is split by area under [`docs/agent/`](agent/).
