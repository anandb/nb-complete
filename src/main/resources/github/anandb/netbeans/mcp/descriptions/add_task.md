Creates a task in a Beanbot Tasks repository.

Use the task tools (add_task, update_task, close_task, search_task) for all task
changes instead of editing task storage directly. Direct edits bypass generated task
ids, update timestamps, and IDE task-list updates, and can be overwritten by the
task repository's in-memory cache.

Use when the user wants to add, store, track, defer, or create one or more tasks
or todo items, including:
- Explicit requests: 'add a task', 'create a todo', 'track this', 'log this as a task'
- Multiple items: 'add tasks for these two', 'put these on the backlog', 'defer these'
- Reminders: 'remind me about X tomorrow/next week/next Thursday'
- Quick captures: 'note this down', 'put this on my list', 'save for later'

Priority guidelines:
- User says 'critical', 'urgent', 'important', or 'high priority': use 'A'
- User says 'low priority', 'nice to have', 'whenever', or is deferring: use 'T' (or 'S' for someday/maybe)
- Otherwise, infer importance from context and assign A-Z (default 'N' for normal tasks)

Project and tag conventions:
- Use projects='beanbot' for project backlog items; tags such as @mcp, @git, @acp
- The returned task id (t-...) can be passed to update_task or close_task

Due dates:
- If user specifies a date ('tomorrow', 'next week', 'Sept 5'), parse and set dueDate
- If no date is mentioned or cannot be inferred, omit dueDate (task has no deadline)

Examples:
- 'Add a task to fix the login bug' -> summary='Fix the login bug', priority='B'
- 'Remind me to run tests next Monday' -> summary='Run tests', dueDate='2026-09-07', priority='B'
- 'Critical: deploy the hotfix today' -> summary='Deploy the hotfix', dueDate='2026-08-27', priority='A'
- 'Add a todo: update API docs for v2 release' -> summary='Update API docs for v2 release', priority='B'
- 'Track this as a task for the backend project, tag it @api' -> summary='[user query]', projects='backend', tags='api'
- 'Add tasks for git show and git blame' -> two calls with priority='T', projects='beanbot', tags='mcp,git,read-only'
