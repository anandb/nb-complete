# Release Notes

## Unreleased

### Features
- **MathJax fallback for math rendering**: when `latex` + `dvipng` are absent but
  `tex2svg` (from `mathjax-node-cli`) and an SVG rasterizer are installed, inline and
  display math render through MathJax and rasterize to the same cached PNG; LaTeX
  still wins when both are present. The startup card and session preamble treat
  LaTeX and MathJax as one math capability, so one installed does not report the
  other missing.
- **Startup card lists external image tools**: the session startup card now shows the
  optional inline-image tools (SVG, WebP, Graphviz, gnuplot, LaTeX): the collapsed
  card shows a count summary (for example `Image tools 4/5 found`, green when all
  are present, red when some are missing) and expanding the card lists the tools
  in two groups, a green **Found** heading above the tools present on the host
  (with the found binary) and a red **Missing** heading above the missing tool
  chains. Either group is omitted when empty. The snapshot is probed off the EDT at IDE startup
  and refreshed when the preamble evaluates.
- **Coverage filter feature switch**: **Enable Code Coverage report filter** on the
  IDE Extensions › Features options page gates the Code Coverage filter button.
  When off, the button hides, the action does not open, and any saved filter is no
  longer applied to the coverage report; turning it back on restores both.
- **Harness slash commands take precedence over local commands**: when a harness
  reports a command through `available_commands_update` with the same name as a
  built-in command (for example `/title`, `/model`, `/session`), the command is
  sent to the harness instead of running the local UI action, and autocomplete
  shows the harness entry. Command names are normalized by stripping all slashes
  and deduplicated, so slash-prefixed harness names cannot produce `//` in the
  popup or bypass the precedence check.
- **Session preamble template evaluated with JMustache**: the single-file Markdown
  preamble template (`beanbot/preamble/preamble.md`) now uses Mustache sections
  instead of conditional HTML comments. A section named by a variable
  (`{{#graphics_tool_availability}}`) is included when the variable is non-blank;
  equality sections (`{{#harness_claude}}`, `{{#wsl_hosted}}`,
  `{{#platform_linux}}`, inverted with `{{^…}}`) gate harness-, WSL- and
  platform-specific blocks. Unknown variables are rejected at parse time in every
  branch, partials (file inclusion) are refused, and the `contains` form is
  dropped. Everything else — userdir seeding, `.orig` backups, lazy once-cached
  evaluation, Reset Templates, BEGIN/END markers, and the `---` chunk separator —
  is unchanged.
- **Configurable release-notes link**: the version label now opens
  `AppLinks.releasesUrl(version)`, overridable with `-Dbeanbot.releases.base`
  (default `https://github.com/anandb/beanbot/releases/tag`, with
  `/v<version>` appended), so a self-hosted deployment can serve its own
  release pages from `netbeans.conf` alongside `beanbot.update.url` and
  `beanbot.nbm.base`.
- **Enterprise admin prefs file**: an administrator can provision a read-only
  `beanbot.properties` outside the NetBeans installation
  (`/etc/beanbot/beanbot.properties` on Unix,
  `%ProgramData%\BeanBot\beanbot.properties` on Windows) to lock the
  security-relevant settings (file-access policy, `run_command` lists, MCP
  server and extra servers, harness allowlist with Generic ACP disallowed by
  default, executable path/arguments, update URLs and toggle, search-web
  action, wire log, and break mode). BeanBot reads that global path
  automatically; `-Dbeanbot.admin.prefs` and `etc/beanbot.properties` in the
  installation are still checked as fallback locations. Locked values win over
  user preferences and `-D` properties, affected Options controls are disabled,
  and an invalid file fails closed to the safe profile. See
  `docs/DEVELOPMENT.md` for the full example file.

## v1.38.1 (Changes since v1.37.0)

### Features
- **Pinned-message keyboard navigation**: press `Ctrl+.` and `Ctrl+,` from anywhere in the
  assistant panel to jump to the next or previous pinned message, with the top and bottom
  visible messages acting as implicit jump stops without wrap-around.
- **Session preamble as system prompt**: when the agent advertises standard ACP
  `systemPrompt` (v1 and v2), Antigravity's vendor append block, or the bare
  `_meta.systemPrompt` block Pi and claude-agent-acp read, the whole constructed preamble is
  attached in append mode during session setup and the prompt-turn preamble is skipped; the
  config-confirmation gate and startup card are unchanged.
- **ACP v2 notices and compaction patches**: the v2 `notices` session capability is
  advertised, and `compaction_update` notifications are applied as patches (partial
  fields merge, explicit null clears the summary) in the v2 projector.
- **ACP v2 plan updates and multi-plan tabs**: `plan_update`/`plan_removed` are forwarded
  to the plan panel, which shows a tab strip for multiple plans (a `1/N` indicator when
  collapsed), stays on the active incomplete plan without jumping between concurrent
  plans, keeps cancelled plans viewable, and prunes cancelled plans on reload replay.
- **Release notes between versions**: a Help-menu item checks the latest published
  release, fetches `CHANGELOG.md` off the EDT, extracts the sections between the
  installed and latest versions, and renders them in a themed dialog with download and
  full-changelog actions; Check for Updates also explains when no newer release exists.
- **Hidden-prompt notifications and startup indicator**: permission and elicitation
  prompts post IDE notifications while the sidebar is collapsed, a circular spinner and
  status line show while the harness starts, and adjacent permission results aggregate
  into one row.
- **Status-bar harness indicator**: the IDE status line shows the active harness and
  coarse turn state (offline, loading, ready, working, stopping, error).
- **Programmatic tool call names**: ACP tool call names are retained across updates and
  used for MCP/edit classification, tool bubble tags and identifiers, detail-less call
  detection, and permission prompt titles.
- **Obsidian MCP template**: Obsidian added to the common MCP service templates.
- **Update dialog Maven Central link**: the update notification shows a visible,
  clickable Maven Central URL instead of a Download button.

### Improvements
- **HTML table cells**: minimum word span inside table cells is capped so short headers
  and values stay on one line next to wide prose columns, while long paths still wrap.
- **Task form population**: dirty-change notifications are suppressed while the issue
  form populates or toggles its summary placeholder, clean forms refresh on open, and
  the issue cache stays in sync with store update events.
- **Editor context for Hermes**: editor-context injection is enabled for the Hermes
  harness.

### Fixes
- **Token stats day intervals and Grok cost capture**: active days in the token usage dialog
  are now counted in 24-hour (`86400s`) timestamp intervals anchored at query time instead
  of UTC calendar dates, and Grok's per-turn `costUsdTicks` is captured into `prompt_usage`
  (schema v11, skipping replayed frames) and summed into overview and grouped totals.
- **ACP v2 handler registration**: client request handlers are now registered with the
  configured protocol version, so v2 connections no longer receive the removed v1
  filesystem handlers (`fs/readTextFile`, `fs/writeTextFile`).
- **Preamble delivery**: the startup preamble is now skipped as a prompt only when it was
  actually delivered inside `session/new` as a system prompt; toggling the preamble during
  the config-confirm window no longer loses it silently.
- **Malformed batch recovery**: a malformed top-level batch array no longer tears down the
  connection with a reader-thread error when the parser can still find the batch end.
- **Compaction bounds**: retained compaction summaries are capped and evicted on terminal
  status, so a long compaction stream cannot grow memory or per-chunk copying without bound.
- **Editor selection stripping**: injected selections now use a fence longer than any
  backtick run inside the selection, and stripping requires the matching closing fence —
  selections containing code fences no longer leak their tail into the transcript.
- **Permission prompts**: a missing notification displayer no longer suppresses activation
  invisibly, and a cosmetic notification failure no longer rejects or cancels the request;
  collapsing the sidebar while a prompt is pending now posts the notification.
- **Startup and status reporting**: startup failures no longer claim Ready, stop being stuck
  when a restart throws synchronously, or clear a newer restart's startup state; the status-bar
  element retries listener attach and recovers from OFFLINE after a restart.
- **Prompt loss**: a prompt is no longer cleared and echoed when no server process is
  available at dispatch; the text stays in the composer with a `no server process` status.
- **Plan panel**: tab rebuilds restore keyboard focus to the same plan's tab, overflow tabs
  scroll horizontally, and a reload showing only completed plans now selects the latest one.
- **Permission result merging**: restored permission results keep their base text, so they
  merge with following results and display the correct `×N` count suffix.
- **Tool titles**: blank tool titles no longer carry a trailing space.
- **Welcome screen stuck in chat**: `setSessionList` now runs inline when already on
  the EDT instead of deferring the welcome screen past a following `clearMessages()`.
- **Replayed editor context**: metadata and selection blocks injected into prompts are
  stripped when replayed user messages render, so the selection does not reappear.
- **Core hardening**: preference-change notifications dispatch on the EDT, localhost
  CORS origins are validated and reconstructed, lifecycle locking is consistent
  (`AtomicLong` generation, single monitor), native command output decodes as UTF-8,
  and non-serializable Swing fields are transient.
- **ACP v2 envelope rules**: top-level batch arrays and null request ids are rejected
  with `-32600`, and filesystem request handlers are registered only on v1 connections.
- **EDT bridges and casing**: editor-tool `invokeAndWait` bridges are EDT-guarded,
  pre-preamble config sends run on a dedicated request processor instead of the common
  pool, and no-arg case conversions pass `Locale.ROOT`.
- **Goose custom notifications**: the `goose` custom notification capability is advertised
  only for Goose connections, gated on the harness name snapshotted at process spawn.

### Housekeeping
- **EDT test guard**: the test-suite EDT guard now scopes its runner-thread exemption to
  setup/teardown and test-originated arrange work, drains violations losslessly, and covers
  complete repaints; affected tests run their production calls on the EDT.
- **Checkstyle guards**: the async-executor and precompiled-pattern checks now cover static
  imports, method references, type witnesses, constants, and null executors; a new AST check
  flags banned calls the single-line regexes cannot see (multiline/static `Thread.sleep`,
  `Locale.getDefault()` case conversions, nested `getPath()` in `new File(...)`).
- **Build gates**: whole-file Checkstyle suppressions narrowed to exact lines; the SpotBugs
  stale-write exclusion narrowed from all of `ui..*` to eleven named EDT-confined fields.
- **Checkstyle expansion**: Lombok, internal JDK, and legacy JUnit 4 imports are banned;
  standard bug-catching checks and NetBeans/Swing regex rules were added with documented
  suppressions.
- **SpotBugs gate**: the check is bound to `verify` with `failOnError` and a curated
  high-signal filter for production bytecode.
- **Refactors**: `StrategyRegistry` renamed to `MessageTypeRegistry` (cache factory moved
  to `AgentUtils`, `metaLong` to `Json`, compaction titles externalized to the bundle);
  `ConnectedSession`, session creation/mutations, turn steering/completion, plan state and
  config variant resolution extracted into collaborators; PMD CPD threshold lowered to 50
  and the reported duplicate blocks collapsed into shared helpers.
- **Review fixes**: popup hooks kept strongly reachable against GC, `MockAcpServer` reader
  hardened, and small lifecycle, store, text and config fixes applied.
- **Architecture decisions**: ADR 0053 (preamble system-prompt transports) and 0054
  (minimal crow ACP v2 client path) added; 0012, 0013 and 0028 amended.
- **Docs**: README gained an SVG-icons Credits section; docs use short names.
- Version bumped to 1.38.1.

## v1.37.0 (Changes since v1.36.1)

### Features
- **AI commit message generation in Git and Mercurial dialogs**: injects a **Generate** /
  **Cancel** button and inline status label into NetBeans' Git and Mercurial Commit dialogs
  (configurable under **IDE Extensions**, enabled by default). Collects bounded diffs and recent
  commit subjects off the EDT for the included files, prompts the active sidebar session without
  modifying the composer draft or triggering auto-backup, and asks before overwriting existing
  text.
- **Collapsible sidebar header and Toggle Toolbars action**: removed the separate mini-assistant
  window and added a way to collapse the toolbar and session dropdown — including a **Toggle
  Toolbars** tab context-menu action — so the main sidebar works cleanly in compact or floating
  mode.
- **Scratchpad toolbar button**: when a message save directory is configured, a new toolbar button
  after **Open as Markdown Project** creates `scratchpad.txt` in that directory if missing, opens
  it in the editor, and scrolls to the bottom.
- **Persistent multi-select file picker from Tools menu**: **Tools → Send to Assistant** now opens
  the Jump to File picker in live toggle multi-select mode so you can keep adding and removing
  project references across multiple search patterns.
- **Tree Send to Assistant references and multi-file/folder drag-and-drop**: right-click **Send to
  Assistant** in Projects, Files and Favorites now attaches open-project files as deduplicated
  composer references (`resource_link`) instead of pasting paths into the input. Composer
  drag-and-drop now processes all dropped OS files and NetBeans tree drags (`NodeTransfer`,
  copy-only), classifies open-project files as references without copying them to `TempImageDir`,
  and expands dropped or sent folders to direct non-hidden, non-secret files.
- **MCP `fix_imports` tool**: adds an internal MCP tool to organize Java imports for a file
  (auto-opening it in the background if needed); refused while Break mode is active.
- **MCP `show_coverage_report` tool**: adds an internal MCP tool that invokes NetBeans'
  **Code Coverage → Show Report** window and refreshes coverage results and editor highlights for
  open projects (supporting Maven JaCoCo/Cobertura, Gradle JaCoCo, PHP Clover XML, and Karma
  Clover XML).
- **Preamble replay markers and stripping**: wraps posted session preambles in markers and strips
  them when replaying session history so preamble blocks do not clutter reloaded conversations.
- **fzf-style Jump to File ranking**: plain queries must still appear as a contiguous
  substring of the filename or relative path, but matching results are now scored and
  ranked with fzf-style positional bonuses (filename matches first, then word boundaries,
  camel-case transitions and consecutive matches). Glob queries keep the previous matching
  rules.
- **Configurable process warm-up time**: the wait between spawning the agent server and
  sending the `initialize` handshake is now configurable under **Settings → System →
  Limits & Timing → Agent Startup Wait** (0–600 seconds, default 5). Applies to the next
  server start or restart.

### Improvements
- **Jump to File search metrics**: the dialog now shows how many results are displayed and how long
  the search took in milliseconds at the bottom right. The count stops at the 200-result cap.
- **Simpler Options navigation**: renamed the categories/pages to task language
  (**Assistant → Agent / Chat / Appearance**, **System → General / MCP Servers / Limits &
  Timing / Experimental**), moved **Agent Startup Wait** beside the other timing controls,
  gave **MCP Servers** its own page with General keeping only the internal server toggle
  and port, collapsed the avatar/chat colour picker **Light / Dark** captions into shared
  column headers, and moved the footnote-marker legend from the top of every page into an
  info icon tooltip beside **Categories**.

### Fixes
- **Chat file link line and column navigation**: assistant bubble links with line ranges or columns
  (`#L413-L497`, `#L413C5-L497C10`, `:413:12-497:20`, as well as spaced, percent-encoded, UNC,
  Windows drive-letter, and `file://localhost` links) now open at the starting line and column
  using current buffer line numbers clamped to EOF, bringing the editor tab to front instead of
  falling back to line 1.
- **Expanded secret path blocklist**: blocks additional credential and Terraform secret files
  (`.envrc`, `.dev.vars`, `.pgpass`, `.my.cnf`, `.mylogin.cnf`, `.s3cfg`, `.boto`, `.terraformrc`,
  `terraform.rc`, `.dockercfg`, `.vault-token`, hardware SSH keys, `credentials.yml.enc`,
  `secrets.yml`/`yaml`/`json`, `.kdbx`, `.p8`, `.enc`, `.tfvars`, `.tfvars.json`, and
  `.tfstate*`) while keeping `.envrc.example`/`.sample`/`.template` and `.tfstate.example`
  readable.
- **Explicit session project directory binding**: session creation, loading and activation now use
  the requested project directory and `Session` snapshots instead of a volatile fallback that could
  associate a session with the wrong project.
- **Transcript capture deadline timing**: arms the transcript capture timeout only after
  `session/load` has been issued and registered, preventing short timeouts from firing prematurely.
- **Tab label restore after rejected model switch**: rebuilds the tab label from the restored
  selection when the server refuses a model change.
- **Digit-leading inline LaTeX math**: allows inline formulas starting with a digit (such as
  `$1/r$`) when the opening `$` sits on a word boundary while keeping mid-word `$` literal.
- **Crow CLI capability fallback**: preserves catalog session capability defaults when the
  handshake omits the session capabilities object.
- **Replayed user bubble trimming**: trims replayed user messages after stripping leading
  `<metadata>` or reminder blocks so bubbles no longer open with a blank line, and guards null
  text.
- **Expanded status message cap and unknown ACP message logging**: raised the expanded composer
  status cap from 50 to 100 characters and logged dropped unknown ACP messages at `INFO`.

### Housekeeping
- Reorganized `ui/` by component and extracted dedicated controllers, coordinators and views across
  chat, session, options, permission and assistant subsystems.
- Added NetBeans `--add-opens` JVM flags for test runs and Checkstyle member blank-line checks.
- Version bumped to 1.37.0.

## v1.36.1 (Changes since v1.35.1)

### Features
- **ACP URL elicitation**: agents can ask you to open a link (sign-in, authorization) with
  `elicitation/create` in `url` mode. The address is shown in full with **Open**, **Copy link**
  and **Decline** and is never opened automatically; `Open`/`Copy link` answer `accept` with no
  content, because that is consent to open, not completion. Only absolute `http`/`https`
  addresses are offered — anything else cancels the request.
- **ACP form elicitation**: initialize now advertises `clientCapabilities.elicitation.form`, and
  `elicitation/create` requests render in the permission panel. A required single choice of at
  most six options is a one-click answer; other schemas render a validated form (required fields,
  length, format, numeric range and item-count checks) with typed ACP `accept` content. The agent's
  `pattern` is never matched in the IDE, and a schema that cannot be rendered in full — an
  unsupported property type, a scalar carrying a choice list, contradictory bounds — answers
  `cancel` instead of a partial `accept` (ADR 0049). Elicitations share the permission queue but
  are never auto-answered by break mode, they suspend the idle watchdog while open, and a
  `$/cancel_request` from the agent closes the form. The mini assistant shows the same form in
  its own strip, so an open mini window does not have to be closed to answer one.
- **Junie harness**: Junie joins the catalog with its `junie --acp=true` entry point. Initialize
  advertises session list/load/resume/fork/close/delete, image and embedded context, MCP servers
  over HTTP/SSE, `_meta.steering` and stable message ids. Steering is verified: a steer into a
  running turn answers `outcome: injected` and its guidance reaches the final answer; standard
  `usage_update` frames populate token usage. Junie's model selector is server-driven: when
  `session/new` or `session/load` omits the model option (JetBrains AI access not yet
  confirmed), BeanBot selects the free **Junie Lite** tier (`junie-lite`, shown as **Lite**
  under the JetBrains AI group) immediately so the first prompt works; Junie then publishes the
  account's grouped model list, which replaces the bootstrap row, so a paid account keeps its
  own models. `session/set_mode` answers method-not-found, so modes switch
  through `session/set_config_option`. Sign in once with `junie` or set `JUNIE_API_KEY`; ACP
  `authenticate` is not implemented. A second prompt into a running turn is unverified, so
  mid-turn input queues when steering is unavailable. Verified against Junie 26.12.1 (4289.3)
  with `scripts/probe_acp.py`.
- **Generic ACP in the harness selector**: the Options **Harness** dropdown now includes
  **Generic ACP** (`unknown`) for a binary the catalog cannot identify. It is an explicit
  choice: it survives path edits and is kept even when the binary name matches a catalog
  harness, instead of falling back to detection.
- **Unified session startup card**: every new chat now opens with one `StartupInfoBubble` card
  replacing the separate MCP servers markdown notice and `Posting preamble...` notice. The card
  starts with **Starting session** and a progress indicator, fills in the confirmed Agent, Model
  and effort Level, shows Beanbot's embedded server (`nb`) with a filled dot and accepted extra
  MCP servers as wrapping chips beside a hollow dot (fixing clipped server lists), marks
  **Startup prompt sent**, folds in any agent startup banner (context files and extensions, also
  fixing multiline banner-label parsing), and settles to **Session ready**.
- **Suggest a session title from the rename dialog**: the rename dialog centers its button row
  and adds a gold **Suggest** button with a colorful wand icon. It sends the `/title` command
  without touching the composer draft, so the agent suggests and applies a title for the current
  session.

### Changed
- **Compaction progress in the chat thread**: a compaction run now renders as one
  **Compacting context** entry in the conversation, replacing the status-bar notices. It shows
  the retained summary when the run completes and the failure reason when it fails, updating in
  place throughout the run; both the standard ACP `compaction_update`/`compaction_summary_chunk`
  updates and opencode's id-less `_meta["opencode/compaction"]` shape feed the same entry.
  Compaction entries follow the tool-block visibility filter and never move the context usage
  meter.
- **Clearer harness names**: the onboarding chooser, README and user guide now use the products'
  names — OpenAI Codex CLI, Gemini CLI, Claude Code, GitHub Copilot CLI, Grok CLI, Kiro CLI,
  Devin CLI, OpenHands CLI, Antigravity CLI, Muse Code, Junie CLI and Hermes Agent — and their
  guide pages are titled the same way.
- **Wire-derived harness capabilities**: `supportsSessionList`, `supportsSessionSetConfigOption`,
  `supportsModelSelection`, `supportsAgentList`, whisper and Kiro steer are now derived per
  connection from the ACP `initialize` handshake and session response instead of static catalog
  flags.
- **Session and prompt state**: Stop is limited to a running prompt in the current session; session
  updates and notifications keep their existing session-routing filters. Successful steering joins
  the running turn; turn-gone outcomes restore the draft and clear the tracked turn.
- **File-access escalation and Break-mode policy enforcement**: in Regular mode, BeanBot allows
  one-step confirmation escalation via a 30-second `session/request_permission` handshake for
  outside-project reads under **Allow (project only)** and **Read-only (project only)**, and for
  outside-project writes under **Read external, write project** (both ACP `fs/*` and internal MCP
  file tools). Approvals are short-lived and one-shot; secret files and `.git`/`.hg`/`.mvn` writes
  remain hard-denied. Break mode enforces the active policy strictly with no escalation, and the
  Break-mode confirmation dialog now names the active policy and its effect on outside files.
- **Help button behavior**: the toolbar help button now flashes only on first installs rather than
  on every upgrade, with its blink duration doubled (`HELP_FLASH_TICKS` 48 -> 96), and opens the
  help menu on both left and right click.
- **Open as Markdown Project and toolbar icons**: replaced the Markdown project document icon
  (`markdown_project.svg` and `markdown_project_dark.svg`) with a theme-aware open folder
  carrying `MD`, and scaled up the Markdown project and Jump to File light/dark SVGs inside their
  24×24 viewBoxes to match the visual height and weight of the other BeanBot toolbar icons.
- **Toolbar button visibility**: disabled feature buttons (Quick Jump, Stash Diff, Open as
  Markdown Project) now hide on the BeanBot toolbar instead of staying greyed out, and the
  support button hides when the holiday doodles option is disabled.
- **SVG intrinsic sizing and Image Fit Width toggle**: inline SVGs now size from their intrinsic
  `width`/`height` (or `viewBox`), enlarging vectors under 256 px on both sides until the shorter
  side reaches 256 px and shrinking larger vectors to the bubble width, rasterizing at the exact
  display size. Right-clicking an inline chat image and selecting **Fit Width** toggles between
  scaling the longer side to the bubble width (re-rasterizing SVGs and following later resizes)
  and the image's original dimensions, with a check mark showing the active state.
- **Optional renderer discovery & visual guidance**: `ExternalRasterizer` and `EmbeddedImagePane`
  now distinguish missing optional tools from conversion failures — showing actionable install
  hints (for Graphviz, gnuplot, SVG, and WebP) and keeping right-click **Open in Browser** enabled
  on SVG/WebP fallbacks. `PreambleSender` injects a one-line summary of detected IDE-host inline
  renderers at session start (`ExternalToolAvailability`), and the default `preamble.md` now
  encourages diagrams, charts, wireframes, and visual diffs with optional-tool fallback guidance.
- **Dirac steering status feedback**: `dev.dirac/steering_status` notifications (`queued` and
  `sent`) now surface on the composer status bar (*Guidance queued for current turn* /
  *Guidance delivered*) instead of logging only at `FINE`.

### Fixes
- **Leftover project wizard entry after uninstall**: the module's `@OnStop` hook now removes the
  Markdown Project template entry (and its empty category) from the user layer, so uninstalling
  the plugin no longer leaves a `Templates/Project/Coding Assistant` entry whose
  `MdProjectWizardIterator` class the New Project wizard cannot load (`ClassNotFoundException`).
- **Wizard template served via dynamic layer**: the **Markdown Project** entry in **File > New
  Project** is mounted in memory through a `Repository.LayerProvider` (`mdproject-layer.xml`)
  instead of writing `.instance` files into the user's `config/` folder, so toggling the option
  needs no IDE restart and uninstalling leaves zero user-layer files behind.
- **Merged stop-time template cleanup**: the `@OnStop` cleanup hook from `010f25c9` now runs
  alongside the dynamic layer — the hook unmounts the layer before deleting any legacy userdir
  entry, keeping the layer-inactive precondition so no `*_hidden` masks are ever written.
- **Mini assistant input height**: the composer reopened a few pixels tall whenever the saved
  input height was tiny or absent; the divider now keeps at least the height its overlay hint
  needs, so the placeholder line is visible on open.
- **Harness system blocks in user turns**: `<system-reminder>` and `<system-notice>` blocks
  folded into echoed user messages are stripped for every harness (no catalog flag). A
  reminder-only turn is dropped; a notice is shown on the composer status line with its
  full text in the label tooltip.
- **Wire-log name**: `ACP_WIRE_LOG` now only locates the directory; the file is always
  `wire_<yyyyMMdd>-<harness>.log`, so a per-start file name in the variable no longer leaks
  into it.
- **Session list directory filter**: `session/list` responses are filtered to the open project
  directories (using canonical/native-form path matching) before applying the 20-row dropdown cap
  and deduplicated across directories, so harnesses that ignore `params.cwd` (such as Antigravity)
  no longer leak off-project sessions (for example `/tmp`) into the dropdown.
- **Session date/time sorting and restart restore**: sessions are now sorted by `updatedAt`
  descending before the 20-row dropdown cap (with support for snake_case aliases, `createdAt`
  fallback, zone-less ISO-8601, and numeric epoch timestamps, plus stamping newly created sessions
  that omit `updatedAt`). The last viewed session per harness is persisted in the H2 database
  (`harness_state`) and restored automatically when reopening the IDE.
- **Slash-command popup paging**: pressing `Page Up` or `Page Down` while the slash-command
  autocomplete popup is open now pages through the command list instead of scrolling the editor.
- **Duplicate `thought_level` config options (Dirac)**: `ConfigPanelController` now binds the
  thinking dropdown to the primary `thought_level` option (`reasoning_effort`) and skips
  secondary options (`thinking_budget`), stopping confirmation sends from posting a numeric
  thinking budget to `reasoning_effort`.
- **Collapsed activity header chevron and clipping**: the combined **Execution Steps** header now
  uses SVG chevron icons (`plan-chevron-right.svg` / `plan-chevron-down.svg`) instead of
  font-dependent Unicode triangles that could render as tofu, and spans the full header row so
  the trailing `)` is no longer clipped.
- **Markdown Project wizard residue on uninstall**: the **Markdown Project** entry in **File > New
  Project** is now served in memory through a dynamic `Repository.LayerProvider`
  (`mdproject-layer.xml`) instead of writing `.instance` files into the user's `config/` folder,
  and any legacy `Templates/Project/Coding Assistant` entry written by older releases is cleaned up
  on startup without `_hidden` masks. Uninstalling the plugin no longer leaves a dangling wizard
  template that threw `ClassNotFoundException` when filtering project templates.

### Housekeeping
- Test-only: de-flaked the file-cache rebuild race test and compared the Extra MCP
  Servers editor by parsed server content instead of raw text, so the asynchronous
  pretty-printer can no longer fail the suite.
- Version bumped to 1.36.1.

## v1.35.1 / v1.35.0 (Changes since v1.34.0)

### Features
- **Antigravity harness**: Antigravity joins the catalog with its `agy acp` entry point. Modes
  (Default, Accept edits, Auto, Plan), model and thinking-level config options, session
  list/load/resume/close/fork, permission requests and token usage all work. Mid-turn messages
  queue: a 1.5.0+ second prompt steers the running turn but answers its request with `end_turn`
  before the stream ends, carries no message ids or steer boundary, and is rejected during a
  pending permission or question. Steering stays off until a newer build is tested. Sign in
  once with `agy acp --login`; the Antigravity CLI is required. `session/delete` is not
  implemented.
- **Muse harness**: Muse joins the catalog with its `muse acp` entry point. Approval
  modes (Allow all, Ask before unmatched actions, Ask on request, Deny unmatched actions),
  session list/load/resume, live titles, standard token usage and MCP server attachment
  all work. It is marked **Limited**: the model is fixed per process (`muse acp --model`),
  so there is no in-session model dropdown, and `session/fork`, `session/close` and
  `session/delete` answer method-not-found. Mid-turn messages queue: Muse advertises no
  steering extension, and a second prompt into a running turn has unverified wire
  semantics (still to re-probe with a model-backed turn, `muse login` required).
  Verified against Muse Code 1.4.28 with the credential-free echo provider
  (`MuseLiveAcpSmokeTest`, `-Dmuse.live=true`); tool calls and permissions against a
  model-backed provider need a `muse login` sign-in.

- **LaTeX math renders in the thread**: assistant messages render `$...$` and `$$...$$` with
  the user's `latex` and `dvipng` when both are on PATH, inline in the paragraph and slightly
  larger than the chat font, in the theme colour. Without them the notation stays plain text,
  so nothing has to be installed. An escaped `\$` and prices such as `$5` stay text, formulas
  in inline or fenced code are examples, and a formula TeX rejects keeps its literal markup.
- **Agent images render in the thread**: an ACP `image` content block in an assistant response now
  appears inline in the bubble. The payload travels as a markdown data URL, so streaming and
  replayed history keep one text pipeline. `EmbeddedImagePane` decodes on a dedicated thread
  and fits the bitmap to the bubble width, shrinking with the sidebar and never upscaling.
  The base64 payload is never streamed as text: during streaming the bubble shows a
  `[Image: ...]` placeholder and the bitmap appears at turn end, so a large image no longer
  crawls through the pane at the typewriter drip rate. Corrupt or oversized payloads keep the
  placeholder instead of an empty gap, and a data URL written inside inline or fenced code
  renders literally as an example. SVG images rasterize through `rsvg-convert` or `inkscape`
  when either is on PATH, at the bubble width with the aspect ratio preserved. WebP decodes
  through `dwebp` at its native size, gnuplot scripts render at 1024×768, and the bubble scales
  the result down for display; opening in the browser shows the full-size image. ImageMagick
  (`magick`/`convert`) is a fallback for both, tried last. Graphviz DOT
  (`text/vnd.graphviz`, rendered by `dot` or the engine a `layout=` attribute names, all eight
  engines supported) and gnuplot scripts (`text/x-gnuplot`) are
  accepted too, so an agent can send a graph or plot as source instead of a bitmap. An agent can
  also reference a local file, `![plot](file:///tmp/plot.png)`, so large images stay out of the
  conversation text; the IDE loads PNG, JPEG, GIF, WebP, SVG and BMP up to 10 MB. Right-click an
  image and choose **Open in Browser** for a larger view; browser-renderable formats open from
  the original payload (SVG stays vector), a file reference opens that exact file, and source
  formats open the converted PNG. Without a working converter, the placeholder stays.

- **Jump to File joins the BeanBot toolbar**: `Ctrl + Alt + J` now sits on the plugin's own
  toolbar beside **Open as Markdown Project**, **Diff Stash** and the BeanBot toggle, with
  light/dark icons in the same size as the rest of the toolbar.
- **Stash diff falls back to the Git Repository Browser**: invoking the stash viewer with no
  stash selected opens the repository browser instead of an empty diff, and the file list is
  sized to the rendered file names so long paths no longer clip.
- **The plugin identifies itself in the handshake**: `initialize` now carries `clientInfo`
  (`beanbot` / BeanBot / plugin version), responses are written to the wire log, and
  `session_id` is accepted wherever `sessionId` was, so agents using the snake_case id still
  resolve the session directory and route permission requests correctly.
- **Accepted MCP servers share one receipt row**: the session-start receipt lists the embedded
  server and any problem servers individually, then collapses the accepted extra servers into
  a single grouped row; a rejected configuration still names every dropped server.
- **Extra MCP servers need only the essentials**: `headers` (http/sse) and `args`/`env`
  (stdio) are optional — a pasted configuration without them is accepted with empty lists
  instead of rejected, so minimal `name`+`url` or `name`+`command` entries just work.
- **The agent can use the temp directory as scratch**: file access now permits the IDE and
  system temp directories (`/tmp` on Unix), so reports, diffs and generated files the agent
  writes outside the project open and read back instead of being denied.
- **External rasterizers get 15 seconds**: conversions through `rsvg-convert`, `dwebp`,
  Graphviz, gnuplot and ImageMagick may now take up to 15 seconds instead of 5, and the user
  guide gains an Images and External Tools page.

### Fixes

- **Replayed user messages stay in one bubble**: a replay that splits one user message into
  chunks merges them while only user bubbles sit between, instead of rendering a tower of
  separate bubbles.
- **Bounded pipe-write queue**: the ACP writer queue is capped at 512 pending writes with
  fail-fast rejection instead of buffering forever behind a wedged pipe, and JSON payloads
  are serialized on the caller so one large message no longer holds the writer.

### Tests

- **MCP example undo test is deterministic**: the test now drains the pending pretty-print
  before asserting, so the undo comparison no longer races the asynchronous reformat under
  suite load.

### Housekeeping

- Version bumped to 1.35.1.

## v1.34.0 (Changes since v1.33.0)

### Features
- **Kiro harness**: Kiro joins the catalog with its `kiro-cli acp --agent-engine=v3` entry
  point. Modes, model selection through session config options, session list/load/close/delete,
  live titles, permission requests and MCP server attachment all work. Mid-turn text steers
  the running turn through Kiro's `_session/steer` notification when the build advertises it;
  attachments, and unadvertised builds, queue — a second prompt steers the turn but answers
  `end_turn` immediately, so it is never sent. Sign in once with `kiro-cli login`; Kiro CLI
  3.x is required.
- **Dirac harness**: Dirac joins the catalog with its `dirac --acp` entry point. Plan/Act modes,
  model and thinking config options, session list/load/delete, permission requests, standard token
  usage and live titles all work. It is marked **Limited** because its ACP adapter advertises no MCP
  capability and ignores `mcpServers`, so the plugin's own IDE tools are not available. Mid-turn
  text steers through Dirac's `dev.dirac/whisper` notification when the running build advertises it;
  that route is text-only, so a message with attachments queues. Configure a provider once with
  `dirac auth`; Node.js 22.13–24 is required.
- **BeanBot toolbar**: one toolbar of the plugin's own now carries **Open as Markdown Project**, **Diff Stash** and a **BeanBot** button that shows or hides the assistant sidebar. It is a new toolbar name, so NetBeans creates it visible on install; the two buttons no longer sit on the *File* and *Git* toolbars (the *Git* toolbar is hidden by default), so nothing needs dragging or enabling first.
- **Uniform branding**: the sprout mark is now the logo everywhere — the assistant toggle button, the welcome screen, the support button and the BeanBot Options category all share it, replacing the mixed generic icons.
- **Jump to File opens several files at once**: the result list accepts Ctrl/Shift multi-select, so `Ctrl + Alt + J`, type, then Ctrl-click the files you want and press `Enter` (or double-click) to open them all in one go instead of repeating the dialog per file. The picker mode behind **Reference Project File...** keeps its own behaviour — Enter confirms the selection and the dialog stays open for more picks.
- **Every new chat shows which MCP servers it got**: one notice card above the preamble line lists the servers the accepted `session/new` carried — Beanbot's own tools first, then your extra servers — with `ready` and the local port for the embedded server, `starting`, `off`, `failed` with the reason, or `attached` for an extra server. A footer confirms the list was posted and says plainly that the agent does not report whether each server connected; when the agent rejects the configuration, the session is retried without servers and every row reads `not attached`. The bubble describes what that session actually received, so changing the setting later never rewrites it.
- **Extra MCP servers pretty-print as you type**: once the Options editor holds a valid `mcpServers` array, it is reformatted with Jackson, so a pasted minified configuration becomes readable without leaving the panel.
- **Template picker for MCP servers**: **Common Service...** opens a searchable, alphabetically sorted list of built-in services — GitHub, Playwright, Filesystem, Memory, Debugger and others — each with the runtime it needs, the placeholder to replace and a clickable documentation link. The two example buttons stay beside it. Every insertion is appended to the array; an existing name gets a numeric suffix (`github-2`), and an invalid draft is left untouched rather than overwritten.
- **Preamble markers render as notice cards**: "Posting preamble..." and "Session ready" now use the same plugin-authored notice bubble as the MCP server receipt instead of bare info text on the thread background, so a new chat's startup sequence reads as one block of cards. They still stay out of the Markdown export.
- **PHP and Composer projects are no longer Java-shaped**: a new `composer_info` MCP tool answers the package questions the agent used to answer by reading two large JSON files — the declared packages with their `composer.json` constraints and the versions `composer.lock` installed, the required PHP version, the PSR-4 namespace-to-directory map, and the executables in `vendor/bin` — so it proposes `vendor/bin/phpunit` instead of a Maven goal. A blank `path` uses the only open project; when several are open the tool asks for one, naming the candidates. A Composer project's generated directories (`vendor/`, `.phpunit.cache/`, `var/cache/`, `bootstrap/cache/`, `storage/framework/{cache,views,sessions}/`) are also hidden from the file index behind **Jump to File** and `search_project`, as a baseline laid on top of the project's VCS ignore rules rather than a replacement: your `.gitignore`/`.hgignore` still applies, a `.bbignore` disables the baseline entirely, and projects without a `composer.json` are untouched.
- **`find_php_type` finds PHP declarations**: the PHP counterpart of `find_java_type` returns the fully qualified name, kind, file and line for a class, interface, trait, enum or top-level function, so "where is `App\Services\Billing` declared" stops being a grep. It indexes the project's own sources through the existing file cache — `vendor/` is already hidden in Composer projects, and dependency directories are skipped in every project — and needs no NetBeans PHP module: nbiothing depends on `php.editor`, whose symbol index is not API. A plain query matches camel-case initials (`HC` finds `HomeController`) or the start of a name; `exact`, `regexp` and a class/interface/trait/enum/function filter narrow it, and the index re-reads only the files that changed. Methods and properties are not indexed, and neither are Composer packages.
- **PHPUnit results feed the agent loop**: `vendor/bin/phpunit --log-junit build/junit.xml` writes the report, and the new `php_test_report` MCP tool turns it into totals plus each failing test with its assertion message, file, line and the start of the trace, so the AI reads the failure instead of hundreds of console lines. The tool only reads the file — running the suite stays with `run_command`. The command whitelist dialog also gains **Add PHP tools**, which merges `php`, `composer`, `phpunit`, `phpstan`, `psalm`, `pint`, `artisan`, `phpcs` and `php-cs-fixer` into the allowed list without touching or duplicating entries you already typed.
- **`open_pos` is now `open_file`**: the MCP tool that opens a file in the editor was renamed so it matches what you actually ask for — say "open the pom" or "open Foo.java" and the agent opens it in the IDE instead of quoting its contents in chat. The tool description now spells out that flow, including resolving the path with `find_file`/`find_java_type` first, and the `line` argument is optional (it defaults to the first line). `focus=true` fires for any explicit request to open or see a location, not just "take me to line X".
- **Grok Build 2.0 unifies Cursor**: Cursor's CLI is now Grok Build, and BeanBot has one Grok harness instead of separate Cursor and Grok entries. It launches through `grok` or the `cursor-agent` alias, adapts modes from the handshake (2.x reports Agent/Plan/Ask and uses `session/set_mode`; 1.0.x reports none), and keeps queueing, embedded context, session reload and token usage. Stored Cursor preferences and historical sessions resolve to Grok; the generic `agent` binary name is no longer claimed. Cursor users migrate with `cursor-agent update --channel grok`, then `grok login`.
- **MCP Bearer authentication**: the embedded server switches from a URL token to `Authorization: Bearer <token>` by default. The catalog expresses the transport as `none`, `query` or `bearer`; Bearer is used by most harnesses, `query` keeps the URL form for adapters that cannot send headers, and `none` covers omp, Pi and Jcode. The servlet verifies exactly the configured mode, CORS allows the header, and an unset mode fails closed.

