package github.anandb.netbeans.model;

import java.util.List;

import org.openide.util.NbBundle;

/**
 * One supported harness and everything needed to detect, launch, and use it.
 * Definitions live in {@code harness-catalog.yaml}; see {@link HarnessBuilder}
 * for the defaults an entry overrides. This also acts like a "Quirks" layer
 * having flags to indicate non-standard behaviour.
 */
public record Harness(
        String id,
        String displayName,
        String iconBase,
        List<String> binaryNames,
        String launchArgs,
        /** True when a second {@code session/prompt} does not steer the in-flight
         *  turn, so messages must be queued until turn end. Read it off the entry
         *  rather than a list here: it is per harness and changes across major
         *  releases (OpenCode v1 steers, v2 queues — see
         *  {@link HarnessCatalog#forAgentVersion}). A queueing harness may still
         *  steer through its own extension — see {@link #supportsSessionSteer()}. */
        boolean requiresMessageQueue,
        boolean sendsMcpServerConfig,
        boolean injectsEditorContext,
        boolean supportsMessageIds,
        boolean supportsMcpServer,
        boolean supportsSessionSetMode,
        /** True when {@code session/set_config_option} may be sent. Runtime-stamped from the
         *  session response: an agent that reports a {@code configOptions} array accepts the
         *  RPC; the catalog default holds only until the session answers. */
        boolean supportsSessionSetConfigOption,
        /** True when model switching must go through ACP {@code session/set_model} (Hermes). */
        boolean supportsSessionSetModel,
        /** True when a model row is selectable. Runtime-stamped from the session response:
         *  a model-category config option (or legacy {@code models}) enables the dropdown. */
        boolean supportsModelSelection,
        /** True when {@code session/list} may be called. Runtime-stamped from the
         *  {@code initialize} handshake ({@code sessionCapabilities.list}); the catalog
         *  default holds only until the handshake answers. */
        boolean supportsSessionList,
        /** True when the agent/mode dropdown is offered. Runtime-stamped from the session
         *  response: a mode-category config option (or legacy {@code modes}) enables it. */
        boolean supportsAgentList,
        /** True when a session replay must render every {@code agent_message_chunk}
         *  as its own bubble instead of merging the chunks of one turn. Jcode
         *  replays history as independent chunks with no message ids, so merging
         *  would collapse a whole turn into a single bubble. */
        boolean separateBubblesPerReplayChunk,
        /** Completeness of the plugin's support; see {@link HarnessCatalog.SupportTier}. */
        HarnessCatalog.SupportTier supportTier,
        /** Bundle key listing what a {@code LIMITED} harness cannot do, shown as the
         *  chooser tooltip; empty for {@code FULL}. */
        String limitationsKey,
        /** Bundle key of the message shown when model selection is unavailable; empty when none. */
        String unsupportedModelSelectionMessage,
        /** Bundle key of the placeholder item text shown in the disabled model
         *  dropdown when model selection is unavailable; empty when none. */
        String unsupportedModelSelectionPlaceholder,
        String installWindows,
        String installMac,
        String installLinux,
        String prerequisites,
        String docsUrl,
        List<String> windowsInstallSubDirs,
        /** How the harness authenticates to the embedded MCP server: none, URL
         *  query token, or {@code Authorization: Bearer}. The PI family and
         *  Jcode use none. */
        McpAuthMode mcpAuth,
        /** True when the harness injects {@code <system-reminder>} blocks into echoed
         *  user text, which must never be rendered (Kimi Code). */
        boolean stripsSystemReminders,
        /** True when the harness sends its full system prompt as an agent thought chunk,
         *  which the UI hides instead of rendering as reasoning (OpenHands). */
        boolean sendsSystemPromptAsThought,
        /** True when this harness has no in-session model selection and will not
         *  run usefully without a model named at launch, so the model must be
         *  specified in the NetBeans settings (Options -> BeanBot, Process
         *  Arguments, e.g. {@code acp --model <model>} for Muse). Other
         *  harnesses either select a model in-session or ship a default. */
        boolean requiresModelInSettings,
        /** Model id the client selects on a new session when the harness omits
         *  its model config option (Junie answers every prompt with
         *  {@code -32002 model_not_available} until a model is set). It is a
         *  bootstrap, not the session default: the harness then publishes the
         *  account's real model list. Empty when no bootstrap is needed. */
        String bootstrapModelId,
        /** Display name for the bootstrap row; empty falls back to the id. */
        String bootstrapModelName) {

    /** Starts a fluent definition; see {@link HarnessBuilder} for the defaults an entry overrides. */
    public static HarnessBuilder builder(String id, String displayName, String iconBase) {
        return new HarnessBuilder(id, displayName, iconBase);
    }

    /**
     * Resolves the unsupported-model-selection message from the model
     * bundle. The record field holds the bundle key (empty when the
     * harness has no such message), keeping the literal text localized.
     */
    @Override
    public String unsupportedModelSelectionMessage() {
        return unsupportedModelSelectionMessage == null || unsupportedModelSelectionMessage.isEmpty()
                ? "" : NbBundle.getMessage(Harness.class, unsupportedModelSelectionMessage);
    }

    /** Resolves the placeholder item text for the disabled model dropdown
     *  (empty when the harness has none). */
    @Override
    public String unsupportedModelSelectionPlaceholder() {
        return unsupportedModelSelectionPlaceholder == null || unsupportedModelSelectionPlaceholder.isEmpty()
                ? "" : NbBundle.getMessage(Harness.class, unsupportedModelSelectionPlaceholder);
    }

    /** Resolves what this harness cannot do (empty for a {@code FULL} harness). */
    public String limitations() {
        return limitationsKey == null || limitationsKey.isEmpty()
                ? "" : NbBundle.getMessage(Harness.class, limitationsKey);
    }

    /** True when the plugin's support for this harness is partial; see {@link HarnessCatalog.SupportTier}. */
    public boolean hasLimitedSupport() {
        return supportTier == HarnessCatalog.SupportTier.LIMITED;
    }

    /**
     * Returns a copy of this harness with only the message-queue capability
     * replaced. Used to derive a runtime variant (e.g. OpenCode v2) from its
     * catalog base without duplicating the remaining launch metadata, so the
     * two variants can never drift apart on any other flag.
     */
    public Harness withRequiresMessageQueue(boolean queueMessages) {
        return new Harness(id, displayName, iconBase, binaryNames, launchArgs, queueMessages,
                sendsMcpServerConfig, injectsEditorContext, supportsMessageIds, supportsMcpServer,
                supportsSessionSetMode, supportsSessionSetConfigOption, supportsSessionSetModel,
                supportsModelSelection, supportsSessionList, supportsAgentList,
                separateBubblesPerReplayChunk, supportTier, limitationsKey,
                unsupportedModelSelectionMessage, unsupportedModelSelectionPlaceholder,
                installWindows, installMac, installLinux, prerequisites, docsUrl,
                windowsInstallSubDirs, mcpAuth, stripsSystemReminders,
                sendsSystemPromptAsThought, requiresModelInSettings, bootstrapModelId,
                bootstrapModelName);
    }

    /** True when the given binary basename belongs to this harness, with or
     *  without a Windows executable extension ({@code omp}, {@code omp.exe}). */
    public boolean matchesBinary(String binaryName) {
        String base = HarnessCatalog.stripBinaryExtension(binaryName);
        return base != null && binaryNames.contains(base);
    }

    /**
     * True when the harness adds input to a running turn through its own protocol
     * extension instead of a second {@code session/prompt}. Only goose does:
     * {@code _goose/unstable/session/steer}, which needs the active run id the
     * harness publishes as {@code _meta.goose.activeRunId}.
     */
    public boolean supportsSessionSteer() {
        return "goose".equals(id);
    }

    /**
     * True when the harness steers a running turn through a slash command instead
     * of a protocol extension. Hermes exposes {@code /steer <guidance>}; the prompt
     * returns {@code end_turn} immediately while the original turn keeps running.
     */
    public boolean supportsSlashSteer() {
        return "hermes".equals(id);
    }

    /**
     * True when the harness adds input to a running turn through its own
     * {@code x.ai/interject} extension (Grok Build). The interjection is queued into the
     * running turn's pending buffer and drained at the next safe point; it needs no run id
     * and the adapter does not echo it.
     */
    public boolean supportsInterject() {
        return "grok".equals(id);
    }

    /** Returns a copy stamped with the handshake's {@code sessionCapabilities.list} answer. */
    public Harness withSessionList(boolean value) {
        return new Harness(id, displayName, iconBase, binaryNames, launchArgs, requiresMessageQueue,
                sendsMcpServerConfig, injectsEditorContext, supportsMessageIds, supportsMcpServer,
                supportsSessionSetMode, supportsSessionSetConfigOption, supportsSessionSetModel,
                supportsModelSelection, value, supportsAgentList, separateBubblesPerReplayChunk,
                supportTier, limitationsKey, unsupportedModelSelectionMessage,
                unsupportedModelSelectionPlaceholder, installWindows, installMac, installLinux,
                prerequisites, docsUrl, windowsInstallSubDirs, mcpAuth, stripsSystemReminders,
                sendsSystemPromptAsThought, requiresModelInSettings, bootstrapModelId,
                bootstrapModelName);
    }

    /**
     * Returns a copy stamped with what the session response proved: whether a
     * {@code configOptions} array was on the wire, and whether model and agent-mode rows
     * with selectable values exist among the resolved options.
     */
    public Harness withSessionDerivedFlags(boolean configOptionRpc, boolean modelSelectable,
            boolean agentSelectable) {
        return new Harness(id, displayName, iconBase, binaryNames, launchArgs, requiresMessageQueue,
                sendsMcpServerConfig, injectsEditorContext, supportsMessageIds, supportsMcpServer,
                supportsSessionSetMode, configOptionRpc, supportsSessionSetModel,
                modelSelectable, supportsSessionList, agentSelectable,
                separateBubblesPerReplayChunk, supportTier, limitationsKey,
                unsupportedModelSelectionMessage, unsupportedModelSelectionPlaceholder,
                installWindows, installMac, installLinux, prerequisites, docsUrl,
                windowsInstallSubDirs, mcpAuth, stripsSystemReminders,
                sendsSystemPromptAsThought, requiresModelInSettings, bootstrapModelId,
                bootstrapModelName);
    }

    /** True when the harness retitles a session server-side
     *  ({@code _goose/unstable/session/rename}); ACP itself has no rename. */
    public boolean supportsSessionRename() {
        return "goose".equals(id);
    }

    /** True when the harness moves a session's working directory live
     *  ({@code _goose/unstable/session/working-dir/update}), so a cwd change needs no
     *  process restart and terminates no sessions. */
    public boolean supportsWorkingDirUpdate() {
        return "goose".equals(id);
    }

    /** True when the harness can break down its context window
     *  ({@code _goose/unstable/context/report}). */
    public boolean supportsContextReport() {
        return "goose".equals(id);
    }
}
