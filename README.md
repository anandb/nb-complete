# BeanBot

[![Version](https://img.shields.io/badge/version-1.38.1-blue.svg)](pom.xml)
![Build Status](https://github.com/anandb/beanbot/actions/workflows/ci.yml/badge.svg)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.anandb/beanbot)](https://central.sonatype.com/artifact/io.github.anandb/beanbot/versions)
[![NetBeans](https://img.shields.io/badge/NetBeans-RELEASE220-blue.svg)](https://netbeans.apache.org/download/index.html)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](http://www.apache.org/licenses/LICENSE-2.0)
[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20A%20Coffee-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://www.buymeacoffee.com/anandb)

<p align="left">
  <strong>An agentic coding environment, integrated into NetBeans.</strong><br>
  Bring Claude Code, OpenCode, OpenAI Codex CLI, Gemini CLI, Goose, Junie CLI, Muse Code, Antigravity CLI, Kiro CLI, Dirac and other coding harnesses into your NetBeans workflow.
</p>

**Code with AI. Stay in your IDE.**

[Demo](https://anandb.github.io/videos.html)

BeanBot brings agentic coding assistants directly into Apache NetBeans. Chat with your coding agent,
explore projects, modify files, inspect changes and use IDE-aware tools without constantly switching
between applications.

- **Multiple coding harnesses** through the Agent Client Protocol (ACP).
- **IDE-aware tools** through the Model Context Protocol (MCP).
- **Streaming conversations** with interactive tool execution and permission prompts.
- **Project, filesystem, editor and version-control integration**.
- **Token and cost tracking** for the traffic your harness reports.
- **Integrated task management** with plain todo.txt repositories.

| | |
| :---: | :---: |
| <img src="screenshots/chat-with-tool-activity.png" alt="Chat with tool activity, execution steps and a code block" height="430"> | <img src="screenshots/inline-math-and-plot.png" alt="Inline LaTeX math and 3D gnuplot surface rendered in a chat response" height="430"> |
| Chat and tool activity | Inline math and gnuplot plots |
| <img src="screenshots/table-rendering.png" alt="Markdown table rendered in a response" height="430"> | <img src="screenshots/harness-selection.png" alt="Coding harness selection listing installed and installable agents" height="430"> |
| Table rendering | Harness selection |

---

## Why BeanBot?

| | |
| --- | --- |
| **One assistant, many agents** | Pick the harness you already pay for — Claude Code, OpenCode, OpenAI Codex CLI, Gemini CLI, Goose, GitHub Copilot CLI, Junie CLI, Muse Code and more — without changing editors. |
| **Agentic, not autocomplete** | Agents read project context, navigate the editor, run tools and return diffs instead of suggesting a few lines. |
| **The IDE is the toolbelt** | An embedded MCP server exposes open projects, editor context, file search, Git/Mercurial and stash diffs to the agent. |
| **Understand what it costs** | Per-turn usage that the harness reports is persisted locally and broken down by model and agent. |
| **Stays out of the way** | Streaming chat, collapsible tool/thought panes, a collapsible header and a compact layout. |
| **Local data, your harness** | BeanBot does not call model APIs itself; credentials and configuration stay with the harness you already use. |

## Features

### Agentic chat

- Work with any supported harness over ACP and switch when you need to. A binary the catalog cannot identify can still be pinned explicitly as **Generic ACP**.
- Stream responses, thoughts and tool calls; expand or collapse activity per turn.
- Answer agent questions inline: permission prompts, elicitation forms (validated, never auto-answered in Break mode) and URL elicitations (sign-in links shown in full, opened only on your click).
- Attach project files as references the agent reads itself, or embed external files from the paperclip, multi-file/folder drag-and-drop from the OS or NetBeans trees, a paste, **Tools → Send to Assistant** (persistent multi-select picker) or right-click actions.
- Save any response, thought or tool pane to a folder as Markdown.
- Manage sessions, rename, archive, reload and export conversations.
- Jump between pinned messages with `Ctrl+.` and `Ctrl+,`.
- Track concurrent ACP v2 plans in a tab strip and follow v2 notices and compaction updates.
- Rich rendering for Markdown, tables, code blocks, inline LaTeX math, images, Graphviz diagrams and gnuplot plots.

### IDE integration

- Editor context, navigation and open-file awareness, including `fix_imports` and `show_coverage_report` MCP tools plus clickable file links that jump to line and column ranges.
- Project and filesystem tools guarded by the same access policy as ACP requests.
- Git and Mercurial status, diffs, file history, stash browsing and AI commit message generation directly inside NetBeans' Commit dialogs.
- Stash diff viewer, fzf-ranked jump-to-file, send-to-assistant actions, scratchpad toolbar button (`scratchpad.txt`) and inline permission prompts.
- Collapsible sidebar header (chevron, or **Toggle Toolbars** on the BeanBot tab) to reclaim vertical space.

### Usage and cost tracking

Token and cost statistics are captured from the ACP traffic itself: the usage updates and per-turn
figures a harness already sends are recorded into an embedded H2 database under the NetBeans user
directory (`beanbot/usage-stats.mv.db`), so they survive restarts and are readable without a harness
running. Figures are approximate for harnesses that report incomplete usage; not every harness
reports a monetary value.

### Productivity

- Task repositories backed by plain [todo.txt](https://github.com/todotxt/todo.txt) files, with
  `id:`, `estimate:`, `consumed:` and `upd:` tokens on top of `@tag`/`+project`/`due:` syntax. The
  full grammar is in the bundled user guide (*Todo.txt Format*).
- Markdown project support.
- File search and editor actions.
- Release notes between versions from the help menu, and a status-bar indicator for the
  active harness and turn state.
- Light and dark themes with configurable chat colours and fonts.

## Supported coding harnesses

BeanBot uses the Agent Client Protocol (ACP) to connect NetBeans with a growing ecosystem of AI
coding agents. Pick a harness during onboarding, or later from the help menu in the toolbar.

| Harness | Harness | Harness |
| --- | --- | --- |
| [Antigravity](https://antigravity.google/docs/cli/acp/) 1.5.30 | [Claude Code](https://github.com/agentclientprotocol/claude-agent-acp) 0.75.1 | [Cline](https://docs.cline.bot/usage/acp) 3.0.74 |
| [Crow](https://crow-ai.dev/docs/) (ACP v2) | [Devin](https://docs.devin.ai/cli) 3000.17.16 | [Dirac](https://github.com/dirac-run/dirac#install-dirac) 0.6.7 |
| [Gemini](https://geminicli.com/docs/get-started/installation/) 0.63.0 | [GitHub Copilot](https://github.com/github/copilot-cli) 1.0.103 | [Goose](https://goose-docs.ai/docs/getting-started/installation) 1.61.1 |
| [Grok](https://x.ai/cli) 2.0.13 | [Hermes Agent](https://hermes-agent.nousresearch.com/docs/user-guide/features/acp) 0.23.6 | [Jcode](https://jcode.sh/docs) 0.99.1 |
| [Junie](https://junie.jetbrains.com/docs/junie-cli-acp.html) 26.12.1 | [Kilo Code](https://kilo.ai/docs/code-with-ai/platforms/cli) 7.8.18 | [Kimi Code](https://moonshotai.github.io/kimi-code/) 2.5.3 |
| [Kiro](https://kiro.dev/docs/cli/acp/) 3.8.2 | [Muse Code](https://meta-models.github.io/muse-code-sdk/latest/guides/editors-acp) 1.4.28 | [Oh My Pi](https://omp.sh/docs/acp) 19.5.1 |
| [OpenClaw](https://docs.openclaw.ai/install) 2026.9.5 | [Codex](https://github.com/agentclientprotocol/codex-acp) 2.2.2 | [OpenCode](https://opencode.ai/docs/) 2.4.4 |
| [OpenHands](https://docs.openhands.dev/openhands/usage/run-openhands/acp) 1.14.0 | [Pi](https://github.com/georgeharker/pi-acp) 1.5.2 | [Qwen Code](https://qwenlm.github.io/qwen-code-docs/) 0.27.2 |

Some harnesses expose only a subset of ACP; the plugin shows their limitations in the UI. The number
after a harness name is the build the plugin was last verified against: the version its `initialize`
handshake reported, or the product version the ACP wrapper serves where the agent reports none — for
Pi the number is `pi` itself, not the wrapper. The catalog is defined in
`src/main/resources/github/anandb/netbeans/model/harness-catalog.yaml`.

## Getting Started

### Prerequisites

- Apache NetBeans 22 or later (developed against RELEASE220)
- At least one supported coding harness, installed and authenticated separately

### Installation

1. Download the latest `beanbot-<version>.nbm` from
   [Maven Central](https://repo1.maven.org/maven2/io/github/anandb/beanbot/) or
   [GitHub Releases](https://github.com/anandb/beanbot/releases).
2. In NetBeans, open **Tools → Plugins → Downloaded**.
3. Click **Add Plugins…**, select the downloaded NBM and complete the installation.
4. Restart NetBeans when prompted.

Updates after installation are offered from the same Maven Central metadata.

### First launch

1. Open **Window → Assistant** (or press `Ctrl+L`).
2. Choose an installed harness, or follow the install command shown for one.
3. Complete the harness authentication if necessary.
4. Open a project and start chatting.

To run harness selection again, open the help menu from the help icon in the top-right corner.

### Build from source

```bash
git clone https://github.com/anandb/beanbot.git
cd beanbot
./mvnw package -DskipTests
```

The NBM is written to `target/nbm/`. Full build, test and user-guide instructions are in
[DEVELOPMENT.md](docs/DEVELOPMENT.md).

## How it works

BeanBot is an ACP client: it launches the selected harness as a subprocess and speaks JSON-RPC over
stdin/stdout, consuming streamed `session/update` notifications. In the other direction, an embedded
MCP server exposes IDE tools so the agent can inspect projects and act inside the editor.

```
┌──────────────────┐   JSON-RPC / stdio   ┌──────────────────────┐
│  NetBeans chat   │ ◄──────────────────► │ Harness (ACP agent)  │
│  sidebar / UI    │                      │ Claude, OpenCode, …  │
└────────┬─────────┘                      └──────────┬───────────┘
         │                                           │
         │ MCP tool calls                            │
         ▼                                           ▼
┌───────────────────────────────────────────────────────────────┐
│ Embedded MCP server: projects, files, editor, Git/Hg, tasks   │
└───────────────────────────────────────────────────────────────┘
```

More detail: [ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Screenshots

<img src="screenshots/tool-permission-request.png" alt="Tool permission request" height="230">

Tool permission request

## FAQ

**Does BeanBot include an API key or model?** No. It drives a coding harness you install and
authenticate; BeanBot itself makes no model calls.

**Can I use more than one harness?** Yes, but one session is active at a time. Switching a session or
reloading the conversation while a response is pending cancels the current request.

**Where is my data stored?** Harness configuration and credentials stay with the harness. BeanBot
stores usage statistics, session metadata and pins under `beanbot/` in the NetBeans user directory.

**Is the usage cost exact?** It is derived from what the harness reports and is approximate when the
harness reports incomplete usage.

**A harness is not detected.** Set the path manually under **Options → BeanBot**, or use the harness
chooser to install or pick it. Binaries on `PATH` are never auto-selected.

**Something is broken.** See [TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md), or use
**Help → Report an Issue**.

## For developers

- [ARCHITECTURE.md](docs/ARCHITECTURE.md) — package layout, layer rules and connection flow.
- [ARCHITECTURE-REVIEW.md](docs/ARCHITECTURE-REVIEW.md) — long-form design review and subsystem notes.
- [DIAGRAM.dot](docs/DIAGRAM.dot) — generated component graph.
- [DEVELOPMENT.md](docs/DEVELOPMENT.md) — build, tests, source organization, code reading path and
  system properties.
- [AGENTS.md](AGENTS.md) — index of the repository coding rules and architectural constraints;
  the detail lives under [`docs/agent/`](docs/agent/).

BeanBot is a NetBeans Platform plugin built with the pinned Maven wrapper. `model/` is a
dependency-free leaf; `contract/` defines the ports; `ui/` and `manager/` are peers over those ports,
and `mcp/`, `db/`, `tasks/` and `project/` are satellites that depend downward only.

## Contributing

Contributions are welcome. Every change goes through a pull request with review and a green CI
run; see [CONTRIBUTING.md](CONTRIBUTING.md). Keep changes consistent with the existing NetBeans
Platform patterns, styling and logging conventions, and validate new components against both light
and dark themes. Read [DEVELOPMENT.md](docs/DEVELOPMENT.md) and [AGENTS.md](AGENTS.md) first.

## Credits

- [Icons from SVG Repo](https://www.svgrepo.com), including icons by
  [Dazzle UI](https://dazzleui.gumroad.com/l/dazzleiconsfree) (CC Attribution).

## License

This software is released under the Apache License, Version 2.0. Further details can be found in the
[LICENSE](LICENSE) file.

## Support

If you find BeanBot useful, consider [supporting](https://www.buymeacoffee.com/anandb) the project to
support its continued development and maintenance. BeanBot is free and open source. Donations are
entirely optional, and using the project does not require payment.