### Fixes
- **Kiro rate-limit notices reach the thread**: `_kiro/system/notify` is now handled instead of
  dropped. A message such as "You're using credits faster than your rate limit allows. Retrying
  in 5 minutes." becomes a persistent info bubble, so a long account-level pause no longer looks
  like a frozen Sending/Stop panel. The notice is account-wide, so it is routed to the active
  panel rather than filtered away as a background-session update.
- **No ACP write before the agent is listening**: every spawned harness now waits five
  seconds before the `initialize` handshake, so a runtime that boots its own CLI (Dirac's
  Node process takes a few seconds) cannot miss or misread the first message. The reader
  starts immediately, readiness still gates every session call, and a stop or restart
  during the wait skips the stale handshake instead of targeting the new process.
- **Mode controls stay separate from the agent selector**: when a harness reports several
  config options in the `mode` category (Dirac before 0.6.4 listed Auto-approve and YOLO there
  beside Plan/Act), the panel now binds the combo to the option identified as `mode` and skips
  the other entries when it applies pre-selected values or confirms the initial choices. Before,
  the shared-category controls could be sent with the mode value (or the mode value as a boolean).
  A Dirac whisper sent after its ACP client closed now reports a failed delivery instead of
  clearing the composer for a notification that would be dropped.
- **OpenCode 2.x steers again**: OpenCode 2.2.7 and later advertise `_session/steering` in the
  handshake, but the plugin still forced every 2.x build to queue messages and said so in the
  docs. The handshake now wins: a build that advertises steering keeps the interleaved entry and
  mid-turn input is injected; only a 2.x build without the advertisement queues
  (`OPENCODE_V2`), and `available_commands_update` again releases the preamble wait early for
  advertising builds.
- **OpenCode names and subagent sessions**: a live `session_info_update.title` now renames the
  cached session and the dropdown without waiting for the next `session/list`, and a
  `session/list` row whose parent sits in `_meta["opencode/child-session"]` is linked to its
  parent so subagent updates route; subagent sessions no longer consume dropdown rows or the
  20-row cap.
- **Provider limits are named**: OpenCode reports provider failures as `-32603` with
  `data.errorName` (`provider.rate-limit`, quotas), `status` and `retryAfterMs`; the failure now
  reads as a rate limit with the provider text and, when sent, the wait time. Retry and
  compaction progress (`_meta["opencode/retry"]`, `_meta["opencode/compaction"]`) show in the
  status line instead of leaving the turn looking stuck.
- **Notice cards get their own tint**: the receipt and preamble cards no longer borrow the
  permission-prompt fill or `base2` (which is `controlShadow` — brown in FlatLaf Light
  Cupertino). `noticeBackground` is a fixed light/dark pair like the chat bubbles, with a
  `beanbot.color.noticeBackground` system-property override.
- **Review hardening for the receipt, retry and rename paths**: an accepted `nb` entry now
  surfaces the embedded server's own state instead of flattening a failure to `attached`, the
  rejected layout keeps the start-failure reason, and unnamed entries render a placeholder row;
  the embedded URL detail also strips userinfo and fragments, not just the query. The
  session-start rejection flag is set only by the `session/new` fallback, so a background export
  retry can no longer stamp it for a later session, and the receipt no longer vanishes silently
  when the executor is missing. A retry object without a positive `attempt` is ignored rather
  than clearing a live countdown, `completed` compaction restores the live status, unknown
  OpenCode versions without the steering advertisement queue instead of guessing, numeric
  strings count for `data.status`/`data.retryAfterMs`, and project matching tolerates
  case-insensitive filesystems and null inputs.
- **Oh My Pi 19.x ACP changes**: a pending permission request can be withdrawn by the agent
  through `$/cancel_request`; the inbound request is completed with a cancellation marker,
  answered as `-32800`, and a queued dialog that no longer needs a decision is skipped instead
  of being surfaced later. OMP now reports external MCP executions through the result's
  `details.serverName`/`mcpToolName` (the old `details.xdev.inner` envelope remains as a
  fallback), and builds from 19.4.1 queue a mid-turn prompt rather than cancelling the running
  turn.
- **Forked sessions stay in the dropdown**: a harness without `session/list` (Jcode) cannot
  report a fork on the next refresh, so the fork is written to the local metadata store before
  the list rebuilds instead of disappearing and switching the user away.
- **The running model stays selected**: ACP may name a `currentModelId` that is absent from
  `availableModels`, or omit the list entirely. The dropdown now inserts a row for the running
  model instead of showing another model as active; Hermes 0.23.x is documented with that wire
  behaviour.
- **Reload skips a redundant working-directory move**: a session already in the requested
  directory no longer sends `_goose/unstable/session/working-dir/update`, avoiding the
  extension re-wire, rejected Bearer token and retry delay before `session/load`. An uncached
  session keeps the old move-not-assume behaviour.
- **Break mode drains queued permission requests**: arming break mode now answers requests
  that were queued before it was enabled, using each entry's own options and session, instead
  of leaving a chain of prompts to click through. A request already answered or cancelled while
  queued is never surfaced.
- **Long tokens wrap inside chat bubbles**: a path, URL or launch option with no break
  opportunity no longer sets the paragraph's minimum width (or a table column's widest span) and
  hangs off the sidebar edge. A custom HTML kit lowers content-run and paragraph minimum spans
  to zero, so Swing breaks between characters; preformatted runs keep their stock views.
- **Status text uses the room it has**: collapsing the options panel now allows 120 characters
  instead of 50, and expanding re-cuts from the raw message rather than an already shortened
  one. The stalled-agent text is shortened to "No response from agent yet. Wait or Stop to
  cancel..." so it no longer wraps and pushes the header controls.
- **PHP tools stopped guessing**: `php_test_report` resolves relative paths against the
  session's working directory (refusing when several projects are open), rejects reports above
  20 MB before parsing, reports a truncated-looking file as still being written, and counts a
  testcase with both `<failure>` and `<error>`. The PHP source parser no longer invents functions
  from braced-namespace imports or loses declarations after a broken import; `find_php_type`
  fails when the index is unready instead of answering zero matches, its snapshot map is bounded,
  a rebuild re-reads only changed files, and a `kind=regexp` query is capped at 200 characters.
- **Markdown project ignores match whole path segments**: a `**/` ignore suffix is matched on
  whole path segments instead of substrings, so an entry like `target/` no longer hides a
  directory named `mytarget/`.

### UI
- **Composer keeps focus after a dismissed window**: on X11 a closed dialog or popup could keep
  keystroke delivery while the composer stayed enabled with no caret. The assistant now restores
  focus when the focus owner is null or no longer showing, without stealing it from a window
  that took it in the meantime.
- **Code reads smaller than prose**: monospace `code` and `pre` now sit one point below the chat
  body with a 9 pt floor, instead of at or above it.
- **Task priority tooltip explains the letter**: the dropdown still shows NATO words, and its
  tooltip now says todo.txt stores one letter A-Z while the word is only a readable label.
- **Save tooltip names the folder**: the assistant bubble's Save icon now shows the configured
  message-saving directory on a second tooltip line, home-shortened and middle-abbreviated, so
  you can see where the file will land without opening Options.

### Dependencies
- **Unused `java-diff-utils` removed**: the dependency had no usages and is gone from `pom.xml`.

### Documentation
- **Architecture decisions 0006–0046**: the ADR set now records the remaining decisions since
  the initial five, including MCP Bearer-header authentication and the Cursor-to-Grok-Build
  consolidation.
- **User guide reorganized**: the options reference is split into section pages, a status-line
  page and update-dialog screenshot were added, the theme toggle is drawn with SVG icons, and
  tables stay inside the passage width.
- **Harness pages refreshed**: Claude requires Node.js 22 and documents session list/resume/
  fork/close/delete; Qwen requires Node.js 22 and documents resume plus mid-turn cancellation;
  Hermes requires Python 3.11 with `hermes pm install --extra acp` and records its 0.23.x wire
  notes; Grok and Cursor are documented as one Grok Build harness with a Cursor migration note.
- **Onboarding states the sign-in boundary**: the note now says BeanBot starts a session only
  against a CLI or environment that is already signed in, through existing login state, tokens
  or API keys.

### Tests
- **Opt-in OMP live smoke test**: `OmpLiveAcpSmokeTest` drives the installed `omp acp` binary
  through the real client when run with `-Domp.live=true`, covering handshake, session lifecycle,
  steering, prompt streaming, tool calls, permissions, fork and close; CI skips it.
- **File cache readiness before publishing**: the rebuild test now awaits the initial rebuild
  instead of racing the publish step.
- **Regression coverage for the new paths**: fork registration, missing/current model conversion,
  OMP request cancellation and external MCP details, long-token wrapping, status re-cutting,
  break-mode backlog draining and the unified Grok profile all have focused tests.

### Housekeeping
- **UI literals moved into bundles**: permission labels, session messages, task strings and
  project actions now resolve through their module `Bundle.properties` anchors.
- **Simplification passes**: simple loops use stream pipelines, pure data holders are records, and
  `find_java_type`/`find_php_type` share one open-project restriction in `ProjectPathGuard`.
- **Dead code removed**: the orphaned StyledDocument markdown pipeline
  (`MarkdownStyledRenderer`, `MarkdownTokenizer`, `StyleResolver`) and unused chat/support
  methods are gone; a `JsonFields` helper replaces hand-rolled Jackson null checks, and MCP error
  responses are built with `ObjectMapper` instead of hand-escaped JSON.
- Version bumped to 1.34.0.

## v1.33.0 (Changes since v1.32.1)

### Features
- **Save assistant messages to a folder**: every assistant bubble now carries a Save icon left of copy; one click writes the message text as a timestamped `.md` file to the folder configured under **Core Service ▸ Assistant ▸ Message Saving**. Thought and tool panes offer the same Save icon beside the copy icon in their header. The write runs off the EDT and flashes a check or x. With no folder configured the icon is disabled and its tooltip points at that setting. This is if you want to save a response to an Obsidian Vault or any local directory where you can run `grep` at a later point.
- **Holiday doodles on the support button**: on each holiday's date the sprout mark left of the paperclip bounces once and shows that holiday's icon for an hour, once per holiday per year while the IDE window is active; the tooltip shows the holiday greeting for four seconds when the icon appears, and the click still opens the support page. Thirty-one holidays across every continent except Antarctica ship with their own icon sets. **Core Service ▸ Chat Behavior ▸ Enable Holiday Doodles** turns it off (on by default).
- **Project files as references, external files as attachments**: the paperclip menu gains **Reference Project File...**, which reuses the Go To File picker for multi-select and keeps it open for more picks. A reference sends a `resource_link` block instead of file content, so the agent reads the file itself through `fs/read_text_file` under the same `ProjectPathGuard`; references are exempt from the 10 MB size cap and capped at 20 on their own, while embedded attachments keep the 2-file / 10 MB caps. Duplicates (same URI, including within one batch) are skipped silently, the popup groups **Attachments** and **References** under muted captions, and each attach reports the file count in the picker status. Sending a file from the editor that sits outside every open project now embeds content instead of handing the agent a path it cannot read. The Mini Assistant gets its own paperclip, paste wiring and attachment status label, and cap or read failures fall back to inserting the path text.
- **Adjustable chat scroll speed**: **Core Service ▸ Chat Behavior ▸ Scroll Speed** offers Slow, Normal, Fast and Fastest (8/16/32/48 px per wheel unit) and applies immediately to the chat thread and the Mini Assistant.
- **Live tool and thought panes stay in the activity bubble**: combining a turn adopts the existing collapsible panes instead of re-rendering their bodies, and a clickable count header shows or hides them without removing them; type filters still toggle each pane's visibility. The wheel-redirect handle is released on every removal, closing a listener-map leak on trim, blank sweeps and echo drops.

### Fixes
- **Harness changes restart the process**: choosing a different harness now joins the executable path, arguments and MCP toggle as a restart trigger, so the new harness launches immediately instead of the previous one staying; the notice now reads "Harness settings changed. Restart IDE to apply."
- **Attachment limits and reads**: chooser and paste reads are bounded before a file is attached; project-external files resolve through `FileUtil` so they attach on any filesystem; attachments and references enforce their caps independently (2 embedded files / 10 MB, 20 references); the paste-limit notice reports the real cap; a double-click in the picker confirms the clicked row instead of a stale selection.
- **Copy/pin overlay and action bar on every bubble**: the overlay is sized and layered correctly on long and short bubbles and positioned from the content row, so it no longer floats above short bubbles or overlaps a collapsible header's own copy button. Hover wiring is skipped for bubbles without copy/pin buttons and the delayed show timer is guarded, so user, info and error bubbles no longer throw on the EDT; `finalizeStreaming` handles a bubble without an action bar, and `ToolThoughtCombiner` drops a redundant bubble removal.
- **Scroll-speed listeners**: registered and removed through the `PrefStore` seam, and the Mini Assistant removes its listener on dispose instead of leaking one more per reopen.
- **Project listener on shutdown**: `ACPProjectManager` unregisters its open-projects listener when the plugin stops.
- **Shortcut and spinner alignment**: `ShortcutUtils.formatKeyStroke` maps AWT's legacy modifier bits onto the extended masks; the line-height spinner loads a `double`, so increment no longer fails on a `Float`; the generated `Bundle.properties` copy can no longer shadow a newer resource.
- **An expanded tool, thought or activity card keeps its outline on all four sides**: the 1px theme border is drawn for the collapsed one-line header, where it reads clearly, but against the expanded card's header and body surfaces it washed out until the card looked open along two edges. The expanded outline is now shifted 30% away from the surface — darker on light themes, lighter on dark ones — and returns to the theme border on collapse; code blocks keep their own header-rule colour.
- **Copy and pin appear when the pointer is over the message text**: the hover handler was registered on the bubble card alone, and mouse events go to the deepest component, so hovering the rendered answer (or a code/tool pane) never started the 400 ms reveal — only the card's own 6 px padding, a wheel scroll or a finalize ever showed the icons. The handler is now installed on every pane inside the bubble and re-armed whenever the content is rebuilt or finalized, with the existing rule applied to those panes: an exit hides the icons only when the pointer really left the bubble's bounds. Coming back inside shows them again, and they stay up for 3.5 s before hiding.

### UI
- **Help menu icons**: Open User Guide, Run Harness Selection Again and Star this project on GitHub now carry a book, robot and star icon. All three are outline icons with black and dark-theme white variants.
- **File picker and break-mode dialog polish**: Go To File and picker titles append "(Press ESC to close)"; the picker clears its search field once every displayed file has been picked, so the next query starts fresh while the dialog stays open; the break-mode confirmation states that the setting does not persist across IDE restarts.

### Dependencies
- **Harlowe 3.3.9**: the story format is vendored under `docs/storyformats` and pinned through `TWEEGO_PATH`, so local, CI and release builds use the same engine instead of tweego's bundled Harlowe 3.1.0. `StoryData` records 3.3.9, and the user guide sidebar back/forward mapping follows the new DOM.

### Documentation
- **Architecture decision records**: `docs/adr/` now records the decisions behind the code — 0001 mid-turn steering routing order, 0002 hexagonal layer model, 0003 ACP over direct model APIs, 0004 harness catalog and version capabilities, 0005 Swing layout-loop prevention — plus an index of planned records.
- **Coverage target scoped**: the 96% target now applies to the core modules (`contract/`, `support/`, `manager/`); `ui/` is excluded as hard to unit-test headlessly. Current: core ~82%, excluding `ui/` ~81%, overall ~58%.
- **`AGENTS.md` split into per-area files**: the 863-line index is now 183 lines — overview, build commands, always-apply rules and a routing table — with the detail moved verbatim into `docs/agent/`, one file per area. Rule citations across comments and docs point at the new files, the GrayMatter protocol moved to `docs/agent/memory.md` behind a pointer, and the architectural debt registry was corrected (seven `support → model` files, plus the `ui → project` edge).
- **`CONTRIBUTING.md` trimmed** to the commit message format and the activation hook; the component graph keeps its `docs/DIAGRAM.dot` name.

### Tests
- **`ACPProjectManager` is testable headlessly**: an `OpenProjectsSource` seam wraps the `OpenProjects` singleton and project-path lookup, with `NBOpenProjectsSource` as the production adapter; a fake source drives ten tests for open/close diffing, listener replay, coalesced scheduling and defensive copies. Line coverage 30% → 88.5%, branch 14% → 77.8%.
- **Layer edges are enforced**: `LayerDependencyTest` walks `src/main` once and fails on any upward or sideways edge (`manager → ui`, `ui → manager/mcp`, `model|contract|support → adapters`, `project → ui/manager`). Accepted debt is pinned per file, so a new coupling fails the build and an exception whose file or import disappeared fails too.
- **Regex wrappers reach 100% coverage**.

### Housekeeping
- **Conventional commits are enforced**: `.githooks/commit-msg` rejects subjects that are not `type(scope): description` and caps the subject at 72 characters; activate with `git config core.hooksPath .githooks`.
- Version bumped to 1.33.0.

## v1.32.1 (Changes since v1.32.0)

### Fixes
- **CI-only stats test failure**: `tablesUseAnAbsoluteWidthThatSwingHonors` compared the widened table against the content width with a hard 200 px margin, which CI fonts exceed; it now asserts any growth, which is exactly what the width attribute guarantees.

### Documentation
- **README shows the real CI badge** instead of a static success badge.
- **DEVELOPMENT records the suite size instead of a coverage percentage**: 2006 unit tests plus one integration test, all run headless by `./mvnw verify`.

### Housekeeping
- Version bumped to 1.32.1.

## v1.32.0 (Changes since v1.31.0)

### Features
- **Shorter input history**: the `Up`/`Down` and `Ctrl+R` history keeps the newest **256** submitted inputs (down from 1024), in memory and in the database; a longer history stored by an earlier build is trimmed on the next load.
- **Export the full transcript in the background**: when older messages are trimmed from the view, the export dialog offers the full transcript; it is fetched by replaying `session/load` without disturbing the displayed thread, and prompt sends wait for the (short) capture.
- **`diff_range` MCP tool**: opens a multi-file diff for a commit range or from a revision to the working tree, for Git and Mercurial; a broken VCS command is reported as fatal.
- **Extra MCP servers**: an ACP `mcpServers` JSON array in Options is sent with `session/new` and `session/load` alongside the internal Beanbot server; the internal-server toggle no longer drops it, and the editor validates while you type.
- **Git blame first names**: an option (off by default) shows the commit author's first name in annotations; Toggle Annotations is available in the Keymap but has no default shortcut.
- **Tool-call stats cover more than the internal MCP server**: the usage panel also counts the harness's ACP `fs/read_text_file`/`fs/write_text_file` requests and external MCP executions reported by goose, codex-acp, opencode and omp (listed as `server/tool`); the internal `nb` server is still counted once.

### Fixes
- **Token stats opens one window**: clicking the toolbar button while the panel is open no longer creates another copy; the click is a no-op until the panel is closed.
- **A long tool title no longer paints a clipped second line**: the tool/thought header elided its parameter *after* laying the title row out, so a parameter wider than the row wrapped onto a second row that the one-line header clipped to a few pixels just above the card border. The title row is now a single line (`BorderLayout`, parameter in the center) and the parameter is fitted before the row is laid out.
- **Negative harness figures are ignored**: Claude has reported negative cost and cache values, which pulled **Total Cost** below zero. Every reported figure (cost, tokens, cache traffic, context gauge, tool durations) is clamped to zero when captured, a cost figure that drops below what the session already reported stores no new spend instead of a negative delta, and the aggregates ignore negative rows already in the database — so the panel never shows a negative total.
- **A failed request no longer hides the server's own explanation**: a harness that puts the cause in `error.data` (goose's bare `missing required key OPENCODE_API_KEY`, Hermes' `details`) now shows it in the log, status line and error bubble instead of only `Internal error`. The thinking dropdown sends the config id the current session declared (goose's `thinking_effort`, not an earlier session's `effort`, which the server rejected with `Invalid params`) and sends nothing when the session declares none; a session load clears the previous session's id and levels.
- **A failed session/load is reported in the thread**: the reason (harness `error.data` included) appears as a notice instead of an empty, apparently loaded session.
- **Steer failures show the harness's own explanation** instead of only `Internal error`, matching prompt failures.
- **The context-usage meter's tooltip anchors above the status row** so it can no longer fall off screen.
- **The new-session button no longer wobbles** for attention.
- **Git and Mercurial output fidelity**: git paths are read NUL-separated and never shell-quoted, hg status paths stay verbatim, and `fatal: ` prefixes are no longer stripped from revision content; diff-range failures are surfaced and classified instead of swallowed.
- **Transcript export failures are guarded and localized** instead of surfacing raw errors.
- **MCP example handling**: inserting an example is one undo step, a repeated example no longer wipes unrelated servers, the store-time size limit is shown while editing, and preamble buttons stay at the bottom on resize.
- **Git annotation failure logs without a stray placeholder** and the welcome screen restores when the list is empty.
- **API**: MCP token auth is purely catalog-driven: omp skips token-protected URLs, and a bare `pi`/`pi-agent` binary resolves to the unknown harness (token-protected).

### Performance
- **Go To File searches off the EDT**: the index scan runs on a background worker with a 150 ms debounce, so typing never blocks the UI; a newer query supersedes an older scan and only the newest filtered list reaches the list model.
- **Mini assistant streams like the main thread**: streamed chunks stay a lightweight text area and HTML renders once at finalization instead of per chunk.
- **Popup probe walks one window**: the Show Changes / Show History popup hook searches the clicked window's hierarchy (plus owned windows for heavyweight popups) instead of every open window, and gives up after 8 ticks instead of 25.
- **OS launches leave the EDT**: opening the working directory in the system browser, launching Firefox and opening search URLs run on a background launcher instead of the UI thread.
- **OMP model restores retry for ~10 s**: a `session/load` answered `Could not restore model` is retried while OMP's catalogue finishes loading, then fails with the harness's reason as before; other harnesses keep failing fast.
- **Transcript export internals**: capture deadlines cancel the export load itself, an aborted capture never issues a retry load, the drain deadline is measured from the load response, a finished capture unregisters before draining, the in-flight turn is cleared on every teardown path, and prompt sends wait while a capture runs.
- **Mini assistant tokens counted incrementally**: the token overlay accumulates per chunk instead of re-summing.

### UI
- **Token Stats tables**: the width default doubled, tables fill the viewport, the project combo sizes to its font, and the tool table keeps its count column.
- **Mini assistant progress, lifetime and hover UX**: spinner, elapsed time and stop affordances while running, with hover behavior that no longer traps the pointer.
- **Reloaded plans stay minimized**: a completed plan reloaded from history no longer expands itself.
- **Welcome screen returns when no sessions are listed**, its text is exposed to assistive technology, and ghost artifacts on tool bubbles are gone.
- **Icons**: a shared colored icon set for assistant actions, a readable assistant icon, and emoji fallbacks where the font lacks the glyph.
- **Break mode is mouse-only** and the status spinner no longer shifts the toolbar row.

### Refactoring
- **Stereotype markers and a ports-only contract**: new `@HexagonalPort`, `@Boundary`, `@McpToolInput` and `@McpToolProvider` annotations mark the layer seams, and more classes carry them.
- **Dead UI surfaces removed**: the `AttentionButton` animation surface is gone, and `OpenCode` global configuration setup is removed alongside the pruned OpenCode/Ollama experiment pages.
- **Per-session transcript capture is abstract**: the capture check is a contract method rather than a concrete call.
- **Test seams**: a stream seam on the protocol client and broader non-UI coverage.

### Documentation
- **Settings screenshot updated** for the current Options layout, and screenshots resized across the guide.
- **Stop, session delete, context report, `diff_range` and WSL** are now covered in the guide; the README is restructured with refreshed release docs.
- **Undocumented features recorded**: the stereotype layer and current counts are written down.
- **OpenCode global config removed** from the docs with its setup code, these pages need to be re-written with more details to cover OpenCode V2.

### Housekeeping
- Version bumped to 1.32.0.

## v1.31.0 (Changes since v1.30.0)

### Features
- **UX Review**: Revamped some parts of the UI after reviewing the current layout.
- **OpenHands is a supported harness**: the OpenHands CLI (`openhands acp`) joins the catalog. Its live handshake advertises `session/load`, image and embedded-context prompts and MCP over HTTP/SSE, and `session/new` returns the three confirmation modes (Always Ask, Always Approve, LLM Approve). The model is configured in the CLI, so the model dropdown is disabled; `session/list`, `close`, `delete`, `resume` and `set_model` are not implemented, sessions are tracked locally and reload through `session/load`. Mid-turn messages queue because a second prompt starts a second run loop, replies arrive as whole messages (no token streaming), and a replayed transcript omits the user's own messages (the server replays only the agent/tool events). The adapter's header-shape bug means BeanBot does not inject its internal MCP server; configure MCP in the OpenHands CLI.
- **Qwen Code, Kimi Code and Grok join the harness catalog**: all three launch through ACP with their install and sign-in guidance in the chooser. Qwen and Kimi queue messages until turn end and support mode selection; Kimi's system reminders are filtered from user messages. Grok also supports session load/list/close/resume and MCP over HTTP/SSE, and its token usage is captured from xAI session notifications. Harness-specific critical-rule overlays and user-guide pages cover all three.
- **Messages can be interjected into supported harnesses**: mid-turn prompts use the harness interject extension when available, while ordinary steering and queue paths remain available for other agents. Interject request parsing and routing handle the extension's response shapes.
- **A BeanBot task repository can be created through MCP**: task tools can create and update the repository in the active project, using the shared task-repository port and text-backed storage.
- **Agents can find project files by name**: the `find_file` MCP tool searches the active project's file index, with matching shared with the Jump to File dialog.
- **Pi receives editor context**: the Pi harness now gets the selected file, cursor and selection context when the harness supports it.
- **Options are organised as master/detail pages**: *Options > BeanBot* replaces the Essentials/Advanced tabs with a **Categories** tree and one settings page at a time — **Core Service** (Assistant, Chat Behavior, Appearance), **System** (General, Experimental, Session Limits) and **IDE Extensions** (Features, Context Actions). Two pages are new: **System > Experimental** (project-switch restart, auto-backup, with the restart hint folded into the tooltip) and **IDE Extensions > Context Actions**, which shows the eight editor toggles inline instead of behind a Configure dialog. The tooltip dwell doubles while the panel is open and is restored on close, and the categories column sizes itself so no entry clips.
- **Appearance can override both chat bubbles and the chat font**: the Appearance page gains light/dark background pickers for user and assistant bubbles plus a chat font family. Each picker is NetBeans' own `ColorComboBox`, whose **Default** entry stores no override, and the resolution order is system property → Options setting → `colors.json`. The dark bubble pair was separated (user `#1E2126`, assistant `#333029`) so the two surfaces stay distinguishable.
- **Mid-turn messages steer agents that advertise `_session/steering`**: agents that publish `_meta.steering.supported` in the `initialize` handshake (claude-agent-acp, `omp`'s ACP mode and several pi adapters) now take a message *into* the running turn instead of holding it until turn end, even when their catalog entry says messages queue. The request carries `_meta.steering.idleBehavior=promptRequired`, so an agent that loses the race never starts a detached turn the plugin does not own; only `outcome:"injected"` counts as delivered, while `promptRequired`/`startedNewTurn` restore the text and attachments and drop the echo bubble, and `failed` is surfaced as an error. The route answers with an outcome rather than a stop reason, so it never bumps the send generation or wires turn-end handlers.
- **Hermes can be steered with `/steer <guidance>`**: Hermes has no steering extension, so a mid-turn message is posted as a plain `session/prompt` containing `/steer`. Hermes answers that prompt immediately with `end_turn` while the original turn keeps running, so the route deliberately does not bump the send generation or replace the turn-end handlers; a failed steer restores the composer text and removes its echo bubble, and attachments or any other slash command keep the normal queue path. `MessageSender.trySteer` now routes goose extension → Hermes `/steer` → `_session/steering` → queue → second prompt.
- **Opening a folder as a Markdown project**: Added in the *File* menu and on the main toolbar (next to *Open Project*) writes the `.mdproject` marker and opens the folder, leaving existing content untouched. It always asks for the folder, opens the folder's existing project when it already belongs to one of any type, and reports each outcome in the status bar. `MdProjectMarker` owns the marker name and creation, shared with the New Project factory, so converting twice never rewrites a marker the user edited. The action ships with a light/dark document icon and the tooltip *Use any directory with text content as a Markdown project*. The wizard, project type and guide clarify that text folders can contain notes, snippets, plain text or documentation, show every file, and need no build system.
- **The welcome screen is rebuilt around what a new user needs**: the empty state now shows the BeanBot logo with **Welcome to BeanBot** (or **Welcome back**), a **Recent** list of your latest sessions, a filled **✨ Start New Chat** button, and three example prompts (**Explain this file**, **Find a bug**, **Write a test**) that draft the prompt and start a chat.
- **The mini assistant greys out the answer a new prompt supersedes**: the displayed bubble is painted through a translucent composite from turn start until the sidebar produces the next answer, so the previous response no longer reads as the live one. A turn that ends without a new answer (Stop) restores normal contrast.
- **The Stop button names the harness**: the Go button already read "Go (Jcode)"; Stop now carries the same harness suffix from one shared label, so the two cannot disagree.

### Changes
- **Chat messages and tool activity are easier to scan**: assistant bubbles use the available thread width, user bubbles are wider, tool headers fit their allotted width, and activity surfaces, code blocks and hover actions have consistent spacing. Assistant replies retain Markdown styling; generic edit calls show file paths, and embedded image payloads stay hidden in bubbles.
- **Local file links open from chat**: links to local files navigate into the IDE, including line references, and the context-usage meter takes less toolbar space.
- **Welcome prompts reflect harness capabilities**: starter prompts surface what the active assistant can do, and the chooser's Close and Manual Configuration actions now behave reliably.
- **"On a Break" explains how to undo the toggle**: its tooltip includes a click-to-revert hint.
- **Max Displayed Messages counts user and assistant messages only**: tool, thought and permission rows no longer consume the cap, so a turn with many tool calls does not evict earlier conversation. Rows met while trimming are removed with the oldest messages; the count is approximate by design.
- **The composer is locked until the new-session config gate is confirmed**: **Go** and the input area are disabled while the *Continue* bar is open, so no prompt can reach the server before the preamble (a second `session/prompt` during an active run is rejected by agents such as goose). Clicking **Continue** releases them immediately — synchronously on the EDT, on every outcome, with the release hook registered before the lock so a click can never find the composer locked with nothing to open it. A session that starts loading clears the lock, so an abandoned gate cannot shut the next session's composer.
- **"Use a smaller font size on diffs" reaches more windows and is now off by default**: the hook styles the Git/Mercurial/Subversion diff windows and the *Show history* view's embedded diff as well as DefaultDiff, matching panes by any ancestry whose class name contains "Diff" (the Git view's diff host is not under the diff module package), and it now also styles windows that were already open at startup. Because the hook walks another module's component tree on every open and activation, the switch is **off by default**; the stash and permission diffs keep their own smaller font regardless.
- **The permission surfaces honour the diff font option**: the permission request panel, the permission bubble and the mini assistant's permission context now take the diff font (the editor font one point smaller, never below 9 pt) while *Use a smaller font size on diffs* is on, and the full editor monospace when it is off, so a request's file list, command and context lines read at the same size as the diff window its *Show Diff* button opens.
- **"or just type below" was removed from the welcome screen**: the composer is disabled with no session, so the hint promised something the user could not do.
- **The empty composer says what the keyboard can do**: the placeholder's second line adds *Shift+Enter for a newline · / for the command list* under the history hint, half a line of spacing separates the two rows, and the placeholder height follows the wrapped text.
- **Harness selection is discoverable again after onboarding**: the onboarding subtitle and the welcome screen both name the help icon (*To run harness selection again later, open the Help menu from the help icon in the top-right corner*), so re-picking a harness is no longer a guess.
- **Chat rows sit tighter**: the gap inside one speaker's run is 2 px and a speaker change 8 px, half of the previous spacing, so a long turn reads as fewer blocks.
- **Onboarding says what "limited" means**: the partial-support section is now *Harnesses with limited ACP support*, carries one muted line stating those harnesses implement only part of ACP, and the per-harness tooltip reads *This harness has limited ACP support* — so the limitation is never read as the plugin's.

### Fixes
- **A failed mid-turn steer no longer makes the original turn look finished**: when a harness rejects an interject or steer request, BeanBot restores the draft and reasserts the active turn's Stop state and watchdog while the original response is still running.
- **Kimi system reminders stay out of user messages**: reminder text inserted by the harness is stripped before prompt content is recorded or displayed.
- **Usage and disconnect reports are deduplicated**: repeated usage updates do not create duplicate prompt rows, and retiring a stale connection cannot report the same disconnect twice. Grok's exhausted quota response is shown as a rate-limit message with the provider's detail.
- **Harness and editor paths are handled consistently**: edit-path extraction recognizes the different payload shapes used by supported harnesses, and clipboard retries cover transient clipboard failures.
- **VCS command output is decoded and bounded safely**: captured output uses UTF-8, and truncated command output is rejected instead of being treated as a complete result.
- **Composer and harness selection recover after errors**: RPC failures restore the composer, and auto-detected harness choices persist without disabling future auto-detection.
- **Auto-scroll keeps up with a streaming thought burst**: a thought/tool bubble flushes its whole pending text in one tick and the bubble's cooldown finalizer can render the rest of a burst after the tick has laid out, so the content could grow past the 150 px sticky zone before the scroll decision was measured and the view stopped following for the rest of the turn. The panel now keeps a follow flag that is set when a chunk arrives at the bottom and honoured by the flush tick, the post-finalize render and the turn-end pin; wheel, scrollbar drag, paging and Home clear it, so scrolling away is never fought.
- **Permission panels stop wobbling under the pointer**: the periodic wobble and the "send while a permission is pending" buzz are both paused while the pointer is over the request — sidebar and mini assistant alike — so the buttons stay still while the user reads and clicks them; the wobble resumes with its usual quiet period once the pointer leaves, and dismissing a hovered panel clears the state so the next request still wobbles.
- **A Hermes session whose turn was lost now loads**: Hermes 0.23's gateway marks a turn lost when it restarted across a pending admission (`session_admissions.status=unknown`) and refuses every session mutation until it is discarded, so `session/load` with editor MCP answered `-32603` with `details=unknown_execution` while a plain attach still loaded the transcript. That reply is now treated as definitive — no startup retry — and the load is retried once read-only (no editor MCP, no close-before-load), leaving the harness's own `/discard` notice to recover the turn.
- **The last streamed bubble always becomes formatted HTML**: a turn-end that arrived between message-drain batches could finalize before the tail chunk was processed, so the chunk opened a fresh streaming bubble that stayed a plain `JTextArea` until the next turn. Every streaming bubble now arms its own 200 ms cooldown, so a chunk that arrives after turn-end (or between drain batches) still converts to HTML.
- **An Appearance-only save no longer rewrites the server settings**: `ACPOptionsPanel.store()` previously wrote the binary path, process arguments and MCP toggle on every save, so changing the chat font could persist an auto-detected binary and fire the "restart required" notification. Each restart-scoped setting is now written only when its value differs from what `load()` showed.
- **A missing platform bridge no longer NPEs the config controls**: `agentSupportsSessionSetModel()` dereferenced `getCapabilities()` unguarded, unlike its sibling, and the same pattern appeared in the model/agent enablement, the Gemini config-gate check, the queueing-agent test and three steering checks. Every UI call now goes through a local `caps` variable and treats a null harness as "capability off".
- **Timers no longer outlive their panels, and browser opens leave the EDT**: `MiniAssistantDialog.dispose()` stops its token polling, `AssistantTopComponent.removeNotify()` stops the queue manager's wobble timer, and the support/report-issue/release-notes browser opens (with the clipboard fallback) run on a background `RequestProcessor` and deliver their callback on the EDT. The rounded-panel shadow passes also paint faintest-first again after a cached colour array reversed the alpha order.
- **The Qwen harness icon follows the theme**: it was blue in both themes; it now uses the same black (light) and near-white (dark) pair as the other harness icons.

