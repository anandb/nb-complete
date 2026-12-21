# Crow CLI Specific Rules

These rules apply to the Crow CLI (`crow-cli acp2`, ACP v2). They are appended to the universal critical rules for this harness only.

- **Provider setup stays in the CLI:** configure a provider and model with `crow-cli init` before connecting. The ACP v2 server starts with `crow-cli acp2` and needs no interactive sign-in inside a session.
- **Tools come from MCP or Crow's own supply:** Crow merges `config.yaml` `mcpServers` with the servers passed in `session/new`. Use `--no-default-tool` when the session must have only the client-provided tools.
- **Agent-owned terminal output:** `execute` streams raw terminal bytes as `terminal_update`/`terminal_output_chunk`; BeanBot shows a sanitized, display-only transcript in the tool bubble. Do not expect client `fs/*` or `terminal/*` execution methods on v2.
- **Mid-turn input queues:** BeanBot queues follow-up messages until the v2 idle `state_update`; do not send a second prompt while a turn is running.
- **No session modes:** model selection is the `model` config option; v2 has no `session/set_mode`.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** The chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
