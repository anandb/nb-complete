# Antigravity Specific Rules

These rules apply to the Antigravity CLI (`agy acp`). They are appended to the universal critical rules for this harness only.

- **Sign-in stays in the CLI:** run `agy acp --login` (or start `agy` once and sign in) before connecting. Do not try to authenticate from inside a session; every request answers with an authentication-required error until the CLI has a saved login.
- **Modes are the user's choice:** Antigravity's Default, Accept edits, Auto and Plan modes are selected in the agent dropdown. Do not switch the mode yourself to get around a blocked action.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** The chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
- **Mid-turn input is queued:** Antigravity has no steering extension. A second `session/prompt` answers the running turn's RPC early while its stream continues, so BeanBot holds follow-up messages until the turn ends.