### Performance
- **Diff-font window scanning is memoised**: a window already wired is not re-walked on activation, a negative scan is remembered by child count, and a collection-valued `PROP_OPENED` event no longer degrades to scanning every open window.

### Refactoring
- **All `ui/` service lookups go through `PlatformBridge`**, which gains `get()`, `serviceSafe(Class)`, `sessionControl()`/`processControl()` and `prefStoreSafe()`; `PrefStore` is listener-aware and `NbPrefStore` is the shared `NbPreferences`-backed implementation, so no UI class calls `NbPreferences.forModule(...)` directly.
- **The harness catalog lives in YAML**: `harness-catalog.yaml` plus `HarnessCatalogLoader` load and validate the definitions while keeping the id/binary/activation indexes, `Harness` is a top-level model class, and `HarnessCatalogParityTest` compares every field, activation and binary lookup against the pre-migration snapshot.
- **`SessionManager` collaborators are extracted**, steer preparation is deduplicated in `MessageSender`, XML escaping goes through `XMLUtil`, and `Collection.toArray(new X[0])` calls became method references (`X[]::new`).
- **VCS subprocesses and path helpers are shared**: `GitIgnoreStrategy`, `HgIgnoreStrategy` and `StashDiffAction.runGit` now call `VcsUtils.runCaptured` instead of carrying three copies of the reader/timeout/destroy loop. `ProjectPaths` gains `relativeTo`/`canonicalPath` and `ProjectPathGuard` gains `absolutePath`/`isInOpenProjectOrVirtual`, replacing the duplicated `relativize`/`canonical`/`absolutePath` copies and the weaker containment checks in `EditorToolProvider`. The unreferenced `SessionManager` and `UpdateCheckerService` singletons were removed.
- **Duplicated routing and helpers are single implementations**: new sessions route through `AssistantTopComponent.startNewSession`, archive toggles through `SessionArchive`, the session-switch race guard through `SessionLifecycleHandler.runForSession`, and the completion stamp through `TaskRecord.nextCompletedAt`. The `mcpServers` parameter, slash-command popups, CSV lists, tool-call content text, CSS templates, above-button tooltips, pin visuals, visible activity segments, segmented activity panes, usage-query scaffold, cache insertion and DB transaction wrapper each have one shared implementation.
- **MCP tool results share one factory**: `ToolResults.error`/`fatal`/`unavailable`/`required` replaces every inline `Map.of("status","error",…)` in `mcp/`, so the fatal-vs-error distinction behind `MessageServlet.isError` is made in one place instead of 84 call sites.

### Tests
- New coverage: `WelcomeScreenPreviewTest`, `ChatThreadPanelWelcomeScreenTest`, `MessageSenderComposerLockTest`, `MdProjectMarkerTest`, `MarkdownProjectTemplateTest`, `HarnessCatalogParityTest` and `IdeDiffFontHookTest` (the hook is a no-op while the setting is off).
- Harness and routing coverage was expanded for Qwen, Kimi, Grok, interject requests, usage capture and deduplication, failed-steer turn recovery, MCP file search and task-repository operations. Export, project, slash-command, file-cache, update-checker, pattern, support and model tests also gained coverage.
- `ACPOptionsPanelAppearanceTest` no longer depends on a specific font being installed: it selects whichever family the JVM reports and skips when the environment has none.
- `ChatThreadPanelSpacingTest` pins the halved message gaps (2 px within a run, 8 px across a speaker change) that the spacing change introduced.

### Documentation
- The user guide gained pages for steering/Hermes recovery and Qwen, Kimi and Grok, and was updated for the rebuilt welcome screen, the config-gate lock, mini-assistant dimming, Markdown projects, task repository, file search, session history after compaction and master/detail Options pages. The README's code reading path was corrected to the `ui/` feature packages (seven links pointed at files that no longer existed) and its package counts refreshed. The README's supported-harness list and the guide's harness picker now name OpenHands, Qwen Code, Kimi Code and Grok, and the onboarding page explains what "limited ACP support" means.

### Housekeeping
- Unused `DbLifecycle`/`H2UsageStatsStore` helpers were removed.
- Unreferenced members were removed: `ToolContextExtractor.truncatePath` (a no-op), the unused single-arg `truncateCommand`, `BinaryResolver.isInPath`, `AcpSessionInfo.getHarnessVersion`, `ModeAgentMapping`'s mode accessors, the dead `ui/` accessors and 13 unused `UIUtils` border constants, six unused `LOG` fields plus write-only bubble/queue/mini-assistant fields, and the unused `List<Message>` export overloads. Tests that pinned only the removed members were dropped or retargeted at the live two-arg API.
- Version bumped to 1.31.0.

## v1.30.0 (Changes since v1.29.1)

