# Junie Specific Rules

These rules apply to the Junie CLI (`junie --acp=true`). They are appended to the universal critical rules for this harness only.

- **Sign-in stays in the CLI:** run `junie` once and sign in with a JetBrains account, or set `JUNIE_API_KEY` before connecting. ACP `authenticate` is not implemented by BeanBot, so an unauthenticated session answers "No models are currently available for submission" on the first prompt.
- **Default model is server-driven**: Junie advertises its model selector in the session config options; when it reports no model option yet (JetBrains AI access not confirmed), BeanBot selects `junie-lite` immediately, shown as **Lite** ("Junie Lite" is the tier name), then Junie publishes the account's real list. Junie's own default is the recommended `Normal` preset; do not force a specific paid model yourself.
- **Mode is Plan or Default:** Junie reports both as the `mode` config option, which drives the agent dropdown. Its Brave Mode (Safe / Auto / Brave) is a separate config option for command approval; do not switch modes yourself to get around a blocked action.
- **Mid-turn input steers, with a queue fallback:** Junie implements the `_session/steering` extension (`outcome: injected`), and the guidance reaches the running turn. A second `session/prompt` into a running turn is unverified, so BeanBot queues when steering is unavailable.
- **No <code>session/set_mode</code>:** Junie answers it with method-not-found and expects <code>session/set_config_option</code> with <code>configId="mode"</code> instead.
- **Scoped search:** Restrict search commands to the project workspace — never run them on `/` or the home directory.
- **Non-interactive shell only:** The chat cannot answer stdin prompts — run commands with the needed flags pre-set and background or cap long-running processes.
