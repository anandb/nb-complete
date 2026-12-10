# Muse Specific Rules

These rules apply to the Muse CLI (`muse acp`). They are appended to the universal critical rules for this harness only.

- **Sign-in stays in the CLI:** run `muse login` (or start `muse` once and sign in) before connecting. Do not try to authenticate from inside a session; every request answers with an authentication-required error until the CLI has a saved login or `META_API_KEY` is set.
- **Modes are approval levels:** Muse's Allow all, Ask before unmatched actions, Ask on request and Deny unmatched actions are tool-approval levels, not agents. Do not switch the mode yourself to get around a blocked action.
- **Model is fixed per process:** the model is chosen with `muse acp --model` (Process Arguments) or in the CLI settings; it cannot be changed inside a session.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** the chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
- **Mid-turn input is queued:** Muse advertises no steering extension. A second `session/prompt` into a running turn has unverified wire semantics, so BeanBot holds follow-up messages until the turn ends.
- **No fork, close or delete:** Muse answers `session/fork`, `session/close` and `session/delete` with method-not-found; sessions end when the process exits.
