# ADR 0011: Editor context capture returns null without a real FileObject

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/editor/EditorContextCapture`, `support/ProjectPaths`

## Context

When a message is sent, the plugin can include the active editor's file as
context for the harness. NetBeans editors do not always have a real
`FileObject`: a welcome page, a diff view or a virtual document can be active,
and `FileObject.getPath()` then returns a virtual path that does not exist on
disk.

Sending that path is worse than sending nothing. The harness tries to open it,
fails, and may report an error or waste a turn on a file the user never had.

## Decision

Editor context capture returns `null` when there is no real editor
`FileObject`. Callers then omit the context block entirely. They never send a
phantom path and never substitute a placeholder.

A real `FileObject` is one that maps to a local file (`FileUtil.toFile(...)` is
non-null). Virtual paths are not converted and not guessed.

## Alternatives considered

- **Send the virtual path anyway.** Rejected: the harness cannot read it and
  reports a file-access failure.
- **Send a placeholder path.** Rejected: confuses the agent and can make it
  search for a file that does not exist.
- **Send the project root instead.** Rejected: it is not the editor context the
  user meant and inflates the prompt.
- **Convert the virtual path to a native path.** Rejected: there is no file to
  convert; `ProjectPaths.nativePath` falls back to the virtual form, which is
  exactly the phantom path this decision avoids.

## Consequences

- A message from a non-file editor simply carries no context; the UI does not
  promise context it cannot deliver.
- Callers must handle `null` by omitting the block, not by rendering an empty
  one.
- The rule matches the working-directory rule: harness-facing paths are native
  paths of real files, never virtual `FileObject` paths.
