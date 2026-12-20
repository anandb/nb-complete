# Coding Rules

Deltas only: the rules themselves are in [`AGENTS.md`](../../AGENTS.md); this file holds the detail and
the traps that do not fit there. Read this when: writing or editing any Java, Swing or bundle code.

## Java and bundles

- **Exported-symbol changes**: before renaming, moving or deleting a public type, method or field, or
  changing a signature, find every reference first — an LSP over MCP when the harness exposes one
  (`xd://lsp`, `java-lsp-mcp`), otherwise the semantic tools (`find_usages`, `find_implementations`).
  Then scan `src/main/resources` (`layer.xml`, `Bundle.properties`), `pom.xml` (`publicPackages`) and
  `Class.forName`/`getResource` sites: the compiler proves Java call sites only, while layer
  attributes, bundle keys, `preferredID` strings and reflection resolve at runtime. Finish with a
  build; `LayerReferencesTest` covers layer names and bundle keys.
- When moving classes, move their class-relative resources with them.
- UI lookups use `UIBundle.class`; annotation keys stay beside the annotated classes.
- `contract/` classes reach services through `Lookup.getDefault().lookup()`, never a direct
  `*Manager.getInstance()`.
- **Formatting**: the line-length soft limit is 120 columns and the hard limit is 150. Prefer keeping
  statements and chained calls on one line; wrap only when necessary to stay within the hard limit.
- Comments are 1–2 lines; use Javadoc for anything longer.
- **Swing layout loops**: never call `revalidate()` synchronously from `getPreferredSize()` or
  `setBounds()` — it re-queues the component during the layout pass and spins at 100% CPU. Guard with
  a flag such as `suppressRevalidate`.
- **Scans and lookups off the EDT**: keep full-cache scans off it, bound per-keystroke matching
  allocations, and match open windows through `TopComponent.getRegistry().getOpened()` with
  `preferredID()`. `WindowManager.findTopComponent(...)` instantiates the target and blocks on
  `MediaTracker` loading, so `InspectorContextMenu` and `TestResultsContextMenu` must never call it on
  the EDT.
- **Preferences**: setters persist before updating the cache — synchronously, in the same method;
  never rely on the asynchronous preference-change event to reconcile a volatile snapshot (NetBeans
  delivers those events late, so write-then-read through the echo races). Listeners only reconcile
  external changes, and they re-read the stored value instead of trusting a stale event value.
- **Bounded scans**: for patterns in large strings (ASCII-art detection), scan a bounded prefix (first
  512 chars), not the whole string.
- `ACPProjectManager.getAllOpenProjects()` is the event-maintained cache — do not bypass it.
- **WSL launches**: `wsl.exe -e bash -lc 'exec "$0" "$@"'`, passing the executable and each argument as
  separate argv tokens. Parse preferences with `tokenizeArgs()`; never interpolate user args into the
  shell script.
- Convert harness `cwd` values and session-directory comparisons through `ProjectPaths.nativePath(...)`:
  `FileObject.getPath()` is virtual and breaks Windows UNC paths. Preserve `SessionManager`'s native-form
  guards.
- **Harness detection** scans all candidates, ranking harness-owned directories, same-user files, then
  other files; distinctive binary names break ties. Accept system-directory installs only when
  user-owned or symlinked into `node_modules`; never return the first PATH hit. WSL probes exclude
  system directories because host ownership cannot be checked.
- New Session has a 300 ms debounce to stop double-clicks, and no keyboard shortcut. `Ctrl+L` toggles
  the assistant panel.

## Protocol and process I/O

- **Request idle timeouts, not absolute**: tie timeouts to `AcpProtocolClient`'s connection-level
  `lastDataTime`; fail a request only when the connection is idle. Never `future.orTimeout()` — that
  deadline kills a request while data is still flowing. Set them through `(method, params, timeout,
  unit)` on `ProcessManager.sendRequest()` or the `SessionRpcClient` methods. Exception: `initialize` at
  startup, which must complete quickly before streaming begins.
- **Process I/O with a timeout**: read in a `RequestProcessor` task, use `proc.waitFor(timeout, unit)`
  on the caller as the timeout, and `destroyForcibly()` to close the pipe and unblock the reader. Call
  `readerTask.waitFinished(timeoutMs)` before consuming output and in a `finally` block. See
  `StashDiffAction.runGit()`.

## Theming

- Use `ThemeManager.getCurrentTheme()`. Dark-mode icons carry the `_dark.svg` suffix.
- The chat thread surface is `theme.sunkenBackground()`: the Appearance chat-background pickers override
  that entry (system properties `beanbot.color.sunkenBackground` / `…Dark`). Do not add a
  `chatBackground` key or point the thread at another colour.
- Tool/thought headers: collapsed is `sunkenBackground()`, expanded is `base2()`; every segmented block
  header (only visible while expanded) is also `base2()`, and the pane body is `sunkenBackground()`. Do
  not swap them, and keep segmented and regular headers on the same colour.
