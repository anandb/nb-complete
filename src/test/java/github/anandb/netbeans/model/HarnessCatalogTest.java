package github.anandb.netbeans.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the harness catalog data: completeness, uniqueness, lookups, and capabilities. */
class HarnessCatalogTest {

    @Test
    void allHarnessesPresent() {
        assertEquals(23, HarnessCatalog.ALL.size());
        Set<String> ids = new HashSet<>();
        for (Harness h : HarnessCatalog.ALL) {
            assertTrue(ids.add(h.id()), "duplicate id: " + h.id());
        }
        assertTrue(ids.containsAll(Set.of("opencode", "codex", "goose", "pi", "claude", "hermes",
                "gemini", "omp", "openclaw", "devin", "copilot", "kilo", "cline", "jcode", "qwen", "kimi",
                "grok", "openhands", "dirac", "kiro", "agy", "muse", "junie")));
    }

    @Test
    void allHarnessesExposeTheKnownIdSet() {
        Set<String> allIds = new HashSet<>(HarnessCatalog.ALL.stream()
                .map(Harness::id).toList());
        assertEquals(Set.of("omp", "opencode", "codex", "openclaw", "pi", "goose", "copilot",
                "claude", "hermes", "gemini", "devin", "kilo", "cline", "jcode", "qwen", "kimi", "grok",
                "openhands", "dirac", "kiro", "agy", "muse", "junie"),
                allIds);
    }

    @Test
    void everyHarnessHasBinaryNamesAndIcon() {
        for (Harness h : HarnessCatalog.ALL) {
            assertFalse(h.binaryNames().isEmpty(), h.id() + ": no binary names");
            assertNotNull(h.iconBase(), h.id() + ": no icon");
        }
    }

    @Test
    void launchBinariesAreAcpEntryPoints() {
        assertEquals(List.of("pi-acp", "jetbrains-pi-acp", "openma-pi-acp"),
                HarnessCatalog.PI.binaryNames());
        assertTrue(HarnessCatalog.CLAUDE.binaryNames().contains("claude-agent-acp"));
        assertEquals(List.of("codex-acp"), HarnessCatalog.CODEX.binaryNames());
    }

    @Test
    void everyHarnessHasActivationGuidance() {
        for (Harness h : HarnessCatalog.ALL) {
            HarnessCatalog.Activation activation = HarnessCatalog.activation(h.id());
            assertFalse(activation.hint().isBlank(), h.id() + ": no sign-in hint");
        }
        // Harnesses that need no interactive login still explain the first-run flow.
        assertFalse(HarnessCatalog.activation("gemini").hasCommand());
        assertTrue(HarnessCatalog.activation("codex").hint().contains("OPENAI_API_KEY"));
        // Concrete, copyable commands for the harnesses that have one.
        assertEquals("kilo auth login", HarnessCatalog.activation("kilo").command());
        assertEquals("grok login", HarnessCatalog.activation("grok").command());
        assertEquals("copilot login", HarnessCatalog.activation("copilot").command());
        assertEquals("cline auth", HarnessCatalog.activation("cline").command());
        assertEquals("jcode login", HarnessCatalog.activation("jcode").command());
        assertEquals("kiro-cli login", HarnessCatalog.activation("kiro").command());
        assertEquals("agy acp --login", HarnessCatalog.activation("agy").command());
        assertEquals("muse login", HarnessCatalog.activation("muse").command());
        assertEquals("junie", HarnessCatalog.activation("junie").command());
        // Unknown ids and the fallback harness yield an empty activation.
        assertTrue(HarnessCatalog.activation("nope").hint().isBlank());
        assertTrue(HarnessCatalog.activation(null).hint().isBlank());
        assertTrue(HarnessCatalog.activation(HarnessCatalog.UNKNOWN.id()).hint().isBlank());
    }

