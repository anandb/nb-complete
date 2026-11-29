# ADR 0030: Harness identity for custom binaries and containers

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/assistant/AssistantTopComponent`, `ui/options/ACPOptionsPanel`,
  `support/HarnessSelection`, `model/HarnessCatalog`,
  `manager/ServerProcessLifecycle`

## Context

The plugin identifies a harness by its binary name. That works for
`goose`, `codex-acp` and the like, and fails for a container launcher
(`docker`, `podman`, `nerdctl`, `finch`) or a wrapper script: the binary name
is the launcher, not the harness.

Guessing from the basename would silently change the harness when the user edits
the path. Re-deriving on save would discard an explicit choice. Copying a
harness's `launchArgs()` into the Process Arguments field would put the harness's
arguments on `docker`, corrupting the command.

## Decision

- `acpHarnessId` is written only by onboarding
  (`AssistantTopComponent.onHarnessSelected`) and `ACPOptionsPanel.store()`.
- The Options **Harness** combo (`support/HarnessSelection`) lets the user pin a
  catalog harness when the binary name cannot identify it.
- Precedence: an explicit choice wins; `Auto-detect` derives the id from the
  binary basename via `HarnessCatalog.byBinaryName`.
- A stored id that the path cannot explain is an explicit choice and must
  survive `load()` and later path edits. A conflict is surfaced with a
  one-click switch, never auto-corrected.
- `store()` persists `HarnessSelection.harnessId` and `displayName`; it must not
  re-derive the id from the basename when a harness is selected.
- The combo must not copy a harness's `launchArgs()` into Process Arguments:
  with a container launcher those arguments belong to the launcher.
- Runtime resolution is unchanged:
  `ServerProcessLifecycle.initializeProtocol()` reads `acpHarnessId` → `byId`,
  falls back to `byBinaryName`, then `UNKNOWN`.

## Alternatives considered

- **Auto-correct a stored id the path cannot explain.** Rejected: loses the
  user's explicit choice and can switch harnesses silently.
- **Derive the id from the basename when saving.** Rejected: breaks container
  launchers, where the basename is `docker`.
- **Copy `launchArgs()` into Process Arguments.** Rejected: corrupts the
  launcher command.
- **Add a second identity field.** Rejected: `acpHarnessId` already carries the
  choice; a second field creates a precedence problem.

## Consequences

- A container launcher or wrapper can be pinned to the right harness once and
  keeps working across path edits.
- Changing the path does not silently change the harness; a conflict is shown
  for the user to resolve.
- The options panel must distinguish "auto-detect" from "explicit", or the
  stored id is lost on the next save.
- Runtime resolution keeps the existing fallback, so a missing id still degrades
  to the catalog default rather than failing.
