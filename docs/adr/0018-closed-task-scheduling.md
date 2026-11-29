# ADR 0018: Closed tasks are excluded from scheduling

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `tasks/TaskScheduleProvider`, `tasks/TaskRecord`

## Context

The NetBeans bugtracking framework asks a repository's schedule provider for
each task's due date and schedule. It uses those answers to place tasks in the
Scheduled category and to send due-date notifications.

A closed task still has its old due date in todo.txt. If the provider returns
it, the framework treats the finished task as scheduled and keeps notifying the
user about work that is already done.

## Decision

`TaskScheduleProvider.getSchedule()` and `getDueDate()` return `null` when
`TaskRecord.isFinished()` is true (status `closed`).

The `isFinished()` guard must not be removed. It is the only thing that keeps
closed tasks out of the Scheduled category and stops their notifications.

## Alternatives considered

- **Filter closed tasks in the UI layer.** Rejected: too late — the framework
  has already scheduled the notification.
- **Delete closed tasks from the repository.** Rejected: loses history and the
  user's record of completed work.
- **Clear the due date when a task is closed.** Rejected: mutates the user's
  todo.txt and loses the original date if the task is reopened.
- **Return the date and let the framework decide.** Rejected: the framework does
  not know the repository's `closed` status convention; the provider does.

## Consequences

- Closed tasks disappear from Scheduled and stop notifying, while staying in the
  repository.
- Reopening a task restores its schedule and due date without a rewrite of
  todo.txt.
- Any future schedule source (a second provider, a cache) must apply the same
  guard, or the notifications return through that path.
