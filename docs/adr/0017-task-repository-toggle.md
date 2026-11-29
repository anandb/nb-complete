# ADR 0017: Task repository toggle

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `support/PreferenceKeys`, `support/PluginSettings`,
  `tasks/TasksStartup`, `tasks/TasksConnector`

## Context

BeanBot ships a todo.txt task repository that plugs into the NetBeans bugtracking
framework. Not every user wants a second source of tasks, and some users have no
todo.txt file at all. The feature therefore needs a preference that disables it
completely.

The framework does not call one entry point. It calls `createRepository()`
during its own `loadRepositories()` startup, and that races with
`TasksStartup`. Guarding only one of them leaves the other path able to create
the repository.

## Decision

The preference `taskRepository.enabled` (default `true`) gates the entire
todo.txt feature. It is cached through
`PluginSettings.isTaskRepositoryEnabled()` and keyed by
`PreferenceKeys.TASK_REPOSITORY_ENABLED`.

Two entry points are guarded:

- `TasksStartup.run()` skips `restoreFromMetadata()`.
- `TasksConnector.createRepository(RepositoryInfo)` returns `null` when disabled.

The checkbox lives in Preferences › Advanced › IDE Extensions.

## Alternatives considered

- **Guard only `TasksStartup`.** Rejected: the framework's own
  `loadRepositories()` calls `createRepository()` and can win the race.
- **Guard only `createRepository()`.** Rejected: `TasksStartup` would still
  restore task metadata into the dropdown.
- **Remove the feature entirely.** Rejected: existing users would lose their
  task list; the preference is enough.
- **Read the preference directly at each call.** Rejected: the startup path is a
  hot path and the cached accessor keeps both entry points consistent.

## Consequences

- Disabling the preference removes the repository from the bugtracking framework
  and stops metadata restore, on both startup paths.
- Enabling it again requires an IDE restart, because the framework discovers
  repositories at startup.
- The default is on, so an existing user sees no change.
- New entry points into the repository must check the same cached accessor, or
  the race returns on that path.
