# ADR 0048: Keep `.mdproject` marker file for Markdown projects

- **Status:** Accepted
- **Date:** 2026-12-13
- **Deciders:** Anand Balasubramanian
- **Related:** `project/mdproject/MdProjectFactory`, `project/mdproject/MdProjectMarker`,
  `ui/mdproject/UseAsMarkdownProjectAction`, `ui/mdproject/MdProjectWizardIterator`

## Context

`UseAsMarkdownProjectAction` (**Open as Markdown Project**) lets a user open any directory with text
content as a NetBeans Markdown project by writing an empty `.mdproject` marker file in the folder.
Because the action already picks the directory explicitly, it is tempting to drop `.mdproject` on
that path and treat the marker as something needed only by NetBeans' regular **File > Open Project**
dialog.

NetBeans' project infrastructure does not treat opening a project as a one-time event:

- `FileOwnerQuery.getOwner(file)` resolves project ownership by walking ancestor directories and
  asking `ProjectManager.findProject(dir)`, which delegates to `ProjectFactory.isProject(dir)`.
  BeanBot relies on `FileOwnerQuery` for open-project detection, session working directory
  selection, and project-only file-access boundaries.
- On IDE restart, NetBeans restores previously open projects by URL through
  `ProjectManager.findProject(dir)`.
- **File > Open Recent Project** and `ProjectManager.saveProject(project)` also go through
  `MdProjectFactory`.

Without a marker in the directory, `MdProjectFactory` would need external state in the NetBeans
userdir to recognize those folders.

## Decision

Keep `.mdproject` as the single source of truth for Markdown project recognition across all entry
points (**Open as Markdown Project**, **New Project > Markdown Project**, and **File > Open
Project**):

- `MdProjectFactory.isProject(dir)` checks only `PluginSettings.isMarkdownProjectEnabled()` and the
  presence of `.mdproject` in `dir`.
- `UseAsMarkdownProjectAction` continues to write `.mdproject` via
  `MdProjectMarker.ensureCreating(folder)`, rolling back a marker it created if loading or opening
  fails and leaving any pre-existing marker untouched.
- Do not add a separate NetBeans userdir path registry for markerless Markdown projects.

## Consequences

- No userdir registry to synchronize, cache, or prune when folders are moved, renamed, or deleted.
- `FileOwnerQuery`, IDE restart restoration, **File > Open Recent Project**, and **File > Open
  Project** all work uniformly with no special-casing in `MdProjectFactory.saveProject`.
- A Markdown project directory stays self-describing across machines and NetBeans userdirs.
- Trade-off: **Open as Markdown Project** creates a `.mdproject` file in the chosen directory, so
  users in version-controlled folders may need to ignore or commit it, and read-only directories
  cannot be converted.

## Alternatives considered

- **Persist markerless folder paths in a NetBeans userdir registry (`NbPreferences`) checked by
  `MdProjectFactory.isProject(dir)`.** Rejected: adds persistent path state outside the directory,
  requires path normalization, pruning of deleted or renamed folders, special-casing
  `MdProjectFactory.saveProject` so saves do not recreate `.mdproject`, and close-versus-restart
  lifetime handling — significantly more complexity than creating a single marker file.
- **Construct `new MdProject(dir)` directly and pass it to `OpenProjects.open` without
  `ProjectFactory` recognition.** Rejected: `FileOwnerQuery.getOwner(file)` returns `null` for
  files in the folder (breaking project detection and file-access policy), and the project
  disappears after an IDE restart because `ProjectManager.findProject(dir)` cannot reload it.
