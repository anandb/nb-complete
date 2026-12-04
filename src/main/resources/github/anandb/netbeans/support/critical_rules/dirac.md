# Dirac Specific Rules

These rules apply to the Dirac CLI (`dirac --acp`). They are appended to the universal critical rules for this harness only.

- **Prefer Dirac's own tools:** Make source changes with its file-edit and AST tools and run commands with its terminal tool; the shell is for builds, tests, and VCS.
- **No IDE MCP tools:** Dirac does not accept the plugin's MCP server, so its own tools are the only ones available. Do not assume the IDE tool set exists.
- **Plan and Act are the user's choice:** Plan and Act are picked in the agent dropdown. Do not switch the mode yourself to get around a blocked action.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** The chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
