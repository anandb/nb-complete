# Kiro Specific Rules

These rules apply to the Kiro CLI (`kiro-cli acp --agent-engine=v3`). They are appended to the universal critical rules for this harness only.

- **Sign-in stays in the CLI:** run `kiro-cli login` once; the ACP server uses that login. Do not try to authenticate from inside a session.
- **Modes are the user's choice:** Kiro's Default, Spec, Plan, Bug Fix and Autonomous modes are selected in the agent dropdown. Do not switch the mode yourself to get around a blocked action.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** The chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