### Features
- **Jcode harness**: the catalog now includes [Jcode](https://jcode.sh/docs), a native ACP agent launched as `jcode acp`. It is installed on macOS/Linux with `curl -fsSL https://jcode.sh/install | bash` and on Windows with `irm https://jcode.sh/install.ps1 | iex` (launcher in `%LOCALAPPDATA%\jcode\bin`), is discovered by `BinaryResolver` from `jcode`/`jcode.exe`/`jcode.cmd`, and ships theme-aware icons plus the `jcode login` prerequisite in the chooser — Jcode advertises no ACP authenticate methods. Capabilities match its 0.99.1 ACP source: a prompt sent mid-turn is rejected ("already processing a prompt") so messages queue, model and reasoning effort come from config options, `session/load`/`session/close` and usage updates are implemented, and `session/list`, `session/set_mode`, message ids and ACP `mcpServers` are not — the plugin's internal MCP server is not offered.
- **`run_command` can be restricted to allowlisted binaries**: *Options > BeanBot > System → Command Whitelist* opens a compact dialog with **Denied** and **Allowed** lists (one name or glob per line, `*` and `?` supported; matching is by executable name so `./mvnw` matches `mvnw`). Denied always wins, and a status line states when all commands are allowed or all denied. When either list is set, shell operators (`; | & > <`, `$(…)`), environment assignments and therefore command chaining are rejected, so an allowed binary cannot smuggle in another; both lists empty keeps the previous unrestricted behavior.
- **ACP file access is confined to the project, with a user-selectable policy**: `fs/read_text_file` and `fs/write_text_file` now reject any path outside the session's project directory (canonical paths, separator boundary, symlinks resolved). *Options > BeanBot > System* offers an **ACP file access** dropdown: **Allow (project only)** (read and write inside the project, the default), **Read external, write project** (reads anywhere, writes confined) and **Read-only** (project reads only, no writes). The advertised capabilities follow the policy — reads are always offered, writes only for Allow and Read external — Tool calls rejected by the policy return a message naming the offending path or the policy. The policy governs only the ACP file tools; the harness's own file access and BeanBot's MCP tools are unaffected.
- **Model lists keep models the harness stops reporting for one hour**: `harness_model` rows now carry `last_seen`. Every received model list stamps the models it contains, and a model omitted from a later list is retained until one hour has elapsed since it was last seen — measured from the harness's newest report, so a gap without a report never empties the cache. Pruning happens only when that harness reports again, and models listed before the upgrade are stamped at migration time.
- **Break mode approves permission requests without prompting**: a new latching header button left of the mini-assistant shows a padlock while permission prompts behave normally and a coffee cup while break mode is on. While latched, every `session/request_permission` is answered with the request's **Allow Once** option — no panel, no mini-assistant prompt, no diff, no focus change — and each auto-approval still leaves a result line in the chat. Arming asks for confirmation once (warning text) and gives the coffee icon a single two-beat pulse; releasing never asks. The armed state is carried by a persistent accent pill behind the coffee icon (the pulse only announces the transition), and the tooltips read "Asking for permission on every tool call" and "On a Break: auto-allowing permission requests". The flag is session-scoped and never persisted. Scope never escalates: an id containing `once` wins, otherwise the first allow option that is not always/global/bypass/session; a request offering no allow option is rejected. The confirmation puts keyboard focus back on the component that had it, because on X11 the closed dialog could otherwise keep keystroke delivery until the next mouse click.
- **Option effect markers are compact footnotes**: options in *Options > BeanBot* no longer end with the phrases "· needs restart", "· needs session reload" or "· applies to new sessions". Each scoped control now carries a one-character marker — **¹** restart NetBeans, **²** reload the session, **³** applies to new sessions — and a single muted legend line under the pending-restart bar explains them. The marker remains part of the control's own text, so it is still read by screen readers and mirrors under RTL.
- **Harness selector for custom binaries and containers**: *Options > BeanBot > Assistant Service* gains a **Harness** combo below Process Arguments. `Auto-detect` shows the harness the binary name resolves to; any catalog harness can be pinned explicitly, which is the normal path when the executable is a container launcher (`docker`, `podman`, `nerdctl`, `finch`) or a wrapper script, where the name can never identify the agent inside. The hint states which rule applied ("Detected from the binary name.", "Launched through a container runtime — choose the harness running inside it.", "Set manually."), an explicit choice survives path changes (a conflicting name offers a one-click switch instead of overwriting it), and the chosen id/display name is stored so `session/load`, capabilities and the harness-specific rules overlay work for container runs. The harness choice never rewrites Process Arguments — with a container those belong to the launcher.
- **The IDE's own diff windows can use the plugin's diff font**: the stash and permission diffs already ran one point below the editor font, but DefaultDiff's windows and the Git module's *Show Changes* / *Diff to Head* took the editor's default colouring font and expose no font hook. `IconResourceManager.getDiffMonospaceFont()` is now the single derivation for all three, and `IdeDiffFontHook` observes the whole window tree (the view and its panes are built asynchronously and swapped per selected file), identifies panes by diff-module ancestry so the Git window's file tree keeps its own font, and re-applies after the editor kit writes the default colouring font over it. Because it patches another module's component tree, the **Use a smaller font size on diffs** switch under *Options > BeanBot > IDE Extensions > Features* controls it (on by default).

> **Isolation note:** these file-access, protected-path and command-whitelist checks are IDE-side guardrails. A harness's own tools — and any child process started by `run_command` — are not sandboxed by BeanBot. For true isolation, run the harness in a container (or VM) and mount only the project directory it should see.

### Changes
- **The `apply_patch` MCP tool is gone**: models could not reliably produce its `patch` argument (a strict unified diff with exact context lines), so the tool sat unused while `replace_lines` and `insert_in_file` handled edits. The tool registration and its model-facing description are removed; the remaining file tools and every file-access guard are unchanged.

### Fixes
- **An expanded tool/activity bubble paints immediately instead of staying blank until a scroll**: a collapsible pane that grows inside the thread's BLIT viewport repainted only its pre-layout bounds, so the newly exposed strip was never painted and only a scroll invalidated it. `BaseCollapsiblePane.updateParentLayout` now repaints the enclosing `JViewport` after the queued layout pass, for both expand and collapse, so the content appears on the click.
- **Collapsible panes stop recomputing their preferred height on every layout query**: a layout pass asks each child for its preferred and maximum size, and every miss wrapped the text bodies again. `BaseCollapsiblePane` now caches preferred/maximum size and drops the cache in `invalidate()`, which AWT propagates from any child whose content or width changes.
- **New sessions work when the project lives on a Windows network share**: project directories were handed to the harness as NetBeans virtual paths (`FileObject.getPath()`), which use forward slashes and render a UNC root as `//host/share/…`. OpenCode 2.x canonicalises a path that starts with `//` using POSIX rules, collapsing it to `/host/share/…`, so `session/new` failed with `LocationNotFoundError` for a project opened from a share (and the session's first MCP registration answered `404`). `support/ProjectPaths.nativePath()` now converts every project directory to its native OS form (`FileUtil.toFile(...).getAbsolutePath()`, falling back to the virtual path for non-local filesystems), and every producer — session creation, the open-project directory lists, the repair/close comparisons and the project picker — uses it, so the `cwd` sent to the harness and the directories sessions are matched against always agree. The two session RPC funnels re-apply the UNC repair themselves, so a producer that misses the conversion still sends the native form.
- **Credential files are off-limits to the agent**: `.env*` (except `.env.example`/`sample`/`template`/`dist`), `.netrc`, `.npmrc`, `.pypirc`, `.git-credentials`, `.htpasswd`, SSH/GPG/cloud credential directories (`~/.ssh`, `.aws`, `.gnupg`, `.kube`, `.azure`, `.docker`), private key names (`id_rsa`, …) and `*.pem|key|p12|pfx|jks|keystore|ppk|secret(s)` are refused for reads and writes. `read_file`, the write tools, `search_project` (skipped from results) and the ACP `fs/read_text_file`/`fs/write_text_file` handlers all enforce the check, so secrets do not reach the model prompt or get planted for later tools.
- **Agent writes are refused inside `.git`, `.hg` and `.mvn`**: those directories hold hooks and build configuration that run on the user's next git/hg/build action, so writing there is code execution by proxy. Every MCP write tool (`write_to_file`, `replace_lines`, `insert_in_file`, `delete_lines`) and the ACP `fs/write_text_file` handler now reject such paths with a message naming the protected directory; reads remain allowed.
- **The project-switch explanation sits with its checkbox**: the italic hint under *Enable ACP server restart on project switch* used a fixed 32 px indent and inherited the row height of the neighbouring controls, so it floated below and slightly right of the checkbox text. Its indent is now derived from the LAF's check glyph width and icon-text gap (which also covers LAFs that paint the glyph without setting `AbstractButton.getIcon()`), and the checkbox/hint rows are anchored bottom/top respectively, closing the gap from 9 px to 1 px. The ACP file-access combo no longer inflates that grid row with its own bottom inset (the space moved above the Command Whitelist button), so the three System checkboxes are an even 28 px apart.
- **Harness lists read alphabetically**: the *Options* Harness dropdown lists `Auto-detect` first and then every harness by display name, and the onboarding chooser sorts each group (installed/detected, then to install) the same way. `HarnessCatalog.ALL` stays in declaration order; alphabetical order is derived for display only.
- **The plan slideout can be closed**: a **×** button at the right end of the plan header hides it immediately; previously a finished plan stayed on screen until the harness generated another one. The dismissal is remembered per session and per plan steps, so a `session/load` replay or a status-only progress update keeps it hidden, while a plan with different steps reopens it; a session switch still clears the panel. The state is scoped to the IDE session, like the archived-session visibility flag.
- **Code blocks no longer share an edge with their bubble**: a block's background reached the full width of its container, so it ran into the bubble instead of reading as a block inside it. `CollapsibleCodePane` now carries a 1 px left/right inset, which `RoundedPanel` applies to both its painted shape and its child clip — no wrapper component, and the header strip narrows with it so the CODE bar stays aligned with the code area.

### Performance
- **A streaming tick no longer re-lays out the whole thread**: the thread re-validates on every tick, and BoxLayout then asks every bubble for its preferred and maximum size — with no cache, each pass re-ran that bubble's GridBagLayout and its segments' BoxLayout for every bubble in the history. `MessageBubble` now caches its preferred size and drops the cache in `invalidate()` (the pattern `BaseCollapsiblePane` already uses), so only the bubble whose content grew is invalidated and a tick costs O(bubbles) dimension reads instead of O(bubbles) real layouts. The `RoundedPanel` shadow path no longer allocates either: the drop-shadow colours are precomputed and the three shadow passes reuse one `RoundRectangle2D`.
- **Accented bubbles stop rebuilding their geometry on every repaint**: the left accent path built a `RoundRectangle2D`, two `Area`s and an intersection per paint on exactly the bubbles that carry an accent (queued messages, permission prompts), and the border draw allocated a `BasicStroke`. The accent fill is now built once per geometry into a cached `Area` keyed on the identity of the full shape `invalidateShape()` replaces, and the stroke is reused per width, so a steady-state repaint allocates nothing on either path.
- **History renders without parsing markdown on the EDT**: the chunked history render draws one bubble per EDT tick and parsed that bubble's markdown inline, so flexmark ran on the EDT once per message. Each chunk now starts the next message's parse on a dedicated worker before drawing its own, so the parse overlaps the current bubble's HTML setup and only insertion stays on the EDT. `BubbleContentRenderer.warm()` splits code fences then table-detects, so it parses exactly the substrings `updateContent` will request; a failed warm-up is logged and the render proceeds with the ordinary on-EDT parse.

### Refactoring
- **`ui/` is grouped by feature**: the flat package is split into `assistant` (panel, mini panel, onboarding), `chat` (thread, bubbles, collapsible panes), `composer` (input, history, attachments), `session` (state, config dropdowns, session actions), `permission`, `options`, `rendering` (markdown/HTML/theme/icons), `components` (reusable widgets), `editor` (IDE actions and hooks), `export` and `stats`, leaving only `UIBundle` and the `@OnStart` installer at the root. Every `NbBundle.getMessage` now resolves against the single `ui/UIBundle` anchor, so moving a class no longer breaks its lookups; class-relative resources moved with their classes (theme colours, chat CSS, export CSS), the layer's `delegate`/`instanceCreate` class strings and the `Class.forName` payload name were updated, and the Javadoc references broken by the split were fixed.

### Tests
- **`LayerReferencesTest` resolves the generated layer too**: the annotation processor enforces that a moved `@ActionRegistration` / `@TopComponent` / `@OptionsPanelController` class has a `Bundle.properties` beside it, but not that the `#KEY` it names exists in that file — a forgotten key compiled, built and shipped, and the IDE showed the raw key. The test now reads `/META-INF/generated-layer.xml` and resolves every `bundlevalue` against `src/main/resources`, for both the hand-written and the generated layer, and skips itself when the file is not on the classpath (an IDE run without a build).

### Documentation
- **`AGENTS.md` records the `ui/**` layout and its move pitfalls**: which group a new class belongs to, the one-bundle anchor and why a moved annotated class needs its keys beside it, and the resource, `layer.xml` and `Class.forName` references a move must follow.

### Housekeeping
- **Jackson and Jetty security advisories patched**: `jackson-bom` 2.22.1 → 2.22.4 closes CVE-2026-89425, CVE-2026-89407, CVE-2026-91777, CVE-2026-91776 and CVE-2026-68497 (HIGH) plus CVE-2026-83557 and CVE-2026-19032 (moderate) — those jars ship inside the NBM, so the advisories were user-reachable — and Jetty moves to 12.1.14. The opt-in `check-cvss` profile reads the NVD key from `NVD_API_KEY` (overridable with `-Dnvd.api.key`) and writes a JSON report beside the HTML one.

## v1.29.1 (Changes since v1.28.0)

### Features
- **Kilo Code harness**: the catalog now includes [Kilo Code](https://kilo.ai/docs/code-with-ai/platforms/cli), the OpenCode-derived ACP agent, with its own entry rather than an OpenCode variant (its `7.x` version scheme is unrelated). It launches `kilo` (alias `kilocode`) with `acp`, is discovered through the catalog-derived `BinaryResolver` probe set (including the installer's `~/.kilo/bin`), and ships theme-aware icons, per-OS install commands (npm, Homebrew tap, install script) and the `kilo auth login` prerequisite in the chooser. Capabilities match the live `initialize` handshake: messages are queued until turn end (`requiresMessageQueue`), one HTTP MCP server is sent per session, editor context and message ids are on, modes use `session/set_mode`, and model/thinking go through the `model`/`effort` config options (the dedicated model request is only `unstable_`), with session list and agent list enabled. A `critical_rules/kilo.md` overlay carries the harness-specific tool rules.
- **Cline harness**: the catalog now includes [Cline](https://docs.cline.bot/usage/acp), a native ACP agent launched as `cline --acp`. It is installed on all three OSes with `npm i -g cline`, is discovered by `BinaryResolver` from `cline` / `cline.exe` / `cline.cmd`, and ships theme-aware icons plus the `cline auth` prerequisite (`CLINE_API_KEY` also works) in the chooser — BeanBot has no in-chat sign-in. Capabilities match the live 3.0.74 `initialize`: messages are queued until turn end (`requiresMessageQueue`), model and mode come from config options plus `session/set_mode` (the dedicated model request is only `unstable_`), editor context is injected, and sessions reload via `session/load`. Cline advertises no session-capability block and no MCP capabilities, so BeanBot hands it no per-session MCP server (`supportsMcpServer=false`, `sendsMcpServerConfig=false`), keeps no harness-side session list, and gets no message ids or usage updates. Its ACP `prompt()` reads text blocks only, so images and binary attachments are dropped. A `critical_rules/cline.md` overlay carries the harness-specific tool rules.
- **Sign-in guidance per harness in the chooser**: the single post-activation note only warned that authentication and an IDE restart might be needed, so users had to work out what to run. The catalog now carries per-harness activation guidance (`HarnessCatalog.activation()`): the CLI sign-in command where one exists (`opencode auth login`, `agent login`, `copilot login`, `cline auth`, `kilo auth login`, `goose configure`, `devin auth login`, …) and the first-run flow otherwise (Codex, Gemini, Pi, Claude, OpenClaw). Installed rows show it with a click-to-copy command chip, the Active Harness card repeats it, and install panels add the PATH reminder. The restart advice is corrected too: choosing a harness saves it and asks for the IDE restart that starts the assistant with it, and a fresh install needs that same restart so NetBeans can see the new `PATH`.
- **Larger chat font sizes**: the Chat Font Size combo offers 18, 20, 22 and 24 alongside the existing 10–16 values. The preference stores a plain size, so no other change was needed.

### Fixes
- **Possible client-side mitigation for a harness that is still starting**: the first `session/list` and `session/load` of a fresh process could fail with a generic `-32603` while the agent was still booting ([opencode#57204](https://github.com/anomalyco/opencode/issues/57204), still open upstream). Both now retry only in the startup window opened by the `initialize` handshake — 2 s, 4 s, 8 s — and only for `-32603` or a dropped connection.
- **Exporting a session now confirms itself**: the Markdown and HTML exports wrote the file silently (only a log line), so it was unclear whether the save happened. Once the file is written and closed, the status row shows `Exported: <file name>` for two seconds and then returns to Ready; the confirmation is skipped when the write fails or the Save dialog is cancelled.
- **Token stats sections are visually separated and drawn in the icon teal**: the overview and cost/tokens blocks ran straight into the per-model tables, and those into the per-agent tables and the Internal MCP Calls list. A bold full-width rule now separates the summary from the breakdowns and each breakdown section from the next; a section with no rows contributes no rule. The rules and the Internal MCP Calls histogram use the icon theme's teal (`#2A7D7D` in light, `#9FD2D2` in dark) instead of the accent blue, which read as a second selection colour. The section is titled *Internal MCP Calls* because it counts calls into BeanBot's own MCP server, not the harness's tooling.
- **The context-window meter no longer keeps the archived session's fill**: archiving the last visible session (or every session, via *Archive All*) closes it and shows the WelcomeScreen, which cleared the plan slideout but left the meter painted with the closed session's `used/size`. The gauge is now cleared on both close paths — no replacement session available, and the current session hidden while *show archived* is off — and whenever the WelcomeScreen is shown with nothing loaded, including the all-projects-closed path that closes the session directly in `SessionManager`.
- **The chat font size now applies to user bubbles too**: user messages render in a plain `JTextArea` that kept the theme font, so the setting only changed the assistant's HTML bubbles. The user bubble now resolves the same size `HtmlContentPreparer` uses — the preference when set, otherwise its inherited default (`theme − 2`), so "Inherited" no longer leaves user text one step larger than the assistant's.
- **Assistant bubbles render at the configured size instead of ~33% larger**: `FitEditorPane` sets `HONOR_DISPLAY_PROPERTIES`, so Swing scaled the CSS `font-size` in `px` by the screen DPI (4/3 at 96 dpi) while plain-text bubbles size in points; a "16" therefore painted as ~21. The chat CSS is now generated in `pt`, so both bubble kinds render at the same physical size. Inline code and `pre` blocks derive their size from the same preference (floored at 9 pt) because monospace glyphs read smaller than proportional ones at the same point size.
- **Choosing a harness in onboarding no longer launches it before sign-in**: the chooser persisted the choice and then restarted the ACP server immediately, so a harness whose CLI had not been signed in to launched anyway and surfaced as a rejected session instead of as a harness that needs `… auth login` first. The choice is still persisted, but binaries are re-detected so the rebuilt chooser marks the harness Active, the status line explains the next step, and the onboarding note, the harness page and the status/message strings ask for the IDE restart that applies it — the choice already takes effect on the next start. The Jump to File tooltip also drops a shortcut hint that is no longer shown.
- **The harness binary is picked by trust when names collide**: `BinaryResolver.findOnPath(name)` returned the first `PATH` hit, so Debian's `kilo` text editor shadowed Kilo Code and a generic `agent` could shadow Cursor. Detection now returns every candidate, like `which -a`, and ranks them: a harness-owned install directory first, then a file owned by the IDE user (uid compared on macOS/Linux), then other owners, with ties broken in favour of a distinctive name (`kilocode`, `cursor-agent`) over a generic one. Unknown owners (Windows, non-POSIX filesystems) count as same-user. The WSL batch probe applies the stricter rules because ownership cannot be inspected from the host.
- **A harness installed into a system directory is no longer invisible**: `BinaryResolver` used to drop every candidate under `/bin`, `/sbin`, `/usr/bin` and `/usr/sbin` to stop a distro command from shadowing a harness. That also hid real installs that land there, which is what a root `npm i -g` does (it writes `/usr/bin/<name>` as a symlink into `node_modules`). System-directory candidates are now kept when `isTrustedSystemCandidate()` can vouch for them — the file is owned by the IDE user, or it is a symlink into a node package directory — and still ranked below every other candidate, so a vouched install can never shadow a better one and Debian's `kilo` editor stays excluded. The WSL probe keeps the stricter rule because ownership cannot be inspected from the host.
- **Plan rows are easier to read**: the list gets a 6 px leading inset so icons and text no longer touch the panel edge, and the active row is bold in the theme foreground instead of accent blue — the accent read as a selection state, and the plain foreground keeps the same contrast in light and dark themes.
- **Text attachments are recognised by content, not just by extension**: the MIME table knew only a short list, so a `.log`, `.sh`, `.js`, `.ts`, `.css`, `.properties`, `.sql`, `.rs`, `.go`, `.kt` or an extension-less `Makefile` was typed `application/octet-stream` and sent as a `resource_link` the agent may not be able to read. The table covers the common source and config extensions, and an unknown type is sniffed: no NUL byte in the first 8 KB and a clean UTF-8 decode means the file is inlined as text, while binary content keeps the resource-link shape.
- **Oversized text attachments are capped**: the inline shapes put the whole file body into the prompt, and the only limit was the 10 MB per-file cap — one log attachment could become a multi-million-token turn that also stayed in session history. Inline text is now cut at 256 KB with a marker the model can see (`attachment truncated at … the file continues`), in both the embedded `resource.text` and the plain `text` block; binary shapes are unchanged.
- **Agents that advertise `loadSession` without implementing it no longer raise a raw error**: `AcpProtocolClient` now preserves the JSON-RPC error code, `session/load` returning `-32601` marks reload unsupported for that server process, the failed load is no longer reported as a successful one, and later reloads are refused with an upgrade message instead of clearing the chat. The refusal is announced once per server process (`SessionControl.canLoadSessions()`), and the session list no longer auto-selects a session it cannot open — previously every refusal triggered a re-sync, which selected the next session and refused again, ending on a selected session with input disabled. Triggered by older Cline 2.x builds (ACP 3.58.0) that advertise `loadSession` but implement neither `session/load` nor `session/cancel`; Cline CLI 3.0.74+ implements both.
- **Non-image attachments no longer break `session/prompt`**: attached documents (Markdown, JSON, Java, YAML, …) were serialized as a `{"type":"file"}` content block, which is not part of the ACP `ContentBlock` union, so the agent rejected the whole prompt while images worked. Attachments now use the negotiated shapes: an image block for images, an embedded `resource` (text or blob) when the agent advertises `promptCapabilities.embeddedContext` in the handshake, an inlined `text` block for textual files otherwise, and a `resource_link` as the last resort for binary files. `AttachedFile` holds the raw bytes plus the source URI, so base64 is only encoded when a block needs it and the local echo keeps working from the attachment list. A null MIME type — the record is public and directly constructible — is treated as neither an image nor textual, so it routes to the resource-link shape instead of throwing while the prompt is built.
- **Replayed file names no longer keep a URI query or fragment**: `Message.fileName` took the last path segment of a `file:` URI without stripping its query/fragment, so a revision-qualified URI showed (and was re-sent) as `notes.md?rev=7` instead of the file it points at.
- **Prompt capabilities are captured per connection**: `ServerProcessLifecycle` records `promptCapabilities.embeddedContext` from the `initialize` response, resets it when a new server process starts, and exposes it through `ProcessControl.supportsEmbeddedContext()`.
- **Devin's permission request no longer hides its buttons or share one keystroke**: Devin answers a request with six options — "Allow", "Yes, allow `git reset` commands (this session)", "…in `bridge`", "…in all projects", "Yes, switch to bypass mode" and "Reject" — and sends kind `allow_always` for all five allow options. Two defects followed. The button bar was a `FlowLayout` inside `BorderLayout.SOUTH`, which reports the width of a *single* row, so it was given one row of height and then wrapped to six; every row past the first, Reject included, was clipped away. `ui/ButtonRowLayout` now breaks a row only when the next button does not fit, reports the height it actually draws, and re-measures against the container that sizes it, so four short answers stay on one line and narrowing the sidebar adds rows instead of hiding them — Devin's six prose labels read as two rows. A band measured before its host had a width (a dialog packed before it is shown) now asks for exactly one more layout pass instead of clipping the rows it could not reserve. Separately, the mnemonics are now derived from the `optionId` (the only reliable scope signal) instead of the label prose: Alt+O allow, Alt+S this session, Alt+A this project, Alt+P all projects, Alt+B bypass mode, Alt+R reject. A lone "Allow" still keeps Alt+A, and the always-allow tooltip is matched on "always" in the label rather than the exact string "Always Allow". The `Ctrl+Alt+A` shortcut (labelled "Allow Once") had the same ordering flaw from the other side: `buildButtons` overwrote its action with every allow option, so it fired the *last* one — for Devin, "Yes, switch to bypass mode". It now answers the first allow option.

### Documentation
- **User guide attachments page** explains how text, binary and image attachments reach the agent.
- **Kilo Code harness page** covers the per-OS install commands, `kilo auth login`, the model/thinking config options, queueing and limitations; it is linked from Home, Pick Your Harness, Choose Your Coding Harness, Queuing Messages and the Topic Index.
- **Choose Your Coding Harness page** now spells out per-harness sign-in: the CLI command or first-run flow, the click-to-copy chip in the chooser and the corrected restart advice (choosing a harness saves it until the next IDE start; a fresh install needs that same restart so NetBeans reads the new `PATH`).
- **Cline harness page** covers the npm install, the `cline auth` prerequisite, the model and plan/act controls, queueing and the limitations (no plugin MCP tools, no harness session list, no token stats, `--thinking` via Process Arguments, images and binary attachments dropped); it is linked from Home, Pick Your Harness, Choose Your Coding Harness, Queuing Messages and the Topic Index.

### Tests
- **`FileCacheManagerTest` no longer races the initial cache rebuild**: on slower runners the constructor-scheduled rebuild could land between the test's `publish(...)` calls, snapshot its entries as known before the scan and republish an empty scan, dropping them — the CI failure `expected: <[Live.java]> but was: <[]>`. The test now waits for the cache to report ready before publishing.
- **`SessionManagerTest`** pins the startup-only retry for `session/list` and `session/load`.
- **`PermissionOptionMnemonicTest`** pins row-level assignment on Devin's real six-option payload (and that the letters come from the `optionId`, since every allow option reports kind `allow_always`), plus the goose once/always/reject row, a lone "Allow" beside "Deny", two identical labels, distinctness and underlinability of every letter.
- **`ButtonRowLayoutTest`** pins the band contract: four short answers share one row when they fit and wrap only when the fourth cannot, Devin's six labels lay out as two rows at a width three fit, a narrow band adds rows instead of clipping, narrowing a laid-out band re-reserves its height, buttons stay right-aligned, and hidden components do not consume a slot.
- **`HarnessCatalogTest`** pins the Kilo entry: binary names and Windows forms, launch argument, every capability flag, the three install commands, the `~/.kilo/bin` probe directory and the icon name.
- **`HarnessCatalogTest`** pins the Cline entry: the `cline` binary with `.exe`/`.cmd` lookups, the `--acp` launch argument, every capability flag, the npm install on all three OSes, the docs URL and the icon name.
- **`BinaryResolverTest`** pins the detection rework: every `PATH` candidate is returned in trust order, harness-owned directories win, a user-owned file outranks another owner's, distinctive names break ties, system-directory candidates are excluded unless ownership or a `node_modules` link vouches for them, and find-best picks the owned install over an earlier `PATH` hit.
- **`HarnessCatalogTest`** also pins the activation guidance: every harness declares a sign-in command or first-run hint.
- **`OnboardingBubbleTest`** pins that the chooser renders the harness sign-in command and hint.
- **`AttachmentManagerTest`** pins the negotiated block shapes (image, embedded text resource, inlined text without `embeddedContext`, binary blob, resource-link fallback) plus content sniffing, the null-MIME route and the 256 KB truncation marker.
- **`MessageTest`** pins the replayed file name: an embedded resource yields the file name, and a revision-qualified `file:` URI drops its query and fragment.
- **`SessionManagerTest`** and **`AcpProtocolClientTest`** pin the `-32601` load capability: the error code marks reload unsupported, a known-unsupported load is refused without a second request, `canLoadSessions()` follows the flag, and the refusal is announced once per server generation.
- **`SessionLifecycleHandlerTest`** pins that archiving the last session clears the context meter on both close paths (hidden current session and no fallback session).
- **`PlanPanelTest`** follows the restyled active row: it asserts the theme foreground (it still expected the accent color) next to the status-icon, muting and ellipsis contracts.

### Housekeeping
- **Random-order test profile**: `./mvnw test -P random-test-order` runs the Surefire classes in a random order to surface order-dependent tests; the log prints `-Dsurefire.runOrder.random.seed=<n>` so a failing order can be reproduced.
- Version bumped to 1.29.1.

## v1.28.0 (Changes since v1.27.0)

### Features
- **Experimental ACP working-directory binding, off by default**: the ACP server can be started in the session's project directory and restarted when a session from another project is opened, so harnesses that resolve paths relative to their working directory (containers, project-relative tools) see the right workspace. A rebind restarts the process, which terminates every session the running server serves, so the behaviour is opt-in through *Options > BeanBot > Actions → Enable ACP server restart on project switch (Experimental)* (`projectSwitchRestart.enabled`). The value is captured at startup and changing it requires an IDE restart; the options panel shows the stored value while the engine reads the effective one. With the option off, `SessionManager` sends `session/new` and `session/load` exactly as v1.27.0 did — no bind, no restart — and the server starts unbound, so switching projects never kills a running session. The checkbox tooltip spells out the consequences on separate lines and the guide documents the setting.

### Fixes
- **In-place plugin upgrades no longer leave the usage-stats database locked**: `@OnStop` only flushed the store, so the old classloader kept `beanbot/usage-stats.mv.db` open and the upgraded module's H2 failed with "Database may be already in use". `UsageStatsStore.close()` now closes the connection (three attempts) before stopping the executor; the store opens at most once per process and a failure marks it unavailable instead of retrying on every write, while `retryAfterFailure()` gives the token-usage panel two further attempts and leaves the in-memory datasets alone. An interrupted close retry logs a warning instead of dropping the connection silently, and the preference migration aborts when the database is unavailable so a lock never surfaces as "some data could not be migrated".
- **Rebinding the ACP server is restart-safe**: every restart installs a fresh readiness future and binds the `initialize` handshake to the client/generation that started it, so a superseded handshake can no longer complete the new generation's future, reset `serverStarted` or stop the process that replaced it; waiters of the replaced generation fail fast with "ACP server restarting". Binding comparison resolves symlinks and `..`, a deleted project directory is cleared instead of being retried by every `ProcessBuilder.start()`, and a binding recorded while the feature was enabled is not reused after an IDE restart with the option off.
- **Switching sessions no longer cancels the load it is about to issue**: `closeBeforeLoad()` sent `session/cancel` + `session/close` for every `session/load`, including a switch to a session the server process had never opened. omp treats that cancel as cancellation of the following load ("ACP session load was cancelled"), so every switch away from the active session failed. `SessionManager` now records the session loaded by the current server generation and only runs cancel/close for that session (the reload case Copilot needs); a plain switch goes straight to `session/load`, and a restart/rebind bumps the generation so the new process inherits nothing.
- **The ready handler no longer reloads during an explicit session operation**: a restart caused by `session/new`/`session/load` fires the ready callback, which used to queue a reload of `currentSessionId` — still the previous session. If that task landed after the explicit operation reached `STREAMING`, it loaded the old session over the new one and rebound the server back, terminating the session it had just created. `SessionManager` now counts explicit operations in flight and skips the auto-reload while one is running; the regression test proves two loads before the guard and one after.
- **Async session paths use the captured `ProcessManager`**: `SessionManager` resolves the singleton once at construction instead of inside `ForkJoinPool` lambdas, and reads harness capabilities from that instance rather than a second `Lookup`. Production behaviour is unchanged; the session tests no longer depend on a thread-local static mock and assertions about binding now precede `session/new`/`session/load`.
- **Exported conversation title carries the export time**: `HtmlConversationExporter` writes the timestamp into the exported page's `<title>` instead of leaving it fixed.

### Refactoring
- **MCP tool descriptions and token-usage CSS moved into resources**: each tool's description lives in `mcp/descriptions/<tool>.md` and the dialog stylesheet in `ui/token-usage-style.css.template`, loaded from the classpath, shrinking the provider classes and keeping long text out of Java sources.
- **Exported conversation stylesheet is a template**: the ~260-line CSS moved out of `HtmlConversationExporter` into `ui/export-style.css.template`, loaded through the bundle.
- **MiniAssistant key dispatcher extracted** into `MiniAssistantKeyDispatcher`, leaving the dialog to own only its layout and state.

### Documentation
- **User guide options reference** documents the experimental project-switch setting, its default, the restart requirement and the consequence of a rebind.
- **README and AGENTS.md** describe the opt-in working-directory behaviour and record the 1.28.0 stable version; the stale *Options > Assistant* reference in the README is corrected to *Options > BeanBot*.

### Tests
- **`SessionManagerTest`**: restart-only setting semantics, the v1.27.0 off-path for create/load (no `ensureStartedIn`), binding order against `session/new`/`session/load`, the ready-handler race (a blocked EDT plus an in-flight load yields exactly one `onSessionStarted`), and close-before-load gating (a switch sends no cancel/close, a same-session reload does, and a new server generation never closes the session it did not load).
- **`ServerProcessLifecycleTest`**: `shouldRebind` gate, spawn-directory ignoring a stale binding, canonical directory equality, clearing a vanished directory, the ready-future swap on restart, and a static `BinaryResolver` mock so the suite never spawns the agent configured in `target/test-userdir`.
- **`PluginSettingsTest`**: the option is captured at startup — storing a new value does not change running behaviour until the simulated restart.
- **`ACPOptionsPanelLineHeightTest`**: layout regression for the new Actions row (a stretched section must keep the standard 5px gap, not the 45px produced by a weighted row).
- **`H2UsageStatsStoreTest`**: an unopenable database is attempted once and then left alone, an explicit retry is the only additional attempt, and a successful retry resumes capture.

### Housekeeping
- Version bumped to 1.28.0.

## v1.27.0 (Changes since v1.26.1)

### Features
- **Consistent toolbar palette**: the toolbar icons keep their existing shapes but now share one colour scheme — slate `#475569` for line work and teal `#2f8a8a` for accents (`#cccccc`/`#5fb8b8` in dark), replacing the mix of green, indigo, purple, cyan, blue and orange. Covered: New Session, Reload, Show all Messages (and its truncate state), Export, Restart Server, the archived-sessions eye (both states), expand/collapse, rename and archive. `new_dark.svg` and `archive_dark.svg` are new; the plus and the archive tile previously had no dark variant.
- **Plans dock in a slideout instead of a chat bubble**: plan updates render in `ui/PlanPanel`, docked at the SOUTH of the thread window. The slideout opens automatically when a plan is first created or when the agent adds steps; a same-size refresh preserves whatever the user last chose, so collapsing it does not reopen it on every progress update. The header shows the first unfinished entry plus done/total when collapsed and toggles on a click anywhere in it (title, chevron, counter or progress bar); completed rows render muted, the first unfinished row is bold in the accent color, and the header carries a thin progress bar. Status glyphs and the chevron are themed SVGs (`plan-*.svg` plus `_dark` variants) with a Unicode fallback for the chevron, because the old code points rendered as tofu boxes depending on the active font. The expanded list shows at most 8 rows before scrolling. The panel squeezes the `ChatThreadPanel` viewport and never the input textbox, and it clears on session start, on `onSessionLoading(true)`, and when the current session is archived. `contract/UIHandler.updatePlan(List<PlanEntry>)` carries the full priority-sorted list; `updatePlan` is deliberately not gated by `shouldCapture`, so a harness replay can repopulate it while LOADING.
- **Bundled user guide**: the stitched Twine HTML (self-contained, base64 images) is gzipped and packaged into the module jar at `github/anandb/netbeans/docs/UserGuide.html.gz`. `support/UserGuideOpener` extracts it to `java.io.tmpdir/beanbot` on a background thread and opens it in the system browser, falling back to the remote `AppLinks` URL on the EDT when the resource or the copy is unavailable. Only the gzipped artifact is produced, so the IDE's HTML validator never sees a plain HTML file in `target/`. `stitch.py` stamps the Home passage's "Last updated for BeanBot v…" line from the pom version at stitch time.
- **MCP tool-call statistics**: `support/ToolCallStats` counts calls per turn per tool, drilled by `McpTools.callTool`; `drain()` atomically swaps the counter so the double turn-end funnel (SSE plus RPC completion) records exactly once. `SessionManager.onTurnEnded` drains it into the H2 store as one `tool_call_usage` row per tool per turn, attributed at capture time (schema version bumped to 5, additive), behind the new `UsageStatsStore.recordToolCalls`/`queryToolTotals` port. `TokenUsageDialog` renders an MCP Tool Calls table: the count plus a proportional bar sized by that tool's share of the window's calls.
- **Pins and model lists move to the H2 store**: `pinnedMessages.<sessionId>` and `modelList.<harnessId>` were the last unbounded data in `beanbot.properties` — one key per session, and a single model-list value already reached 5.3 KB of the 8 KB preference ceiling. `manager/H2UsageStatsStore` now implements `PinnedMessageControl` and `ModelListControl` over new `pinned_message` and `harness_model` tables (schema 6, additive), with memory-only reads primed at startup and row-level writes on the existing single-thread executor. The legacy keys migrate once under their own `pinned_migrated`/`models_migrated` markers, because installations that ran the earlier preference migration already have `prefs_migrated` set. `manager/PinnedMessageStore` and `manager/ModelListStore` are deleted.
- **Long preambles fail cleanly**: the session preamble is stored as a single preference value, so anything past 8,192 characters used to throw out of the Options dialog's save. `PluginSettings.setPreamble` now rejects an over-long text with a clear message and `ACPOptionsPanel` keeps the previously saved preamble, showing a non-modal notification with both counts.
- **Always-visible context usage meter**: a compact painted meter now sits left of the model dropdown and stays visible with the options panel collapsed, replacing the status label tooltip. Fill is green below 70%, amber below 90% and red beyond (new `success` theme color); an unknown size shows an empty track and an "unavailable" tooltip. Session restore shows stored usage and clears it when none is stored, so switching sessions never shows stale numbers. The tooltip moved onto the meter and groups token counts in thousands.
- **Mode combo label mirrors the harness**: when the combo is backed by ACP `configOptions`, its label and tooltip use the option's own declared name and description instead of the hardcoded "Agent" wording, falling back to Agent when the name is blank or the harness reports modes via the `session/new` field. Verified against wire logs (`goose`, `omp` and `copilot` all declare "Mode").
- **Refresh button in the git Show History window**: an icon-only refresh button is injected next to the Show All Files checkbox at runtime (`@OnStart` plus a TopComponent registry listener, the same pattern as the context-menu hooks). Clicking it re-runs the current history search through the panel's `executeSearch()` (by reflection, with a Search-button fallback), so new commits appear without reopening the window. The button is named rather than indexed so the idempotency guard and tests locate it structurally, and it carries a dedicated green refresh icon with a dark-theme variant.
- **Locate in System in the git Show Changes window**: `ui/ShowChangesLocateHook` injects a *Locate in System* item into the Show Changes context menu for both the table and the tree view — the git UI builds that menu at runtime with no extension point. A right-click inside the window starts a short probe that finds the shown popup and appends the item; the selection is recovered from the `ExplorerManager` ancestors (tree) or reflectively from `VCSStatusTableModel` (table), deduplicated to at most ten directories, and opened with `Desktop.open` off the EDT. Both this hook and the Show History refresh button are gated at startup on the existing *Enable View File History* option, so a toggle needs an IDE restart. The options reference and the bundled guide document the item.
- **Unambiguous permission mnemonics**: every allow-kind button shared the `A` mnemonic, so Alt+A was ambiguous whenever a harness sent both Allow Once and Always Allow — and the reject side had the same problem, since goose offers Reject Once alongside Reject Always. `PermissionOption.mnemonic()` now owns the mapping: `Alt+A` Always Allow (or a lone Allow), `Alt+O` Allow Once, `Alt+R` Reject / Deny, `Alt+W` Always Reject, with `Alt+D` unchanged on Show Diff. The mini assistant's permission buttons, which had no mnemonics at all, use the same mapping.
- **Mercurial versioning windows**: the Show History refresh button and the Show Changes *Locate in System* item now work for Mercurial as well as git. The history window is matched by class name because Mercurial's is a legacy `TopComponent` with no `@TopComponent.Description`, and its search panel is a fork with the same `executeSearch()`/toolbar shape. On the Show Changes side, Mercurial's `VersioningPanel` exposes an `ExplorerManager` it never populates, so selection falls through to the status table model and then to the window's activated nodes (`SyncFileNode.getFile()`).
- **Copy Message in Show History**: right-click a commit row in the git or Mercurial history window and choose *Copy Message* to put the message on the clipboard; a multi-row selection is joined by a blank line. The IDE builds that popup itself, so a runtime probe injects the item into the shown popup; the message is recovered from `Item.getUserData()` → `LogEntry.getMessage()`, and file/event rows (no message) get no item. `getMessage()` is invoked through the public `LogEntry` ancestor, because invoking the public method off the package-private `GitLogEntry`/`HgLogEntry` class throws `IllegalAccessException` and silently produced no item. Gated on *Enable View File History*, like the other versioning enhancements.
- **Copy All in the Action Items toolbar**: `ui/ActionItemsCopyButton` injects an icon-only copy button after the group toggle in NetBeans' Action Items toolbar. It copies every task in the active scope and filters — including tasks hidden inside collapsed groups — as a plain-text list with optional file and location details, and it keeps working as tasks change. Gated by the new *Enable Copy All in Action Items* preference (default on); toggling it applies without a restart.
- **Session ready marker when the preamble is skipped**: a new session whose startup prompt is empty or disabled used to leave a completely blank thread with no sign the session was live. `SessionListener.onPreambleSkipped(String sessionId)` now fires on both skip paths of a new session (never on reload) and the handler posts a *Session ready* info bubble. Both preamble markers (`onPreambleStarted`, `onPreambleSkipped`) carry the session id and re-check it on the EDT, the same race guard as `displayMessage`, so a marker can never land in a session the user switched to first.

### UI
- **Teal copy icon for Action Items**: the Copy All button uses `copy-action-items.svg`, recoloured to the shared palette (`#2f8a8a` line work, `#9fd2d2` back page) and normalized to a 20×20 intrinsic size so the loader does not rasterize an 800 px bitmap before downscaling.

### Fixes
- **Renamed to BeanBot in the Options dialog and the Window menu**: the `Tools ▸ Options` category was still labelled *Assistant*, as were the `Window ▸ Assistant` menu item and the panel's own window title; all three now read *BeanBot* (`OptionsCategory_Name_Assistant`, `CTL_ToggleAssistantAction`, `CTL_AssistantAction`, `CTL_AssistantTopComponent`). The keyword-search category follows the new name and `beanbot` is a search keyword. The category icon (`logo.svg`) is recoloured onto the same palette — a teal speech bubble with a white code glyph and monochrome status dots — with `logo_dark.svg` matching the dark accent. User-guide references (`Options > BeanBot`) are updated and the guide re-stitched.
- **Diff preview for goose `edit` requests**: goose asks for permission with `rawInput.before`/`after`/`path`, a shape `ToolCallDiffParser` did not recognise, so the panel rendered no file rows and no Show Diff button. The `before`/`after` pair is now parsed (from `rawInput` or `args`) and `rawInput.path` is used when `filePath` is absent; the panel then expands the replaced region against the file on disk into a full-file diff. Path extraction also accepts Copilot's `rawInput.fileName`, the only path field in its `edit` requests outside `locations[]`.
- **Input placeholder repaints cleanly**: text anti-aliasing is enabled on the placeholder paint path, and the area repaints fully on document changes and focus transitions, so stale placeholder pixels no longer linger over typed text or blink away under the caret. The light-theme placeholder color is darkened (`#969696` → `#707070`). The placeholder is now a single line carrying the Alt+↑/Alt+↓ history-navigation hint.
- **MCP tool-call bars render as percentage divs**: the U+2588 block run is replaced by the proportional bar the dialog used before the stats moved from CLI output to ACP capture — a three-column row of tool name, a themed 10px div sized by the tool's share of calls, and count plus percent. Swing's HTML kit has no block-glyph coverage in the monospace stack, so the character bars printed as tofu boxes. Percentages round to whole percent with a 1% floor.
- **Plan slideout cleared when the session is archived**: `closeSession()` only fires `onSessionLoading(false)`, which deliberately does not clear the panel, so archiving the last visible session left the slideout showing over the WelcomeScreen. Both `closeSession()` sites in `onSessionListUpdated` now clear it.
- **Plan titles ellipsize without losing their text**: the slideout's label wrote the clipped string back through `setText()` during paint, so a single narrow paint permanently truncated the entry and widening the panel could never restore it. The full text now stays the model text (also the tooltip), the clipped string is a paint-time decision, and the label reports a zero preferred width so the row layout owns the width — a long entry can neither widen the slideout nor force a horizontal scrollbar, and widening restores the title with no plan update.
- **Plan header toggle works across its children**: mouse events go to the deepest component, so the listener on the header panel alone ignored clicks on the title, status icon, chevron and progress bar. The toggle is now attached recursively to every header child — exactly once. The earlier wiring also registered it twice on the header itself, which made a click on the header's blank area toggle twice and appear to do nothing.

### Refactoring
- **Shared popup probe for versioning hooks**: the duplicated AWT-listener/timer/popup-discovery machinery of `ShowChangesLocateHook` and `ShowHistoryCopyMessageHook` moved into `ui/PopupProbe`, parameterized by a click-scope predicate, a popup predicate and an injector. The hooks keep only their window matching, selection recovery and menu item; behavior is unchanged and `verify`'s CPD check passes again.

### Documentation
- **README**: the pointer to the remote user guide is dropped — the guide is bundled and opens locally.
- **Queuing Messages**: Oh My Pi moves to the interleaved (send-immediately) agent list, since OMP supports steering (`requiresMessageQueue=false`).
- **`AGENTS.md`**: records the plan-slideout invariant so a plan bubble is not reintroduced and the panel is not moved into the input area. The current stable version is bumped to 1.27.0.
- **User guide — Plan Slideout page**: new passage covering the collapsed and expanded header, status styling, the 8-row cap, the auto-open policy, the header toggle and clearing on session start; linked from Chat Features and the Topic Index.
- **User guide — versioning and Action Items**: the options reference gains the *Enable Copy All in Action Items* row, and the IDE Enhancements page names the git/Mercurial Refresh, Copy Message and Locate in System additions plus the Action Items copy button.

### Tests
- **`PlanPanelTest` / `SessionLifecycleHandlerTest`**: cover the slideout rendering, the header summary, the session-race-guarded forwarding path, the preamble markers (shown for the current session, dropped after a switch) and paint-time ellipsis — a narrow paint must leave the model text intact, rows must span the viewport, and the custom paint path must render ink.
- **`ToolCallStatsTest`**: clears inherited state, since `mcp`-package tests exercise the shared static counter in the same JVM.
- **`ContextUsageMeterTest`, `ShowHistoryRefreshTest`, `TokenUsageDialogTest`, `ConfigPanelControllerModeLabelTest`, `StatusControllerTest`, `H2UsageStatsStoreTest`, `StrategyRegistryCaptureTest`**: added or updated for the new meter, the injected refresh button, the tool-call table, the config-option label, the status row and the schema-5 tool-call rows.
- **`ShowHistoryCopyMessageHookTest`, `ShowChangesLocateHookTest`, `ActionItemsCopyButtonTest`**: cover commit-message recovery through the public log-entry base (including the cross-package class shape that exposed the `IllegalAccessException`), selection-to-file recovery, popup injection and the Action Items button's placement, accessibility text and icon.

### Housekeeping
- New themed SVG assets for plan status and the refresh action (light/dark pairs).
- **Release build verifies the bundled guide before publishing**: the `release` profile binds an antrun `verify-user-guide` check to the `verify` phase, so a missing or not-stitched `target/generated-guide/UserGuide.html.gz` fails the build before `deploy` publishes anything — the workflow's old post-deploy assertion could not unpublish a bad release. Only the gzipped artifact is produced, so the IDE's HTML validator never flags a plain HTML file in `target/`; CI also pins the tweego archive with a SHA-256 checksum.
- Version bumped to 1.27.0.

## v1.26.1 (Changes since v1.26.0)

### Fixes
- **Chat panel NPE when no session is active**: rendering a message list before a session id exists no longer throws on the EDT — `setMessages` captures the current session id for the chunked-render callback and `retainActivePins` returns early for a null session instead of handing it to a `ConcurrentHashMap` as a key.

### Tests
- **TxtTaskRepository**: the parked I/O latch is released in a `finally` block, so a failed assertion can no longer leave the repository thread running into TempDir cleanup and mask itself as a JUnit "failed to close extension context" error.

### Housekeeping
- Version bumped to 1.26.1.

## v1.26.0 (Changes since v1.25.0)

### Features
- **Per-harness critical rules overlays**: `critical_rules.md` now holds only universal policy, while harness-specific tool and permission mechanics live in `critical_rules/<harnessId>.md` and are appended from the selected harness id. An unknown or missing harness falls back to the base rules, and a guard test pins every catalog id to an overlay resource.
- **Archive Others**: the session picker gains an action that hides every session except the one being viewed, leaving the mini assistant and the active session alone. Both archive actions now share one store write — `SessionControl.setHiddenBulk`, `SessionStore.saveSessionMetadataBulk`, one lock acquisition and one JDBC batch transaction — instead of one synchronized call and write per session on the EDT.
- **Wire log timestamps**: every wire log entry is prefixed with `<yyyy-MM-dd HH:mm:ss.SSS>` in local time, so the ordering and latency of ACP traffic can be read straight from the log.
- **Update check without a hand-maintained manifest**: the checker now reads the artifact's Maven Central `maven-metadata.xml` instead of a separately published `beanbot.json`, and derives the `.nbm` download link from the published version. Metadata parsing uses StAX with DTDs and external entities disabled, so a malformed document cannot expand entities. "View Release Notes" opens `CHANGELOG.md` on the main branch rather than a release page, so notes are reachable before a version is tagged. Forks can override the metadata URL with `-Dbeanbot.update.url`, the download base with `-Dbeanbot.nbm.base`, and the notes link with `-Dbeanbot.changelog.url`.

### Fixes
- **Chat panel NPE when no session is active**: rendering a message list before a session id exists no longer throws on the EDT. The stale-pin cleanup now returns early for a null session instead of handing it to a `ConcurrentHashMap` as a key (`ChatThreadPanel.retainActivePins`).
- **`run_command` streams**: stdout and stderr are reported separately, with a merged `output` field kept for backward compatibility. Both readers are joined after `destroyForcibly`, so neither can fill and deadlock the wait, and each stream is capped at 1 MB — the prefix of an oversized line is kept, truncation is flagged, and draining continues so the pipe never blocks.
- **Flat `availableModels`**: model lists deserialize from both the flat array form and the `{availableModels, currentModelId}` form. The flat shape previously aborted `Session` deserialization and made `session/new` fail; flat entries now get their provider prefixed onto the id to match the values the harness accepts.
- **Unexpected model shapes**: `availableModels` is read only when it is an array; anything else is logged and treated as absent instead of failing the whole session.
- **Harness overlay path validation**: the overlay resource path is derived from `HarnessCatalog.byId(...).id()`, so a stored value such as `../preamble` can no longer resolve to another bundled resource and append its text to the agent's rules. Overlays are cached per catalog id.
- **Thinking levels after a model switch**: levels are refreshed for models that declare them, and the combo is cleared when a model declares none, so a stale effort level is no longer re-sent and rejected with `-32602 'effort not found'`.
- **Session titles**: a title chosen by the LLM appears without a restart — the session list is re-read when the `/title` turn completes.
- **Redundant session list refreshes**: the duplicate startup refreshes are gone.
- **`UIUtils` initialization order**: the static block now sits below the fields it uses, fixing an `ExceptionInInitializerError` that broke the stash-diff toolbar button.
- **Sliding-task gaps**: the file cache builds into a staging map and publishes it, so GoTo File is no longer empty during a rescan; deleted or newly ignored entries are dropped and entries added mid-scan survive.

### Tests
- **MCP coverage**: filesystem tools, servlet authentication, server config, stash-diff and editor tool providers.
- **Async assertions**: wall-clock `Thread.sleep` waits replaced with Awaitility in the affected suites.

### Documentation
- **Architecture**: diagram regenerated from current sources and `DESIGN.md` updated to v1.26.
- **Hexagonal audit**: the accepted dependency exceptions are documented in `AGENTS.md`.
- **User guide**: updated for recent features; the session filter tooltip now reads "Show all sessions".

### Housekeeping
- Version bumped to 1.26.0.
- Every `RequestProcessor` is named, and burst-prone handlers are coalesced onto the new `support/SlidingTask` (file-cache rebuilds, task-query reloads, pinned-message and model-list preference flushes, update-check loop).

## v1.25.0 (Changes since v1.24.0)

### Features
- **`.bbignore` for Jump to File**: the file index now looks for a project-root `.bbignore` first. It uses `.gitignore` syntax but expresses display policy; when present it replaces `.gitignore`/`.hgignore` for that project instead of layering on top of them.
- **`fs/read_text_file` line windows**: the ACP `line` (1-based) and `limit` params now select a line range from both the open editor document and disk, instead of always returning the whole file.

### Fixes
- **Malformed `.bbignore` patterns no longer abort indexing**: an invalid character class (e.g. `[]`, `[z-a]`) is skipped as a non-matching rule instead of throwing, so one bad line cannot stop the file index from rebuilding.
- **A fully excluding `.bbignore` is authoritative**: an empty listing no longer falls back to the unfiltered filesystem walk, which resurrected every file the policy had excluded.
- **`.bbignore` containment is separator-aware**: a sibling directory whose path merely shares the project-root prefix (`project` vs `project-other`) is no longer treated as inside the project.

### Tests
- **Catalog contracts**: the three new launch contracts and capability flags are pinned; the confirm-bar prompt is pinned against `supportsModelSelection`; catalog icons are load-tested; `session/new` is checked to omit `mcpServers` when the capability is off.
- **Read windows**: `AcpRequestRouterTest` covers line/limit boundaries and an end-to-end disk read.
- **Bbignore rules**: `BbIgnoreStrategyTest` covers globs, negation, anchoring, directory-only rules, `**`, shared-prefix siblings, invalid patterns, and the exclude-everything case.

### Documentation
- **Jump to File pages**: the `.bbignore` precedence over VCS ignore files is documented in the guide.

### Housekeeping
- Version bumped to 1.25.0.

## v1.24.0 (Changes since v1.23.0)

### Features
- **Codex harness**: the catalog gains a Codex entry backed by `@agentclientprotocol/codex-acp` (binary `codex-acp`, no launch args, its own toolbar icon light/dark). Codex queues mid-turn messages (steering is adapter-extension-only), accepts the plugin's per-session HTTP MCP server, drives mode/model/reasoning-effort through ACP config options with `session/set_mode` for modes, and supports session list/close; the adapter bundles the Codex CLI, so no separate codex install is needed.

### Documentation
- **Codex harness page**: install (`npm install -g @agentclientprotocol/codex-acp@2.2.2`), bundled Codex CLI note, auth (ChatGPT/`OPENAI_API_KEY`) and capabilities; linked from Pick Your Harness, Choose Your Coding Harness, Topic Index and Queuing Messages; the README harness list and supported-harness counts now include Codex (12 total).

### Fixes
- **MCP notifications ack 202 ACCEPTED**: `MessageServlet` sets `SC_ACCEPTED` on the async response for JSON-RPC notifications instead of leaving the default status, so MCP clients no longer misinterpret notification delivery.

### Improvements
- **Git repository detection hardened**: `GitIgnoreStrategy.findGitRoot` and `VcsUtils` require `.git/refs` (not just `.git`), so empty `.git` dirs — e.g. bare `/tmp` test workspaces — no longer false-positive as repos. Test temp dirs are nested under `workspace/src/main` instead of the filesystem root.

### Tests
- **HarnessCatalogTest**: Codex capabilities pinned against the codex-acp source, including that Codex requires message queueing.
- **GitIgnoreStrategyTest / VcsUtilsHgTest**: updated for the `.git/refs` rule and isolated temp dirs; surefire now uses an explicit byte-buddy javaagent and `target/test-tmp` as `java.io.tmpdir`.

### Housekeeping
- Version bumped to 1.24.0.

## v1.23.0 (Changes since v1.22.5)

### Features
- **GitHub Copilot harness**: the catalog gains a Copilot entry launched with `--acp`, detected as `copilot`/`copilot.exe`, with its own toolbar icon (light/dark). Copilot streams mid-turn (no message queueing), accepts a per-session HTTP/SSE MCP server, and exposes model and mode (`Agent`/`Plan`/`Autopilot`) as ACP config options.
- **Manual update check**: a **Check for Updates** item in the toolbar's `?` (help) menu runs an update check on demand — independently of the background schedule and the *Check for Updates* preference — reports the outcome on the status line, and still surfaces the download dialog.
- **Configurable update and user-guide URLs**: both outbound links resolve through `support/AppLinks` from the system properties `beanbot.update.url` and `beanbot.user.guide.url`, so a fork or self-hosted deployment can serve its own update manifest and user guide.

### Fixes
- **Config-option updates no longer dropped**: omp/OpenCode send the ACP-standard singular `sessionUpdate` names (`config_option_update`, `session_info_update`), but `MessageType` used the plural/older spellings — and with unknown enum values decoded as null, every config-option SSE update was discarded as "NULL type". The enum now uses the wire names, adds `current_mode_update`, and keeps the old spellings as `@JsonAlias` so both decode to one constant.
- **Sessions are cancelled and closed before reload**: an agent that advertises `sessionCapabilities.close` (Copilot) now has its session cancelled and closed ahead of `session/load`, so a resume never replays against a session still holding in-flight work. The capability is captured per connection from the handshake (and reset on process start); the close is best-effort, so a failed close never skips the load that follows.
- **Copilot file paths in the diff dialog**: `ToolCallDiffParser` now reads ACP `locations[]`, so tool calls that only report a file path there resolve correctly; multiple disagreeing paths fall through instead of guessing.
- **Model cache keeps same-size swaps**: the per-harness model list cache compared list sizes, so a same-size (or smaller) incoming list that introduced an unseen model id was discarded. Containment is now checked by id set, not list size.
- **Default update URL** points at the GitHub Pages feed (`https://anandb.github.io/beanbot.json`).

### UI
- The toolbar help button is relabelled **Help Options** and its tooltip clarified.

### Tests
- **HarnessCatalogTest**: Copilot capabilities pinned against the live handshake, including that Copilot does **not** require message queueing.
- **StatusControllerTest**: the constant-width thinking animation is asserted via width + prefix invariants instead of exact space-padded string literals, and the font-metric-dependent `JLabel` pixel-width comparison is replaced with a portable character-width invariant.
- **ConfigPanelControllerTest**: added coverage for the id-set containment decision — a cached superset is kept, while a same-size swap introducing an unseen id updates.

### Documentation
- **Copilot harness page**: install (npm/WinGet/Homebrew), `--acp` launch, `copilot login` auth, and capabilities/limitations; linked from Pick Your Harness, Choose Your Coding Harness, Topic Index and Queuing Messages; the README harness list and supported-harness counts now include Copilot (11 total).
- **Help menu and update pages**: documented the fourth help-menu entry (manual **Check for Updates**) and the on-demand check, realigned the harness-chooser label, and bumped the home banner to v1.23.0.

### Housekeeping
- Version bumped to 1.23.0.

## v1.22.5 (Changes since v1.22.4)

### Fixes
- **Maven Central deployment no longer rejected**: the release workflow now publishes with the pinned Maven 3.9.x wrapper (`./mvnw`). System Maven 3.10 wrote `maven-metadata-local.xml` and `_remote.repositories` into `central-publishing-maven-plugin`'s staging repo, which the plugin bundled and Central Portal rejected with "Bundle has content that does NOT have a .pom file". Maven 3.9 writes `maven-metadata-central-staging.xml` instead, which the plugin deletes before bundling.

### Housekeeping
- Version bumped to 1.22.5.

## v1.22.4 (Changes since v1.22.3)

### Features
- **Messages queue for OpenCode v2**: OpenCode v2 dropped mid-turn steering, so a second `session/prompt` is no longer folded into the running turn. The `session/load` handshake reads the reported `agentInfo.version` and selects an OpenCode variant that queues messages until turn end; OpenCode v1 keeps mid-turn steering.
- **Gemini harness defaults to 3.8 Flash**: the catalog launch arguments and the Options hint now use `--model gemini-3.8-flash`; the user guide pages were updated to match.

### Fixes
- **Permission requests fail closed**: an unresolvable `session/request_permission` decision (dismissed panel, error path, empty completion) now maps to a rejection instead of a one-time allow, and the legacy `allow` boolean is derived from the same normalised id as the standard `outcome` field so the two can never disagree.
- **Idle watchdog restarts when a permission is answered**: the connection idle clock is touched when the dialog is answered, not just when it opens, so the user's deliberation time is never charged retroactively against the still-in-flight request.
- **MCP tool name limit removed**: the arbitrary 14-character cap (already exceeded by `get_current_file_context`) is gone; tool names are still kept short because the list is re-sent on every model turn.

### Documentation
- **User guide sidebar Back/Forward**: the guide's Undo/Redo sidebar icons are relabelled and wired to the browser's Back/Forward — one history entry per passage, with `popstate` replayed into the story.

### Housekeeping
- Version bumped to 1.22.4.

## v1.22.3 (Changes since v1.22.2)

### Fixes
- **Model dropdown no longer loses models**: `config_options_update` (SSE) can arrive carrying fewer models than `session/load` reported, and `updateConfigControls` cleared the combo and repopulated it from the smaller list — so a model disappeared from the dropdown until a manual session reload re-fetched it. The incoming list is now merged with what the dropdown already holds, the merged list is re-sorted alphabetically, the current selection survives an update that omits it, and the per-harness model cache refuses to shrink for the same reason.
- **Status label capped at 50 characters**: an unbounded message (error text, a long file name) resized the bottom row, because the label sits left of the model dropdown and absorbs spare width. Every write now goes through a cap helper that ends over-long text with an ellipsis.
- **Thinking animation is constant-width**: frames are right-padded with spaces to the width their dot cycle reaches, so `Sending` is always 10 characters and the model dropdown no longer shifts on every 500ms tick. Frames compose from the stored base text rather than from the rendered label — recovering the base by stripping trailing dots also stripped the truncation ellipsis, shortening a long message one character per tick.

### Tests
- **StatusControllerTest**: pins the 50-character cap, the constant frame width (by string length and by measured `JLabel` width), the immediate width normalisation when `startThinking` runs, and that an over-long status is not eroded tick by tick.
- **ConfigPanelControllerTest**: pins the model merge — models the incoming options omitted come back, alphabetical order is preserved, the incoming selection wins when present, and no duplicates are introduced.

### Housekeeping
- Version bumped to 1.22.3.

## v1.22.2 (Changes since v1.22.1)

### Tests
- **Show-archived dropdown test fixed**: `setUpMocks` now sets the cached show-hidden toggle synchronously via `PluginSettings.setShowHiddenSessions()` before installing the thread-local static mock, so the real `isShowHiddenSessions()` path called on the EDT always reads the intended value — no longer depending on an async `PreferenceChangeListener` that intermittently hadn't fired yet.

### Housekeeping
- Version bumped to 1.22.2.

## v1.22.1 (Changes since v1.22.0)

### Fixes
- **Task repository race on register**: `loadSync` captured its mutation-generation guard baseline on the I/O thread, so a background load posted by `registerRepository` that ran *after* a task was added saw the already-incremented generation and clobbered the in-memory cache with the (empty) disk contents. The baseline is now snapshotted when the load is requested, and passed into `loadSync`, so tasks added synchronously after registration survive the queued load (`TxtTaskRepository`).

### Tests
- **Load ordering pinned**: a deterministic regression test parks the single-threaded I/O processor before `registerRepository`, mutates synchronously, then drains and asserts the task is still present — the previous test only caught the race when the load happened to run late.

### Housekeeping
- Version bumped to 1.22.1.

## v1.22.0 (Changes since v1.21.1)

### Features
- **Native usage and cost capture**: The token-stats figures now come from the ACP traffic the plugin already receives, recorded into an embedded H2 database under the NetBeans user directory, instead of spawning `opencode stats`. Two payloads feed it — the `usage_update` notification (context gauge plus reported cost) and the `session/prompt` result's `usage` object (per-turn tokens) — plus a third path counting user/assistant/tool/thought updates for the overview message total. Writes are queued onto a single daemon thread so capture never blocks the caller, and the currency button is now unconditional since every harness is assumed to report usage (`8ae23aa3`).
- **Breakdown by model and agent**: The panel gains BY MODEL and BY AGENT tables after the totals — per group: Sessions, Messages, Tool Calls, Input, Output, Cache Read and Total Cost. Tool-call counts come from the registry's own deduplicated tool-call stream; groups with unknown attribution render as "(not attributed)" and the tables are omitted when the window has none (`3ccbf886`, `95de5a12`).
- **Per-group tables and fitted dialog**: Each group renders as one narrow two-column table rather than a column in a single wide one, so the dialog width no longer grows with the number of groups; it now sizes itself to the measured content width, clamped to the screen, so the by-model and by-agent columns are no longer clipped (`d9fdb800`).
- **Four-decimal costs**: `$0.0739` instead of `$0.07`. Per-group charges are small enough that cent rounding hid them, which fed the earlier "cost reads as zero" confusion; totals, averages and group rows all use the same formatter (`95de5a12`).
- **Model list persisted per harness**: The last known model list is cached per harness (`modelList.<harnessId>` in the module preferences file) and seeds the dropdown before a session has reported models, so it survives a restart and rides along with the existing preference migration across NetBeans versions (`72fa62a7`).

### Fixes
- **Model attribution from config options**: omp/pi-acp report the model only as a `model` config option and send neither a models object nor `session/set_model`, so every captured row had a null model. A per-session map is now populated from the loaded config options and from a successful switch, and is checked before the session snapshot (`1954cda9`).
- **One model, one group**: Harnesses report the same model as `provider:model` or `provider/model`, which split it into two groups — the live database held both forms. Model ids are canonicalised at the single point every captured row passes through, and a schema upgrade rewrites rows already stored (`5197e387`).
- **Cost stored as a per-session delta**: Harnesses repeat the session's cumulative cost across notifications, so summing raw values double-counted spend and showed a stale total. Each row stores the delta against that session's already-recorded spend, which telescopes to the true cumulative figure and survives restarts (`395645d0`).
- **Cent-stable cost sums**: `cost_amount` was a DOUBLE whose summed floating-point error drifted into the last cent digits. The column is now `NUMERIC(20,6)`, with a versioned upgrade that preserves existing rows (`2507db68`).
- **Connection leak on schema failure**: `open()` obtained the JDBC connection outside try-with-resources, so a failed schema step abandoned it while every retry opened another — and a leaked file-backed connection keeps the `.mv.db` lock, so the store could stop reopening at all (`e8ba9a06`).
- **Combine tool+thought toggle**: The setting was snapshotted into a static field that lost its change listener, so toggling it did nothing until a JVM restart (`ac263da4`).
- **Model list mirrored off the EDT**: The preference mirror ran inside an EDT lambda, where a first-miss backing-store read could stall the UI, on the shared common pool; it now runs on a dedicated daemon executor so it cannot starve unrelated parallel work (`b4f12a80`, `620dbee0`).
- **Wire-log naming**: The log is named after the harness taken from the configured binary before the server is contacted, so the first connection in a JVM no longer writes to a `-unknown` file (`c0287a4c`).
- **Adversarial-review hardening**: Only a non-blank agent name may replace the harness name seeded from preferences, so an unnamed `agentInfo` can no longer degrade the wire-log name and harness attribution; the process-global model fallback is gone, since answering for one session from another's last model could stamp a usage row with the wrong model; `getSessionModelId(null)` returns null instead of throwing.

### Refactoring
- **MCP tool schemas**: 61 hand-written Jackson property blocks and their required arrays across the eight providers collapse into a fluent `ToolSchema` builder (net −165 lines), with byte-identical output pinned by parity tests that rebuild two former hand-written schemas (`043bfd00`).
- **Toggle preferences cached**: Hidden-session, keep-older-messages, tool/thought filter, echo and combine-tool/thought toggles read `PluginSettings` cached fields refreshed by its preference listener, so hot paths no longer touch `NbPreferences`. Also fixes the tool/thought filters being written to the options-panel preference node rather than the module anchor (`85a4a283`).
- **Local history and session metadata moved to the database**: Input history, per-session metadata (title, hidden flag, directory, context usage) and the client-tracked session-id lists now live in the same H2 store, keyed once rather than twice. A one-shot, idempotent migration copies the legacy preference data on first start and deletes only what it confirmed written — anything unreadable is kept, counted, and reported in a non-modal notification rather than failing startup (`79e54792`).

### Tests
- **Capture hand-over pinned**: `StrategyRegistryCaptureTest` injects a recording store through the Lookup seam and pins the capture invariants the H2 tests could not — a costless `usage_update` still records a row with the USD fallback, attribution rides through verbatim, `session/load` replays record nothing, and a message id streaming repeatedly counts once (`3c2dac74`).
- **Test JVM isolated from the working tree**: The test JVM's NetBeans user directory is pinned under `target/`, so the stats database and preference files a test resolves are never written into the repository, with a guard test asserting the location (`12cecc25`).
- **Migration and store coverage**: the preference migration is covered for the round-trip, unreadable entries, an unopenable database, the unconfigured-harness bucket, legacy per-session keys, separator-bearing session ids and the history cap (`79e54792`, `5197e387`).

### Documentation
- **Devin agent page**: New page covering `devin acp`, the per-platform install, the login caveat that a `WINDSURF_API_KEY` in the environment overrides the stored `devin auth login`, and which surfaces the plugin wires up — linked from Pick Your Harness, the harness list in Choose Your Coding Harness, and the Topic Index. Also fixes Harlowe verbiage on that page and adds Devin to the queuing page's interleaved list (`e3d25039`, `467633b5`).
- **`getHarnessId` documented in contract terms** — the Javadoc said "session id" while the method returns the harness id (`8ad297fb`).

### Housekeeping
- Version bumped to 1.22.0.

## v1.21.1 (Changes since v1.21.0)

### Features
- **open_pos focus modes**: The `open_pos` MCP tool gained a `focus` argument. `focus=false` (the default) opens the editor in the background and moves the caret without activating it; `focus=true` activates and focuses, and is reserved for explicit user requests ("show me where…", "take me to line X"). The tool description and the new `DESC_Focus` hint spell out the trigger phrases (`c14f9194`, `1bb4c875`).
- **Harness binary discovery widened**: Binary lookup now probes `.exe`, `.cmd` and `.bat` forms of each extension-less catalog name, and searches well-known install directories beyond PATH — `~/.local/bin`, the WinGet shim directory, the Chocolatey bin directory, harness-specific subdirectories such as `%LOCALAPPDATA%\omp` and `%LOCALAPPDATA%\pi-node\current`, and the macOS Devin app bundle. `HarnessCatalog` carries a new `windowsInstallSubDirs` field and `matchesBinary` accepts Windows-ornamented names (`62f950bd`).

### Fixes
- **Stale session id on archive**: When every remaining session was archived, `onSessionListUpdated` left `currentSessionId` pointing at a hidden session, so `dismissHarnessChooser`, the reconnect ready-handler and `doRestart` could reload an archived session while the dropdown — which filters it out — stayed empty. Both empty-dropdown branches now close the session, mirroring each other (`e6b9f827`).
- **`closeSession` always drops the id**: `currentSessionId` and the `lastProjectDir` fallback are cleared unconditionally, so `getCurrentSessionDirectory()` no longer reports a closed session's directory (auto-backup, context capture) (`ab48b3d1`).
- **goose turn-start hang**: `available_commands_update` is no longer treated as an end-of-turn signal. goose emits it at the START of a turn; flagging turn-ended mid-stream let the next user message bypass the queue guard and hit goose while the first prompt was still in flight, which dropped that prompt and wedged the session. It remains a valid early-clear for the preamble wait on interleaved agents only (`191ccbd6`).
- **Unknown `sessionUpdate` types survive**: The shared mapper reads unknown enum values as null instead of throwing, so a `sessionUpdate` kind the plugin does not know yet is delivered with a null type and dropped by the existing registry guard rather than killing the notification (`191ccbd6`).
- **Windows path validation**: `.bat` is accepted again by the executable-path validator, matching the forms binary discovery probes. Without it a Chocolatey `.bat` install was auto-selected and then rejected as `ERR_MissingExeExtension` by the plugin's own choice.

### Improvements
- **Agent file access never steals focus**: `fs/write*` writes through `EditorCookie.openDocument()` (loads the buffer, opens no view) and new files are written to disk with no editor involvement, so neither path opens a tab or moves the caret (`c14f9194`).
- **fs/write tools enabled by default**: The `fs/writeTextFile` / `fs/write_text_file` ACP tools are now advertised and performed unless `-Dbeanbot.fs.write.enabled=false` is set. The harness's per-write `session/request_permission` prompt is the only path-level gate. MCP write tools are unaffected and still confined to open projects via `ProjectPathGuard` (`c14f9194`).
- **New-session button wobble**: The attention wobble only plays when the New Session button is enabled, so a disabled button no longer animates (`86a27a1a`).
- **Onboarding install row simplified**: The "Installing" spinner is gone — the row now just toggles the copy-command install panel, since only static instructions are shown (`618b9990`).
- **Onboarding wording**: Subtitle reads "Select an installed harness for your IDE environment." and the mixed-body copy reworded to "Choose an already installed harness, or install one of the others below." (`7e962676`).

### Refactoring
- **session/update decoding extracted**: The inline JSON parsing in `ServerProcessLifecycle.startServer()` moved verbatim into `manager/SessionUpdateDecoder`, making both wire shapes (update-wrapper and bare textual turn-end) reachable from headless tests. `SessionUpdate` gained shared `JSONRPC_VERSION`/`METHOD` constants and a `syntheticTurnEnd()` helper that removes 19-arg positional construction (`191ccbd6`).
- **Turn-end decision extracted**: The end-of-turn / preamble-ready decision moved out of `SessionLifecycleHandler.onSessionUpdate` into the pure `model/TurnEndDecision` record, so it is testable without any UI dispatch (`191ccbd6`).
- **HarnessCatalog constructor**: Every harness entry now passes a `windowsInstallSubDirs` list; the block indentation was normalised (`62f950bd`).

### Documentation
- **Known issues moved into the README**: The Known Issues page is removed from the interactive guide and the limitations are documented in the README instead (`3e6a41e3`).
- **README and AGENTS.md corrected against the tree**: The source-organization table, package counts, code-reading-path numbering, system-property table and colour-coverage claim were verified against the code and fixed; stale claims were removed, including the obsolete `model/MessageTransformer → support/Logger` debt entry, the non-existent `MIGRATION.md` reference, and the "run_command is UNGATED" note (`3e6a41e3`).
- **User guide layout**: The options screenshot moved above the shortcut text, stray blank lines dropped from the session-menu passage, and the referenced images refreshed (`ba801c64`).

### Tests
- **Golden transcript replay**: `AcpProtocolClientGoldenTest` feeds recorded `goose-turn.jsonl`, `opencode-turn.jsonl` and `malformed-recovery.jsonl` fixtures through the real `AcpProtocolClient` parser and the real decoder, pinning the behaviors that historically regressed — textual turn-end signals surviving Jackson, UUID string request ids echoed verbatim, and a malformed neighbour not killing the stream. The malformed test documents the remaining known gap (raw non-JSON bytes escaping `nextToken()`).
- **Test harness simplification**: `AcpProtocolClientTest` replaced hand-rolled `PipedOutputStream` plumbing with a reusable `MockAcpServer`.
- **New coverage**: `SessionUpdateDecoderTest` (both wire shapes plus the never-throws contract), `TurnEndDecisionTest`, `HarnessCatalogTest` and `BinaryResolverTest` (`191ccbd6`, `62f950bd`).

### Housekeeping
- Version bumped to 1.21.1.

## v1.21.0 (Changes since v1.20.5)

### Features
- **Devin harness**: Devin added as a tenth ACP harness (binary `devin`, launch arg `acp`) with theme-aware icons, per-OS install commands, docs link, and binary auto-discovery including the Devin.app bundle location on macOS (`51dd6fce`, `c216668c`).
- **Coding Harness Configuration**: The harness chooser is redesigned around status groups — an Active Harness card with a disabled Active badge and CLI-auth reminder on top, Installed Harnesses with disclosure-triangle paths and Use buttons, Available for Installation with Get buttons and an Installing indicator, and a collapsible post-activation note (`7a6fdf59`).
- **Config option tooltips**: Agent, model, and thinking dropdowns show the server-provided option descriptions as tooltips, falling back to the static hints when none are available (`6134ba65`).
- **Deferred queue bubbles**: No bubble is drawn while a message is queued; a single bubble for the combined text is drawn when it is actually sent, with a one-shot amber flash on the queue icon (`51dd6fce`, `81b2305f`).

### Fixes
- **Model variant parsing**: A trailing `/`-segment of a model id only counts as a thinking variant when the server declares it as an effort value, so namespaced ids like Pi's `lm-studio/qwen/qwen3.5-9b` no longer collapse into bogus provider-only entries; unrecognised trailing `(...)` segments are kept in the display name (`ebd433cc`).
- **OMP message queue**: Oh My Pi keeps the in-flight turn on a second `session/prompt`, so it no longer uses the queue guard (`8302c148`).
- **New-session button state**: The button state refreshes on every processing transition and the config-confirm completion computes it from current conditions, so it can no longer stick disabled after a turn ends or enabled with no projects open (`7a6fdf59`).
- **Model dropdown ordering**: Model display names are lower-cased and sorted alphabetically for a stable case-insensitive order; values still carry the server's model ids (`4e8266a5`, `51dd6fce`).
- **Stale catalog tests**: `HarnessCatalogTest` updated for ten harnesses including Devin and OMP's queue flag.

### Improvements
- **Model loading status**: "Loading models..." shows while models resolve and resets to Ready when the confirm bar is dismissed (`4e8266a5`).
- **Onboarding bubble polish**: Start Server button removed with its restart callback; chooser scrolls to the top so the title is visible; Use/Install buttons carry icons (`099a04b2`, `54f66aa3`, `c216668c`).
- **ACP fs tools project confinement lifted**: `fs/read` and `fs/write` work on any absolute path; the harness owns the permission decision via `session/request_permission`. MCP tool confinement (`ProjectPathGuard`) is unchanged (`391d1471`).
- **New icons**: Blue logo and redrawn export icons (`6134ba65`).

### Documentation
- User guide updated for deferred queue bubbles, the Coding Harness Configuration screen, and Known Issues/Home refreshes (`81b2305f`, `7a6fdf59`).

### Housekeeping
- Version bumped to 1.21.0.

## v1.20.5 (Changes since v1.20.4)

### Fixes
- **Model dropdown enabled again**: The model combo was gated on both `supportsModelSelection` and `supportsSessionSetModel`, disabling it for harnesses such as Oh My Pi that switch models through config options rather than `session/set_model`; selection is now gated on `supportsModelSelection` alone, leaving `supportsSessionSetModel` as a routing concern in `SessionManager` (`e22fa2b4`).
- **Unknown harness message IDs**: The `UNKNOWN` fallback assumed server-assigned message IDs; it now reports none, so chat bubbles for unrecognised harnesses get deterministic client-generated IDs instead of assuming a server ID (`e37f71e7`).
- **Icon size options**: The toolbar icon-size combo and its tooltip offered 36 and 40, which `PluginSettings` rejects and silently reverts to 24; both now list only the supported 16, 24, 28, 32, and 48.
- **Config combo enable state**: Combo enabling is centralised in per-combo desired-state flags (`modelEnabled`/`agentEnabled`/`thinkingEnabled`) plus a `processing` flag applied via `applyEnabledState()`, replacing the capability-probing `setCombosEnabled()` (`e22fa2b4`).

### Improvements
- **Restart Harness label**: The toolbar button, keyboard-shortcuts dialog, and bundled menu label read "Restart Harness" instead of "Restart Server" (`a63a3fda`).
- **Session idle timeout default**: The Options spinner default is 600 seconds to match the backend, up from 300 (`a63a3fda`).

### Documentation
- **User guide corrections**: Topic Index completed and sorted alphabetically; Harlowe markup escaping fixed across the agent pages (Troubleshooting, Gemini, Hermes, OpenCode); agent-page section headings normalised; Escape-key description updated to mention input refocus; the missing `get_current_file_context` tool added; stale "Restart Server" reference corrected (`84aef8ea`, `5bde91cf`, `a63a3fda`).

### Housekeeping
- Version bumped to 1.20.5.

## v1.20.4 (Changes since v1.20.3)

### Features
- **OpenClaw harness**: OpenClaw added as a ninth ACP harness (binary `openclaw`, launch arg `acp`) with monochrome theme-aware icons, install commands, docs link, and model-selection placeholder; MCP server config and agent list are disabled for it (`765045c9`).
- **Mode combo label**: The combo's label follows the field its values came from — "Mode" with a session-permission tooltip for `session/set_mode` harnesses (Claude, Gemini, Oh My Pi), "Agent" for configOptions harnesses (OpenCode, Goose, Cursor, Pi, Hermes); a null-guarded capability probe prevents a swallowed EDT NPE from leaving the label stale (`dc5b1d84`).
- **Preamble add_task**: The preamble now offers `add_task` when work is deferred (`aab7eadc`).

### Fixes
- **Inverted model gating**: A null `ProcessControl` (no server) now disables model/agent selection instead of enabling it (`765045c9`).
- **Permission panel size**: The permission panel is capped at half the sidebar height with the prompt truncated to five lines behind a Show more/Show less toggle; Allow/Deny buttons are pinned to the bottom so they stay visible over large diffs (`9854fb47`).
- **Go To File glob matching**: Glob queries without a trailing wildcard also match when the term occurs mid-string (`*Test` matches `MyTestFile.java`); `*` is not appended when the query already ends in `*` or `?` (`02c034e0`).
- **EDT stalls**: Binary availability checks moved off the EDT before install-time UI updates; the onboarding chooser's Restart button was removed with its restart callback (`2c7735c3`, `9039e1d7`, `cc5f2640`).

### Documentation
- **OpenClaw and install commands**: New OpenClaw agent page; every agent's install commands verified against upstream docs and corrected — Goose (repo .ps1, moved to aaif-goose/goose, fixed docs URL), Pi (`@geohar/pi-acp`, MCP over ACP), Cursor (PowerShell installer), Gemini (npm), OpenCode (anomalyco tap) (`b08b0d01`, `6e78b59f`).
- User guide updated for the help popup menu and Choose Agent entry point (`6e78b59f`).
- README dropped the unsupported `OPENCODE_MODEL` env var (`6bfe83a7`).

### Build
- User guide is generated during the build when the tooling is available (`cf0c154a`).

### Housekeeping
- Version bumped to 1.20.4.

## v1.20.3 (Changes since v1.20.2)

### Features
- **Help button popup menu**: The help toolbar button now opens a popup menu with Open User Guide, Show Keyboard Shortcuts, and Run Harness Selection Again; the standalone keyboard-shortcuts toolbar button was folded into it (`4b2dd08f`).
- **Edit Preamble button**: The preamble tool button is now a labeled text button with a new SVG Repo pencil icon (`6f9515e5`).
- **MCP endpoint at the bare origin**: The embedded MCP server serves `/` identically to `/mcp`, so clients configured with the bare origin (or a truncated URL) connect instead of failing; a misrouted path is logged once per server start (`6d7e2dd4`).

### Fixes
- **Hermes model switching**: Model picks now go through ACP `session/set_model` via a new `supportsSessionSetModel` harness flag — Hermes stored `set_config_option(model)` without swapping the session agent, keeping the old model and surfacing stale-credential 401s (`49a229fa`).
- **set_model-only harnesses**: The set_config_option guard ran before the model routing check and silently swallowed the switch; routing is now checked first, and a rejected switch reverts the combo (`e0060c0b`).
- **Session RPC readiness**: `getSessions`, `createSession`, and `loadSessionFromServer` gate on the ACP process (`whenReady`) before the MCP tool executor (`waitForReady`) — `waitForReady` returns immediately when the embedded MCP server is disabled, so `session/new` could race ahead of process startup with "Server not started" (`deb48ab9`).
- **WSL-internal exec paths**: The options panel accepts harness executables that resolve to WSL-internal paths when WSL launch is active (`97ad633d`).

### Improvements
- **User guide tooling**: `stitch.py` locates tweego via the `TWEEGO` env var, `PATH`, then `~/apps/tweego` instead of a hardcoded path (`9c5e53c6`).

### Documentation
- User guide no longer recommends running OpenCode under WSL; the Windows page and Options Panel Reference describe WSL launch factually (`5b5b7318`).
- Preamble plan-verification wording clarified (`de8fad78`).

### Housekeeping
- Version bumped to 1.20.3.

## v1.20.2 (Changes since v1.20.1)

### Fixes
- **Session name persistence**: Fixed session name not persisting across restarts (`458d331f`).
- **Line height persistence**: Fixed line height preference not being saved (`458d331f`).
- **Restart notifications**: Fixed restart notification handling for preference changes (`458d331f`).
- **run_command working directory validation**: Added ProjectPathGuard validation to prevent arbitrary command execution outside project root (`9ec9ab9a`).
- **Harness catalog test**: Updated test to use Set equality instead of List ordering for harness completeness verification (`963f071e`).

### Improvements
- **EditorContextQuery contract extraction**: Extracted `EditorContextQuery` interface to `contract/` package, resolving `mcp/` → `ui/` architectural violation. Added `EditorContextCaptureAdapter` in `ui/` to implement the contract (`14ee24f`).

### Tests
- **P0 unit tests**: Added critical path tests for BeanBot test design:
  - JSON-RPC large payload parsing (Jackson streaming parser)
  - Session state machine transitions (21 tests covering all valid/invalid transitions)
  - JSON-RPC id echo with string UUID handling (`cf0462b`)
  - CI-safe assumptions for resource constraints

### Housekeeping
- Version bumped to 1.20.2.

## v1.20.1 (Changes since v1.20.0)

### Fixes
- **Git backup failed without global git identity**: `VcsUtils.execGit` now pins a synthetic `beanbot` identity with `-c user.name/-c user.email` for every git command — the auto-backup stash previously failed with `Author identity unknown` and silently returned `null` wherever the IDE-launched Maven or CI had no global `~/.gitconfig` identity. Mercurial path untouched.

### Housekeeping
- Version bumped to 1.20.1.

## v1.20.0 (Changes since v1.19.9)

### Features
- **Gemini and Oh My Pi harnesses**: Both harnesses added to the catalog with capability flags, icons, install commands, and docs links; Gemini runs client-tracked sessions, Oh My Pi connects over ACP (`54f324c6`, `8c02b8b8`).
- **Conditional startup prompt**: The Enable Session Preamble checkbox gates the entire startup prompt (critical rules, WSL guidance, and the session preamble) — off sends nothing; the separate caveman checkbox is gone and its terseness instruction lives in the preamble's Communication mode (`0c49a430`).
- **VCS history and task MCP tools**: New `git_log`, `file_history` (Mercurial), `update_task`, and Mercurial support tools, all confined to open projects (`c77d3c5e`).
- **Preamble editor dialog**: The pencil button opens a dedicated dialog with Copy as System Prompt — copies the consolidated prompt (critical rules + WSL guidance + preamble) for configuring it in the agent instead of user-role injection, with a persistent tooltip documenting the copy-then-disable workflow (`0c49a430`).

### Fixes
- **Gemini session persistence**: Client-tracked sessions persist across IDE restarts; blank harness IDs no longer fork the preference namespace and lose sessions (`bb4af3ca`, `f6414a0d`).
- **Session metadata storage**: Session records are stored per session so a dropped NbPreferences blob cannot wipe them; leftover hidden preference keys no longer re-archive old sessions (`648e2d73`, `97704783`).
- **Client-tracked session scope**: IDs are kept only for harnesses without `session/list`, and sessions hide when their project closes (`20c4a298`, `cc60ecb7`).
- **Metadata leakage in user bubbles**: Non-streaming user bubbles (local echo, session reload) strip `<metadata>` blocks at construction — echoed messages no longer display the raw editor-context block (`b06a91b0`).
- **Cursor prompt overlap**: Input stays busy until the latest prompt finishes; user-prompt-in-flight is set only when `session/prompt` is actually issued (`5c22a6c5`, `1b74189f`).
- **Gemini turn handling**: Gemini is treated as interleaved, failed VCS MCP commands surface as errors, and the new-session confirmation prompt is localized and sized dynamically (`d2bfc250`, `786977f4`).
- **MCP tool confinement**: Git/Hg tools run from the open project (not the parent VCS root), subprocess capture is bounded by a live timeout and size cap, and revision/since tokens starting with a dash are rejected (`ae2004b2`, `f39e00f5`, `79b24d01`, `3e5108e2`).
- **Harness state lifecycle**: Harness capabilities reset when the ACP process stops; harness names resolve for tooltip/icon even when the binary path is unresolvable (`0935fb0e`, `a7c44da3`).
- **session/load cwd**: Required only for harnesses without `session/list` (`7365c29b`).
- **Oh My Pi onboarding**: Install commands and ACP docs URL populated (`c9c6aaae`).

### UI
- **Go button legibility**: Label font size increased from 10 to 12 (`e38d677e`).

### Refactoring
- **`AgentCapabilities` folded into `HarnessCatalog`**: Capability flags live on the harness catalog record; historical notes below that name `AgentCapabilities` refer to that type (`7163770b`).
- **Dead RPC stub removed**: `renameSessionOnServer` was a no-op stub (OpenCode implements no rename RPC); renames are local-only (`8405b2e5`).
- **User-facing literals moved to resource bundles** (`f9d520f6`); inline FQCNs replaced with imports in session code (`a43c5b28`).

### Documentation
- User guide refreshed for Gemini, VCS MCP tools, and queueing; options reference updated for the preamble checkbox (`1e65cce6`, `0c49a430`).

### Housekeeping
- VCS backup tests split by engine with Mercurial coverage added (`b129b64c`, `0e0f42f5`); Pi optimizer node tooling gitignored (`d0102c2c`).
- Version bumped to 1.20.0.

## v1.19.9 (Changes since v1.19.8)

### Fixes
- **Buffered preamble stuck**: Flush the buffered pre-turn messages on `preamble done` — harnesses that emit no SSE turn-end signal would otherwise keep the preamble response buffered until the session was reloaded (`2fa5cbd4`).
- **OpenCode config prompt shown for other agents**: The global OpenCode config prompt now only appears when the configured harness is actually OpenCode; other agents (Goose, Claude, Hermes, ...) are skipped (`bb9c1174`).

### UI
- **Message queue menu on left-click**: Left-clicking the queue button now opens the Send Now / Cancel menu, with a left-button guard so macOS right-clicks don't open a second menu (`2fa5cbd4`).
- **OpenCode icon renamed**: The OpenCode mark now lives in its own `opencode.svg`/`opencode_dark.svg`; the greyscale chat-bubble `logo*.svg` glyphs were purpose-built per slot (32px options panel, 16px menu/tab). Unreferenced `paperclip-dot*` and `feedback*` icons removed (`b55c528a`).

### Documentation
- User guide pages updated: home, automatic context capture, auto-reconnect, expand/collapse all, task creation via AI, and per-agent pages (Goose, Hermes, Claude) (`598e8605`, `bb9c1174`).

### Housekeeping
- Version bumped to 1.19.9.

## v1.19.8 (Changes since v1.19.6)

### Features
- **Multi-harness onboarding**: Detect all installed ACP harnesses (OpenCode, Pi, Goose, Cursor, Claude, Hermes) on native PATH and WSL, present a chooser bubble with icons, install commands, and prerequisites, then persist the selection (`22507f27`, `61d53850`).
- **Harness catalog**: New `HarnessCatalog` record in `model/` — single source of truth for display names, icons, binary names, launch args, per-OS install commands, and docs links (`22507f27`).
- **Hermes harness support**: Add Hermes to the catalog and agent capabilities; parse `models`/`modes` from `session/load` for agents that report structured state instead of `configOptions` (`bc35c0c2`).
- **Default harness icon**: Use `agent.svg` (light + dark) as the fallback icon for unknown harnesses (`6bb0c953`).

### Fixes
- **Permission bubble merging**: Consecutive "Allowed Once" results now reliably merge into a single bubble — the grouping is resolved at add-time by scanning the container for the last visible permission wrapper, so intermediate messages later hidden/blank-swept/combined no longer break it (`febe3360`).
- **Claude agent icon mapping**: Map `claude-code-acp` and `claude-agent-acp` to `claude.svg`; disable `supportsTokenStats` for Claude (`18139700`).
- **OpenCode install command**: Fix broken install command in the harness catalog (`5c974dcc`).
- **Empty user bubbles**: Hide user bubble when message is empty after metadata strip (`b8a5840c`).
- **Bundle-key runtime crashes**: Fix missing bundle keys causing attachment and token-stats button failures (`6935ff0e`).
- **Session/load model state**: Preserve `models`/`modes` across session reconstruction so dropdowns stay populated (`bc35c0c2`).

### Improvements
- **Genericized wording**: Replace OpenCode-specific wording across code and resources with agent-agnostic language (`e6621ac9`).
- **Onboarding bubble polish**: Improved install panel layout, copy-to-clipboard feedback, and key interaction fixes (`61d53850`).
- **Agent capabilities**: Add explicit OpenCode case; generic unknown default for unrecognized harnesses (`de4614ca`).
- **User guide**: Replace OpenCode-only install page with the harness chooser walkthrough (`4cd71a8b`).

### Housekeeping
- Version bumped to 1.19.7.

## v1.19.6 (Changes since v1.19.5)

### Features
- **Models/modes session data**: Parse `models` and `modes` from the `session/new` response into new `ModelsInfo`/`ModesInfo`/`AvailableModel`/`AvailableMode` records on `Session`; convert them to config options (`ConfigOptionConverter`) and populate the Model/Mode dropdowns when the agent does not send `session/load` configOptions (`4217e3c8`, `caf75355`).
- **Session mode switching**: `session/set_mode` RPC via `SessionControl.setSessionMode()`; the Mode dropdown uses it when the agent advertises `supportsSessionSetMode` (`d64689e7`).
- **Agent display name**: `AgentCapabilities.displayName()` maps handshake/binary names to OpenCode, Cursor, Claude, Goose, or Pi. The Go button tooltip shows `Go (Name)` and updates after handshake.
- **Harness identity on the Go button**: Map agent names to theme-aware icons (including `pi`, `pi-acp`, `pi-agent` aliases) and show the icon above the Go label; drop `OPENCODE_MODEL` injection as a session default (`fa8bed55`).
- **Pi name aliases**: Treat `pi`, `pi-acp`, and `pi-agent` as the same Pi capabilities (not a `pi*` prefix).

### Fixes
- **Go-button tooltip padding**: Top inset is a third of the label stack so the icon is not shoved down; tooltip Y uses tip height instead of the tall button height (`7ed83942`).
- **Run-stall logging**: Log run activity only when clearing a stall, not on every inbound message (`52dbb269`).
- **apply_patch tool description**: Document unified diff format requirements, common failure modes, and prefer `replace_lines`/`edit` for simple edits (`ddeed6c6`).

### Improvements
- **AcpProtocolClient close safety**: Make `closed` reactive with `AtomicBoolean` and re-check it inside the writer lock before writing, preventing writes after close (`f4a36e2f`).
- **Null-safety in config handling**: Null-guard `configOptions` in `updateConfigControls`/`applyPreSelectedConfigValues` (`caf75355`).

### Refactoring
- **checkServerSupport signature**: Take `AgentCapabilities` instead of raw `JsonNode`; call it after capabilities are derived from the handshake (`420c3d92`). MCP stays disabled for the rest of the IDE lifetime once an error disables it.

### Housekeeping
- Version bumped to 1.19.6.

## v1.19.5 (Changes since v1.19.4)

### Features

### Fixes
- **Cursor agent capabilities**: Treat Cursor (`cursor`, `cursor-agent`, handshake `cursor-agent-acp`, binary `agent`) as default capabilities minus token stats and message IDs — hide the stats button and skip generated-id pinning (`1efe5219`, `39ffcdd9`).
- **Handshake name fallback**: Match any agent name starting with `cursor`, fall back to the binary name when `initialize` omits `agentInfo`, and apply capabilities if handshake finished before the toolbar listener was registered (`39ffcdd9`).
- **Pin persistence**: Persist pins across reload; pin cleanup no longer drops assistant hashes before they exist; pin store uses durable storage as source of truth (`7e30d341`).
- **User bubbles**: Render user text as wrapping `JTextArea` so pasted markdown is not HTML-mangled (`7e30d341`).
- **Stale stall status**: Clear "No response from agent" when re-arming the run-stall watchdog on a new send (`b32c378c`).

### Housekeeping
- Version bumped to 1.19.5.

## v1.19.4 (Changes since v1.19.3)


### Features
- **Cursor agent harness support**: `BinaryResolver` now discovers `cursor-agent.cmd` on Windows, and `ToolCallDiffParser` / `ToolContextExtractor` handle Cursor ACP `content[]` diff blocks with `path` and `oldText: null` semantics (`bf289413`).
- **WSL-aware binary dropdown**: `ACPOptionsPanel` replaced the text field with a combo dropdown that discovers known harness binaries (`opencode`, `pi-agent`, `pi-acp`, `goose`, `cursor-agent`) on both native PATH and WSL distro PATH. WSL-native entries are labeled with a "(WSL)" suffix (`4f03d83c`, `b6867ed1`).

### Fixes
- **Permission dialog slide animation**: Guard redundant `slideClose`, assert EDT for slide animation, stop animation timer before starting new one, and defer `showRequest` to a fresh EDT pulse (`2701ae37`, `6b8e1d87`, `a698c2db`).
- **Permission reject Escape removal**: Removed over-broad `WHEN_IN_FOCUSED_WINDOW` Escape binding that silently rejected permissions from unrelated key presses (`e6b81780`).
- **Permission dialog command truncation**: Cap execute command display to 60 characters (`c0316899`).
- **Mini-assistant code blocks**: Keep code blocks collapsed in the mini-assistant dialog (`c11ab687`).
- **User bubble metadata**: Strip metadata from user bubbles on finalization (`a21aee8f`).
- **User message truncation**: Prevent Swing HTML engine from clipping the last word-wrapped line in user messages (`d6f0f89b`).
- **Assistant messageId generation**: Generate deterministic SHA-256 IDs for assistant messages that lack one, with null-byte separator to prevent hash collisions (`d6f0f89b`).
- **Pin preservation**: Preserve pins after session reload; trim messageId text (`60a2ebb9`).
- **Action button re-setup**: Re-setup copy+pin buttons when messageId is assigned after construction, removing the old placeholder to prevent duplicate buttons (`ce002b38`).
- **Streaming bubble splitting**: Fix pi-agent streaming chunks with inconsistent messageIds bypassing the ID check (`98a634bf`).
- **WSL shell injection**: Pass `exeName` as argv token (not interpolated) in `findOnWslPath`, with `destroyForcibly()` on timeout to prevent zombie processes (`review fix`).
- **`.cmd`/`.bat` validation**: `ACPOptionsPanel.valid()` now accepts `.cmd` and `.bat` extensions on Windows (`review fix`).
- **Regex precompilation**: Pre-compile `WS_PATTERN` in `PermissionDialogManager.normalizeWhitespace` (`review fix`).
- **LookupProvider for testability**: `DefaultSlashCommandInterceptor` uses `LookupProvider` wrapper instead of `Lookup.getDefault()` directly, enabling mock injection in tests (`ad328088`).

### Improvements
- **Slash command aliases**: Added `/agent`, `/levels`, `/session` as aliases for existing commands (`bf289413`).
- **Startup optimization**: Removed redundant `session/list` RPC calls from `initChat()` and `componentOpened()` — only the deferred call remains (`041817ca`).
- **Agent capabilities builder**: Refactored `AgentCapabilities` from record to builder pattern with `supportsMessageIds` flag, enabling per-agent messageId generation (`98a634bf`).

### Tests
- **Manager package coverage**: Added `AcpReconnectManagerTest`, `FileCacheInitializerTest`, `FileCacheManagerTest`, `GitIgnoreStrategyTest`, `HgIgnoreStrategyTest`, `PinnedMessageStoreTest`, `ProcessManagerTest`, `RequestRejectedExceptionTest`, `ServerProcessLifecycleTest`, `SessionCacheManagerTest`, `SessionManagerTest`, `SessionRpcClientTest`, `SubAgentTitleResolverTest` (`98a634bf`).
- **Slash command tests**: `DefaultSlashCommandInterceptorTest` (388 lines) covering all command handlers, alias routing, and passthrough (`ad328088`).
- **BinaryResolver and ToolCallDiffParser tests** (`1138d5c6`, `f283be1f`).

### Documentation
- **AGENTS.md**: Documented user message truncation fix, assistant messageId generation, startup session/list optimization, and pi-agent streaming chunk handling (`041817ca`).
- **Preamble**: Accept agent-instruction file variations (`fbeeb30a`).

### Housekeeping
- Added `/.agents` to `.gitignore` (`ffa189f1`).
- Version bumped to 1.19.4.

## v1.19.3 (Changes since v1.19.2)

### Fixes
- **Permission epoch mid-turn guard**: `onBeforeServerSendCallback` (which advances the permission epoch) now only fires when `turnEnded` is true in both `sendMessage()` and `sendQueuedMessage()`. Mid-turn interleaved sends must not advance the epoch — a permission request captured on the reader thread between two interleaved sends would be rejected as stale (`914472b9`).
- **User bubble sizing**: Restore `revalidate()` in `finalizeNonStreaming()` so `FitEditorPane` gets its real width on first paint. Wrap each user line in `<p>` blocks instead of `<br/>` — Swing sizes block-level elements correctly on first layout but clips inline breaks before widths are known (`619e05f3`).

### Refactoring
- **BubbleActionBar extraction**: Copy/pin button hover logic, pin state management, queued animation, and clipboard operations extracted from `MessageBubble` into `BubbleActionBar`. `MessageBubble` reduced from 784 to 441 lines (−44%). External API surface unchanged (`fe7ddda5`).

### Housekeeping
- Version bumped to 1.19.3.

## v1.19.2 (Changes since v1.19.1)

### Fixes
- **Editor context XML injection**: Escape file paths, cursor, selection and selection content in editor context metadata to prevent XML injection from paths containing `<`, `>`, or `&` (`d6cbab06`).
- **TOCTOU race conditions**: Cache `processService.get()` results in `MessageSender` and `SessionLifecycleHandler` to prevent NPEs when the process terminates between calls (`d6cbab06`).
- **Queueing vs interleaved agent distinction**: Differentiate agents that queue messages (goose) from those that accept interleaved prompts (opencode). `available_commands_update` no longer treated as turn-end for queueing agents — it was emitted at turn START, flipping `turnEnded=true` mid-stream and wedging the session (`aacaf089`).
- **User message plain text rendering**: Render user messages as literal plain text so pasted indentation, multiple spaces, and markdown metacharacters are preserved (`7ed44e44`).
- **AcpProtocolClient lifecycle**: Simplified lifecycle with `volatile boolean running`, moved `notifyDisconnection()` before clearing listener maps so handlers can still access state (`c55bcb1e`, `d6cbab06`).
- **JSON-RPC string IDs**: Echo UUID string IDs verbatim instead of coercing to long (which returned 0 for non-numeric IDs and hung the agent waiting for a matching response) (`aacaf089`).
- **Input area expansion**: User input area properly expands on clipboard paste (`04b91e00`).
- **Defensive checks**: `__BODY__` sentinel validation in `wrapUserPlainText`, safe `instanceof` type check for `selectionContent`, editor context capture gated on `injectsEditorContext()` capability (`d6cbab06`).

### Refactoring
- **XmlUtils utility**: Consolidated XML/HTML escaping into `support/XmlUtils` — used by `ProcessManager` (editor context metadata) and `HtmlContentPreparer` (user messages) (`d6cbab06`).

### Housekeeping
- Version bumped to 1.19.2.

## v1.19.0 (Changes since v1.18.0)

### Fixes
- **PI agent permission context**: Fixed permission context extraction and moved caveman to preamble.
- **PI agent permission title**: Extracted command from PI agent permission title.
- **Stall watchdog**: Surface stalled agent runs with run-stall watchdog (`e3eb088e`).
- **Go/Stop button state**: Disabled when no sessions exist; finalize reloaded tail bubble (`8a49b79b`).
- **Exported HTML auto-open**: Don't auto-open exported HTML files (`05143578`).

### UI
- **Compact preamble bubble**: Show compact bubble for preamble on session reload (`528bfbdc`).

### Refactoring
- **ChatThreadPanel cleanup**: Remove unused members, rename batchAdding, organize fields (`4146d8ea`).
- **MCP CPD duplication**: Extract `validateExistingFile` to fix copy-paste duplication (`4957d264`).

### Documentation
- Fix AGENTS.md formatting — join split MessageType bullet into single line (`15528f5a`).

### Housekeeping
- Version bumped to 1.19.0.

## v1.18.0 (Changes since v1.17.0)

### Features
- **Embedded MCP filesystem and git tools**: New `read_file`, `write_to_file`, `replace_lines`, `insert_in_file`, `delete_lines`, `apply_patch`, `list_directory`, `search_project`, `git_status` and `git_diff` tools, all confined to the currently open projects (canonical-path containment, subdirectory traversal rejection, symlink-safe checks).
- **MCP token auth with per-harness exception**: The embedded MCP server regained a per-instance SecureRandom token with constant-time verification. Token-protected URLs are handed to auth-capable agents (opencode, goose); the PI harness binaries (`pi`, `pi-acp`, `pi-agent`) — which cannot carry tokens — get the plain URL and skip enforcement.
- **Message queue with end-of-turn processing**: While the agent is working, new messages are queued (badge + wobble indicator) and sent as one combined prompt when the turn ends. Includes a Send Now context-menu action and per-agent capability gating.
- **Startup info bubble**: The harness banner (`<agent> v<version>` + Context/Extensions lists) renders as a compact card instead of a raw text bubble.
- **Caveman mode**: Ultra-compressed assistant output style toggle.
- **Agent-qualified sessions, MCP port preference, markdown project toggle**: Session dropdown qualified by agent, fixed or random MCP server port configurable, and a per-project markdown rendering toggle.
- **Binary path change notification**: A desktop notification prompts a server restart when the configured ACP binary path changes.
- **Restored `get_current_file_context` tool**: Re-added with auto-injection gating per agent.

### Fixes
- **Message queue threading**: Timer race, animation-timer leak and off-EDT badge updates in `MessageQueueManager` fixed by EDT-confining all timer and Swing state; queue drain scheduling now uses atomic compare-and-set, and `clearMessages()` clears queue/buffers on the EDT so racing messages can't leave ghost bubbles.
- **MessageSender NPE guard**: Sending no longer crashes when `PlatformBridge` services are unavailable.
- **Session load failure cleanup**: A failed session load now clears `currentSessionId` so SSE routing and the UI don't treat the dead session as current; `closeSession()` also clears the stale session directory.
- **SSE update TOCTOU**: `handleSseUpdate()` captures the current session id once so updates can't be routed to the wrong session mid-check.
- **Server restart synchronization**: Debounced and manual restarts no longer interleave with `ensureStarted()`.
- **Turn-end state transition off the EDT**: `SessionControl.onTurnEnded()` runs on a background thread.
- **Agent capabilities normalization**: Handshake agent names are trimmed and lowercased in `AgentCapabilities.forName()`, so casing variations can't fall through to the wrong capability set.
- **git_diff option injection**: Diff targets are validated against a revision-token allowlist.
- **search_project glob ReDoS**: Globs compile once per search with all non-glob characters escaped.
- **Chunked history rendering**: A malformed loaded message can no longer abort the render chain and wedge the drain flags; blank-bubble removal now works by component identity.
- **Config-confirm callback**: Pre-preamble config sends run off the EDT and are skipped on exceptional completion; the 400ms turn-end flush timer is cancellable and stopped in `removeNotify()`.
- **Preference anchor unification**: `echoUserInput`, `combineToolThought` and `messageFilter.*` keys read/write through the standard module-anchored node; the options-panel hint color is now theme-reactive.
- **Session list updates**: Per-session preference lookups (`isHidden`, `getCustomTitle`) moved off the EDT; drain batch raised to 4 messages per EDT tick.
- **Go/Stop button state**: Disabled when no sessions exist; queued-message indicator gated by agent capabilities; Enter-key ordering fixed with autocomplete suggestions.
- **Notification fixes**: `NotificationDisplayer` NPE on null details text; JComponent parent conflict; null-guarded message ids.
- **Miscellaneous**: Startup session sync, permission display, deduplicated slash commands, aligned spinner/toolbar combos, tool title truncation.

### Improvements
- **Toolbar and chat font combo alignment** and consistent spinner sizing.
- **Tool call titles and labels** clarified, with longer title truncation in collapsible panes.

### Refactoring
- **Review-driven hardening**: All CRITICAL, HIGH, MEDIUM and LOW adversarial-review findings addressed across `mcp/`, `manager/` and `ui/` (see commit history: `2544dfb3`…`48dfa356`).
- **Simplified field declarations** and removed FQCNs in MCP tool providers.
- **Public `MessageQueueManager`** with editor-context injection disabled for agents that don't support it.

### Housekeeping
- Version bumped to 1.18.0.

## v1.17.0 (Changes since v1.16.1)

### Features
- **Task repository with todo.txt format**: Replaced CSV-backed task storage with a plain [todo.txt](https://github.com/todotxt/todo.txt) file format. Tasks now support `@tags`, `+projects`, `estimate`/`consumed` effort units, and `A–Z` NATO priority letters. The default task file is `beanbot_todo.txt`.
- **NetBeans Tasks dashboard integration**: New `BugtrackingConnector` (`beanbot.tasks`) exposes local todo.txt repos in the NetBeans Tasks Dashboard with create/edit via `TaskIssueController`, tag filtering, and Open/Closed query views.
- **MCP `add_task`, `close_task`, `search_task` tools**: The AI can create tasks (with tags, projects, priority, estimate/consumed), mark them done, and find open tasks by summary substring — all from within a chat session.
- **Task repository toggle**: A new "Enable Task Repository" preference in Options > Advanced lets users disable the entire task feature. Both `TasksStartup` and `TasksConnector` are gated.
- **Remember sidebar dock position and width**: The assistant sidebar now persists its dock position and width across IDE restarts.
- **Tag filter in Find Tasks dialog**: The task query editor provides a chip-based tag multi-select with suggestions and a Search button for filtering by tags.

### Fixes
- **Streaming scroll consistency**: Improved `scrollToBottom` to validate the scrollPane (not just the view) so the scrollbar model is up-to-date before pinning, added a settle pass on the next EDT tick for streaming content, and force-scrolls on user messages regardless of prior scroll position.
- **Streaming rendering performance**: Removed the 100ms `scrollTimer` delay, added drip-feed flushing (120 chars/tick) for smooth typewriter rendering, cached the parent tree walk in `getPreferredSize()`, and removed redundant `revalidate()` calls.
- **Streaming state safety**: Exception-safe state advancement ensures `lastDisplayedLength` and `hasPendingTextUpdate` are only updated after document insertion succeeds, so the next tick retries on failure.
- **Sidebar flashing and disappearance**: Fixed the sidebar flashing and disappearing on open by clearing stale state.
- **Sticky state on reconnect**: Server restart now clears the sticky reconnect state so the UI no longer wedges after a reconnect.
- **Blank bubbles on streaming finalization**: Assistant/thought bubbles containing only whitespace are now dropped at finalization, and stale segments are cleared before adding the activity pane.
- **Permission merge across hidden messages**: Consecutive "Allowed" permission results no longer split into separate bubbles when hidden (filtered) messages appear between them.
- **Permission dialog surfacing**: A blocked send now re-surfaces the permission panel and brings the assistant to front instead of only buzzing, so the server is not left hanging.
- **Archived session selection**: The selected session is now kept selected when viewing archived sessions.
- **Task timestamps truncated to minute precision**: Task creation and update timestamps are now truncated to minute precision for cleaner display.
- **Closed task completion date**: The todo.txt round-trip now preserves the completion date for closed tasks, matching the spec.
- **Query container cleanup**: Query containers and store listeners are now properly removed when a repository is unregistered.
- **Issue controller eviction**: `TaskIssueProvider` now evicts controllers when their task is deleted, preventing unbounded growth.
- **Priority validation in `add_task`**: Non `A–Z` priority values are now rejected with a clear error message.
- **Long action descriptions wrapped**: The keyboard shortcuts dialog now wraps long action descriptions instead of clipping.
- **Canonical path fallback**: `File.getCanonicalPath()` failures now fall back to an absolute normalized path so duplicate-repository detection still works.
- **Review findings addressed**: Never schedule a finished task, trim trailing whitespace in task summaries before serialization, reject invalid status values other than `open`/`closed`.
- **Remove unused `newIssue` parameter**: The unused `description` parameter was removed from `newIssue()`.

### Performance
- **O(1) NATO priority lookup**: Replaced the linear scan in `natoToLetter()` with a static case-insensitive map, and derived the NATO letter directly from the first character of the word.

### Refactoring
- **Extract `contract/ProjectQuery`**: Decoupled `manager/` and `mcp/` layers from the `project/ACPProjectManager` singleton by extracting a read-only `ProjectQuery` interface surfaced via Lookup.
- **Rename "Updates" to "System"**: The assistant options section was renamed, and the Line Height Correction spinner moved into it from the separate Custom tab.
- **Title-case `TaskStatus` display values**: Status labels now render in title case for cleaner presentation.
- **Extract `TasksProject`**: Shared project-name resolution logic was extracted from `TaskRepositoryController` and `TaskIssueController`.
- **Remove unused methods**: Deleted 7 confirmed unused methods and added `ToolCallData` round-trip test coverage.

### UI
- **Streaming drip-feed flush**: Large SSE chunks now render progressively across multiple 80ms ticks (120 chars/tick) for a smooth typewriter effect instead of blocky 300ms jumps.
- **Force-scroll on user messages**: The chat now always scrolls to the latest user bubble regardless of prior scroll position.
- **Inline line height correction**: The Line Height Correction spinner is now in the System section of the Assistant options panel, matching the two-column layout used in Chat Behavior.
- **Stale segment cleanup**: If a tool/thought bubble already has non-collapsible content, all stale components are removed before adding the correct pane.
- **Remove blank whitespace-only bubbles**: Agent message chunks containing only whitespace are no longer finalized into empty bubbles.

### Documentation
- **Task management user guide**: Added 6 new pages covering Task Repositories, Creating a Repository, Using the Dashboard, Todo.txt Format, Task Editor, and Adding Tasks via AI. Updated existing MCP Tools and Topic Index pages.
- **Outdated passage fixes**: Corrected 3 outdated user guide passages (mini assistant dock behavior, task repository preference, default task filename).

### Housekeeping
- Version bumped to 1.17.0.

## v1.16.1 (Changes since v1.16.0)

### Fixes
- **Input area disabled when no session is active**: The chat input text area is now disabled while the assistant has no active session, preventing send attempts into a dead session.
- **Blank bubbles on streaming finalization failure**: `BubbleStreamer` removed its streaming `JTextArea` before building the final HTML, so if HTML rendering threw, the exception was swallowed and an empty (blank) bubble was left behind. The HTML is now built first, with a fallback `JTextArea` (or re-add of the original) so the bubble is never left blank. Empty segments are also skipped entirely.
- **Missing `ACR_MessageBubble_info` resource keys**: `MessageType.info` bubbles (e.g. the "Posting preamble..." status) hit a missing bundle key, throwing `MissingResourceException` on the EDT and dropping the message. The two keys are added so info bubbles render.
- **Token stats tool bars collapsed**: The CLI scales its Unicode block bars to a single block for low-percentage tools, so the token stats dialog showed one block per entry. It now parses the percentage from each row and renders a themed HTML bar sized by percentage (1% floor).

### UI
- **Proportional token-usage bars**: The tool-usage table in the token stats dialog now renders real percentage-width bars (themed with a dark/light accent) instead of echoing the CLI's scaled block characters.

### Documentation
- **Architecture refresh**: Updated `DESIGN.md` to match the v1.16 architecture — fixed version/artifactId, corrected stale claims (PlatformBridge adoption, Ctrl+L vs New Session debounce, two-tier stream flushing, Caffeine cache, removed ButtonPulse), and documented subsystems added since v1.12 (embedded MCP server, project/process/session lifecycle, config/slash commands/file cache/pinned messages/update checker/export & history services, and the UI permission/attachment/bubble-rendering stack).
- **Updated assistant options screenshot**.

### Housekeeping
- Reverted the blank-part spacing filter in `ChatThreadPanel` parts handling.
- Version bumped to 1.16.1.

## v1.16.0 (Changes since v1.15.0)

### Features
- **Release-notes link in update dialog**: When the server provides a change log, the update dialog offers a "View Release Notes" button that opens it in the browser.

### Fixes
- **Rejected effort levels surfacing in NB notifications**: `repopulateThinkingForModel` offered model-variant names (e.g. `low`) as effort levels even when the server's effort option was unknown (empty `validEffort`), sending a value the server rejects with "Invalid params: effort not found". Only variant names the server declares as valid are offered now; otherwise it falls back to server-declared options, guarded against a null thinking option.
- **Export All dialog comparison**: `AssistantTopComponent` compared the selected export button with `==`, which never matched, so the Export All path was unreachable. The comparison now uses `.equals()`.
- **Stale icon preview publish**: `IconPreviewManager` could publish a stale image to a disposed label after a rapid path change or panel close. The async callback now checks label displayability and re-verifies the requested path before applying the result.
- **Listener dispatch CME**: `SessionManager` iterated its listener list directly while listeners could mutate it, risking `ConcurrentModificationException`. Dispatch now iterates on an `ArrayList` copy.

### Improvements
- **Lifecycle-managed diff loading**: `StashDiffAction`'s diff loader now uses a NetBeans `RequestProcessor` instead of an unmanaged fixed thread pool, tying threads to the platform lifecycle while avoiding starving `ForkJoinPool.commonPool`.

### Refactoring
- **Adopt NetBeans Platform APIs**: `JOptionPane`/`Desktop`/raw threads replaced with `DialogDisplayer`, `NotifyDescriptor`, `HtmlBrowser.URLDisplayer`, and `RequestProcessor` across `AssistantTopComponent`, `ConversationExporter`, `IconPreviewManager`, `StashDiffAction`, and `TokenUsageDialog`; options registered via annotation.
- **Simplify manager loops and dead code**: session listener loops use `forEach`; deduped `extractFilePath` helper and `pidLabel()`; removed unused `ProcessManager.startServer/stopServer`, `SessionCacheManager.clearSessionMap`, `ServerProcessLifecycle.reconnectTask/setReconnectRP`.

### Housekeeping
- Version bumped to 1.16.0.

## v1.15.0 (Changes since v1.14.0)

### UI
- **Enter no longer grants permission**: The permission dialog no longer auto-approves on Enter, so a tool permission can never be silently granted or the dialog dismissed by accident. Escape still rejects. The Escape binding is now registered once at construction via a focused-window input map, so it works even when focus is elsewhere and no longer leaks a listener.
- **Permission-result bubble styling**: Allowed/Rejected result bubbles now match the collapsed tool/thought header style (sunken background, secondary foreground, plain smaller font, `RoundedPanel(12)`) instead of the colored grant/deny bars.
- **Custom user icon quality**: The uploaded custom user icon is now scaled with high-quality progressive area-averaging (progressive halving + final bicubic/antialiasing) instead of a single-step bilinear downscale, eliminating the grainy/pixelated look. Icon scaling was already off the EDT, so it no longer freezes the IDE while loading.
- **Bubble width cap**: Chat bubbles are now bounded to 30% of the monitor width, so a bubble can no longer stretch across a wide sidebar or leave stale large-width layout that ignores sidebar resizes. The layout width cap is applied inside preferred-size computation so text height always matches the rendered width (no clipped bottoms).

### Fixes
- **EDT freeze on user icon load**: Loading the custom user icon previously blocked the EDT on `MediaTracker.waitForID`; a starved AWT ImageFetcher pool (from a stuck network fetch) could freeze the IDE for minutes even for local images. Icons are now preloaded via `ImageIO.read(File)` + `Graphics2D` scaling on a background thread (both bypass the ImageFetcher pool) and cached.
- **Avatar cache race**: The custom-icon cache could return a mismatched path/icon pair, and a preference change during a background preload could resurrect a stale icon. The cache is now an atomic `(path, size, icon)` record, and the preload re-checks the configured path before publishing.
- **Token stats for current project**: `opencode stats --project` now receives an empty string (current project) instead of the directory path, with the actual project filtering driven by the subprocess working directory — so current-project stats no longer return zero sessions.
- **Stats subprocess hang**: `opencode stats` is now given a 60s timeout; a hung process is terminated and surfaces an error instead of blocking the background thread forever. Stdout is drained on a separate reader task so the timeout is actually reachable. A non-existent project directory is now surfaced as an error instead of silently running against the JVM's working directory.

### Documentation
- **Preamble tooling guidance**: Prefer semantic search tools (semble, ast-grep) for intent-based search/refactoring; renamed the 'Compress' context-management command to 'Compact'.

### Housekeeping
- Version bumped to 1.15.0.

## v1.14.0 (Changes since v1.13.1)

### Features
- **WSL support for OpenCode on Windows**: Detect `wsl.exe` on PATH and optionally wrap all opencode invocations (ACP server + token stats) through WSL. The resolved Windows executable is translated to a `/mnt/...` path so custom/WinGet/Choco-shim locations resolve inside WSL, and opencode installed natively as a Linux binary inside WSL is also supported. Opt-in via a new "Launch through WSL" checkbox in Options > Assistant Service; WSL guidance is loaded from a bundled resource and appended to the critical rules only when WSL is active.
- **Plugin preference migration on IDE upgrade**: NetBeans' built-in user-dir migration runs before the plugin is imported and skips its preference file, so plugin prefs and cached session data were lost on IDE upgrade. The plugin now copies `config/Preferences/io/github/anandb/beanbot.properties` from the most recent previous NetBeans user dir on startup when the current one lacks it (version-aware selection: stable > -rcN, excludes newer user dirs).
- **Per-action context-menu toggles**: The single "Enable context menu additions" checkbox is replaced with five independent toggles in Tools > Options > Assistant > Actions — Sort Lines, Minify JSON, Search Web, Toggle Annotations, View File History — each gated on its own preference key.
- **Attachment count badge**: The paperclip toolbar icon now overlays a numeric count (accent-colored with a light ring) so attached files are immediately visible, distinguishing one file from several.
- **Jump to File restoration**: Reopening the "Jump to File" dialog restores and re-selects the previously typed query.
- **Always Allow tooltip**: The "Always Allow" control now carries a tooltip explaining it persists until restart.

### Fixes
- **WSL command injection (security)**: `buildWslArgs` interpolated user-editable process arguments into a `bash -lc` string, allowing shell injection via crafted args (e.g. `acp && <cmd>`). It now invokes `wsl.exe -e bash -lc 'exec "$0" "$@"'` with the exe and each arg as separate argv tokens (never interpolated), and a `tokenizeArgs()` helper reuses commons-exec quoting to split the user prefs string safely. The incomplete metachar-stripper was removed. `TokenUsageDialog` now passes the real `projectDir` to the WSL path instead of an empty string.
- **Preference migration no-op**: `preferencesFile()` returned the node path with no `.properties` suffix, so the file was never found and IDE-upgrade migration silently did nothing. It now appends `.properties` to match NetBeans' actual layout.
- **Show Annotations NPE**: `VCSAnnotator.getActions(...)` may return `null` for some VCS implementations; the action now guards before iterating.
- **Repeated session reload**: A startup `javax.swing.Timer` missing `setRepeats(false)` re-issued `loadSession` every 5s, clearing and re-rendering the conversation forever. It is now one-shot.
- **Context-menu hook EDT freeze**: `InspectorContextMenu`/`TestResultsContextMenu` called `WindowManager.findTopComponent(...)` on the EDT, which synchronously instantiated the target window and blocked on `MediaTracker` image loading on every `PROP_OPENED`. They now match already-open windows via `TopComponent.getRegistry().getOpened()` and the `@TopComponent.Description.preferredID()` annotation, so nothing is force-instantiated on the EDT.
- **Installer/startup EDT hangs**: `ACPStartup`'s `@OnStart` ran on the EDT during install and did blocking file I/O and `OpenProjects.getOpenProjects()`; all startup work is now dispatched to a background `RequestProcessor`, and `SessionLifecycleHandler` uses the cached project list instead of querying `OpenProjects` on the EDT.
- **Effort option validation**: `repopulateThinkingForModel` sent the raw model-variant suffix (e.g. `high`) as the effort value, which the server rejected with "effort not found". Effort levels are now intersected with the server-declared thinking options, falling back to the server options when no variant maps to a valid value.
- **Blank toolbar/window icons**: Removed `feDropShadow` filters and redundant `<mask>` elements from SVGs that Batik 1.7 (NetBeans 23/24) cannot rasterize, causing blank icons. All 81 SVGs now render under Batik 1.7 and JSVG (NB 25+).
- **OPENCODE_MODEL fallback**: When `OPENCODE_MODEL` names a model not offered by the current server config, the plugin now logs and uses the default instead of sending an invalid value the server rejects.
- **Update dialog timing**: The update dialog is now deferred until the IDE is fully loaded.
- **Stale permission requests**: Permission epoch tracking drops stale permission requests from superseded turns, and sending is blocked while a permission request is pending (with a buzz to draw attention).

### Improvements
- **WSL launch correctness**: WSL invocations now call `wsl.exe` explicitly instead of relying on a bare `bash` on PATH (which could be Git Bash and not understand `/mnt/...` paths). Resolved executable paths are translated to WSL mount paths.

### UI
- **Bubble drop shadow**: Added an optional native drop-shadow to user/assistant chat bubbles (enabled via `setDropShadow`), drawn behind the rounded fill as concentric translucent passes to approximate a blur without per-repaint gaussian cost, kept within the bubble's border margin. Disabled in dark mode and on mini-assistant bubbles; later thinned (offset 3→2px, blur passes 4→3) to hug the bubble more tightly in light mode.
- **Options panel layout**: Reorganized Chat Behavior into three aligned rows (Session Idle Timeout, Max Displayed Messages, Edit Session Preamble) with a dialog-based preamble editor; moved the icon preview to a single column and reduced vertical spacing.
- **Refactoring menu separator**: Moved the Ask Assistant separator into the `Editors/Refactoring` folder so it appears inside the editor refactoring menu where the action lives.

### Performance
- **Per-message EDT yield**: `MESSAGE_DRAIN_BATCH_SIZE` and `LOAD_RENDER_BATCH_SIZE` reduced from 5 to 1 so the EDT is yielded after every message during session load/streaming, keeping the IDE responsive.

### Dependencies
- **jackson-bom 2.22.1**: Bumped to fix CVE-2026-54515 in jackson-databind 2.22.0. Added a dependency-check suppression for CVE-2018-6557 (Ubuntu base-files MOTD), a false positive where OWASP matches NetBeans `org-netbeans-*-base` artifacts by the "-base" name substring.

### Documentation
- Noted that the git-tracked `Bundle.properties` source of truth lives under `src/main/resources/`.

### Housekeeping
- Version bumped to 1.14.0.

## v1.13.1 (Changes since v1.12.10)

### Features
- **Mini Assistant stop control**: Added an elapsed-time timer (e.g. `(23s)`), a spinner, and a **Stop** button to the mini dialog header. The stop button rejects pending permissions and sends `session/cancel`; it appears when processing begins and clears when the turn ends.
- **Global opencode config setup**: A chat bubble now prompts to set up a global `opencode.json`, detecting OpenCode installed via WinGet/Chocolatey. Server restart is gated: the restart safety timeout only starts after the prompt is answered, with a **Turn off this feature** option to suppress future prompts.
- **Two-line context cap**: Mini-assistant permission context is capped at two lines with middle abbreviation (`...`), so long file paths no longer grow the panel.
- **Show Diff button**: The mini-assistant permission panel now shows a **Show Diff** button once file changes finish loading asynchronously.
- **`list_projects` MCP tool**: Added a `list_projects` tool and removed the fire-and-forget build/test tools.
- **Options tooltips**: Added detailed tooltips to all Assistant options-panel controls; dropdown tooltips now render above the widget.
- **Install guidance**: The update dialog now guides the user to install the downloaded `.nbm`.
- **Chunked preamble**: The preamble is now posted in chunks with an informational bubble to avoid oversized single payloads.
- **`fs/write` opt-in**: Added an `fs/write` system property (disabled by default) and consolidated system-property names.

### Fixes
- **Permission panel deadlock**: Permission responses are now sent off the EDT.
- **WireLogger**: Made the writer chain thread-safe (`synchronized`, `OutputStreamWriter`), create parent directories before opening the log file, and fixed `{0}` parameter substitution (passing the exception as the last argument).
- **Missing Show Diff**: The mini-permission **Show Diff** button was missing and is now restored.
- **Review findings**: Fixed path-traversal, EDT violations, timer leaks, and logging issues surfaced during code review.
- **One-off bubbles**: The chat thread is cleared before showing one-off bubbles; fixed input-disabling, wobble, `fs/write`, and paperclip icon issues.
- **Stuck permission panel**: The panel is dismissed when the server crashes.
- **Bubble width**: Chat bubbles now wrap at 70% of the parent width instead of overflowing.
- **Chunked load render**: Guarded chunked session-load rendering against live deltas and flush-timer races mid-render.
- **Request logging**: Expected `fs` request rejections are logged without stack traces.
- **Diff view on corrupted streams**: The permission/stash diff view no longer crashes with `Cannot encode input data using UTF8 encoding` when the diffed content contains emoji or other astral characters. Content is now fed to the diff as UTF-8 bytes, and any residual failure falls back to a read-only monospace view of the sanitized content.

### Improvements
- **Non-blocking requests**: `sendRequest`/`sendNotification` no longer block the caller thread, preventing EDT deadlocks when pipe buffers fill.
- **OpenCode version**: Updated OpenCode from 1.17.17 to 1.18.15.
- **Preamble tidy-up**: Formatted the opencode preamble and removed redundant message separators.

### UI
- **Theme**: Collapsed activity/tool headers now use the `secondary2` theme color; stash-diff icons were tweaked.
- **Layout**: Improved model/agent configuration panel layout, removed dead `modelLabel`, and fixed a status-bar layout loop.
- **Strings**: Externalized remaining UI strings to the bundle and kept the rocket button always visible.

### Performance
- **Session-load rendering**: Large session loads are rendered on the EDT in chunks to avoid IDE freezes.

### Dependencies
- Updated OpenCode to 1.18.15 (OpenCode model: `opencode/deepseek-v4-flash`).

### Refactoring
- **Retry removal**: Removed client-side request retry logic from `AcpProtocolClient`.
- **Imports**: Replaced fully-qualified class names with imports in managers and elsewhere.
- **ToolDataExtractor**: Moved to the `support` package (Hexagonal Architecture).
- **Cleanup**: Removed the warm-up prompt feature, refactored the global-config restart flow callbacks for clarity, and removed message separators from `preamble.md`.

### Documentation
- **QUICKSTART.md**: Replaced with a link to the interactive User Guide.
- **User Guide**: Added 7 new guide pages and a mobile-responsive stylesheet; split the Ollama guide into 4 pages; updated the global config setup flow; unified BeanBot branding in docs.
- **AGENTS.md**: Added the critical "No I/O on EDT" directive to prevent deadlocks.

### Housekeeping
- Version bumped to 1.13.1.

## v1.12.10 (Changes since v1.12.9)

### Features
- **Send to Assistant context menus**: Added right-click **💬 Send to Assistant** actions across the IDE:
  - **Editor** (`Edit` menu / editor context menu): sends the selected code or the file under the cursor.
  - **Projects/Explorer** (file node context menu): sends the selected file's path as context.
  - **Inspector window**: **Copy** copies the selected problem subtree (filename, line and description) to the clipboard as text, and **💬 Send to Assistant** pre-fills the Mini Assistant input with the same text so you can edit it before sending.
  - **Test Results window**: same **Copy** / **💬 Send to Assistant** actions on failed-test trees, backed by a shared `TreePopupSupport` helper.
- **Mini-assistant target preference**: New "Enable Mini Assistant" toggle under `Options > Assistant > Actions`. When enabled, **Send to Assistant** / **Ask Assistant** open the floating mini dialog; when disabled they route to the main sidebar instead. `AssistantTarget` centralizes the routing.
- **Append instead of overwrite**: Send to Assistant / Ask Assistant now **appends** the sent text to the input area (newline-separated) instead of replacing whatever is already there, so you can accumulate multiple selections before sending.
- **Context-menu gating**: Ask Assistant and Send to Assistant actions are now gated behind the existing "Enable context menu additions" flag, so they disappear from menus when it is turned off.
- **/compact in autocomplete**: The `/compact` slash command is now listed in the plugin's local autocomplete popup (forwarded to the server as before).
- **Missing-binary install help**: When `opencode` is not found, the chat shows an OS-specific install command (`curl -fsSL https://opencode.ai/install | bash`, `npm install -g opencode-ai`, winget/choco/scoop on Windows) with a **copy** button, a **View OpenCode Setup Guide** link, and a **Restart ACP Server** button. The toolbar **Restart** button pulses and **New Session** is disabled until the server starts.
- **Thinking-level config id fix**: The thinking-level dropdown now sends the correct OpenCode config id (`effort`, category `thought_level`) instead of the hard-coded `thinking`, so selecting a thinking level actually applies server-side.

### Fixes
- **AcpRequestRouter**: Removed an unused `filePath` parameter in the disk-read fallback.
- **SessionManager**: Removed dead `sendResumeOnLoad` field and marked the required-but-unused project-open listener parameter.
- **/compact from the Mini Assistant**: The mini dialog now honors the `intercept()` result — passthrough commands like `/compact` are forwarded to the server instead of being silently consumed.
- **Mini-assistant routing**: Send/Ask-to-assistant actions are no longer gated behind the "Enable context menu additions" flag; they always route via `AssistantTarget` to the configured target.
- **Copy feedback**: The missing-binary install-command copy icon no longer sticks on the check mark after rapid clicks.
- **Button pulse**: Stopping the help/restart button pulse restores the button's original appearance instead of leaving it restyled.
- **Popup responsiveness**: Tree context-menu text is extracted on menu action, not while building the popup, avoiding EDT freezes on huge test suites.
- **Inspector hook reliability**: The Inspector context menu now retries until the tree is populated and defers `@OnStart` component-tree access to the EDT.
- **Inspector extraction**: Null ranges/descriptions and multi-node selections are handled; all selected problems are copied/sent, not just the first.
- **Stale test output**: "Send Full Output" reads the output at action time instead of at popup-build time.
- **Binary-not-found race**: The `binaryNotFound` volatile flag is published before the EDT dispatch, so the New Session button is never briefly enabled without a binary.

### Documentation
- **User Guide**: Added the interactive Twine user guide (`docs/`) with per-passage sources (`docs/passages/*.txt`), binary images (`docs/images/`), and `split.py`/`stitch.py` tooling.

### Housekeeping
- Version bumped to 1.12.10.

## v1.12.9 (Changes since v1.12.8)

### Features
- **Mercurial support**: Implemented Mercurial auto-backup support (zero-impact shelving) and deduplication for Git.
- **opencode.json init**: Added opencode.json init prompt and settings, fixed template permissions, reduced warm-up prompt.
- **Preamble rules**: Added `critical_rules.md` as pre-preamble assistant instructions.
- **Editor context menu**: Added a separator before "Ask Assistant" in the Insert Code menu.

### Fixes
- **Placeholder height**: Enforced a minimum 2-line height for `PlaceholderTextArea`.
- **Capabilities**: Disabled unsupported capabilities and avoided dropping `readyFuture`.
- **Ask Assistant**: Restored dynamic path truncation, refined ask assistant menu, and fixed ordering warnings.
- **Permission Dialog**: Fixed permission dialog layout and horizontal scrollbar clipping issues.

### UI
- **Permission dialog scrolling**: Increased permission dialog max height to minimize vertical scrolling.
- **Context truncation**: Implemented responsive start-truncation for permission dialog context path.
- **Context path**: Removed static file path truncation in permission dialog context.

### Refactoring
- **Hexagonal Architecture**: Fixed upward dependency violations by moving `PinnedMessageStore` and `ToolDataExtractor` to the `manager/` layer.

### Housekeeping
- Version bumped to 1.12.9.

## v1.12.8 (Changes since v1.12.7)

### Housekeeping
- **Tests**: Deleted test that instantiated UI components in headless mode, preventing X11 failures on CI.
- **Documentation**: Added rule to `AGENTS.md` enforcing headless test compatibility.
- Version bumped to 1.12.8.

## v1.12.7 (Changes since v1.12.6)

### Fixes
- **MiniAssistantDialog**: Fixed NPE when extracting tool context with a null tool call.

### Housekeeping
- **Tests**: Fixed intermittent test failure in `PermissionDialogManagerTest` by pausing the EDT properly.
- Version bumped to 1.12.7.

## v1.12.6 (Changes since v1.12.5)

### Features
- **Ask Assistant action**: Added new Ask Assistant menu action.

### Fixes
- **Streaming & Stop state**: Fixed EDT blocking during streaming and corrected Stop button state for internal messages.
- **Diff deduplication**: Trimmed leading and trailing whitespace before deduping diffs.

### UI
- **Text & Prompts**: UI text adjustments, updated reconnect prompts, and standardized audience.

### Refactoring
- **Imports**: Replaced inline FQCNs with imports across 12 files.

### Housekeeping
- Version bumped to 1.12.6.

## v1.12.5 (Changes since v1.12.3)

### Features
- **Theme color fallbacks**: Every `ColorKey` in `colors.json` now has explicit `dark`/`light` fallback values so colors resolve even when `UIManager` keys return `null`.
- **Permission options**: Removed the "always allow" filter in `PermissionRequestPanel` so all permission options are displayed regardless of name.
- **Preamble**: New "Environment & Session Context" section covering role (NetBeans IDE), supported languages (Java, PHP, etc.), English-only responses, concise style, tool-use guidance, and interruptibility behavior.

### Fixes
- **Permission dialog**: Resolved permission dialog rendering exceptions and concurrency issues causing hanging chat sessions.
- **sunkenBackground**: Use `Panel.background` as primary key (matches user color scheme), with `keyDark: Editor.background` for dark mode. Replaced pure white light fallback with `#ECECEC`.
- **Permission grant colors**: Restored green tones (`E8F5E9`/`2E7D32`/`4CAF50`) that were overwritten to blue in a prior commit.
- **Diff parser**: Correctly handle non-contiguous diff chunks with accurate line numbers. Each hunk is now returned as a separate `DiffPair` instead of concatenating them.
- **SessionManagerTest**: Fixed `sendRequest` mock matcher to match the new 4-arg signature (method, params, timeout, unit).

### Improvements
- **Per-request idle timeouts**: `AcpProtocolClient` now supports per-request idle timeouts tied to `lastDataTime`. Requests fail only when the connection goes silent for the budget (data in-flight resets the clock). Absolute `CompletableFuture.orTimeout()` is no longer used for session RPCs.
- **Session RPC timeouts**: All `SessionRpcClient` calls now have explicit idle timeouts: `session/list` 60s, `session/new` 60s, `session/load` 2min, `session/set_config_option` 30s.
- **session/prompt timeout**: Idle timeout is now sourced from NetBeans Options (`Tools > Options > Assistant > Session idle timeout`, default 600s/10min) instead of a hardcoded 3 minutes.
- **Stop robustness**: `MessageSender.stop()` rewritten with full null-safety on all objects, exception catching per operation, and a single `finally` block that guarantees toolbar buttons, dropdowns, and the input textarea are re-enabled even if intermediate steps throw.
- **Watchdog ordering**: Per-request idle timeouts are checked before the global connection idle timeout, so requests with custom timeouts fail individually before the entire connection is torn down.

### Documentation
- **preamble.md**: New "Environment & Session Context" section with role, languages (Java, PHP, HTML, CSS, JS, XML), English-only response requirement, concise style guide, tool-use guardrails, and interruptibility contract.
- **preamble.md**: Added "File Search" guardrail — do not use `glob` (unbounded), use `find` instead.
- **preamble.md**: Added "Only single edits at a time" rule for correct permission functioning.
- **QUICKSTART.md**: Warning to append custom text to the default preamble, not replace it. Reset button documented for restoring defaults.
- **QUICKSTART.md**: Updated sample permission config: read `*` changed to `allow`, glob changed to `deny`, webfetch to `allow`, added `websearch`.
- **AGENTS.md**: Clarified stop mechanism guarantee — must re-enable all toolbar buttons, dropdowns, and the input textarea.

### Housekeeping
- Version bumped to 1.12.5.

## v1.12.2 (Architectural Fixes)

### Fixes
- **Hexagonal Architecture**: Validated and resolved all architectural debt (upward dependency violations).
- **Session Lifecycle**: Preamble initialization now correctly uses CompletableFuture flows without blocking the EDT.
- **Diff Parser**: Completely overhauled `ToolCallDiffParser` to gracefully parse non-contiguous chunks and apply correct line number padding.
- **UI Components**: Fixed Swing EDT violations in `SlashCommandCallback` implementations and stopped runaway `javax.swing.Timer` objects to plug memory leaks.
- **Colors**: Added UIManager property fallbacks to all new permission UI colors so they behave correctly across custom NetBeans themes.

### Housekeeping
- Version bumped to 1.12.2.
## v1.12.1 (Hotfix)

### Fixes
- **ToolCallDiffParser**: Deduplicate identical file changes in tool call diffs to prevent the same hunk from appearing multiple times.
- **Tests**: Resolved test failures in `ToolCallDiffParserTest` and `TokenUsageDialogTest` caused by missing bundle keys and deduplication bugs.

### Refactoring
- **UI**: Removed redundant deduplication logic in the UI layer since it is now handled centrally by the parser.

## v1.12.0 (Changes since v1.11.3)


### Features
- **Help Icon Flash**: Doubled help icon flash duration and persist hide on click.
- **NBM Signing**: Added sign-nbm profile for self-signed NBM signing.
- **Permission request diffs**: Permission dialogs now render file changes inline using a unified diff view, extracting `oldString`/`newString` from arguments or raw `diff` outputs. Files are listed with status icons.
- **Pre-preamble config confirm**: Added a slide-in bottom panel for model and thinking-level selection prior to creating a session, featuring a wobble animation for attention.
- **HTML export**: New self-contained HTML export option alongside existing Markdown.
  Export button shows a MarkDown/HTML popup menu. HTML export includes base64-embedded
  SVG icons, inline CSS matching theme colors, Flexmark markdown rendering, and
  collapsible activity/tool/thought panels (folded by default). Custom user icons
  are embedded as base64 data URLs. Bubbles use 80% width for a sidebar-like appearance.
  User icon is displayed inside the bubble header.
- **Show all & export dialog**: When messages are trimmed, export prompts with
  "Export displayed messages" vs "Show all & export messages". The latter triggers
  `loadSession()` to reload all messages before exporting.
- **Show all messages reload**: The "Show all messages" button now triggers an implicit
  `loadSession()` to bring back trimmed messages, instead of requiring a manual reload.
- **Mini assistant panel**: New floating mini assistant dialog (`MiniAssistantDialog`)
  with keyboard navigation (PgUp/PgDn or Cmd+Left/Right to scroll bubbles),
  Cmd+C to copy code blocks, Cmd+L to toggle main assistant, and Cmd+Alt+L to
  toggle the mini assistant. Includes a stream log area showing real-time response
  updates, and a spinner during processing.

### Fixes
- **Connection timeout during permission**: The ACP connection idle timeout is now skipped while a permission dialog is open, preventing the connection from dropping while waiting for user approval.
- **Config combo lock**: Dropdowns for model and thinking level are locked during the config-confirm phase to prevent SSE from overwriting user selections.
- **Slash command UI transitions**: Fixed button states not re-enabling properly after a slash command like `/title` completes, by adding `onAsyncSendStarted` and `onAsyncSendCompleted` lifecycle hooks.
- **HTML export page colors**: Replaced `theme.sunkenBackground()` with explicit colors
  (`#ffffff` light / `#1e1f22` dark) to prevent black background with light text.
- **HTML export segment headers**: Replaced `theme.base2()` with explicit colors
  (`#f0f0f0` light / `#2b2d31` dark) for readable header backgrounds.
- **Overwrite confirmation**: Added missing `MSG_OverwriteConfirm` bundle key so the
  file overwrite dialog actually appears when exporting to an existing file.
- **Export tooltip**: Updated "Show all messages" tooltip to remove "(requires reload)"
  since the reload is now automatic.
- **Mini assistant singleton lifecycle**: `dispose()` now properly unregisters the
  global `KeyEventDispatcher` and resets the singleton instance, preventing stale
  dialog state after close.
- **Mini assistant off-EDT crash**: `getAssistantBubbles()` now marshals to the
  EDT when called from the keyboard dispatch thread, preventing
  `ArrayIndexOutOfBoundsException` on the Swing component tree.
- **Mini assistant ownership**: Removed `setAlwaysOnTop` so the mini assistant is
  owned by the NetBeans main frame instead of the desktop.
- **Mini assistant overlay text**: Cleaned up placeholder text and persisted dialog
  geometry across sessions.

### Improvements
- **Permission panel UI polish**: Permission requests now feature a wobble animation and a distinct warm amber/cream background color with a red border cue to stand out from the chat panel. Content is wrapped in a 300px scrollable pane.
- **Permission keyboard shortcut**: Added `Ctrl+Enter` (`Cmd+Enter` on Mac) as a shortcut to quickly "Allow" permission requests.
- **Keyboard shortcuts dialog UX polish**: Removed clashing blue background on the "Unassigned" button, stripped out blank table headers, increased edge padding, and added subtle borders around tables.
- **Dynamic shortcut resolution restored**: Fixed hardcoded assignments for "Toggle Assistant Panel", "Open Stash Diff Viewer", "Undo", and "Redo" in the shortcuts dialog to dynamically resolve from NetBeans Keymap.
- **Export reads displayed messages**: Export now reads from the UI container (what's on
  screen) rather than cached model data, keeping behavior predictable.
- **Flush timer callback**: Added `onMessagesStable` callback to `ChatThreadPanel` for
  post-reload export hooks.
- **GoToFile search persistence**: Retains search text across dialog invocations
  unless the file cache is rebuilt.
- **Mini assistant keyboard shortcuts**: Cmd+Left and Cmd+Right mapped to scroll
  bubbles on macOS; toggle shortcut dynamically resolved from keymap.
- **Mini assistant token overlay**: Shows a compact "used / total" token count
  badge while waiting for responses, polled from session context usage. Previous
  bubble stays visible during streaming instead of being replaced by a spinner.

### Refactoring
- **Logger migration**: Replaced `java.util.logging.Logger` with the custom
  `github.anandb.netbeans.support.Logger` across the entire project for consistent
  log formatting.

### Housekeeping
- Version bumped to 1.12.0.

## v1.11.3 (Changes since v1.11.2)

### UI
- **Config combos disabled during processing**: Agent, model, and thinking level
  dropdowns are now disabled while a request is being processed, preventing
  mid-request config changes that could cause inconsistent state.

### Housekeeping
- Version bumped to 1.11.3.

## v1.11.2 (Changes since v1.11.1)

### Fixes
- **Shell wildcards in Jump to File**: Glob patterns like `*.java` now find files in
  subdirectories — matching against both the relative path and the bare file name so
  `*Test*` finds all test files regardless of directory depth.
- **GPT thinking level**: Filtered out `default`/`None`/empty thinking options when
  the model already has variants that encode the thinking level. GPT models need a
  concrete reasoning effort value (`low`/`medium`/`high`) to function.
- **Model variant ordering race**: Config controls now parse model variants in a
  dedicated first pass before populating any combo boxes, ensuring the thinking-level
  dropdown always sees the complete variant list regardless of server option order.

### UI
- **Stash diff identical files**: When the left and right pane contents match, a
  centered italic "Files are identical" message is shown instead of an empty
  side-by-side diff view.

### Housekeeping
- Version bumped to 1.11.2.

## v1.11.1 (Changes since v1.11.0)

### Fixes
- **Session dropdown randomly empty**: Fixed a bug where a timed-out `session/list` request would swallow the JSON-RPC error and return an empty list, tricking the IDE into permanently wiping its cached session list. Error cases now correctly preserve the existing UI cache.
- **Aggressive request timeouts**: Reverted per-request timeout logic in `AcpProtocolClient`. Timeouts now apply purely at the connection level, preventing queued requests from being abruptly cancelled when the ACP server is busy generating long LLM responses.

### Improvements
- **Reduced ACP server load**: Reduced `SessionManager` concurrent session fetch batch size from 5 to 2 to alleviate pressure on the ACP server during startup.
- **Idle timeout increased**: Increased default ACP connection idle timeout from 300 to 600 seconds.

## v1.11.0 (Changes since v1.10.0)

### Features
- **Mercurial VCS support**: New `HgIgnoreStrategy` provides Mercurial-aware file
  discovery via `hg files` (bulk listing) and `hg status -i` (single-file check).
  Walks up parent directories to locate `.hg` directory.
- **Filesystem fallback for non-VCS projects**: New `NoVcsIgnoreStrategy` replaces
  `NoOpIgnoreStrategy` with a real filesystem walker that excludes hidden files,
  swap files (`*.swp`, `*.swo`, `*~`), and known junk directories (`target`,
  `build`, `node_modules`, `.git`, etc.).

### Improvements
- **File cache deduplication**: `FileCacheManager` switched from `CopyOnWriteArrayList`
  to `ConcurrentHashMap` keyed by absolute path for O(1) dedup across overlapping
  projects. Event handlers (`fileDeleted`/`fileRenamed`) now use path-based removal.
- **Git root detection**: `GitIgnoreStrategy` now walks up parent directories to find
  the `.git` directory and runs `git ls-files` from the repo root instead of
  `projectRoot`, fixing ignored files in nested module layouts.
- **Language resolver**: `LanguageResolver` now provides a static `EXT_TO_MIME` map
  (100+ entries), `fromMime()`, and `fromPathToMime()` methods. `StashDiffAction`
  uses the new resolver instead of an inline `mimeFor()` method.

### UI
- **Project context menu simplified**: Removed `customizeProjectAction` and
  `deleteProjectAction` from the Markdown project's logical view context menu.
- **Layer.xml**: Added empty `<folder name="Customizer"/>` for the MdProject.

### Housekeeping
- **Coding rules**: Added line length rule (≤120 chars) to AGENTS.md.
- **Dependencies**: Added `org-netbeans-modules-projectuiapi` annotation processor
  dependency to pom.xml.
- **Tests**: New `NoVcsIgnoreStrategyTest` — 267-line JUnit 5 test class covering
  file listing, swap/hidden/build exclusions, nested POM structures, path
  normalization.
- Version bumped to 1.11.0.

## v1.10.0 (Changes since v1.9.5)

### Features
- **MCP diff_stash tool**: New MCP tool `diff_stash` exposes the stash diff viewer to
  AI agents. Accepts `stashIndex` (required) and `repoDir` (optional) parameters.
  Validates stash existence via `git rev-parse --verify` before opening. Supports
  the `nb_get_tabs` MCP tool for session-aware stash diffs.
- **Stash diff toolbar icons**: Apply and Drop buttons now show Lucide-sourced icons
  (`stash_apply.svg`/`stash_drop.svg` with dark mode variants). Horizontal spacing
  between toggle buttons and lifecycle buttons increased to 32px for visual separation.
  Navigation arrows (prev/next difference) left-aligned for consistency with other toolbars.
- **Send Feedback button removed**: Removed from the toolbar — feedback can be provided
  via the project GitHub page.

### Fixes
- **Code review hardening**: All 10 findings from the adversarial code review resolved:
  - Extracted `StashDiffControl` interface in `contract/` to fix hexagonal architecture
    violation (`mcp/` → `ui/` dependency). `StashDiffToolProvider` now uses Lookup.
  - File-level "Apply this change" popup moved off EDT (now runs on `GIT_RP`).
  - MCP tool validates stash existence before opening; rejects negative/missing
    `stashIndex` with descriptive error messages.
  - `StringBuilder` replaced with `StringBuffer` in `runGit()` to prevent data races.
  - Apply/Drop buttons disable both during lifecycle operations (mutual exclusion).
  - Dedicated `LOAD_EXECUTOR` thread pool replaces `ForkJoinPool.commonPool()` for
    `loadDiffs()` — prevents common pool starvation across the JVM.
  - Temp file cleanup uses `Files.deleteIfExists()` instead of silent `File.delete()`.
  - Warning dialog shown when stash has no changes or fails to load.
- **Native git CLI for stash apply/drop**: Switched from JGit to native `git stash
  apply`/`git stash drop` to avoid `IllegalArgumentException` when
  `merge.conflictstyle=zdiff3` is set. Also adds a separate `READER_RP` to prevent
  `RequestProcessor` deadlock when `runGit()` is called from within a `GIT_RP` task.
- **ShortcutUtils filesystem fallback**: Resolves shortcuts registered via layer.xml
  shadow files that the Keymap API doesn't pick up. Scans the `Shortcuts` folder for
  `.shadow` files matching action IDs and parses NetBeans notation (D=Ctrl, S=Shift,
  A=Alt, M=Meta) into human-readable strings.

### Improvements
- **Stash diff viewer UI polish**: Toolbar buttons use icon+text with proper disabled
  appearance. Navigation bar aligned left. Removed Send Feedback button.

### Documentation
- Updated QUICKSTART.md with experiments section and `/compact` documentation.
- Added troubleshooting note for blank sidebar after dock rearrange.

### Housekeeping
- Version bumped to 1.10.0.

## v1.9.5 (Changes since v1.9.4)

### Features
- **Jump to file dialog**: Custom file search dialog with case-insensitive filename
  prefix and path substring matching across all open projects. Builds an in-memory
  file cache at startup, respects `.gitignore` via `git ls-files` for Git projects,
  and updates incrementally via filesystem watchers. Shows indexing status with
  auto-refresh on completion. Extensible VCS strategy (Mercurial/SVN stubs ready).
  Assignable keyboard shortcut via Keymap (default shortcut mapped to `Ctrl + Alt + J` / `Cmd + Option + J`).
- **Navigate > Jump to file menu item**: Added a menu item under the main Navigate menu to trigger the Jump to File action.
- **Actions section in Options**: New "Actions" section in Options > Assistant with
  three toggles (all enabled by default): Enable Sort Lines and Minify, Enable Stash
  Diff, Enable Jump to file. Disabling an action immediately hides/disables it.
- **Markdown project properties**: Right-click a Markdown Project → Properties → Ignored Files
  tab. Add patterns like `node_modules`, `dist/`, `*.log` to hide files from the project tree.
  Patterns persist in `.mdproject-ignore` in the project root.
- **Disabled toolbar icons**: All toolbar buttons now use `ImageUtilities.createDisabledIcon`
  for a proper disabled appearance instead of Swing's default gray overlay.
- **Search Web added to Keymap**: Search Web action is now assignable via
  Tools > Options > Keymap, alongside Jump to file.

### Fixes
- **Token Stats dialog "Current Project" detection fixed**: The "Current Project" option
  was always disabled because `ProjectContext` was looked up directly via
  `Lookup.getDefault().lookup()` instead of through the registered `PlatformBridge`.
  Now correctly detects open projects and an active session before enabling the option.
  Defaults to "All Projects" when unavailable.
- **Token Stats dialog form layout**: Replaced `BoxLayout` with single-row `GridBagLayout`
  so the Days spinner, Model combo, Project combo, and Refresh button resize correctly
  when the dialog auto-sizes after fetching data.
- **MCP tool renamed**: `get_opened_files` renamed to `get_tabs` for clarity.
- **Attachment, Reload, Export disabled without session**: These toolbar buttons now
  correctly follow the session state — disabled when no project or session is active,
  matching the existing `hideBtn`, `renameSessionBtn`, etc.
- **Edit tool no-ops suppressed**: Identical oldString/newString tool calls no longer
  display a pointless "No changes to apply" bubble in chat.
- **Stash Diff disabled tooltip**: When Stash Diff is disabled in Options, the toolbar
  button tooltip now shows "Stash Diff is disabled. Enable in Assistant Settings."
- **Keyboard shortcut resolution via Keymap**: Replaced fragile reflection-based `KeyStrokeUtils`
  lookup with the standard NetBeans Keymap API using the correct hyphenated action format
  (e.g., `github-anandb-netbeans-ui-NewSessionAction`) to successfully resolve both system and
  user-assigned overrides. Handled formatting dynamically so they render as standard, spacing-friendly
  UI shortcuts (`Ctrl + Key` or `Cmd + Key` on macOS).
- **GoToFileDialog glob pattern support**: File search now accepts glob patterns
  (`*`, `?`, `[...]`, `{a,b}`) via `PathMatcher`, with dynamic dialog width sizing
  and arrow key wrap-around.
- **Assistant Options spinner truncation**: Configured the `Session Idle Timeout` and
  `Max Displayed Messages` spinners in the Options panel to request `4` columns in their internal
  text fields rather than using hardcoded bounds, preventing value truncation on certain themes.
- **Hide editor context menu additions**: When the "Enable context menu additions" checkbox is
  unchecked in the Assistant Settings tab, the right-click menu items (Search Web, Minify,
  Sort Lines Ascending, Sort Lines Descending) are now hidden by implementing `Presenter.Popup`
  on their action classes and returning an invisible menu item. Explicitly specified `lazy = false`
  in `@ActionRegistration` for these actions to resolve compiler warnings.
- **GoToFileDialog architectural fix**: Resolved `ui/` → `manager/` violation by accessing
  `FileCacheQuery` via `Lookup.getDefault().lookup()` instead of direct `FileCacheManager.getDefault()`.
  Stopped `debounceTimer` in `removeNotify()` to prevent memory leaks. Replaced `APPLICATION_MODAL`
  with `MODELESS` so the dialog doesn't block the entire IDE.
- **GoToFileDialog cell renderer reuse**: Switched from creating new JPanel/JLabels on every
  render call to a pre-built `FileItemRenderer` component, eliminating excessive allocations
  during search.
- **Duplicate shortcut methods extracted**: `resolveShortcut()` and `formatKeyStroke()` were
  duplicated across `ACPOptionsPanel` and `KeyboardShortcutsDialog`. Extracted to new
  `support/ShortcutUtils` utility class with unit tests.
- **GitIgnoreStrategy stdout drain**: Added `proc.getInputStream().readAllBytes()` after
  `waitFor()` in `isIgnored()` to prevent pipe buffer deadlock.
- **FileCacheManager dead cache removed**: Removed unused `projectNameCache` field that was
  written but never read.
- **TokenUsageDialog simplified**: Made non-modal, removed unused model combo box (stats now
  always use `--models` without filtering), added unit tests for `parseStatsRow` and
  `convertStatsToHtml`. Improved progress bar row parsing with non-ASCII detection.
- **Rocketship toolbar button**: Added `AttentionButton` with SVG rocketship icon (light/dark
  variants) to the left of the attachment icon, providing quick access to assistant attention.

### Housekeeping
- Version bumped to 1.9.5.
- Added `ShortcutUtilsTest` and `TokenUsageDialogTest`.
- Added `DefaultPlatformBridge` support for project token stats context.

## v1.9.4 (Changes since v1.9.3)

### Features
- **Search Web editor context menu**: Right-click selected text in any editor and
  choose "Search Web" to open a Google search URL via the browser configured in
  NetBeans General Options. If Firefox is configured, uses `firefox --search`.
  Falls back to the word under the cursor when no text is selected.

### Fixes
- **Sidebar blank on dock rearrange**: When the dock is rearranged, the scroll pane's
  viewport backing store could go stale because the `componentResized` handler only
  updated bounds without forcing a full re-layout+repaint. Added explicit
  `scrollPane.revalidate()` + `scrollPane.repaint()` in the `layeredPane` resize
  listener to force the viewport to refresh on every resize.
- **Session dropdown out of sync after archive**: Archiving a session auto-selected a
  fallback session in the chat panel but left the `JComboBox` displaying the wrong
  entry (first item or blank). Now syncs `sessionDropdown.setSelectedItem(fallback)`
  before `loadSession()` and in `onSessionLoaded()` as a belt-and-suspenders guard.
- **Failed edit tool calls displayed as error bubbles**: When the AI's edit tool call
  failed with "Could not find oldString in the file", the failure message appeared as
  a tool bubble in the chat. Now silently skipped — the agent retries on its own.

### Housekeeping
- Version bumped to 1.9.4-SNAPSHOT.

## v1.9.3 (Changes since v1.9.2)

### Features
- **Binary-not-found state**: When the `opencode` binary is not installed or not on
  PATH, all toolbar buttons are disabled except "Restart ACP Server". A warning
  message is shown in the chat panel and status bar. State is cleared automatically
  on successful server restart. Proactive check at startup prevents futile server
  start attempts. Added `BinaryResolver.isAvailable()` non-throwing check and
  `AssistantTopComponent.setBinaryNotFoundState()` for centralized state management.

### Fixes
- **Conversation export uses structured markdown**: Extracted `ConversationExporter`
  with YAML frontmatter, role headers, fenced tool blocks, and clean blockquotes.
  Fixes export skipping merged tool/thought bubbles — ToolSegment data is now
  properly included in the output.
- **Input area font fixed**: Uses chat bubble font size + 2, plain style, 3 rows
  — no longer inherits a hardcoded font that broke styling.
- **Archive-last-session input disable**: When the last visible session is archived,
  the input area now correctly auto-selects a non-archived fallback session instead
  of leaving the user with a disabled input.
- **Exception cause chain unwrapped**: Error messages now display the root cause
  message instead of wrapped `CompletionException` text.
- **IllegalComponentStateException guard**: `MessageBubble` hover check now guards
  against `IllegalComponentStateException` when the component is not showing.
- **Help button flash only on install/upgrade**: The flashing help button on startup
  was gated by a `helpFlashPending` preference set only on version changes — no
  more distracting flash on every IDE launch.
- **Project open events replayed on late listener registration**: If `OpenProjects`
  fires between `ACPProjectManager.start()` and `SessionManager` registration,
  the event is dropped → empty session dropdown. Now replays open events when
  `setProjectOpenListener` is called, so no events are missed.
- **Stash icon transparency fixed**: Dark mode stash icon no longer loses transparency.
- **Dark mode icon contrast**: Brightened currency icon fills and darkened emblem
  details for legibility; `getThemeAwareName` now handles `.png` extensions for
  `stash_dark.png`.
- **TokenUsageDialog scrolls to top after refresh**: Nested `invokeLater` ensures
  the progress scroll resets after dialog resize settles.
- **Stop button width**: Widened to 100px to prevent text truncation in some themes.

### Improvements
- **ObjectMapper made static final across 12 classes**: Replaced per-class
  `ObjectMapper` instances with `MapperSupplier` reuse — reduces memory footprint
  and ensures consistent configuration.
- **Hover duration increased**: Message bubble hover buttons (copy/pin) stay visible
  50% longer (500ms → 750ms) for easier interaction.

### Refactoring
- **PasteCallback extracted to contract layer**: `ImagePasteTransferHandler` inner
  type moved to `contract/PasteCallback` — removes a `ui`→`ui` dependency,
  aligning with hexagonal architecture.

### Housekeeping
- Version bumped to 1.9.3-SNAPSHOT.
- Removed duplicate `ui/Bundle.properties` (identical copy in `src/main/resources/`)
  and unused `manager/Bundle.properties` (no code references `ERR_BinaryNotFound`
  from it).
- Updated binary-not-found error message across all bundles to include
  "Click Restart ACP Server once configured".
- README minor updates.

## v1.9.2 (Changes since v1.9.1)

### Stability
- **Per-request idle timeouts replace absolute orTimeout**: `AcpProtocolClient` now tracks
  idle timeouts per pending request via `pendingRequestIdleTimeouts` map. The watchdog fails
  individual requests with `TimeoutException` when the connection is idle beyond their timeout,
  without closing the entire connection. `SessionRpcClient` passes: `session/list`=60s,
  `session/load`=120s, `session/update`=30s, `session/set_config_option`=30s idle timeout.
- **StashDiffAction.runGit()**: Rewrote to read process stdout via `RequestProcessor` daemon
  thread so `proc.waitFor(60, SECONDS)` operates as the timeout mechanism. On timeout,
  `destroyForcibly()` closes stdout, unblocking the reader. `waitFinished(1000)` called in
  both try and finally to ensure the reader exits before `sb` is read.
- **Codebase-wide stability review**: Six parallel subagent audits covered threading/EDT
  violations, resource leaks, error handling, lifecycle management, and structure. Findings
  documented in `.opencode/review.md`.

### Fixes
- **FitEditorPane layout loop fix**: Resolved a 100% CPU lockup and infinite layout loop triggered by synchronous `revalidate()` calls during HTML text wrapping. Added a `suppressRevalidate` guard during sizing and fixed the width fallback logic in `getPreferredSize()` to correctly prefer the component's own width over the parent width, terminating the oscillation.

## v1.9.1 (Changes since v1.9.0)

### Fixes
- **NPE on null message text**: `ChatThreadPanel` now guards `pm.text()` against null on both streaming
  and non-streaming paths — prevents `NullPointerException` in `String.split()` and `StringBuilder`.
- **5 potential NPE paths guarded**: Added null checks in `StrategyRegistry` (`update.update()` in
  `config_options_update`, `update.params()` in `tool_call_update`), `ToolDataExtractor`
  (`update.update().title()`), `ChatThreadPanel` (non-streaming `addSingleBubble`), and
  `CollapsibleActivityPane` (`StringBuilder.append(null)`).
- **isPlanToolCall JsonParseException**: Tightened guard to skip non-JSON text (e.g. git log
  lines like `[main abc123]`) before reaching Jackson's `readTree()`. Whitespace after `[` is
  allowed to support pretty-printed plan output. 11 unit tests added.
- **WelcomeScreen→chat transition on show-archived toggle**: Restore chat panel (auto-load the
  selected session) instead of staying stuck on the WelcomeScreen when no visible sessions had
  been showing and the archived toggle makes them visible.

### Improvements
- **Exception traces preserved in logs**: 9 catch blocks across `CollapsibleCodePane`,
  `StashDiffAction`, `BrowserUtils`, `SessionManager`, `StrategyRegistry`,
  `AcpProtocolClient`, and `UpdateCheckerService` now pass the exception to the logger
  (preserving stack trace) or log at WARN level instead of FINE/empty catch.

### Housekeeping
- Version bumped to 1.9.1

## v1.9.0 (Changes since v1.8.2)

### Features
- **Stash Diff button disabled when Git Repositories closed**: Toolbar button and
  keyboard shortcut (`Ctrl+Shift+L`) disable when the Git Repository Browser is
  not open. Uses `Presenter.Toolbar` with lifecycle-aware `addNotify`/`removeNotify`
  listener registration. Disabled icon greys out via `ImageUtilities.createDisabledIcon`.

### Fixes
- **MissingResourceException on startup**: Added `Bundle.properties` for the
  `BinaryResolver` in the support layer to prevent locale resource lookup failures.
- **Cleaner binary-not-found handling**: Server start failure due to missing
  `opencode` binary is logged as a warning without stack trace (no NetBeans
  error popups). Status message shows full actionable text.

### Improvements
- **Keyboard shortcuts dialog redesigned**: Major visual overhaul — scroll pane
  for long content, badge-style key caps (monospace, subtle background),
  alternating row colors, uppercase header styling, footnote for keymap hint,
  proper minimum size (520×320).
- **Help button always enabled**: Quickstart guide button works regardless of
  session state.
- **Stash Diff disabled icon**: Button greys out when disabled.
- **Restart icon stroke**: Lightning bolt icon has white/black stroke for
  better visibility on all backgrounds.
- **Dark mode file icon**: Added `file_dark.svg` for white file listing icon
  in dark themes.
- **Unused icon removed**: Deleted `archive_dark.svg` (unused — archive icon is
  SVG-based with built-in dark variant pattern).

### Housekeeping
- Version bumped to 1.9.0
- Removed `<system>` tag wrapper from preamble.md, OpenCode complained of prompt injection attack.
- Import cleanup in StashDiffAction (16+ missing imports added, 30+ FQN references replaced)
- Added DESIGN.md with architectural documentation
- QUICKSTART.md updated

## v1.8.2 (Changes since v1.8.1)

### Features
- **Stash Diff viewer**: Select a stash in the NetBeans Git Repository Browser
  and press `Ctrl+Shift+L` (assignable in Keymap) to open a side-by-side diff
  viewer. Shows a file list on the left, diff view on the right, with toolbar
  buttons to toggle between "To Base", "To HEAD", and "To Working Tree". Full
  file contents are shown (not just hunks). Navigates differences with `Ctrl+,`
  / `Ctrl+.` or the ▴/▾ triangle buttons. Syntax highlighting is applied based
  on file extension. Right-click any file to "Apply this change" individually
  from the stash.
  - **To Base** (default): Shows stash parent commit vs stash content, equivalent
    to `git stash show -p`. Left panel header shows `Base (short-hash)`.
  - **To HEAD**: Simulates 3-way merge of stash into current HEAD via
    `git merge-file`. Shows merge result with conflict markers inline.
    Conflict indicator displays "Conflict" in red on the right panel label.
  - **To Working Tree**: Simulates 3-way merge of stash into working tree.
    Left panel shows actual working tree status ("Unchanged in tree" or
    "Modified in tree") instead of stash metadata.
  - **Git toolbar button**: "Diff Stash" button added to the Git toolbar
    (position 510, after Diff). Custom SVG/PNG icons with light and dark
    variants. Two-line tooltip explains that a stash must be selected first.
  - **Non-persistent tab**: Stash diff tab no longer persists across IDE
    restarts (prevents blank tab on reopen).
  - **Dynamic left panel sizing**: File list width computed from longest file
    name and toolbar preferred width.
- **Chat Font Size setting**: New combo in Options > Assistant > Appearance.
  Options: Inherited (default, uses theme font size − 2), 10, 11, 12, 13, 14,
  16. Takes effect immediately.
- **Keyboard shortcuts dialog updated**: Added "Assistant" section (Ctrl+L),
  "Stash Diff" section with Ctrl+Shift+L, and Sort Lines/Minify JSON to
  the assignable shortcuts list.
- **Icon size options expanded**: Added sizes 36 and 40 to the Toolbar Icon
  Size dropdown (now 16/24/28/32/36/40/48).
- **Tooltips above buttons**: All toolbar button tooltips now appear above
  the icon instead of below, preventing clipping at the bottom of the panel.
- **Sidebar always opens on startup**: The assistant panel now opens on every
  IDE startup (not just after version changes).

### Fixes
- **Blank sidebar on dock position change**: Moving the sidebar from right to
  left (or vice versa) no longer leaves a blank panel. `addNotify()` now
  forces layout recalculation on `mainSplitPane` and validates the hierarchy.
- **Stash diff file list now shows correct files**: Changed from `git diff`
  to `git stash show --name-status` to correctly list files in each stash
  instead of comparing to the current working tree.
- **Stash diff font uses editor monospace font**: Diff viewer now uses
  `IconResourceManager.getMonospaceFont()` (same monospace font as the rest
  of the application) instead of a hardcoded font.
- **Appearance section size increased**: Preview panel size increased from
  320×120 to 380×160, icon preview label from 80×80 to 100×100, and icon
  scale from 72×72 to 96×96 to prevent text/label overlap.
- **Forget/remember icon padding**: Tightened SVG viewBox on forget and
  remember icons to remove excess padding around the icon content.

### Housekeeping
- **AGENTS.md updated**: Added "Ctrl+L Toggle / Shortcut Registration (DO NOT
  BREAK)" section documenting the exact working configuration of annotations,
  layer.xml, ToggleAssistantAction, and toggleVisibility.
- **Documentation reorganized**: Moved "Known Issues" from README to QUICKSTART.
  Removed "Breaking Changes and Alerts" section, folded entries into
  Troubleshooting table.

## v1.8.1 (Changes since v1.8.0)

### Fixes
- **Blank sidebar after auto-hide**: `addNotify()` in `AssistantTopComponent`
  and `ChatThreadPanel` now force `revalidate()` + `repaint()` after a
  hide/show cycle, preventing the panel from staying blank when reopened.
- **Input area cleared when all projects close**: Added `onAllProjectsClosed()`
  callback to `SessionListener` contract. When the last open project is closed,
  the input area is cleared — no stale project context remains.

### Housekeeping
- **Unused icons removed**: `stop.svg`, `stop_dark.svg`, `tick.svg`, `tick_dark.svg`
  deleted.

## v1.8.0 (Changes since v1.7.6)

### Housekeeping
- **Dead code cleanup**: Removed `CommandBuilder` (unused builder — production
  builds `CommandLine` directly), `ui/vm/` and `ui/spec/` packages (10 files
  from the planned swingtree DSL migration — never wired into live UI),
  `handleToolThoughtContent` dead method in `MessageBubble`, `table()` dead
  method in `KeyboardShortcutsDialog`, unused `preambleLabel` field in
  `ACPOptionsPanel`, and unused `sessionDropdownHandler`/`inputHandler` fields
  in `AssistantTopComponent` (kept alive by listener registrations). Removed
  corresponding test class `ACPCommandBuilderTest`. Total 611 lines removed.
- **Update checker now purely scheduled**: `start()` schedules `runCheckCycle`
  instead of `runStartupCheck` — no immediate check at IDE startup. First check
  respects the stored schedule (from `onInstallOrUpgrade()` or the previous
  cycle). Removed `runStartupCheck()` method.
- **Hover button fix for assistant bubbles**: When mouse exits a child button
  (copy/pin) directly into the editor area, buttons now correctly hide. Added
  `mouseExited` listeners on child buttons with `SwingUtilities.invokeLater` +
  `isMouseInsideComponent` re-check.

## v1.7.6 (Changes since v1.7.5)

### Fixes
- **Streamed assistant bubbles missing messageId**: `ChatThreadPanel` stream
  timer path did not populate `currentSessionId` before creating assistant
  bubbles, causing pin button lookups to fail. Session ID is now captured
  before each flush and passed to `addSingleBubble`.
- **Automatic update check never running**: The startup update check was gated
  behind an environment variable `ACP_CHECK_UPDATES_ON_STARTUP` that is almost
  never set in production. This meant the startup check never ran, and the
  periodic loop slept 16–24 hours before the first check. Removed the env var
  gate — startup check now runs whenever the "Check for Updates" preference
  is enabled.
- **Critical: MCP thread pool starvation on `get_opened_files`**:
  `EditorToolProvider.get_opened_files` previously posted to EDT then blocked
  with `future.get(5s)`. If EDT was busy streaming, all 20 MCP pool threads
  piled up → cascading timeouts. Now runs entirely off-EDT
  (`EditorRegistry.componentList()` + `NbEditorUtilities.getFileObject()` are
  safe from any thread).
- **Critical: 5 unchecked `Lookup.getDefault().lookup()` sites**:
  `ChatLayoutBuilder` (8 calls), `ComponentLifecycleHandler` (3 field inits),
  `DefaultPlatformBridge` (2 getters), `WelcomeScreen` (static field) —
  any missing service caused cascading NPEs. All now null-guarded with
  `STATUS_ServiceUnavailable` UI feedback or logged warnings.
- **Path traversal via symlink in `open_file_at_line`**: Non-canonical
  `startsWith(projectDir)` allowed `../../etc/passwd` and symlink escapes.
  Now compares canonical file path against canonical project directories.
- **Arbitrary file read in `fs/readTextFile`**: `AcpRequestRouter` accepted
  any `filePath` from the server with zero validation. Now restricted to
  open-project boundaries via canonical-path check.
- **`rename_session` returned success before rename executed**: Removed
  EDT wrapper — `renameSession()` is pure local data (no server call), runs
  synchronously on the caller thread.
- **Null rpcClient in `initializeProtocol`**: `rpcClient.get()` could be null
  in a narrow race window during startup. Now captured and null-checked with
  a descriptive failure.
- **Exception messages leaked to MCP/ACP clients**: 5 sites in `MessageServlet`,
  `AcpRequestRouter`, and `EditorToolProvider` sent `e.getMessage()` in error
  responses. Now return generic messages; full details logged server-side.
- **MCP auth token logged in plaintext**: `McpManager` logged the full MCP URL
  including `?token=xxx` at INFO level. Token now redacted as `token=REDACTED`.
- **`--add-opens java.base/java.net=ALL-UNNAMED`**: Added to surefire config so
  NetBeans `ProxyURLStreamHandlerFactory` can reflect into `URL.handler` under
  Java 17+ module system (removes SEVERE stack trace from every test run).
- **Forget/remember not trimming displayed bubbles**: `setKeepOlderMessages(false)`
  previously fired on every 300 ms idle gap during a live turn, so the model's
  1-3 s mid-turn pauses (especially after tool calls) prematurely converted the
  streaming `JTextArea` to `FitEditorPane`. Late chunks then re-rendered the
  full HTML on every tick → flashing. The timer is now gated on
  `SessionLifecycleHandler.isTurnEnded()`; it restarts instead of firing while
  the turn is still live. End-of-turn paths (SSE `responding_finished` /
  `end_turn` / `available_commands_update`, RPC completion, session load) set
  the flag before invoking `restartFlushTimer()`, so the fire condition is
  unchanged for them.
- **Forget/remember not trimming displayed bubbles**: `setKeepOlderMessages(false)`
  only flipped a flag — already-rendered bubbles beyond `MAX_MESSAGES` stayed
  on screen until a future `addMessage`/`setMessages` tick tripped
  `trimMessages()`. Forgetting now trims + revalidates + re-snaps scroll
  synchronously.
- **Missing `LBL_EchoInput` resource**: Options panel threw
  `MissingResourceException` when opened because the code looked up
  `LBL_EchoInput` but the bundle had `LBL_EchoUserInput`. The bundle key was
  renamed to match the lookup.

### Features
- **Configurable toolbar icon size**: Toolbar, status bar, and inline action
  button icons (gear, filter, paperclip, rocket/signup, archive, show/hide,
  expand/collapse, remember/forget, help, feedback, keyboard shortcuts, new
  session, rename, reload, export, restart) are now sized dynamically from a
  single preference — Options > Assistant > Appearance > Toolbar Icon Size.
  Choices: 16 (XS), 24 (S), 28 (M), 32 (L), 48 (XL). Default is 32. Cached
  via volatile + `PreferenceChangeListener` per AGENTS.md hot-path rules.
  Requires IDE restart to take full effect.
- **Per-session pinned message keys**: Pin state is now stored under
  `session/{sessionId}/pinned` keys instead of a flat `message/{msgId}/pinned`
  namespace. Prevents cross-session pin bleed when the same message ID appears
  in multiple sessions.
- **Pinned messages survive session reload/load**: `ChatThreadPanel` buffers
  seen message IDs during streaming and re-applies pin state after
  `setMessages()` completes. Stale pinned references (messages no longer in
  the session) are cleaned up automatically with an INFO log.
- **Configurable Max Displayed Messages preference**: The maximum number of visible
  message bubbles (previously hardcoded to 100) is now a NetBeans preference —
  Options > Assistant > Chat Behavior > Max Displayed Messages, range 10–100, default
  100, step 5. Stored under `PreferenceKeys.MAX_MESSAGES` and read live via
  `PluginSettings.getMaxMessages()` (cached volatile + listener, per AGENTS.md
  hot-path rules). Edits take effect immediately without restarting the IDE.
- **Updates section in Options panel**: "Check for Updates" was previously
  bundled inside the Assistant Service section. It now lives in its own
  "Updates" section with a dedicated header for clearer grouping.
- **Preamble text area grows with Options window**: The preamble text area was
  pinned to a fixed vertical weight and surrounded by a bottom spacer that
  competed for leftover space. The bottom-most layout is now Appearance →
  Preamble scroll (`weighty=1.0`, `BOTH`), so resizing the Options window
  taller grants all extra space to the preamble. Appearance section moved
  above the preamble so the preamble sits bottom-most.
- **Options panel layout with bordered sections**: Options panel now uses
  titled borders (etched) for each section: Assistant Service, Updates,
  Chat Behavior, Appearance, and Session Preamble. Layout switched from
  GridBagLayout to BoxLayout with vertical stacking. Icon preview shows
  in its own "User Icon Preview" bordered panel to the right of the
  Appearance section. Spinboxes for Session Idle Timeout and Max Displayed Messages
  have consistent 80px width.
- **Pin messages in chat**: Assistant messages can now be pinned to prevent
  them from being removed when "hide older messages" is active. Bubbles show
  a pin button next to the copy button on hover; pinned messages show a
  pushpin icon always. Pin state persists across IDE restarts via
  NbPreferences. Pinned messages never count toward the max-messages cap —
  they are always retained regardless of the trim threshold.
- **Copy individual activity-pane segments**: When tool and thought messages
  are merged into an activity pane, each segment header now shows a copy
  button on hover that copies just that segment's content.

### Housekeeping
- **Removed pinning support for user messages**: Pinning now only applies to
  assistant messages (which always have a server-assigned `messageId`). User
  message pin button and hover overlay removed; avatar retains copy-to-input
  behavior via `MessageCopyMouseAdapter`. Simplifies pin state management and
  removes the need for client-generated GUID workarounds.
- **Dead code cleanup**: Removed `support/JsonFields.java` (22 unused JSON
  field name constants) and 4 unused preference key constants from
  `PreferenceKeys.java` (`ECHO_USER_INPUT`, `COMBINE_TOOL_THOUGHT`,
  `DIVIDER_POSITION`, `PINNED_MESSAGES`).
- **Forget/remember icon replaced**: The vault icon was replaced with a
  chat-bubble icon (`show_all.svg`/`show_all_dark.svg`) for both remember and
  forget states, providing a clearer visual metaphor for message visibility
  toggling.
- **Hexagonal arch violations resolved (2 remaining exceptions eliminated)**:
  Extracted `contract/UpdateCheckerControl` interface — `ACPStartup` now uses
  `Lookup.getDefault().lookup()` instead of `UpdateCheckerService.getInstance()`;
  extracted `support/ImagePasteIoProcessor` — `ACPShutdown` no longer imports
  from `ui/` layer. Both exceptions removed from AGENTS.md known-violations list.
- **DSL migration scaffolding**: Added `ui/spec/`, `ui/vm/`, `ui/platform/`
  packages (view-models, spec builders, platform-bridge interfaces); no
  swingtree dependency yet. Quarantine tags (`DSL-LEAF` on 21 view/builder/
  renderer classes, `DSL-CONTROLLER` on 11 timer/dispatcher classes) name the
  migration target spec and what stays imperative. `ChatLayoutRefs` seam
  introduced as an immutable bundle of constructed components. Version
  bumped to 1.7.6. See `MIGRATION.md` for the adoption gate and
  per-file migration order.
- **Phase 4 PlatformBridge call-site migration**: 13 `ui/` files, ~70 call
  sites routed through `PlatformBridge.SessionService` / `ProcessService` /
  `ProjectContext`. Zero `Lookup.getDefault().lookup(SessionControl|ProcessControl.class)`
  and zero `ACPProjectManager.getInstance()` remain outside the `platform/`
  bridge impl. `NbPreferences` / `NbBundle` migration deferred (tracked in
  `MIGRATION.md`) — those have hot-path caching considerations.

## v1.7.5 (Changes since v1.7.4)

### Fixes
- **Session hijack on project close**: When a project closed and removed its session from the dropdown, `onSessionListUpdated` blindly selected the most recently updated session from *any* project. Now it prefers a session from the same project as the last active directory — prevents silently switching to a different project's session.
- **Chat panel not filling IDE height**: Moved the resize listener from `ChatThreadPanel` to the `layeredPane` itself. The scroll pane now gets correct bounds the instant the `BorderLayout` sizes the layered pane, eliminating the `(0,0,0,0)` window that caused intermittent collapsed chat area.
- **SessionManager.loadSession wrong cwd**: Changed fallback from `System.getProperty("user.dir")` (JVM working dir, often an unrelated project) to `lastProjectDir` when the session's directory isn't found in the cache — prevents loading a session with the wrong project context.

### Dependencies
- **Jackson BOM 2.18.6 → 2.22.0**: Fixes 9 CVEs (3 HIGH — PolymorphicTypeValidator bypass, array subtype bypass, nesting depth DoS).
- **Jetty 11.0.26 → 12.1.10**: Migrated from EOL 11.x to the current 12.x (ee10) line. Replaced `jetty-servlet` with `jetty-ee10-servlet`. Fixes 2 CVEs on the 11.x line (MadeYouReset HTTP/2 DoS, URI parsing differential) and restores active security patch support.

### Housekeeping
- **NOTES.md renamed to CHANGELOG.md**: Standard changelog naming convention.

## v1.7.4 (Changes since v1.7.3)

### Fixes
- **Stale sessions in dropdown after project close**: `ACPProjectManager.syncActiveProject()` now updates `currentProjects` **before** calling close/open listeners, so `refreshSessions()` in `handleProjectClosed` sees the correct (reduced) project list and excludes the closed project's sessions from the dropdown. Previously it was updated after listeners, causing stale project data in session queries.
- **Stale `lastProjectDir` after last project closed**: `handleProjectClosed` resets `lastProjectDir` to `""` when no open projects remain, preventing a stale directory path from matching a future project close event and incorrectly triggering `closeSession()`.

## v1.7.3 (Changes since v1.7.2)

**BREAKING CHANGE** OpenCode Upstream Changes 1.17.9+ (ACP Next Promotion)
- Promoted ACP Next Implementation: The experimental OPENCODE_ACP_NEXT feature flag has been removed, and the "next" implementation
  of the Agent Client Protocol (ACP) is now the default behavior for all users.
- Decoupled Model Variants: The session/load configuration payload has been restructured. Previously, model variants
  (such as thinking effort levels) were combined with base models inside the single model config option.
- New thought_level Config Option: Effort levels and variants are now isolated into their own dedicated thought_level
  config option (identified as effort). The available options for this field update dynamically based on the currently
  selected base model.
- Continue to use 1.7.2 or older if you have an earlier version of OpenCode.

### Features
- **Resizable input split pane**: Bottom panel replaced with `JSplitPane` so users can resize the input area vertically.
- **Determinate progress bar**: Session load progress bar is now blue and determinate (0–100) — starts at 10%, advances to 30% on ACP request, 60% on response, 100% on session loaded. Works for both new session creation and session reload.
- **Preamble context menu**: Right-click the preamble text area for "Clear" and "Reset to default" options.
- **`/title <name>` direct rename**: Passing a name argument to `/title` renames the session immediately without an AI tool call. `/title` alone (no args) still uses AI.
- **Permission dialog code preview**: Permission requests now display code diffs/patches inline. Supports `text`, `diff` (with `text`/`patch`/`oldText+newText`), rendered in `CollapsibleCodePane` with syntax highlighting. Content is scrollable with a 300px max height cap.
- **Markdown Project type**: Minimal project type for folders containing markdown notes and other text files — no build system, no source roots. Detected by a `.mdproject` marker. Use `File > New Project > Other > Markdown Project` or open any existing folder containing a `.mdproject` file. The Projects tab shows the full directory tree with OS junk and editor swap files filtered out.

### Fixes
- **Progress bar through preamble**: Progress bar now stays visible during preamble response (fixed `onPreambleDone` contract).
- **Slash commands in history**: Slash commands now appear in `Alt+Up` navigation history (`messageHistory.add` called before slash intercept).
- **`get_opened_files` scoped to project**: Editor context capture now filters to project files only, excluding phantom `/tmp/xxx` paths.
- **Mac last-line clipping**: Increased `FitEditorPane` height fudge factor (+5→+10) and streaming `JTextArea` bottom margin (4→8) to prevent clipped last line on macOS.
- **Dark/light system properties**: Color resolution now supports separate `propertyDark`/`propertyLight` keys alongside the existing `property` fallback, enabling distinct system property overrides per theme mode.
- **SVG user icon removed**: Dropped `batik-transcoder` dependency — SVG is not supported for user icons. `loadSvgIcon()` removed; SVG paths in settings show "(no preview)".
- **Streaming failsafe**: Added `sweepStreamingBubbles()` dual-source-of-truth sweep to clean up orphaned `JTextArea` instances.
- **Log noise reduction**: MCP and Strategy messages downgraded from `INFO` to `FINE`.
- **Word-granular undo**: Input area groups consecutive character inserts into word-level `CompoundEdit`s. Whitespace ends a group so each undo removes one word.
- **Mac undo (Cmd+Z/Y)**: Undo/redo registered via `InputMap`/`ActionMap` (wins over Swing default bindings) instead of `KeyListener`.
- **TTFT only on real sends**: Time-to-first-token measured from `MessageSender.sendMessage()` callback, not from reloaded messages.
- **PNG-only icon filter**: User icon file chooser filtered to `.png` only; label updated from "SVG or PNG".
- **Session load EDT freeze**: Replaced per-message `invokeLater` with recursive drain queue — each message gets its own EDT tick, paint events fire between messages, preventing 1+ second EDT lockup during 50+ message SSE burst.
- **`/title` and `rename_session` Lookup context**: Slash command handler and MCP tool now use passed Lookup context instead of global Lookup; blank sessionId guard added.
- **EditorContextCapture selection bounds**: Validates selection offsets against document length to prevent `IllegalArgumentException`.
- **`/title` invisible prompt annotation**: Title suggestion now sends prompt with `audience: assistant` annotation so it doesn't render as a user message bubble.
- **Session dropdown rename**: `onSessionRenamed` listener updates the dropdown item in-place without requiring a full session list reload.
- **Debounce timer leak**: `ChatLayoutBuilder.newSessionDebounceTimer` stopped in `removeNotify()` via `layoutBuilder.cleanup()` to prevent timer firing after component disposal.
- **McpManager.start() race**: `readyFuture.complete(null)` moved inside `synchronized(McpManager.this)` on the success path to prevent a concurrent `start()` from prematurely completing a replaced future.
- **ProcessManager cleanup**: Removed redundant `permissionHandler` field (delegated to `requestRouter`); added `@Override` to `shutdown()`.
- **Update notification branding**: Fixed notification title from "BeanBot" to "Coding Assistant".
- **UpdateCheckerService fallback**: `getInstance()` caches Lookup result and logs `SEVERE` on missing registration instead of silently creating an orphan instance.
- **MarkdownTokenizer unescape double-append**: `StringCharacterIterator`-based unescape skipped `next()` after appending the unescaped char, causing escaped chars like `\|` to emit the raw backslash plus the char instead of just the char.
- **Project template position**: Added `position="110"` attribute to new project template registration so it appears in the correct order in the New Project wizard.
- **ACPProjectManager cache**: `getAllOpenProjects()` now returns the cached `currentProjects` field (updated on project open/close events) instead of calling the slow `OpenProjects.getDefault().getOpenProjects()` API every time — eliminates EDT lag when many projects are open.
- **New session debounce**: Reduced toolbar debounce timer from 2000ms to 300ms — button now responds within a few hundred milliseconds instead of 2 seconds.
- **EditorToolProvider EDT fix**: Moved project-check loop out of `SwingUtilities.invokeLater()` so the open-file MCP tool runs the project membership check on the background thread, resolving the result before dispatching line navigation on the EDT.

### UI
- **Wait cursor**: Shows WAIT cursor while a new session is being created.
- **`rename_session` logging**: Tool now logs `sessionId` and `title` at INFO level.

### Performance
- **Caffeine caches**: Replaced manual LRU and `ConcurrentHashMap` caches with Caffeine across `ColorTheme.HEX_CACHE`, `HtmlContentPreparer.MARKDOWN_HTML_CACHE`, `HtmlContentPreparer.HTML_WRAPPER_CACHE`, and `StyleResolver.DERIVED_CACHE`. Caffeine handles concurrency, size eviction, and access-order tracking internally — eliminates external `synchronized` blocks and manual eviction logic.

### Dependencies
- **commons-text 1.13.0**: Added for `unescapeHtml4()` in `SessionManager` custom title decoding.

### Refactoring
- **`SlashCommandInterceptor`**: Switched to custom `Logger` with index-based placeholders.
- **`PluginSettings`**: Exposed `getDefaultPreamble()` for context menu reset.
- **`MockSvgLoader`**: Added for test compatibility after Batik removal.
- **Theming system extraction**: Replaced 45-field `ColorTheme` record with type-safe `ColorKey` enum + `ColorRegistry` map-based container. CSS generation extracted to `CssGenerator`. Resolution logic (property → key → fallback) moved to `ColorRegistry`. Removed 3 dead color entries from `colors.json`. Zero caller API changes — all 48+ call sites unaffected.
- **UpdateCheckerService**: Replaced raw `Thread` with `RequestProcessor` daemon. Extracted `HttpClient` to static field (reused across checks). Added `User-Agent` header to HTTP requests. Cached `NbPreferences.forModule()` in local variable. Added `cancel()` method for clean shutdown.


## v1.7.2 (Changes since v1.7.0)

### Fixes
- **MCP client abort on macOS**: Removed artificial 5,000ms minimum latency from `handleToolsCallAsync`. Tool responses now stream back immediately instead of being delayed, preventing HTTP timeout aborts (`AbortError: The operation was aborted`) from MCP clients on macOS.
- **Phantom editor context**: `EditorContextCapture` now returns `null` when no real file is open (e.g. empty editor, temp document), preventing `/tmp/xxx` paths from being sent to the AI.
- **Session race condition**: Added guarded session ID check in `displayMessage` EDT callback. If the user switches sessions between the SSE filter check and the EDT execution, late messages are silently dropped instead of appearing in the wrong session's chat panel.
- **Slash commands excluded from history**: Removed the `isForwardedSlash` guard in `MessageSender` so slash commands are recorded in navigation history alongside regular messages.
- **`session/delete` removed**: The unsupported `session/delete` method has been removed from the codebase.

### Documentation
- **Known Issues section**: Added to README documenting known limitations with nested agents and session switching during active requests.
- **Version bumps**: `pom.xml`, `README.md`, and `AGENTS.md` updated to v1.7.2.

## v1.7.0 (Changes since v1.6.1)

### Features
- **Session archiving**: Archive/unarchive sessions with toggle in toolbar; show/hide archived sessions next to session dropdown (client-side only). Right-click session dropdown for quick archive/rename/reload.
- **`/title` slash command**: Generate session titles via AI.
- **Session rename**: Rename sessions via MCP editor tool, input dialog, or right-click session dropdown.
- **History search dialog**: Searchable message history with 1024-entry store.
- **Keyboard shortcuts dialog**: Two-column layout with dynamic shortcut resolution; toggle open/close on click.
- **Toolbar customization**: 10 NetBeans action classes for toolbar buttons (assignable shortcuts, no defaults). Right-click toolbar to toggle button visibility via checkbox menu.
- **MCP resources**: Expose caveman skill as MCP resource; implement `resources/list` and `resources/read` in `MessageServlet`.
- **Resume after reconnect**: Sends invisible 'Proceed' prompt with `audience: assistant` after ACP reconnection so the agent resumes from where it left off.

### UI & Accessibility
- **Accessible components**: Added `Accessible` context to `MessageBubble`, `BaseCollapsiblePane`, `ScrollController`, and session dropdown for screen reader navigation.
- **PlaceholderTextArea implements Scrollable**: Input area starts at 2 lines, grows with content — no more hardcoded 100×100 size.
- **Group toggle icons**: `groupToggleBtn` uses `expand.svg`/`collapse.svg` instead of `+`/`-` text.
- **Mnemonics**: Added mnemonics to Go/Stop buttons.
- **History navigation**: Changed from Up/Down to Alt+Up/Alt+Down to avoid conflicts.
- **Reconnect crash details**: ACP server disconnection notification now includes exception details.
- **Tab label format**: Sidebar tab displays `model/level | Agent` with bold blue agent name.

### Performance
- **Swing rendering optimizations**: Batched `stopStreaming()` revalidates (single pass); single `invokeLater` for all messages in `setMessages()`; removed redundant `revalidate()` calls in stream flush.
- **RoundedPanel paint cache**: Cached resolved theme border color and shape across paint passes; avoid `ThemeManager` lookup and shape allocation every repaint.
- **BaseCollapsiblePane short-circuit**: `updateAppearance` skips when colors/expanded state unchanged.
- **MarkdownStyledRenderer**: Index arithmetic for `#` counting; hoisted `ThemeManager.getFont()`; shared `tableAttr` for non-header rows.
- **CollapsibleActivityPane**: `StringBuilder` for streamed text; dropped redundant `revalidate()`/`repaint()` after `JTextArea.append()`.
- **UIUtils**: Single compiled pattern for Markdown table separator rows; cached `fontStackWithActual` result.
- **HtmlContentPreparer**: Synchronised cache overflow check+clear+put; LRU cache (256 entries) for markdown→HTML.
- **TextScanner**: Limit `containsAsciiArt` scan to first 512 chars.

### Concurrency & Stability
- **Race condition fixes**: Cache `NbPreferences` reads in static volatile fields with `PreferenceChangeListener` for hot-path reads (`MessageFilterManager`, `PluginSettings`, `ToolThoughtCombiner`).
- **HtmlContentPreparer**: Synchronised cache overflow.
- **McpManager/McpServer/SessionCacheManager**: Thread safety fixes.
- **ScrollController cleanup**: Proper removal of mouse wheel listeners.
- **MCP server cleanup on failed startup**.

### Fixes
- **Memory leaks**: Stop `copyRevertTimer` in `MessageBubble.removeNotify()`; remove `MouseListener` from `HelpButtonFlash` after flash completes.
- **Activity pane toggle bug**: Fixed duplicate toggle events caused by re-adding listeners in `removeNotify()`; listeners only capture `this` and die with the component.
- **Hex architecture violation**: Replaced `ProcessManager.getInstance()` with `Lookup`-based `ProcessControl` injection in `SlashCommandInterceptor`.
- **Double bubble radius**: Increased `RoundedPanel` radius from 16 to 32 for user/assistant bubbles.
- **Newlines preserved** in user messages.
- **BubbleContentRenderer race**: Store `pendingSegmentedContent` for create-on-addNotify instead of silent no-op.
- **Page Up/Down conflicts**: Scroll blocker check moved before `isDescendingFrom()` so autocomplete popup navigation works correctly.
- **Unknown slash commands**: Fixed being sent as literal user prompts.
- **ACPOptionsPanel**: Validate executable path with inline error display.
- **Reconnect after crash**: Fixed `ProcessManager.onReady` callback being empty lambda; session now reloads and respawns correctly.
- **Crash resume guard**: Only sends Resume prompt on reconnect-after-crash, not manual restart.
- **Activity pane rendering**: Fixed deferred rendering race in `BubbleContentRenderer`.
- **Column gap**: Fixed keyboard shortcuts dialog layout.
- **Reconnect notification**: Now includes disconnection exception details.
- **TextScanner**: Lowered length threshold from 10 to 5 so short valid patterns like `"-----"` aren't rejected.
- **MessageHistory**: Added package-private constructor to skip `NbPreferences` loading in tests.
- **Toolbar popup sync**: Toolbar customization popup now rebuilds on each show so checkbox states always reflect current preferences; shared single popup instance across all buttons.

### Refactoring
- **Class extraction**: Extracted dedicated classes from monolithic components to enforce hexagonal architecture.
- **Hexagonal architecture violations fixed**: Eliminated upward dependency violations across multiple files.
- **License**: Changed from Unlicense to Apache License 2.0 across `pom.xml`, `README.md`.
- **Font family init log**: `ThemeManager` now logs font family and monospace font on first theme resolution.

## v1.6.1 (Changes since v1.6.0)

### UI Fixes
- **FitEditorPane layout loop fix**: Removed `revalidate()` scheduling in `setBounds()` that caused BoxLayout to repeatedly recompute heights, leading to high CPU usage. Also fixed `getPreferredSize()` to prefer the pane's own assigned width over parent width fallback, preventing width/height feedback loops.

## v1.6.0 (Changes since v1.5.26)

### Wayland Support
- **Image paste on Wayland**: Added `wl-paste` fallback in `ImagePasteTransferHandler` for pasting screenshots/images when AWT's `DataFlavor.imageFlavor` fails on Wayland. Probes `wl-paste --list-types` for correct MIME type detection.
- **Wayland detection**: `isWayland()` now checks `os.name` for Linux before checking `XDG_SESSION_TYPE`.
- **Missing wl-clipboard error**: Shows clear status message if `wl-paste` is not installed.

### UI Improvements
- **CWD context menu**: Right-click on the CWD label shows "Locate in System" to open the directory in the system file browser.
- **Tab label format**: Sidebar tab now displays `model (agent/level)` instead of `agent (model/level)`.
- **Activity pane streaming fix**: Deferred bubble finalization, cached markdown HTML to reduce redundant re-renders during streaming.
- **Bubble finalization timer**: Increased flush interval and reduced scroll margin to prevent premature scroll-to-bottom during streaming.
- **Text wrapping fix**: Replaced `JEditorPane` HTML with `JTextPane` StyledDocument for reliable text reflow on resize; added options toggle for combined tool/thought bubbles.
- **FitEditorPane revalidation**: Fixed empty space after width change by triggering revalidation.

### Architecture & Refactoring
- **Hexagonal architecture enforcement**: Eliminated upward dependency violations (`ui/` → `manager/` singletons). UI now accesses services via `Lookup.getDefault().lookup(SessionControl.class)` and `ProcessControl.class`.
- **Contract interfaces**: Added `SessionControl`, `SessionQuery`, `ProcessControl` interfaces in `contract/` package for cleaner dependency injection.
- **Base component extraction**: Eliminated duplicate code by extracting `BaseCollapsiblePane` and test utilities.
- **Markdown renderer extraction**: Separated `MarkdownStyledRenderer` from `ChatThreadPanel` for independent reuse.
- **Timing constants**: Centralized timing values (`STREAM_FLUSH_MS`, `AUTO_SCROLL_TOLERANCE`) in `TimingConstants` class.
- **Tool-thought combiner**: Extracted logic for merging consecutive tool/thought updates into a single accordion.

### Internationalization
- **All hardcoded strings externalized**: User-facing strings moved to `NbBundle.Messages`/`Bundle.properties` across `AssistantTopComponent`, `MessageBubble`, `CollapsibleToolPane`, `WelcomeScreen`.

### Reliability
- **Timer cleanup**: Stopped leaked `javax.swing.Timer` instances in `removeNotify()` to prevent memory leaks.
- **Idle clamp**: `McpServer` connector idle timeout clamped to minimum 30s.
- **isDisplayable guards**: Added checks before UI operations to prevent exceptions on disposed components.
- **Process leak fix**: Cleaned up leaked process on startup failure, early return on write failure.
- **DCL fix**: Corrected double-checked locking in `ProcessManager.getInstance()`.

### Documentation
- **README accuracy**: Fixed manager/ file count (11→10), removed fabricated `beanbot.sessionPromptTimeout` property, corrected color properties count (31→33).
- **QUICKSTART update**: Added wl-clipboard prerequisite for Wayland image paste support.
- **AGENTS.md learnings**: Added critical architectural decisions and known violations to agent instructions.

## v1.5.26 (Changes since v1.5.25)

### Reliability & Message Handling
- **Null-safety for `session/update` processing**: Fixed NPE when server sends a `session/update` notification with a missing or unmapped `sessionUpdate` field. `SessionUpdate.type()`, `SessionLifecycleHandler.onSessionUpdate`, and `StrategyRegistry.reClassify` now guard against null `UpdateData.type` and null `update.update()`, preventing the entire notification from being silently dropped.
- **Watchdog alive on outbound writes**: `AcpProtocolClient.sendRequest` and `sendNotification` call `touch()` after every write so the idle watchdog resets its timer on outbound traffic. Prevents the watchdog from killing the connection while the server is still processing a request.
- **Configurable `session/prompt` timeout**: `sendMessage` now uses `beanbot.sessionPromptTimeout` system property (default 300s) instead of hardcoded infinite wait.

### Panel Open/Close Lifecycle
- **Resources kept alive across open/close cycles**: `componentClosed()` is now a no-op — listeners, handlers, and message state survive panel close/reopen. First-time initialization happens only once in `componentOpened()`.
- **Toggle shortcut**: Changed from `Ctrl+W` to `Ctrl+L` to avoid conflicting with NetBeans close-tab action.
- **Panel minimize**: `minimizeToDock()` replaces the old `canClose()`-hack for safe panel toggling.

### State Machine Atomicity
- **Lock-based synchronization**: `SessionStateMachine` migrated from `synchronized` method to a dedicated lock object (`_lock`). Notification of state listeners happens outside the monitor to prevent deadlock.
- **Conditional transitions**: New `transitionToIf(expectedCurrent, newState)` method enables safe STOPPING→STREAMING transitions in `onTurnEnded` and `scheduleStopRecovery`, eliminating TOCTOU races between state check and transition.
- **EDT simplification**: Removed unnecessary `SwingUtilities.invokeLater` in `SessionManager.createNewSession` — the state machine is thread-safe and listeners marshal their own UI work.

### Concurrency
- **`ProcessManager` singleton**: Added `INSTANCE` field with double-checked locking as fallback when `Lookup` returns null.
- **`availableCommands` safe publication**: Changed from `CopyOnWriteArrayList` to volatile `List.of()` swap for atomic reader visibility.
- **Volatile fields**: `permissionHandler`, `statusListener`, `crashHandler`, `readyHandler` marked `volatile`.

## v1.5.25 (Changes since v1.5.24)

### UI Fixes
- **CollapsibleToolPane header**: Fixed height jitter when copy button visibility toggles — wrapped in fixed-size placeholder panel.
- **ScrollController**: Increased auto-scroll threshold from 16px to 400px to reduce premature scroll-to-bottom activation.

## v1.5.24 (Changes since v1.5.23)

### MCP & Editor Context
- **MCP enabled by default** (`McpManager.mcpDisabled: true → false`). The embedded MCP server provides editor tools (`get_opened_files`, `open_file_at_line`) to the AI on demand.
- **Editor context removed from MCP, restored as auto-inject**: The `get_current_file_context` MCP tool was removed. Editor context (file path, cursor, selection) is now sent with every user message as XML metadata, reverting to the pre-MCP approach.

### Static Analysis & NB API Migration
- **NB Platform API migration**: Replaced raw `Thread`/`Executor` with `RequestProcessor`, manual singletons with `@ServiceProvider` + `Lookup`, `Properties` with `NbPreferences`, `JOptionPane` with `DialogDisplayer`/`NotifyDescriptor`, and blocking I/O moved off EDT.
- **SpotBugs fixes**: Addressed `DM_DEFAULT_ENCODING`, `OBL_UNSATISFIED_OBLIGATION`, `IS2_INCONSISTENT_SYNC`, `CT_CONSTRUCTOR_THROW`.
- **PMD ruleset**: Added with exclusions for `UselessOperationOnImmutableRule`.
- **Checkstyle compliance**: `structuredContent` array wrapping fixed.

### i18n & Bundle
- **All hardcoded strings externalized** into `@NbBundle.Messages`/`Bundle.properties` across `AssistantTopComponent`, `MessageBubble`, `CollapsibleToolPane`.
- **Duplicate-key restriction** worked around by using unique key names per file within the same module.

### UI
- **Help icon**: Added `help.svg`/`help_dark.svg` (question mark in a circle) with a help button in the CWD row that opens the QUICKSTART guide URL → later changed to outline-only (no fill color).
- **Copy buttons**: Added to `CollapsibleToolPane` and `MessageBubble` for one-click content copying.
- **Icon cache**: Migrated to Caffeine for automatic icon resource caching.
- **Copy content tooltip**: Standardized across code/collapsible panes.

### Fixes
- **Permission dialog context**: `extractToolContext` now handles ACP permission format — falls back through `rawInput` → `locations` → `patterns` when `args`/`arguments` are absent. Supports lowercase `filepath` key (write/edit tools).
- **SSE turn-end handling**: Added `responding_finished`/`end_turn` to `MessageType` enum; synthetic `SessionUpdate` construction for textual SSE `session/update` signals.
- **Panel close cleanup**: Active message cancelled in `componentClosed()` to prevent stale SSE content. `turnEnded` flag reset on `componentOpened()`.
- **SessionUpdate NPE**: Fixed null pointer in session update processing.
- **Duplicate tool call dedup**: Addressed redundant tool call display.
- **EDT redundancy**: Reduced unnecessary `SwingUtilities.invokeLater` wrapping.
- **Copy timer leak**: Fixed leaked `Timer` instances.
- **ACP listener cleanup**: Proper listener removal on shutdown.
- **MCP timeout**: `MessageServlet` async timeout now correctly multiplies by 1000 (seconds → ms).
- **Request timeout**: Adjusted session/prompt request timeout.
- **AcpProtocolClient**: Fixed `close()` deadlock caused by `BufferedReader` lock contention.
- **Log arguments**: Timed-out branch in `AcpProtocolClient` now passes log arguments correctly.

### Other
- `PlaceholderTextArea` undo/redo logging and context menu additions.
- `.gitignore` updated with `.opencode/`, `.vscode/`.
- Jackson BOM for version management.
- 160 unit tests passing (22 new tests for permission context).

## v1.5.22 & v1.5.23 (Changes since v1.5.21)

### Concurrency Hardening
- **TOCTOU race fix** (`ProcessManager.rpcClient`): Replaced `volatile AcpProtocolClient` with `final AtomicReference<AcpProtocolClient>`. All reads use `.get()`. `handleDisconnection()` and `stopServer()` use `getAndSet(null)` for atomic extract-and-clear, eliminating the null-check-then-dereference window.
- **Non-atomic lazy init fixes**: `ColorTheme.getNativeTheme()`, `ColorTheme.loadCssTemplate()`, `CollapsibleCodePane.loadCodeTheme()` — added `synchronized` to prevent double-computation under contention.
- **Static CSS cache race** (`ColorTheme.toCss()`): Wrapped cache read/write in `synchronized (ColorTheme.class)`.
- **Read loop guard race** (`AcpProtocolClient.readLoop()`): Removed `if (running)` from `finally` block — `notifyDisconnection()` is now always called on loop exit. Safe because `handleDisconnection()` guards with `isClosing`.
- **NPE guard** (`ProcessManager.stopServer()`): Added null check on `reconnectExecutor` before `shutdownNow()`.

### UI
- **Non-closable sidebar tab**: Added `putClientProperty("TabDisplayer.Closable", false)` to prevent accidental tab closure via the X button.

## v1.5.21 (Changes since v1.5.20)

### Architecture
- MCP extracted to dedicated package (mcp/)
- ToolExecutor separated from manager/ package
- Component extraction from AssistantTopComponent

### Fixes
- Concurrency/threading: 3 UI handler threading issues fixed
- Bundle params: missing documentation comments for bundle parameters
- Tool pane titles: fixed tool pane header display
- Page up/down: restored key dispatch (scroll refactor regression)
- Button race condition: stop/send button race fixed with timeout logging

### New models/features
- ToolCallData (+67) — model class for structured tool call dedup
- Caffeine cache for tool call deduplication
- WeatherInput/WeatherOutput — MCP example tool models
- roundedPanels system property to control panel rendering

### Other
- Preamble default content updated
- Caches, imports, and code style cleanup
- Tests updated for AgentUtils, SessionManager, ToolDataExtractor, SessionUpdate
- POM updates, README/AGENTS.md/NOTES.md documentation

## v1.5.20 (2026-05-12)

### Architecture
- Extracted non-UI responsibilities from `AssistantTopComponent` into dedicated classes:
  - `AttachmentManager` — manages file/image attachment lifecycle
  - `EditorContextCapture` — captures editor context for inspector prompts
  - `MessageHistory` — manages message navigation and history
- New contract interfaces in `contract/` package:
  - `DataExtractionStrategy`, `PermissionHandler`, `RequestHandler`
  - `SessionListener`, `SlashCommandCallback`, `SlashCommandHandler`, `UIHandler`
- `PluginSettings` — added session timeout configuration parameter

### UI & i18n
- All display labels externalized into resource bundle (`Bundle.properties`)
- `ACPOptionsPanel` refactored for i18n support
- Collapsible pane tooltips, button labels use bundle keys
- `ConfigPanelController` cleanup

### Testing
- Unit tests for `AttachmentManager`, `MessageHistory`

## v1.5.19 (2026-05-12)

### Stability & Connection Management
- Idle watchdog in `AcpProtocolClient`: 30s timeout closes hung connections with pending requests
- Crash handler callbacks (`setCrashHandler`, `setReadyHandler`) in `ProcessManager` for server recovery
- `SessionManager` resets state machine to `IDLE` on crash, auto-reloads last session on reconnect
- `ProcessManager.stopServer()` notifies crash handler before reconnect loop
- Null-safe RPC send methods — `sendRequest`/`sendNotification` handle missing client gracefully
- `SessionStateMachine.transitionTo` made `synchronized` to prevent race conditions
- Config update failure rolls back model combo selection in UI
- `SessionManager.stopMessage()` simplified to fire-and-forget (no wait on stop future)

### MCP Server Hardening
- Thread pool with bounded queue (`MAX_THREADS=10`, `AbortPolicy`) replacing unbounded cached pool
- Heartbeat executor purges dead SSE clients every 5s
- Removed stub weather tool implementation (clean tools/list only)
- Graceful shutdown with `stop(1)` drain timeout
- `SseClient` uses `CountDownLatch` for clean disconnect detection
- SSE endpoint renamed from "weather" to "netbeans"

### Editor Tools & Actions
- Removed `fs/writeTextFile` handler (server handles writes directly)
- `fs/readTextFile` reads via `SwingUtilities.invokeAndWait` on EDT for editor sync
- Removed resource link blocks from prompt context
- New `CompactJsonAction` editor action: minifies JSON selection or full file
- New `SortLinesDescAction`: sort lines descending (reverse order)
- `SortLinesAction` enhanced: works on entire file when no selection, ascending rename

### UI
- Connection touch on key release keeps idle watchdog alive during typing
- `AssistantTopComponent`: track closed project dirs, refresh sessions on `componentOpened`, clear all handler references on `componentClosed` (memory leak fix)
- Log noise reduction in `ToolDataExtractor`

## v1.5.17 (2026-05-09)

### UI & UX
- Redesigned user message bubbles with unified global text alignment across the chat thread
- New custom user icon and refactored UI utility classes
- "Restart" button renamed to "Reconnect" with new lightning bolt icon
- Quick scroll-to-bottom button for navigating long conversations
- Redesigned preferences layout in Options panel
- Fixed garbled text rendering in scroll panes
- Dark mode filter and paperclip icon fixes
- Sidebar toggle, undo/redo, and level selector for theme configuration
- Removed duplicate menu entry

### Attachments & Commands
- Preliminary file attachment support with indicator UI
- Document upload from editor or file system
- Image paste support from clipboard
- Internal slash command handling (`/session new`, `/session switch`)
- Clipboard fixes for code block copy actions

### Architecture & Protocol
- Consolidated message handling into a unified `addMessage()` path with streaming-aware bubble creation
- Stream-aware expand/collapse toggle for long-running tool calls
- Refactored message rendering and tool metadata extraction
- Extracted contract interfaces (`PermissionHandler`), fixed critical bugs, added plan strategy support
- Message type parsed immediately on receipt for faster UI updates
- Model cache cleared on server restart; pending futures drained on disconnect
- Treat context cleanup as a tool operation

### Session & Stability
- MCP server support with SSE transport and capability negotiation
- Null checks and general stability fixes across RPC communication layer
- Error display when opencode binary not found
- Namespace update to `io.github.anandb.beanbot`

### Infrastructure
- Maven Central deployment setup with GitHub Actions workflow
- Workflow dispatch and dry-run support for release pipeline
- Dependency bumps (Jackson Core)
- NPE fix in `SessionManagerTest`

## v1.5.16 (2026-05-09)

### Fixes & Cleanup
- Resource leak fixes: try-with-resources in MCP server HTTP handler and `CollapsibleCodePane` theme loading
- `SessionManager` null-safety fix for preamble send when process not ready
- `AutocompleteManager` NPE guard for cell bounds calculation
- Logger migration in `McpServer` to custom `Logger` with index-based placeholders
- Logging format fixes across `AcpProtocolClient`, `McpServer`, `SlashCommandInterceptor`

## v1.5.15

### Editor Sync & Local History
- `handleWriteTextFile` now writes through the editor's `Document` and calls `saveDocument()` when file is open, avoiding read-only conflicts
- Falls back to direct `java.nio.file.Files.write()` when no editor available
- `writeThroughVFS` simplified to `FileObject.refresh()` — no longer acquires file lock
- `recordLocalHistory` added: filters by active project directory, skips files modified >2 minutes ago, handles deletes via parent `FileObject.refresh()`
- Status label flashes warning when local history skipped (file outside project)

### Slash Commands & Session Management
- New `SlashCommandInterceptor` with extensible callback system
- `/session new` — create new session, `/session switch <id>` — switch sessions
- Slash command autocomplete in chat input

### UI
- Chat bottom padding increased from 40px to 90px to prevent bubble collision with status bar
- CSS file renamed `chat-style.css` → `chat-style.css.template` to silence NetBeans CSS parser warnings on `$variable` syntax
- `$fontStack` and `$monoStack` hardcoded directly in CSS template
- New `FontStacks.java` for programmatic font resolution
- New `colors.json` for theme color definitions
- `ColorTheme` refactored with configurable slider-based theme selection

### Rendering Performance
- `MessageBubble` rendering optimized (early return on unchanged content, reduced repaints)

### Code Quality
- 25+ fully-qualified class names replaced with imports across `ChatThreadPanel`, `AssistantTopComponent`, and `MessageBubble`
- Preamble default text extracted to `preamble.md` resource file
- Checkstyle configuration added with suppressions

### Misc
- `.gitignore` updated with `*.bak`, build artifacts
- Maven wrapper properties updated
- Test imports cleaned up across all test files


## 1.4.1 (2026-04-27)
- **UI Modernization & Premium Aesthetics**:
    - **Markdown Table Rendering**: Completely redesigned the table rendering engine. Tables are now wrapped in a custom `RoundedPanel` container to achieve 12px rounded corners, overcoming the limitations of standard Swing HTML rendering.
    - **Styling System**: Introduced a curated cream background (`#fdf6e3` in light mode) for tables with 8px internal cell padding and themed borders (`#e8e0c8`).
    - **Responsive Layouts**: Optimized `FitEditorPane` to perform width-aware height calculations, ensuring that text wrapping in chat bubbles is accurate and fluid.
- **Core Architecture & Protocol Enhancements**:
    - **ACP Logic Refactor**: Standardized the `ACPManager` and `AcpProtocolClient` for improved session-aware messaging. Implemented background routing for asynchronous server updates.
    - **Tool Parameter Extraction**: Added specialized logic to extract and sanitize tool parameters from complex model outputs.
    - **Language Resolution**: Enhanced the `LanguageResolver` to support a wider range of programming languages for syntax highlighting in `RSyntaxTextArea`.
- **Maintenance & Branding**:
    - Completed the transition to the "Coding Assistant" brand across all documentation, UI components, and project metadata.
    - Aligned project requirements with Java 17 and NetBeans RELEASE290 specifications.

## v1.3.38 (2026-04-24)
- **Model Compatibility & Prompt Optimization**:
    - **Structured Context**: Migrated context metadata from JSON-style comments to structured XML tags to improve parsing reliability for models like Qwen and Nemotron.
    - **Recency Bias Handling**: Implemented prompt block reordering logic that places the final user instruction last in the context window, optimizing for model attention.
    - **Message Annotations**: Introduced support for 'tags' in the `Message` model, allowing for features like 'hidden' messages that are processed by the AI but not displayed in the UI.
- **System Stability**:
    - Refactored `AssistantTopComponent` for improved serialization efficiency and cleaner dependency management.
    - Version alignment across all module manifests and documentation files.

## v1.3.26 (2026-04-24)
- **Visual Refinement**:
    - Resolved persistent icon scaling issues in the chat thread, ensuring consistency across different monitor DPI settings.
    - Tweaked dark mode theme mappings to improve the visibility of borders and separators in the `ChatThreadPanel`.

## v1.3.25 (2026-04-24)
- **Execution Control & Reliability**:
    - **Stop Mechanism**: Stabilized the implementation of the `session/cancel` notification, ensuring reliable halting of active AI streaming sessions.
    - **SVG Migration**: Completed the migration of core UI assets (new chat, rename, export, settings) to scalable SVG format, including specialized `-dark.svg` variants for high-contrast dark mode.
    - **Server Management**: Added an explicit "Restart Server" capability in the Options dialog to allow users to recover from backend process hangs without restarting the IDE.
- **Infrastructure**: Established a comprehensive unit testing suite using JUnit 5, focusing on protocol serialization and UI component state management.

## v1.2.20 (2026-04-13)
- **Deployment Fixes**:
    - Corrected the `OpenIDE-Module-Layer` path in `pom.xml`, resolving issues where the Assistant window was not properly registered in the "Window" menu on clean installations.
- **UI Enhancements**:
    - Integrated global "Expand All" and "Collapse All" controls for message blocks, allowing for quick navigation through long technical discussions.

## v1.2.19 (2026-04-13)
- **Theme & Persistence Engine**:
    - **Native Theme Detection**: Implemented a sophisticated theme engine that queries NetBeans `UIManager` to automatically adapt colors and icons to the active Look and Feel (e.g., Solarized Light, Darcula).
    - **Persistent Sessions**: Introduced local storage for chat sessions in the NetBeans user root. Sessions now persist across IDE restarts.
    - **Dynamic Renaming**: Added the ability for users to rename sessions, with metadata automatically synchronized to the local database.
- **Preference Management**: Unified all plugin settings into a centralized Options panel under **Tools > Options > Advanced > Assistant**.

## 1.2.9 (2026-04-13)
- **Security & Content Management**:
    - **Interactive Permissions**: Implemented a security-aware workflow for tool calls. Sensitive operations like file modifications now require explicit user approval via a dedicated UI dialog.
    - **Markdown Export**: Added the "Export to Markdown" feature, enabling users to save entire conversations as formatted documentation for project logs or sharing.
- **UI Quality**:
    - Standardized typography across the plugin using curated font stacks (Inter, Roboto, Segoe UI) with proper fallbacks for macOS and Linux.
    - Improved vertical centering and alignment in collapsible pane headers.

## 1.2.3 (2026-04-12)
- **Rendering & Layout**:
    - Implemented a "first-available" font fallback system for code blocks, prioritizing high-quality monospaced fonts like 'JetBrains Mono' or 'Source Code Pro'.
    - Refined the chat UI with improved vertical spacing and header padding to reduce visual density.

## 1.2.2 (2026-04-12)
- **Core Feature Implementation**:
    - **Markdown Tables**: Introduced the first iteration of markdown table rendering within message bubbles.
    - **Session Loading**: Refined the `loadSession` logic to prioritize the active project directory when searching for previous chat context.
    - **Dependencies**: Integrated `commons-lang3` to assist with robust string parsing and HTML escaping.

## 1.1.49 (2026-04-11)
- **Foundation & Public Release**:
    - **NetBeans Integration**: Established the `AssistantTopComponent` as the primary entry point for AI-assisted coding within the IDE.
    - **Protocol Implementation**: Developed the initial version of the JSON-RPC client for communication with the AI backend service.
    - **Content Rendering**: Integrated Flexmark for markdown-to-HTML conversion and `RSyntaxTextArea` for professional-grade code syntax highlighting.
- **Hardening & Infrastructure**:
    - Addressed critical concurrency and memory management issues in the early RPC communication layer.
    - Standardized on index-based placeholder logging to improve performance and diagnosability.
    - Initial relocation of all settings to the native NetBeans Miscellaneous options category.
