# ADR 0019: .bbignore authority and invalid patterns

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/BbIgnoreStrategy`, `manager/FileCacheManager`

## Context

The plugin indexes project files for `search_project`, `find_file` and the
file picker. Users can control the index with a project-root `.bbignore` file
written in gitignore syntax. It exists so a user can exclude files that
`.gitignore` does not cover, or index only a subset of a repository.

Two edge cases decide whether the file is useful or dangerous:

- an **empty** `.bbignore` means "index nothing". If the scanner treats an empty
  result as "no filter" and falls back to walking the filesystem, an
  exclude-everything policy resurrects every file.
- an **invalid pattern** is a user typo. If one bad character class aborts the
  scan, the whole project becomes unsearchable.

Containment has the same problem at a smaller scale: a sibling directory whose
name starts with the project path (`/repo-other` next to `/repo`) must not be
treated as inside the project.

## Decision

`BbIgnoreStrategy` implements `VcsIgnoreStrategy` over the project-root
`.bbignore` (gitignore syntax). When the file exists it replaces
`.gitignore`/`.hgignore` entirely; `FileCacheManager.detectStrategy` checks it
first.

- An empty `.bbignore` listing is authoritative. `scanProject` must **not** fall
  back to `walkFileSystem` for `BbIgnoreStrategy`.
- Invalid patterns (for example a bad character class) are skipped per line and
  must never abort the scan.
- Containment uses a separator boundary, so a sibling root sharing a string
  prefix is outside the project.

## Alternatives considered

- **Fall back to `walkFileSystem` on an empty list.** Rejected: defeats an
  exclude-everything policy and indexes files the user excluded.
- **Abort the scan on a bad pattern.** Rejected: one typo makes the whole
  project unsearchable.
- **Bare `startsWith` containment.** Rejected: `/repo-other` passes the `/repo`
  prefix test.
- **Merge `.bbignore` with `.gitignore`.** Rejected: a user who writes
  `.bbignore` intends it to replace the VCS ignore rules, not extend them.
- **Validate the whole file before scanning.** Rejected: a single bad line would
  still block the valid patterns around it.

## Consequences

- `.bbignore` is a complete, authoritative filter; the presence of the file
  changes the index even when it is empty.
- A malformed line costs only that line, not the scan.
- Containment agrees with the rest of the plugin, which uses canonical paths
  with a separator boundary.
- The strategy switch is decided in one place (`detectStrategy`), so the VCS
  ignore files stay the fallback when `.bbignore` is absent.
