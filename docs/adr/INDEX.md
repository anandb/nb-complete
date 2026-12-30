# Architecture Decision Records

Short records of significant technical decisions: the context, the choice, the
alternatives considered, and the consequences. New ADRs are numbered
sequentially and never rewritten — a superseded decision gets a new ADR that
references the old one.

Format: [Michael Nygard's template](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions).

## Index

| # | Title | Status |
|---|-------|--------|
| [0001](0001-mid-turn-steering-routing-order.md) | Mid-turn steering routing order | Accepted |
| [0002](0002-hexagonal-layer-model.md) | Hexagonal layer model and ports | Accepted |
| [0003](0003-acp-over-direct-apis.md) | ACP over direct model APIs | Accepted |
| [0004](0004-harness-catalog.md) | Harness catalog and version capabilities | Accepted |
| [0005](0005-swing-layout-loop-prevention.md) | Swing layout loop prevention | Accepted |
| [0006](0006-project-event-coalescing.md) | Project-event coalescing with SlidingTask | Proposed |
| [0007](0007-file-access-guard.md) | File-access guard as the shared ACP/MCP enforcement point | Proposed |
| [0008](0008-usage-stats-store.md) | Usage stats store | Proposed |
| [0009](0009-deterministic-message-ids.md) | Deterministic message IDs for pinning | Proposed |
| [0010](0010-renderer-selection.md) | Renderer selection for chat content | Proposed |
| [0011](0011-editor-context-capture.md) | Editor context capture without a real FileObject | Proposed |
| [0012](0012-user-message-stripping.md) | User message stripping policy | Proposed |
| [0013](0013-plan-slideout.md) | Plan slideout placement | Proposed |
| [0014](0014-preference-migration-ordering.md) | Preference migration ordering to the store | Proposed |
| [0015](0015-mini-assistant-coexistence.md) | Mini assistant coexists with the main sidebar | Superseded by 0052 |
| [0016](0016-git-annotations-first-name.md) | First-name display in git annotations | Proposed |
| [0017](0017-task-repository-toggle.md) | Task repository toggle | Proposed |
| [0018](0018-closed-task-scheduling.md) | Closed tasks are excluded from scheduling | Proposed |
| [0019](0019-bbignore-authority.md) | .bbignore authority and invalid patterns | Proposed |
| [0020](0020-hermes-lost-turn-attach.md) | Hermes lost-turn attach (unknown_execution) | Proposed |
| [0021](0021-turn-end-classification.md) | Turn-end classification and prompt failures | Proposed |
| [0022](0022-session-rename-delete-gating.md) | Session rename and delete capability gating | Proposed |
| [0023](0023-live-context-report.md) | Live context report | Proposed |
| [0024](0024-auto-scroll-contract.md) | Auto-scroll contract for the chat thread | Proposed |
| [0025](0025-session-race-guard.md) | Session race guard between stream and EDT | Proposed |
| [0026](0026-fs-read-line-windows.md) | fs/read_text_file line windows | Proposed |
| [0027](0027-acp-server-working-directory.md) | ACP server working directory (experimental) | Proposed |
| [0028](0028-goose-custom-notifications.md) | goose custom notifications | Proposed |
| [0029](0029-mcp-tool-naming-gating.md) | MCP tool naming and OpenHands gating | Proposed |
| [0030](0030-harness-identity.md) | Harness identity for custom binaries and containers | Proposed |
| [0031](0031-session-close-before-load.md) | session/close before session/load | Proposed |
| [0032](0032-failed-session-load-reporting.md) | Failed session/load is reported, not silently completed | Proposed |
| [0033](0033-file-access-focus.md) | Agent-driven file access must not steal focus | Proposed |
| [0034](0034-session-cancel-notification.md) | session/cancel is a notification without an id | Proposed |
| [0035](0035-openhands-system-prompt-thought.md) | OpenHands system prompt as thought | Proposed |
| [0036](0036-startup-session-list.md) | Startup session/list optimization | Proposed |
| [0037](0037-ui-sizing-document-reuse.md) | UI sizing and document reuse | Proposed |
| [0038](0038-config-combo-enabled-state.md) | Config combo enabled state | Proposed |
| [0039](0039-ctrl-l-toggle.md) | Ctrl+L toggle and shortcut registration | Proposed |
| [0040](0040-connection-lifecycle.md) | Connection and lifecycle handling | Proposed |
| [0041](0041-user-message-jtextarea.md) | User messages are a wrapping JTextArea | Proposed |
| [0042](0042-test-userdir-pinning.md) | Test NetBeans user directory pinning | Proposed |
| [0043](0043-status-labels-thinking-frames.md) | Status labels and thinking frames | Proposed |
| [0044](0044-basecollapsiblepane-listeners.md) | BaseCollapsiblePane listener retention | Proposed |
| [0045](0045-mcp-bearer-header.md) | MCP Bearer-header authentication | Proposed |
| [0046](0046-grok-build-cursor-merge.md) | Merge Cursor into Grok Build as one harness | Accepted |
| [0047](0047-session-turn-state.md) | Separate session readiness from prompt activity | Proposed |
| [0048](0048-markdown-project-marker-file.md) | Keep .mdproject marker file for Markdown projects | Accepted |
| [0049](0049-elicitation-form-validation-limits.md) | Elicitation form validation limits | Accepted |
| [0051](0051-elicitation-url-consent.md) | URL-mode elicitation is consent-gated browsing | Accepted |
| [0052](0052-mini-assistant-removal-collapsible-header.md) | Mini assistant removed; one sidebar with a collapsible header | Accepted |
| [0053](0053-preamble-system-prompt-transports.md) | Preamble as a system prompt through handshake-advertised transports | Accepted |
| [0054](0054-acp-v2-minimal-client-path.md) | ACP v2 client path (minimal, crow-focused) | Accepted |
| [0055](0055-jmustache-preamble-template.md) | JMustache evaluation for the Markdown preamble template | Accepted |

## How to add one

1. Copy the template from the most recent ADR.
2. Number it next in sequence.
3. Set status to `Proposed`, then `Accepted` once merged.
4. Add a row to the index above.
5. If it supersedes an earlier ADR, mark the old one `Superseded by 000N` and
   link both ways.