    @Test
    void lookupsByIdAndBinaryName() {
        assertEquals(HarnessCatalog.OPENCODE, HarnessCatalog.byId("opencode"));
        assertSame(HarnessCatalog.GROK, HarnessCatalog.byId("cursor"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byId("nope"));
        assertEquals(HarnessCatalog.CLAUDE, HarnessCatalog.byBinaryName("claude-agent-acp"));
        assertEquals(HarnessCatalog.CODEX, HarnessCatalog.byBinaryName("codex-acp"));
        assertEquals(HarnessCatalog.HERMES, HarnessCatalog.byBinaryName("hermes"));
        assertEquals(HarnessCatalog.GOOSE, HarnessCatalog.byBinaryName("goose"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName("agent"));
        assertEquals(HarnessCatalog.GEMINI, HarnessCatalog.byBinaryName("gemini"));
        assertEquals(HarnessCatalog.OMP, HarnessCatalog.byBinaryName("omp"));
        assertEquals(HarnessCatalog.JCODE, HarnessCatalog.byBinaryName("jcode"));
        assertEquals(HarnessCatalog.KIRO, HarnessCatalog.byBinaryName("kiro-cli"));
        assertEquals(HarnessCatalog.AGY, HarnessCatalog.byId("agy"));
        assertEquals(HarnessCatalog.AGY, HarnessCatalog.byBinaryName("agy"));
        assertEquals(HarnessCatalog.MUSE, HarnessCatalog.byId("muse"));
        assertEquals(HarnessCatalog.MUSE, HarnessCatalog.byBinaryName("muse"));
        assertEquals(HarnessCatalog.MUSE, HarnessCatalog.byBinaryName("muse.exe"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName("unknown-bin"));
    }

    @Test
    void caseInsensitiveBinaryMatch() {
        assertEquals(HarnessCatalog.GOOSE, HarnessCatalog.byBinaryName("GOOSE"));
    }

    @Test
    void binaryLookupIgnoresWindowsExecutableExtension() {
        assertEquals(HarnessCatalog.OMP, HarnessCatalog.byBinaryName("omp.exe"));
        assertEquals(HarnessCatalog.PI, HarnessCatalog.byBinaryName("pi-acp.exe"));
        assertEquals(HarnessCatalog.PI, HarnessCatalog.byBinaryName("jetbrains-pi-acp"));
        assertEquals(HarnessCatalog.PI, HarnessCatalog.byBinaryName("jetbrains-pi-acp.exe"));
        assertEquals(HarnessCatalog.PI, HarnessCatalog.byBinaryName("openma-pi-acp"));
        assertEquals(HarnessCatalog.PI, HarnessCatalog.byBinaryName("openma-pi-acp.exe"));
        assertEquals(HarnessCatalog.HERMES, HarnessCatalog.byBinaryName("hermes.exe"));
        assertEquals(HarnessCatalog.GOOSE, HarnessCatalog.byBinaryName("GOOSE.EXE"));
        assertEquals(HarnessCatalog.GROK, HarnessCatalog.byBinaryName("cursor-agent.cmd"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName("agent.exe"));
        // Unknown names stay unknown with or without an extension.
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName("unknown-bin.exe"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName(""));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName(null));
    }

    @Test
    void stripBinaryExtensionNormalizesBareAndOrnamentedNames() {
        assertEquals("goose", HarnessCatalog.stripBinaryExtension("GOOSE.EXE"));
        assertEquals("goose", HarnessCatalog.stripBinaryExtension("GOOSE.CMD"));
        assertEquals("pi-acp", HarnessCatalog.stripBinaryExtension("pi-acp"));
        assertEquals("claude-agent-acp", HarnessCatalog.stripBinaryExtension("claude-agent-acp.exe"));
        assertNull(HarnessCatalog.stripBinaryExtension("  "));
        assertNull(HarnessCatalog.stripBinaryExtension(null));
    }

    @Test
    void catalogBinaryNamesAreUnique() {
        List<String> all = HarnessCatalog.ALL.stream()
                .flatMap(h -> h.binaryNames().stream()).toList();
        Set<String> unique = new HashSet<>(all);
        assertEquals(all.size(), unique.size());
    }

    @Test
    void unknownHarnessHasGenericCapabilities() {
        Harness u = HarnessCatalog.UNKNOWN;
        assertEquals("Generic ACP", u.displayName());
        assertTrue(u.sendsMcpServerConfig());
        assertTrue(u.supportsMcpServer());
        assertFalse(u.supportsMessageIds());
    }

    @Test
    void geminiDefaultsThenStampsSessionList() {
        // session/list is runtime-stamped from the handshake; the catalog only
        // carries the pre-handshake default, which is "supported".
        assertTrue(HarnessCatalog.GEMINI.supportsSessionList());
        assertFalse(HarnessCatalog.GEMINI.requiresMessageQueue());
    }

    @Test
    void opencodeV2WithoutSteeringAdvertisementQueuesMessages() {
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "2.0.20", false));
        assertTrue(HarnessCatalog.OPENCODE_V2.requiresMessageQueue());
        // A stale V2 input normalizes to the same variant, not a third one.
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE_V2, "2.0.20", false));
    }

    @Test
    void opencodeV2WithSteeringAdvertisementKeepsTheBaseEntry() {
        // 2.2.7 restored `_session/steering` and advertises it; the handshake wins,
        // and a stale V2 input collapses back to the base entry.
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "2.4.4", true));
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE_V2, "2.4.4", true));
        assertFalse(HarnessCatalog.OPENCODE.requiresMessageQueue());
    }

    @Test
    void opencodeV1SteersMessages() {
        assertFalse(HarnessCatalog.OPENCODE.requiresMessageQueue());
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "1.9.3", false));
    }

    @Test
    void gooseQueuesPromptsButSteersThroughItsOwnExtension() {
        // goose rejects a second session/prompt mid-turn ("session already has active
        // run …; use _goose/unstable/session/steer"), so it queues as a fallback.
        assertTrue(HarnessCatalog.GOOSE.requiresMessageQueue());
        assertTrue(HarnessCatalog.GOOSE.supportsSessionSteer());
        assertFalse(HarnessCatalog.OPENCODE.supportsSessionSteer());
        assertFalse(HarnessCatalog.OPENCODE_V2.supportsSessionSteer());
        assertFalse(HarnessCatalog.KILO.supportsSessionSteer());
        assertFalse(HarnessCatalog.UNKNOWN.supportsSessionSteer());
    }

    @Test
    void onlyHermesSteersThroughASlashCommand() {
        assertTrue(HarnessCatalog.HERMES.supportsSlashSteer());
        assertFalse(HarnessCatalog.GOOSE.supportsSlashSteer());
        assertFalse(HarnessCatalog.OPENCODE.supportsSlashSteer());
        assertFalse(HarnessCatalog.UNKNOWN.supportsSlashSteer());
    }

    @Test
    void onlyGooseRenamesSessionsOnTheServer() {
        // ACP has no rename; goose implements _goose/unstable/session/rename.
        assertTrue(HarnessCatalog.GOOSE.supportsSessionRename());
        assertFalse(HarnessCatalog.OPENCODE.supportsSessionRename());
        assertFalse(HarnessCatalog.UNKNOWN.supportsSessionRename());
    }

    @Test
    void unknownVersionWithoutSteeringAdvertisementQueuesSafely() {
        // No advertisement and nothing parseable to contradict it: queueing only
        // delays delivery, while steering into a non-steering turn drops the
        // in-flight prompt. v1 keeps steering; other harnesses pass through.
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, null, false));
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "  ", false));
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "v2.0", false));
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "1.9.3", true));
        assertSame(HarnessCatalog.UNKNOWN,
                HarnessCatalog.forAgentVersion(HarnessCatalog.UNKNOWN, "2.0.0", false));
        assertNull(HarnessCatalog.forAgentVersion(null, "2.0.0", false));
    }

    @Test
    void versionOverrideLeavesSteeringHarnessesUntouched() {
        assertSame(HarnessCatalog.GOOSE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.GOOSE, "2.0.0", false));
        assertSame(HarnessCatalog.CLAUDE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.CLAUDE, "9.9.9", false));
        assertSame(HarnessCatalog.GROK,
                HarnessCatalog.forAgentVersion(HarnessCatalog.GROK, "1.0.104", false));
        assertSame(HarnessCatalog.GROK,
                HarnessCatalog.forAgentVersion(HarnessCatalog.GROK, "2.0.13", false));
    }

    @Test
    void opencodeV2VariantDiffersOnlyInMessageQueue() {
        Harness v1 = HarnessCatalog.OPENCODE;
        Harness v2 = HarnessCatalog.OPENCODE_V2;
        assertEquals(v1.withRequiresMessageQueue(true), v2);
        // Identical identity and launch metadata: id-keyed caches and stored
        // preferences must not see a distinct harness just because it is v2.
        assertEquals(v1.id(), v2.id());
        assertEquals(v1.displayName(), v2.displayName());
        assertEquals(v1.binaryNames(), v2.binaryNames());
        // Not offered during onboarding: ALL keeps only the v1 base entry.
        assertFalse(HarnessCatalog.ALL.contains(v2));
        assertSame(v1, HarnessCatalog.byId("opencode"));
    }

    @Test
    void openclawDefaultsToAgentListUntilStamped() {
        // supportsAgentList derives from the session response; openclaw reports
        // no mode rows, so the stamp disables the dropdown at runtime.
        assertTrue(HarnessCatalog.OPENCLAW.supportsAgentList());
    }

    @Test
    void everyHarnessDefaultsToAgentList() {
        // The pre-session default is "offered"; the session response stamps the
        // real answer (openclaw and jcode report no mode rows).
        for (Harness h : HarnessCatalog.ALL) {
            assertTrue(h.supportsAgentList(), h.id() + " should default to agent list");
        }
        assertTrue(HarnessCatalog.UNKNOWN.supportsAgentList());
    }

    @Test
    void onlyJcodeSeparatesReplayChunks() {
        for (Harness h : HarnessCatalog.ALL) {
            assertEquals("jcode".equals(h.id()), h.separateBubblesPerReplayChunk(),
                    h.id() + " replay-chunk capability");
        }
        assertFalse(HarnessCatalog.UNKNOWN.separateBubblesPerReplayChunk());
    }

    @Test
    void onlyOpenHandsSendsItsSystemPromptAsAThought() {
        for (Harness h : HarnessCatalog.ALL) {
            assertEquals("openhands".equals(h.id()), h.sendsSystemPromptAsThought(),
                    h.id() + " system-prompt thought capability");
        }
        assertFalse(HarnessCatalog.UNKNOWN.sendsSystemPromptAsThought());
    }

    @Test
    void onlyTheCuratedSetHasLimitedSupport() {
        Set<String> limitedIds = Set.of("openclaw", "jcode", "gemini", "pi", "cline", "openhands", "dirac", "muse");
        for (Harness h : HarnessCatalog.ALL) {
            boolean limited = limitedIds.contains(h.id());
            assertEquals(limited, h.hasLimitedSupport(), h.id() + " support tier");
            assertEquals(limited ? HarnessCatalog.SupportTier.LIMITED : HarnessCatalog.SupportTier.FULL,
                    h.supportTier(), h.id() + " support tier");
            assertEquals(limited, !h.limitations().isBlank(), h.id() + " limitations text");
        }
        assertFalse(HarnessCatalog.UNKNOWN.hasLimitedSupport());
    }

    @Test
    void onlyOmpPiAndJcodeUseNoMcpAuth() {
        for (Harness h : HarnessCatalog.ALL) {
            boolean tokenless = "omp".equals(h.id()) || "pi".equals(h.id()) || "jcode".equals(h.id());
            assertEquals(tokenless ? McpAuthMode.NONE : McpAuthMode.BEARER,
                    h.mcpAuth(), h.id() + " MCP auth mode");
        }
        // A custom binary the catalog cannot identify keeps the Bearer default.
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.UNKNOWN.mcpAuth());
    }

    @Test
    void ompSupportsAllExceptTokenStats() {
        assertFalse(HarnessCatalog.OMP.requiresMessageQueue());
        assertTrue(HarnessCatalog.OMP.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.OMP.injectsEditorContext());
        assertTrue(HarnessCatalog.OMP.supportsMessageIds());
        assertTrue(HarnessCatalog.OMP.supportsMcpServer());
        assertTrue(HarnessCatalog.OMP.supportsSessionSetMode());
        assertTrue(HarnessCatalog.OMP.supportsSessionList());
        // omp folds harness-injected reminders into the user turn and replays them
        // as user_message_chunk on session/load; strip them from user bubbles.
        assertTrue(HarnessCatalog.OMP.stripsSystemReminders());
        assertEquals("powershell -c \"irm https://omp.sh/install.ps1 | iex\"", HarnessCatalog.OMP.installWindows());
        assertEquals("curl -fsSL https://omp.sh/install | sh", HarnessCatalog.OMP.installLinux());
        assertEquals("https://omp.sh/docs/acp", HarnessCatalog.OMP.docsUrl());
    }

    @Test
    void copilotCapabilitiesMatchHandshake() {
        // Metadata from the live Copilot ACP handshake: agentInfo "Copilot",
        // sessionCapabilities {close,list}, mcpCapabilities http+sse,
        // session/new returns models + configOptions{mode,model,allow_all}.
        assertEquals(List.of("copilot"), HarnessCatalog.COPILOT.binaryNames());
        assertEquals("--acp", HarnessCatalog.COPILOT.launchArgs());
        assertEquals(HarnessCatalog.COPILOT, HarnessCatalog.byBinaryName("copilot"));
        assertEquals(HarnessCatalog.COPILOT, HarnessCatalog.byBinaryName("copilot.exe"));
        assertFalse(HarnessCatalog.COPILOT.requiresMessageQueue());
        assertTrue(HarnessCatalog.COPILOT.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.COPILOT.injectsEditorContext());
        assertFalse(HarnessCatalog.COPILOT.supportsMessageIds());
        assertTrue(HarnessCatalog.COPILOT.supportsMcpServer());
        assertFalse(HarnessCatalog.COPILOT.supportsSessionSetMode());
        assertTrue(HarnessCatalog.COPILOT.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.COPILOT.supportsSessionSetModel());
        assertTrue(HarnessCatalog.COPILOT.supportsModelSelection());
        assertTrue(HarnessCatalog.COPILOT.supportsSessionList());
        assertTrue(HarnessCatalog.COPILOT.supportsAgentList());
    }

    @Test
    void kiloCapabilitiesMatchHandshake() {
        // Catalog data pinned against the live Kilo 7.8.18 initialize: protocol 1,
        // loadSession, sessionCapabilities {close,fork,list,resume}, mcp http+sse,
        // prompt embeddedContext+image. requiresMessageQueue is a client policy:
        // Kilo accepts a follow-up server-side, but the client holds it until
        // turn end instead of letting the running turn be superseded.
        assertEquals(List.of("kilo", "kilocode"), HarnessCatalog.KILO.binaryNames());
        assertEquals("acp", HarnessCatalog.KILO.launchArgs());
        assertEquals(HarnessCatalog.KILO, HarnessCatalog.byBinaryName("kilo"));
        assertEquals(HarnessCatalog.KILO, HarnessCatalog.byBinaryName("kilocode"));
        assertEquals(HarnessCatalog.KILO, HarnessCatalog.byBinaryName("kilo.exe"));
        assertEquals(HarnessCatalog.KILO, HarnessCatalog.byBinaryName("kilo.cmd"));
        assertTrue(HarnessCatalog.KILO.requiresMessageQueue());
        assertTrue(HarnessCatalog.KILO.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.KILO.injectsEditorContext());
        assertTrue(HarnessCatalog.KILO.supportsMessageIds());
        assertTrue(HarnessCatalog.KILO.supportsMcpServer());
        assertTrue(HarnessCatalog.KILO.supportsSessionSetMode());
        assertTrue(HarnessCatalog.KILO.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.KILO.supportsSessionSetModel());
        assertTrue(HarnessCatalog.KILO.supportsModelSelection());
        assertTrue(HarnessCatalog.KILO.supportsSessionList());
        assertTrue(HarnessCatalog.KILO.supportsAgentList());
        assertEquals("npm install -g @kilocode/cli", HarnessCatalog.KILO.installWindows());
        assertEquals("brew install Kilo-Org/tap/kilo", HarnessCatalog.KILO.installMac());
        assertEquals("curl -fsSL https://kilo.ai/cli/install | bash", HarnessCatalog.KILO.installLinux());
        assertEquals(List.of("%USERHOME%/.kilo/bin"), HarnessCatalog.KILO.windowsInstallSubDirs());
        assertEquals("https://kilo.ai/docs/code-with-ai/platforms/cli", HarnessCatalog.KILO.docsUrl());
        assertEquals("kilo.svg", HarnessCatalog.harnessIconName("kilo"));
    }

    @Test
    void clineCapabilitiesMatchHandshake() {
        // Catalog data pinned against the live Cline 3.0.74 initialize: protocol 1,
        // loadSession, prompt image only (embeddedContext=false). No
        // sessionCapabilities and no mcpCapabilities are advertised; session/list
        // is -32601 and message ids/usage are absent. requiresMessageQueue is a
        // client policy: a prompt sent mid-turn resolves end_turn immediately
        // while the running turn keeps streaming.
        assertEquals(List.of("cline"), HarnessCatalog.CLINE.binaryNames());
        assertEquals("--acp", HarnessCatalog.CLINE.launchArgs());
        assertEquals(HarnessCatalog.CLINE, HarnessCatalog.byBinaryName("cline"));
        assertEquals(HarnessCatalog.CLINE, HarnessCatalog.byBinaryName("cline.exe"));
        assertEquals(HarnessCatalog.CLINE, HarnessCatalog.byBinaryName("cline.cmd"));
        assertTrue(HarnessCatalog.CLINE.requiresMessageQueue());
        assertFalse(HarnessCatalog.CLINE.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.CLINE.injectsEditorContext());
        assertFalse(HarnessCatalog.CLINE.supportsMessageIds());
        assertFalse(HarnessCatalog.CLINE.supportsMcpServer());
        assertTrue(HarnessCatalog.CLINE.supportsSessionSetMode());
        assertTrue(HarnessCatalog.CLINE.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.CLINE.supportsSessionSetModel());
        assertTrue(HarnessCatalog.CLINE.supportsModelSelection());
        assertTrue(HarnessCatalog.CLINE.supportsSessionList());
        assertTrue(HarnessCatalog.CLINE.supportsAgentList());
        assertEquals("npm i -g cline", HarnessCatalog.CLINE.installWindows());
        assertEquals("npm i -g cline", HarnessCatalog.CLINE.installMac());
        assertEquals("npm i -g cline", HarnessCatalog.CLINE.installLinux());
        assertEquals(List.of(), HarnessCatalog.CLINE.windowsInstallSubDirs());
        assertEquals("https://docs.cline.bot/usage/acp", HarnessCatalog.CLINE.docsUrl());
        assertEquals("cline.svg", HarnessCatalog.harnessIconName("cline"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/cline.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/cline_dark.svg"));
    }

    @Test
    void jcodeCapabilitiesMatchHandshake() {
        // Catalog data pinned against the jcode 0.99.1 ACP source: initialize
        // advertises loadSession, sessionCapabilities {close,resume} and prompt
        // embeddedContext+image. session/list and session/set_mode are not
        // implemented; session/prompt is rejected while a turn runs ("already
        // processing a prompt"), and ACP mcpServers are validated but not started.
        assertEquals(List.of("jcode"), HarnessCatalog.JCODE.binaryNames());
        assertEquals("acp", HarnessCatalog.JCODE.launchArgs());
        assertEquals(HarnessCatalog.JCODE, HarnessCatalog.byBinaryName("jcode"));
        assertEquals(HarnessCatalog.JCODE, HarnessCatalog.byBinaryName("jcode.exe"));
        assertEquals(HarnessCatalog.JCODE, HarnessCatalog.byBinaryName("jcode.cmd"));
        assertTrue(HarnessCatalog.JCODE.requiresMessageQueue());
        assertFalse(HarnessCatalog.JCODE.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.JCODE.injectsEditorContext());
        assertFalse(HarnessCatalog.JCODE.supportsMessageIds());
        assertFalse(HarnessCatalog.JCODE.supportsMcpServer());
        assertFalse(HarnessCatalog.JCODE.supportsSessionSetMode());
        assertTrue(HarnessCatalog.JCODE.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.JCODE.supportsSessionSetModel());
        assertTrue(HarnessCatalog.JCODE.supportsModelSelection());
        assertTrue(HarnessCatalog.JCODE.supportsSessionList());
        assertTrue(HarnessCatalog.JCODE.supportsAgentList());
        assertTrue(HarnessCatalog.JCODE.separateBubblesPerReplayChunk());
        assertEquals(McpAuthMode.NONE, HarnessCatalog.JCODE.mcpAuth());
        assertEquals("powershell -c \"irm https://jcode.sh/install.ps1 | iex\"",
                HarnessCatalog.JCODE.installWindows());
        assertEquals("curl -fsSL https://jcode.sh/install | bash", HarnessCatalog.JCODE.installMac());
        assertEquals("curl -fsSL https://jcode.sh/install | bash", HarnessCatalog.JCODE.installLinux());
        assertEquals(List.of("%LOCALAPPDATA%\\jcode\\bin"), HarnessCatalog.JCODE.windowsInstallSubDirs());
        assertEquals("https://jcode.sh/docs", HarnessCatalog.JCODE.docsUrl());
        assertEquals("jcode.svg", HarnessCatalog.harnessIconName("jcode"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/jcode.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/jcode_dark.svg"));
    }

    @Test
    void qwenCapabilitiesMatchHandshake() {
        // Pinned against the live qwen-code 0.27.2 initialize: loadSession,
        // sessionCapabilities {list,resume} (no close/delete), mcp http+sse, prompt
        // image+audio+embeddedContext. session/new returns models and both
        // session/set_mode and session/set_config_option are implemented, so model
        // selection works. Chunks carry no messageId, and there is no steering
        // extension: a second session/prompt mid-turn supersedes the running turn
        // (the first execution is cancelled and its result is -32603 Internal error),
        // so a second prompt must be queued until turn end.
        assertEquals(List.of("qwen"), HarnessCatalog.QWEN.binaryNames());
        assertEquals("--acp", HarnessCatalog.QWEN.launchArgs());
        assertEquals(HarnessCatalog.QWEN, HarnessCatalog.byBinaryName("qwen"));
        assertEquals(HarnessCatalog.QWEN, HarnessCatalog.byBinaryName("qwen.exe"));
        assertEquals(HarnessCatalog.QWEN, HarnessCatalog.byBinaryName("qwen.cmd"));
        assertTrue(HarnessCatalog.QWEN.requiresMessageQueue());
        assertTrue(HarnessCatalog.QWEN.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.QWEN.injectsEditorContext());
        assertFalse(HarnessCatalog.QWEN.supportsMessageIds());
        assertTrue(HarnessCatalog.QWEN.supportsMcpServer());
        assertTrue(HarnessCatalog.QWEN.supportsSessionSetMode());
        assertTrue(HarnessCatalog.QWEN.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.QWEN.supportsSessionSetModel());
        assertTrue(HarnessCatalog.QWEN.supportsModelSelection());
        assertTrue(HarnessCatalog.QWEN.supportsSessionList());
        assertTrue(HarnessCatalog.QWEN.supportsAgentList());
        assertEquals("npm install -g @qwen-code/qwen-code", HarnessCatalog.QWEN.installWindows());
        assertEquals("npm install -g @qwen-code/qwen-code", HarnessCatalog.QWEN.installMac());
        assertEquals("npm install -g @qwen-code/qwen-code", HarnessCatalog.QWEN.installLinux());
        assertEquals(List.of(), HarnessCatalog.QWEN.windowsInstallSubDirs());
        assertEquals("https://qwenlm.github.io/qwen-code-docs/", HarnessCatalog.QWEN.docsUrl());
        assertEquals("qwen.svg", HarnessCatalog.harnessIconName("qwen"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/qwen.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/qwen_dark.svg"));
    }

    @Test
    void kimiCapabilitiesMatchHandshake() {
        // Pinned against the Kimi Code CLI acp-server source: loadSession, session
        // capabilities {list,resume,close,delete,fork,additionalDirectories}, prompt
        // image+embeddedContext (audio false), mcp http+sse. session/set_mode and
        // set_config_option are implemented; chunks carry no messageId. A plain mid-turn
        // prompt is queued by the engine and the RPC returns undefined, so the client
        // queues to keep the turn-end signal honest.
        assertEquals(List.of("kimi"), HarnessCatalog.KIMI.binaryNames());
        assertEquals("acp", HarnessCatalog.KIMI.launchArgs());
        assertEquals(HarnessCatalog.KIMI, HarnessCatalog.byBinaryName("kimi"));
        assertEquals(HarnessCatalog.KIMI, HarnessCatalog.byBinaryName("kimi.exe"));
        assertTrue(HarnessCatalog.KIMI.requiresMessageQueue());
        assertTrue(HarnessCatalog.KIMI.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.KIMI.injectsEditorContext());
        assertFalse(HarnessCatalog.KIMI.supportsMessageIds());
        assertTrue(HarnessCatalog.KIMI.supportsMcpServer());
        assertTrue(HarnessCatalog.KIMI.supportsSessionSetMode());
        assertTrue(HarnessCatalog.KIMI.supportsSessionSetConfigOption());
        assertTrue(HarnessCatalog.KIMI.supportsModelSelection());
        assertTrue(HarnessCatalog.KIMI.supportsSessionList());
        assertTrue(HarnessCatalog.KIMI.stripsSystemReminders());
        assertEquals("https://moonshotai.github.io/kimi-code/", HarnessCatalog.KIMI.docsUrl());
        assertEquals("kimi.svg", HarnessCatalog.harnessIconName("kimi"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/kimi.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/kimi_dark.svg"));
    }

    @Test
    void grokCapabilitiesMatchHandshake() {
        // Pinned against live Grok Build 2.0.13 (and its 1.0.104 predecessor):
        // loadSession, session capabilities {list,close,resume} (no delete/fork),
        // prompt image+embeddedContext, mcp http+sse. 2.x returns modes via
        // session/set_mode; 1.0.x returns none, so the Agent combo stays empty.
        // x.ai/interject answers method-not-found, so mid-turn messages queue.
        assertEquals(List.of("grok", "cursor-agent"), HarnessCatalog.GROK.binaryNames());
        assertEquals("agent stdio", HarnessCatalog.GROK.launchArgs());
        assertEquals(HarnessCatalog.GROK, HarnessCatalog.byBinaryName("grok"));
        assertEquals(HarnessCatalog.GROK, HarnessCatalog.byBinaryName("grok.exe"));
        assertEquals(HarnessCatalog.GROK, HarnessCatalog.byBinaryName("cursor-agent"));
        assertSame(HarnessCatalog.UNKNOWN, HarnessCatalog.byBinaryName("agent"));
        assertTrue(HarnessCatalog.GROK.requiresMessageQueue());
        assertTrue(HarnessCatalog.GROK.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.GROK.injectsEditorContext());
        assertFalse(HarnessCatalog.GROK.supportsMessageIds());
        assertTrue(HarnessCatalog.GROK.supportsMcpServer());
        assertTrue(HarnessCatalog.GROK.supportsSessionSetMode());
        assertTrue(HarnessCatalog.GROK.supportsAgentList());
        assertTrue(HarnessCatalog.GROK.supportsSessionSetConfigOption());
        assertTrue(HarnessCatalog.GROK.supportsModelSelection());
        assertTrue(HarnessCatalog.GROK.supportsSessionList());
        assertTrue(HarnessCatalog.GROK.supportsInterject());
        assertFalse(HarnessCatalog.KIMI.supportsInterject());
        assertEquals("https://x.ai/cli", HarnessCatalog.GROK.docsUrl());
        assertEquals("grok.svg", HarnessCatalog.harnessIconName("grok"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/grok.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/grok_dark.svg"));
    }

    @Test
    void openhandsCapabilitiesMatchHandshake() {
        // Pinned against the live OpenHands CLI 1.14.0 (SDK 1.16.1): initialize advertises
        // loadSession, prompt image+embeddedContext and MCP http+sse; session/new returns
        // three confirmation modes. session/list, close, delete, resume and set_model answer
        // -32601; set_config_option is a no-op and no models/config options are returned.
        // Transcript replay is session/load. A second prompt starts a second run loop on the
        // same conversation, so the client queues mid-turn messages.
        assertEquals(List.of("openhands"), HarnessCatalog.OPENHANDS.binaryNames());
        assertEquals("acp", HarnessCatalog.OPENHANDS.launchArgs());
        assertEquals(HarnessCatalog.OPENHANDS, HarnessCatalog.byBinaryName("openhands"));
        assertEquals(HarnessCatalog.OPENHANDS, HarnessCatalog.byBinaryName("openhands.exe"));
        assertTrue(HarnessCatalog.OPENHANDS.requiresMessageQueue());
        assertFalse(HarnessCatalog.OPENHANDS.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.OPENHANDS.injectsEditorContext());
        assertFalse(HarnessCatalog.OPENHANDS.supportsMessageIds());
        assertFalse(HarnessCatalog.OPENHANDS.supportsMcpServer());
        assertTrue(HarnessCatalog.OPENHANDS.supportsSessionSetMode());
        assertTrue(HarnessCatalog.OPENHANDS.supportsAgentList());
        assertFalse(HarnessCatalog.OPENHANDS.supportsSessionSetModel());
        assertTrue(HarnessCatalog.OPENHANDS.supportsSessionSetConfigOption());
        assertTrue(HarnessCatalog.OPENHANDS.supportsModelSelection());
        assertTrue(HarnessCatalog.OPENHANDS.supportsSessionList());
        assertFalse(HarnessCatalog.OPENHANDS.supportsSessionRename());
        assertFalse(HarnessCatalog.OPENHANDS.supportsInterject());
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.OPENHANDS.mcpAuth());
        assertTrue(HarnessCatalog.OPENHANDS.sendsSystemPromptAsThought());
        assertTrue(HarnessCatalog.OPENHANDS.hasLimitedSupport());
        assertFalse(HarnessCatalog.OPENHANDS.limitations().isBlank());
        assertEquals("https://docs.openhands.dev/openhands/usage/run-openhands/acp",
                HarnessCatalog.OPENHANDS.docsUrl());
        assertEquals("openhands.svg", HarnessCatalog.harnessIconName("openhands"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/openhands.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/openhands_dark.svg"));
    }

    @Test
    void diracCapabilitiesMatchHandshake() {
        // Dirac's initialize advertises loadSession, sessionCapabilities list/resume/close/
        // delete/fork, image+embeddedContext and standard usage updates. It exposes no MCP
        // capability and newSession ignores mcpServers, so the plugin server is not sent.
        // A second session/prompt while busy throws; steering uses dev.dirac/whisper, so
        // mid-turn input queues. Modes are Plan/Act through session/set_mode; model,
        // provider, reasoning and thinking arrive as session config options.
        assertEquals(List.of("dirac"), HarnessCatalog.DIRAC.binaryNames());
        assertEquals("--acp", HarnessCatalog.DIRAC.launchArgs());
        assertEquals(HarnessCatalog.DIRAC, HarnessCatalog.byBinaryName("dirac"));
        assertEquals(HarnessCatalog.DIRAC, HarnessCatalog.byBinaryName("dirac.exe"));
        assertTrue(HarnessCatalog.DIRAC.requiresMessageQueue());
        assertFalse(HarnessCatalog.DIRAC.sendsMcpServerConfig());
        assertFalse(HarnessCatalog.DIRAC.supportsMcpServer());
        assertTrue(HarnessCatalog.DIRAC.injectsEditorContext());
        assertFalse(HarnessCatalog.DIRAC.supportsMessageIds());
        assertTrue(HarnessCatalog.DIRAC.supportsSessionSetMode());
        assertTrue(HarnessCatalog.DIRAC.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.DIRAC.supportsSessionSetModel());
        assertTrue(HarnessCatalog.DIRAC.supportsModelSelection());
        assertTrue(HarnessCatalog.DIRAC.supportsSessionList());
        assertTrue(HarnessCatalog.DIRAC.supportsAgentList());
        assertTrue(HarnessCatalog.DIRAC.hasLimitedSupport());
        assertFalse(HarnessCatalog.DIRAC.limitations().isBlank());
        assertEquals("https://github.com/dirac-run/dirac/blob/master/cli/README.md#agent-client-protocol-acp",
                HarnessCatalog.DIRAC.docsUrl());
        assertEquals("dirac.svg", HarnessCatalog.harnessIconName("dirac"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/dirac.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/dirac_dark.svg"));
    }

    @Test
    void kiroCapabilitiesMatchHandshake() {
        // Pinned against the live Kiro CLI 3.8.1 `acp --agent-engine=v3` initialize:
        // loadSession, sessionCapabilities {list,close,delete,fork}, prompt
        // image+embeddedContext, MCP http+sse. session/new returns seven modes and
        // configOptions {mode,model,memoryReflection,autopilot,sessionToolsMessaging,
        // contentCollection}; model and effort switch through set_config_option, and
        // session/set_model is absent. Chunks carry no top-level messageId. A plain
        // second prompt steers the running turn but answers end_turn immediately, so
        // the client queues mid-turn input; the text-only `_session/steer` notification is
        // wired (`MessageSender.tryKiroSteer`) and gated on this advertisement.
        assertEquals(List.of("kiro-cli"), HarnessCatalog.KIRO.binaryNames());
        assertEquals("acp --agent-engine=v3", HarnessCatalog.KIRO.launchArgs());
        assertEquals(HarnessCatalog.KIRO, HarnessCatalog.byBinaryName("kiro-cli"));
        assertEquals(HarnessCatalog.KIRO, HarnessCatalog.byBinaryName("kiro-cli.exe"));
        assertTrue(HarnessCatalog.KIRO.requiresMessageQueue());
        assertTrue(HarnessCatalog.KIRO.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.KIRO.injectsEditorContext());
        assertFalse(HarnessCatalog.KIRO.supportsMessageIds());
        assertTrue(HarnessCatalog.KIRO.supportsMcpServer());
        assertTrue(HarnessCatalog.KIRO.supportsSessionSetMode());
        assertTrue(HarnessCatalog.KIRO.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.KIRO.supportsSessionSetModel());
        assertTrue(HarnessCatalog.KIRO.supportsModelSelection());
        assertTrue(HarnessCatalog.KIRO.supportsSessionList());
        assertTrue(HarnessCatalog.KIRO.supportsAgentList());
        assertFalse(HarnessCatalog.KIRO.hasLimitedSupport());
        assertTrue(HarnessCatalog.KIRO.limitations().isBlank());
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.KIRO.mcpAuth());
        assertEquals("curl -fsSL https://cli.kiro.dev/install | bash",
                HarnessCatalog.KIRO.installLinux());
        assertEquals("https://kiro.dev/docs/cli/acp/", HarnessCatalog.KIRO.docsUrl());
        assertEquals("kiro.svg", HarnessCatalog.harnessIconName("kiro-cli"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/kiro.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource("/github/anandb/netbeans/ui/icons/kiro_dark.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/support/critical_rules/kiro.md"));
    }

    @Test
    void agyCapabilitiesMatchHandshake() {
        // Pinned against Antigravity CLI 1.5.27 `agy acp`: initialize advertises
        // sessionCapabilities {list,close,load,resume,fork}, prompt image+embeddedContext,
        // MCP http, and no steering flag. session/new returns models with currentModelId,
        // modes default/accept-edits/auto/plan and configOptions {model,thought_level,mode};
        // set_mode, set_model and set_config_option all work, session/delete is absent and
        // chunks carry no messageId. Steering is a second session/prompt (1.5.0+), but it
        // resolves the *running* prompt's RPC early while its stream continues, gives no
        // message ids or read receipt, and rejects a steer during a pending permission or
        // question with -32603; the catalog therefore queues mid-turn input.
        assertEquals(List.of("agy"), HarnessCatalog.AGY.binaryNames());
        assertEquals("acp", HarnessCatalog.AGY.launchArgs());
        assertEquals("Antigravity CLI", HarnessCatalog.AGY.displayName());
        assertEquals(HarnessCatalog.AGY, HarnessCatalog.byBinaryName("agy"));
        assertEquals(HarnessCatalog.AGY, HarnessCatalog.byBinaryName("agy.exe"));
        assertTrue(HarnessCatalog.AGY.requiresMessageQueue());
        assertTrue(HarnessCatalog.AGY.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.AGY.injectsEditorContext());
        assertFalse(HarnessCatalog.AGY.supportsMessageIds());
        assertTrue(HarnessCatalog.AGY.supportsMcpServer());
        assertTrue(HarnessCatalog.AGY.supportsSessionSetMode());
        assertTrue(HarnessCatalog.AGY.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.AGY.supportsSessionSetModel());
        assertTrue(HarnessCatalog.AGY.supportsModelSelection());
        assertTrue(HarnessCatalog.AGY.supportsSessionList());
        assertTrue(HarnessCatalog.AGY.supportsAgentList());
        assertFalse(HarnessCatalog.AGY.hasLimitedSupport());
        assertTrue(HarnessCatalog.AGY.limitations().isBlank());
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.AGY.mcpAuth());
        assertEquals("powershell -c \"irm https://antigravity.google/cli/install.ps1 | iex\"",
                HarnessCatalog.AGY.installWindows());
        assertEquals("curl -fsSL https://antigravity.google/cli/install.sh | bash",
                HarnessCatalog.AGY.installMac());
        assertEquals("curl -fsSL https://antigravity.google/cli/install.sh | bash",
                HarnessCatalog.AGY.installLinux());
        assertEquals(List.of("%LOCALAPPDATA%\\agy\\bin"),
                HarnessCatalog.AGY.windowsInstallSubDirs());
        assertEquals("https://antigravity.google/docs/cli/acp/", HarnessCatalog.AGY.docsUrl());
        assertEquals("agy.svg", HarnessCatalog.harnessIconName("agy"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/agy.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/agy_dark.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/support/critical_rules/agy.md"));
    }

    @Test
    void museCapabilitiesMatchHandshake() {
        // Pinned against Muse Code 1.4.28 `muse acp --provider echo`: initialize
        // advertises loadSession, sessionCapabilities {list,resume}, prompt
        // image+embeddedContext, MCP http, and no steering flag. session/new returns
        // approval modes allowAll/promptUnmatched/onRequest/denyUnmatched with a
        // matching mode config option and no models block; set_mode and
        // set_config_option work, while set_model, session/fork, session/close and
        // session/delete answer -32601. Chunks carry stable messageIds and each turn
        // ends with a usage_update. A second prompt into a running turn has
        // unverified wire semantics, so the catalog queues mid-turn input; the model
        // is fixed per process via `muse acp --model`, hence LIMITED support.
        assertEquals(List.of("muse"), HarnessCatalog.MUSE.binaryNames());
        assertEquals("acp", HarnessCatalog.MUSE.launchArgs());
        assertEquals("Muse Code", HarnessCatalog.MUSE.displayName());
        assertEquals(HarnessCatalog.MUSE, HarnessCatalog.byBinaryName("muse"));
        assertEquals(HarnessCatalog.MUSE, HarnessCatalog.byBinaryName("muse.exe"));
        assertTrue(HarnessCatalog.MUSE.requiresMessageQueue());
        assertTrue(HarnessCatalog.MUSE.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.MUSE.injectsEditorContext());
        assertTrue(HarnessCatalog.MUSE.supportsMessageIds());
        assertTrue(HarnessCatalog.MUSE.supportsMcpServer());
        assertTrue(HarnessCatalog.MUSE.supportsSessionSetMode());
        assertTrue(HarnessCatalog.MUSE.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.MUSE.supportsSessionSetModel());
        // The catalog default stays "selectable"; a model-backed muse session
        // (wire log 2026-12-10) reports a real model option, which the runtime
        // stamp keeps, while a model-pinned run disables it.
        assertTrue(HarnessCatalog.MUSE.supportsModelSelection());
        assertTrue(HarnessCatalog.MUSE.requiresModelInSettings());
        assertTrue(HarnessCatalog.GEMINI.requiresModelInSettings());
        assertTrue(HarnessCatalog.MUSE.supportsSessionList());
        assertTrue(HarnessCatalog.MUSE.supportsAgentList());
        assertTrue(HarnessCatalog.MUSE.hasLimitedSupport());
        assertFalse(HarnessCatalog.MUSE.limitations().isBlank());
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.MUSE.mcpAuth());
        assertEquals("powershell -c \"irm https://dev.meta.ai/install.ps1 | iex\"",
                HarnessCatalog.MUSE.installWindows());
        assertEquals("curl -fsSL https://dev.meta.ai/install.sh | bash",
                HarnessCatalog.MUSE.installMac());
        assertEquals("curl -fsSL https://dev.meta.ai/install.sh | bash",
                HarnessCatalog.MUSE.installLinux());
        assertEquals("https://meta-models.github.io/muse-code-sdk/latest/guides/editors-acp",
                HarnessCatalog.MUSE.docsUrl());
        assertEquals("muse.svg", HarnessCatalog.harnessIconName("muse"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/muse.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/muse_dark.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/support/critical_rules/muse.md"));
    }

    @Test
    void junieCapabilitiesMatchHandshake() {
        // Pinned against Junie 26.12.1 (4289.3) `junie --acp=true` (scripts/probe_acp.py):
        // initialize advertises loadSession, sessionCapabilities {fork,list,resume,delete,close},
        // prompt image+embeddedContext, MCP http+sse and `_meta.steering.supported`.
        // session/new returns no models, modes or model option; prompts answer -32002 until
        // `session/set_model` selects `junie-lite`. The server then streams stable messageIds,
        // usage updates, and the grouped model option. set_mode answers -32601 while
        // set_config_option works, and `_session/steering` answers `outcome: injected`.
        // Second-prompt semantics stay unverified, so mid-turn input keeps the queue fallback.
        assertEquals(List.of("junie"), HarnessCatalog.JUNIE.binaryNames());
        assertEquals("--acp=true", HarnessCatalog.JUNIE.launchArgs());
        assertEquals("Junie CLI", HarnessCatalog.JUNIE.displayName());
        assertEquals(HarnessCatalog.JUNIE, HarnessCatalog.byId("junie"));
        assertEquals(HarnessCatalog.JUNIE, HarnessCatalog.byBinaryName("junie"));
        assertEquals(HarnessCatalog.JUNIE, HarnessCatalog.byBinaryName("junie.exe"));
        assertTrue(HarnessCatalog.JUNIE.requiresMessageQueue());
        assertTrue(HarnessCatalog.JUNIE.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.JUNIE.injectsEditorContext());
        assertTrue(HarnessCatalog.JUNIE.supportsMessageIds());
        assertTrue(HarnessCatalog.JUNIE.supportsMcpServer());
        assertFalse(HarnessCatalog.JUNIE.supportsSessionSetMode());
        assertTrue(HarnessCatalog.JUNIE.supportsSessionSetConfigOption());
        assertTrue(HarnessCatalog.JUNIE.supportsSessionSetModel());
        assertTrue(HarnessCatalog.JUNIE.supportsModelSelection());
        assertFalse(HarnessCatalog.JUNIE.requiresModelInSettings());
        assertTrue(HarnessCatalog.JUNIE.supportsSessionList());
        assertTrue(HarnessCatalog.JUNIE.supportsAgentList());
        assertEquals("junie-lite", HarnessCatalog.JUNIE.bootstrapModelId());
        assertEquals("Lite", HarnessCatalog.JUNIE.bootstrapModelName());
        assertFalse(HarnessCatalog.JUNIE.hasLimitedSupport());
        assertTrue(HarnessCatalog.JUNIE.limitations().isBlank());
        assertEquals(McpAuthMode.BEARER, HarnessCatalog.JUNIE.mcpAuth());
        assertEquals("powershell -NoProfile -Command \"iex (irm 'https://junie.jetbrains.com/install.ps1')\"",
                HarnessCatalog.JUNIE.installWindows());
        assertEquals("curl -fsSL https://junie.jetbrains.com/install.sh | bash",
                HarnessCatalog.JUNIE.installMac());
        assertEquals("curl -fsSL https://junie.jetbrains.com/install.sh | bash",
                HarnessCatalog.JUNIE.installLinux());
        assertEquals("https://junie.jetbrains.com/docs/junie-cli-acp.html",
                HarnessCatalog.JUNIE.docsUrl());
        assertEquals("junie.svg", HarnessCatalog.harnessIconName("junie"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/junie.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/ui/icons/junie_dark.svg"));
        assertNotNull(HarnessCatalogTest.class.getResource(
                "/github/anandb/netbeans/support/critical_rules/junie.md"));
    }

    @Test
    void onlyJunieDeclaresABootstrapModel() {
        for (Harness h : HarnessCatalog.ALL) {
            assertEquals("junie".equals(h.id()), !h.bootstrapModelId().isEmpty(),
                    h.id() + " bootstrap model");
        }
        assertEquals("", HarnessCatalog.UNKNOWN.bootstrapModelId());
    }

    @Test
    void codexCapabilitiesMatchAdapterSource() {
        // Metadata from the codex-acp v2.2.2 source: v1 router registers session/set_mode,
        // session/set_config_option (mode/model/reasoning_effort) and session/list; the
        // initialize response advertises mcpCapabilities http and sessionCapabilities
        // {resume,list,close}; new/load return models and modes. Steering is only the
        // _session/steering extension, so a second session/prompt must be queued.
        assertEquals(List.of("codex-acp"), HarnessCatalog.CODEX.binaryNames());
        assertEquals("", HarnessCatalog.CODEX.launchArgs());
        assertEquals(HarnessCatalog.CODEX, HarnessCatalog.byBinaryName("codex-acp"));
        assertEquals(HarnessCatalog.CODEX, HarnessCatalog.byBinaryName("codex-acp.exe"));
        assertTrue(HarnessCatalog.CODEX.requiresMessageQueue());
        assertTrue(HarnessCatalog.CODEX.sendsMcpServerConfig());
        assertTrue(HarnessCatalog.CODEX.injectsEditorContext());
        assertTrue(HarnessCatalog.CODEX.supportsMessageIds());
        assertTrue(HarnessCatalog.CODEX.supportsMcpServer());
        assertTrue(HarnessCatalog.CODEX.supportsSessionSetMode());
        assertTrue(HarnessCatalog.CODEX.supportsSessionSetConfigOption());
        assertFalse(HarnessCatalog.CODEX.supportsSessionSetModel());
        assertTrue(HarnessCatalog.CODEX.supportsModelSelection());
        assertTrue(HarnessCatalog.CODEX.supportsSessionList());
        assertTrue(HarnessCatalog.CODEX.supportsAgentList());
        assertEquals("npm install -g @agentclientprotocol/codex-acp@2.2.2",
                HarnessCatalog.CODEX.installLinux());
        assertEquals("https://github.com/agentclientprotocol/codex-acp", HarnessCatalog.CODEX.docsUrl());
    }

    @Test
    void harnessIconNameResolvesKnownBinaries() {
        assertEquals("goose.svg", HarnessCatalog.harnessIconName("goose"));
        assertEquals("gemini.svg", HarnessCatalog.harnessIconName("gemini"));
        assertEquals("omp.svg", HarnessCatalog.harnessIconName("omp"));
        assertEquals("agent.svg", HarnessCatalog.harnessIconName(null));
        assertEquals("agent.svg", HarnessCatalog.harnessIconName("unknown-bin"));
        assertEquals("codex.svg", HarnessCatalog.harnessIconName("codex-acp"));
        assertEquals("muse.svg", HarnessCatalog.harnessIconName("muse"));
        assertEquals("agy.svg", HarnessCatalog.harnessIconName("agy"));
    }

    @Test
    void sortedByNameIsAlphabetical() {
        List<Harness> sorted = HarnessCatalog.sortedByName();

        assertEquals(HarnessCatalog.ALL.size(), sorted.size());
        List<String> names = sorted.stream().map(Harness::displayName).toList();
        List<String> expected = new ArrayList<>(names);
        expected.sort(String.CASE_INSENSITIVE_ORDER);
        assertEquals(expected, names, "sortedByName must be alphabetical, case-insensitive");
    }
}
