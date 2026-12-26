package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.PluginSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import github.anandb.netbeans.model.AcpProtocolVersion;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServerProcessLifecycleTest {

    private AtomicReference<AcpProtocolClient> rpcClient;
    private ServerProcessLifecycle lifecycle;
    private final AtomicBoolean readyCalled = new AtomicBoolean(false);
    private final AtomicBoolean disconnectionCalled = new AtomicBoolean(false);
    private MockedStatic<BinaryResolver> binaryMock;

    @BeforeEach
    void setUp() {
        // Never spawn the binary configured in the shared test user directory:
        // these tests exercise lifecycle state, and a real process would make
        // ensureStartedIn() non-deterministic and leak children.
        binaryMock = Mockito.mockStatic(BinaryResolver.class);
        binaryMock.when(BinaryResolver::resolveExecutablePath)
                .thenThrow(new IllegalStateException("no agent binary in unit tests"));
        binaryMock.when(BinaryResolver::isWslAvailable).thenReturn(false);
        binaryMock.when(BinaryResolver::resolveBinaryName).thenReturn("test-agent");
        rpcClient = new AtomicReference<>();
        lifecycle = new ServerProcessLifecycle(
                rpcClient,
                new NoOpToolExecutor(),
                () -> readyCalled.set(true),
                u -> {},
                () -> disconnectionCalled.set(true),
                reason -> {},
                params -> CompletableFuture.completedFuture(null),
                params -> CompletableFuture.completedFuture(null),
                params -> CompletableFuture.completedFuture(null),
                params -> CompletableFuture.completedFuture(null)
        );
    }

    @AfterEach
    void tearDown() {
        if (binaryMock != null) {
            binaryMock.close();
        }
    }

    @Test
    void initialState() {
        assertFalse(lifecycle.isClosing());
        assertFalse(lifecycle.serverStarted());
        assertNull(lifecycle.serverProcess());
        assertNotNull(lifecycle.getCapabilities());
        assertEquals(HarnessCatalog.UNKNOWN, lifecycle.getCapabilities());
    }

    @Test
    void readyFutureIsNonNull() {
        assertNotNull(lifecycle.readyFuture());
    }

    @Disabled("Flaky under full-suite load: MockAcpServer 5s read times out under load; passes in isolation")
    @Test
    void initializeHandshakeWaitsForTheSpawnGrace() throws Exception {
        try (MockAcpServer server = new MockAcpServer()) {
            rpcClient.set(server.client());
            lifecycle.setStartupGraceMsForTest(50);

            lifecycle.scheduleInitialize();

            JsonNode request = server.readFromClient();
            assertEquals("initialize", request.get("method").asText(),
                    "the first ACP write is the initialize handshake");
            JsonNode params = request.path("params");
            assertEquals(1, params.path("protocolVersion").asInt());
            JsonNode clientInfo = params.path("clientInfo");
            assertEquals("beanbot", clientInfo.path("name").asText());
            assertEquals("BeanBot", clientInfo.path("title").asText());
            assertFalse(clientInfo.path("version").asText().isBlank(),
                    "clientInfo.version must be populated");
            long id = request.get("id").asLong();
            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{}}");

            lifecycle.readyFuture().get(5, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!readyCalled.get() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(readyCalled.get(),
                    "the deferred handshake must still complete readiness");
        }
    }

    @Test
    void initializeIsSkippedWhenTheSpawnIsStoppedDuringTheGrace() throws Exception {
        try (MockAcpServer server = new MockAcpServer()) {
            rpcClient.set(server.client());
            lifecycle.setStartupGraceMsForTest(200);

            lifecycle.scheduleInitialize();
            lifecycle.stopServer();

            assertThrows(IOException.class,
                    () -> server.readFromClient(600, TimeUnit.MILLISECONDS),
                    "a stopped process must not receive the deferred handshake");
        }
    }

    @Test
    void kiroSystemNoticeBecomesAPersistentNoticeWithItsLevel() {
        JsonNode params = toJsonNode(obj("level", "warning")
                .put("message", "You're using credits faster than your rate limit allows. Retrying in 5 minutes."));

        SessionUpdate notice = ServerProcessLifecycle.decodeKiroSystemNotice(params);

        assertNotNull(notice);
        assertEquals(MessageType.system_notice, notice.update().type());
        assertEquals("warning", notice.kind());
        assertEquals("You're using credits faster than your rate limit allows. Retrying in 5 minutes.",
                notice.content().asText());
        assertNull(notice.params().sessionId(), "the notice is account-wide, not session-scoped");
    }

    @Test
    void kiroSystemNoticeWithoutTextIsDropped() {
        JsonNode params = toJsonNode(obj("level", "warning"));

        assertNull(ServerProcessLifecycle.decodeKiroSystemNotice(params));
        assertNull(ServerProcessLifecycle.decodeKiroSystemNotice(null));
    }

    @Test
    void diracSteeringStatusQueuedAndSentBecomeSessionStatusMessages() {
        JsonNode queued = toJsonNode(obj()
                .put("sessionId", "dirac-s1")
                .put("steeringMessageId", "m1")
                .put("status", "queued"));
        SessionUpdate queuedUpdate = ServerProcessLifecycle.decodeDiracSteeringStatus(queued);

        assertNotNull(queuedUpdate);
        assertEquals("dirac-s1", queuedUpdate.params().sessionId());
        assertEquals(MessageType.status_message, queuedUpdate.update().type());
        assertEquals("Guidance queued for current turn",
                queuedUpdate.statusMessage().path("message").asText());

        JsonNode sent = toJsonNode(obj()
                .put("sessionId", "dirac-s1")
                .put("steeringMessageId", "m1")
                .put("status", "sent"));
        SessionUpdate sentUpdate = ServerProcessLifecycle.decodeDiracSteeringStatus(sent);

        assertNotNull(sentUpdate);
        assertEquals("dirac-s1", sentUpdate.params().sessionId());
        assertEquals(MessageType.status_message, sentUpdate.update().type());
        assertEquals("Guidance delivered",
                sentUpdate.statusMessage().path("message").asText());
    }

    @Test
    void diracSteeringStatusWithUnknownStatusOrMissingSessionIsDropped() {
        JsonNode unknownStatus = toJsonNode(obj("sessionId", "dirac-s1").put("status", "dropped"));
        JsonNode missingSession = toJsonNode(obj("status", "queued"));

        assertNull(ServerProcessLifecycle.decodeDiracSteeringStatus(unknownStatus));
        assertNull(ServerProcessLifecycle.decodeDiracSteeringStatus(missingSession));
        assertNull(ServerProcessLifecycle.decodeDiracSteeringStatus(null));
    }

    @Test
    void initializeResponseCapturesPromptAndMcpCapabilities() {
        JsonNode response = toJsonNode(obj("agentCapabilities",
                obj("promptCapabilities",
                        obj("embeddedContext", true).put("image", true).put("audio", false))
                        .put("mcpCapabilities", obj("http", true).put("sse", false))
                        .put("sessionCapabilities", obj("systemPrompt", obj()))));

        lifecycle.capturePromptAndMcpCapabilities(response);

        assertTrue(lifecycle.isEmbeddedContextSupported());
        assertTrue(lifecycle.isImageSupported());
        assertFalse(lifecycle.isAudioSupported());
        assertTrue(lifecycle.isMcpHttpSupported());
        assertFalse(lifecycle.isMcpSseSupported());
        assertTrue(lifecycle.isSystemPromptSupported());
        assertTrue(lifecycle.isStandardSystemPromptSupported());
        assertFalse(lifecycle.isAntigravitySystemPromptSupported());
    }

    @Test
    void initializeResponseCapturesAntigravityVendorSystemPrompt() {
        JsonNode response = toJsonNode(obj("agentCapabilities",
                obj("_meta", obj("antigravity", obj("systemPrompt", obj("append", true))))));

        lifecycle.capturePromptAndMcpCapabilities(response);

        assertTrue(lifecycle.isSystemPromptSupported());
        assertFalse(lifecycle.isStandardSystemPromptSupported());
        assertTrue(lifecycle.isAntigravitySystemPromptSupported());
    }

    @Test
    void initializeResponseCapturesPiBareMetaSystemPrompt() {
        // @automatalabs/pi-acp 0.9.4: _meta.systemPrompt {replace, append} at the result top level.
        JsonNode response = toJsonNode(obj("_meta",
                obj("systemPrompt", obj("replace", true).put("append", true))));

        lifecycle.capturePromptAndMcpCapabilities(response);

        assertTrue(lifecycle.isSystemPromptSupported());
        assertFalse(lifecycle.isStandardSystemPromptSupported());
        assertFalse(lifecycle.isAntigravitySystemPromptSupported());
        assertTrue(lifecycle.isMetaSystemPromptSupported());
    }

    @Test
    void nonAdvertisingMetaDoesNotEnableTheBareSystemPromptTransport() {
        // @geohar/pi-acp 0.4.0 advertises _meta (steering etc.) but no systemPrompt; its
        // session/new gets neither the standard parameter nor the bare meta block, so the
        // regular prompt-turn preamble is posted. A non-object value must not qualify either.
        lifecycle.capturePromptAndMcpCapabilities(toJsonNode(obj("_meta",
                obj("steering", obj("supported", true))
                        .put("terminal_input", obj("supported", true)))));

        assertFalse(lifecycle.isMetaSystemPromptSupported());
        assertFalse(lifecycle.isSystemPromptSupported());

        lifecycle.capturePromptAndMcpCapabilities(toJsonNode(obj("_meta",
                obj("systemPrompt", "replace-everything"))));

        assertFalse(lifecycle.isMetaSystemPromptSupported());
        assertFalse(lifecycle.isSystemPromptSupported());
    }

    @Test
    void missingInitializeCapabilitiesDefaultToFalse() {
        lifecycle.capturePromptAndMcpCapabilities(toJsonNode(obj()));

        assertFalse(lifecycle.isEmbeddedContextSupported());
        assertFalse(lifecycle.isImageSupported());
        assertFalse(lifecycle.isAudioSupported());
        assertFalse(lifecycle.isMcpHttpSupported());
        assertFalse(lifecycle.isMcpSseSupported());
        assertFalse(lifecycle.isSystemPromptSupported());
        assertFalse(lifecycle.isMetaSystemPromptSupported());
    }

    @Test
    void v2InitializeParamsAndCapabilityMarkersUseObjectPresence() throws Exception {
        Map<String, Object> params = ServerProcessLifecycle.initializeParamsV2();
        assertEquals(2, params.get("protocolVersion"));
        Map<?, ?> capabilities = (Map<?, ?>) params.get("capabilities");
        assertFalse(capabilities.containsKey("fs"));
        assertFalse(capabilities.containsKey("terminal"));
        assertTrue(capabilities.get("elicitation") instanceof Map);
        Object session = capabilities.get("session");
        assertTrue(session instanceof Map);
        assertTrue(((Map<?, ?>) session).get("compaction") instanceof Map,
                "v2 initialize must advertise session.compaction");
        assertTrue(((Map<?, ?>) session).get("notices") instanceof Map,
                "v2 initialize must advertise session.notices");
        assertTrue(params.get("info") instanceof Map);

        Field versionField = ServerProcessLifecycle.class.getDeclaredField("protocolVersion");
        versionField.setAccessible(true);
        versionField.set(lifecycle, AcpProtocolVersion.V2);
        JsonNode response = toJsonNode(obj("capabilities", obj("session",
                obj("prompt", obj("image", obj()).put("embeddedContext", obj()).put("audio", java.util.Map.of()))
                        .put("mcp", obj("http", obj()).put("stdio", obj()))
                        .put("systemPrompt", obj()))));
        lifecycle.capturePromptAndMcpCapabilities(response);

        assertTrue(lifecycle.isImageSupported());
        assertTrue(lifecycle.isEmbeddedContextSupported());
        assertTrue(lifecycle.isAudioSupported());
        assertTrue(lifecycle.isMcpHttpSupported());
        assertFalse(lifecycle.isMcpSseSupported());
        assertTrue(lifecycle.isSystemPromptSupported());
        assertTrue(lifecycle.isStandardSystemPromptSupported());
        assertFalse(lifecycle.isAntigravitySystemPromptSupported());
        assertFalse(lifecycle.isMetaSystemPromptSupported());
    }

    @Test
    void initializeAdvertisesGooseCustomNotificationsOnlyForGoose() {
        Map<String, Object> otherCaps = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);
        assertTrue(otherCaps.containsKey("fs"), "fs capabilities stay advertised");
        assertEquals(Boolean.FALSE, otherCaps.get("terminal"));
        assertFalse(otherCaps.containsKey("_meta"),
                "vendor _meta.goose.customNotifications must not be advertised to other harnesses");

        lifecycle.setLaunchedHarnessForTest(HarnessCatalog.GOOSE);
        Map<String, Object> caps = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);
        Object meta = caps.get("_meta");
        assertTrue(meta instanceof Map, "client capabilities carry a _meta block for goose");
        Object goose = ((Map<?, ?>) meta).get("goose");
        assertTrue(goose instanceof Map, "_meta carries the goose section");
        assertEquals(Boolean.TRUE, ((Map<?, ?>) goose).get("customNotifications"),
                "goose only sends _goose/unstable/session/update when this flag is set");

        // Auto-detected Goose: an explicit unknown harness id leaves the snapshot
        // UNKNOWN, so the spawn-time binary name must still opt in. The resolver is
        // deliberately not mocked for a path here: clientCapabilities must read only
        // the snapshots, never re-resolve the executable at handshake time.
        lifecycle.setLaunchedHarnessForTest(HarnessCatalog.UNKNOWN);
        lifecycle.setLaunchedBinaryNameForTest("goose");
        Map<String, Object> autoDetected = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);
        assertTrue(autoDetected.containsKey("_meta"),
                "a goose binary must receive the opt-in even when the snapshot is UNKNOWN");

        // A non-goose spawn-time binary must not opt in, whatever the live
        // preference or executable path says by handshake time.
        lifecycle.setLaunchedBinaryNameForTest("opencode");
        Map<String, Object> notGoose = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);
        assertFalse(notGoose.containsKey("_meta"),
                "a non-goose binary name must not receive the goose opt-in");
    }

    @Test
    void initializeAdvertisesCompactionReporting() {
        Map<String, Object> caps = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);

        Object sessionCaps = caps.get("sessionCapabilities");
        assertTrue(sessionCaps instanceof Map, "client capabilities carry a sessionCapabilities block");
        assertTrue(((Map<?, ?>) sessionCaps).get("compaction") instanceof Map,
                "compaction must be advertised or compliant agents never report it");
        assertTrue(((Map<?, ?>) sessionCaps).get("notices") instanceof Map,
                "notices must be advertised or compliant agents stay silent");
        Object configCaps = ((Map<?, ?>) sessionCaps).get("configOptions");
        assertTrue(configCaps instanceof Map, "configOptions capability must be advertised");
        assertTrue(((Map<?, ?>) configCaps).get("boolean") instanceof Map,
                "boolean config options must be advertised so agents may send toggles");
        assertTrue(caps.get("plan") instanceof Map,
                "keyed plan_update/plan_removed capability must be advertised");
    }

    @Test
    void initializeAdvertisesBothElicitationModes() {
        Map<String, Object> caps = lifecycle.clientCapabilities(AcpFsPolicy.READ_ONLY);

        Object elicitation = caps.get("elicitation");
        assertTrue(elicitation instanceof Map, "client capabilities carry an elicitation block");
        Map<?, ?> modes = (Map<?, ?>) elicitation;
        assertTrue(modes.get("form") instanceof Map,
                "form mode must be advertised so agents know elicitation/create is rendered");
        assertTrue(modes.get("url") instanceof Map,
                "url mode must be advertised so agents offer out-of-band links");
    }

    @Test
    void initializeAdvertisesWritesOnlyWhenThePolicyAllowsThem() {
        assertEquals(Boolean.TRUE, ServerProcessLifecycle.fsCapabilities(AcpFsPolicy.ALLOW).get("readTextFile"));
        assertEquals(Boolean.TRUE,
                ServerProcessLifecycle.fsCapabilities(AcpFsPolicy.ALLOW).get("writeTextFile"));
        assertEquals(Boolean.TRUE, ServerProcessLifecycle
                .fsCapabilities(AcpFsPolicy.READ_ANY_WRITE_PROJECT).get("readTextFile"));
        assertEquals(Boolean.TRUE, ServerProcessLifecycle
                .fsCapabilities(AcpFsPolicy.READ_ANY_WRITE_PROJECT).get("writeTextFile"));
        assertEquals(Boolean.TRUE, ServerProcessLifecycle.fsCapabilities(AcpFsPolicy.READ_ONLY).get("readTextFile"));
        assertEquals(Boolean.FALSE,
                ServerProcessLifecycle.fsCapabilities(AcpFsPolicy.READ_ONLY).get("writeTextFile"));
    }

    @Test
    void stopServerResetsCapabilities() throws Exception {
        Field field = ServerProcessLifecycle.class.getDeclaredField("connectedSession");
        field.setAccessible(true);
        ((ConnectedSession) field.get(lifecycle)).setHarness(HarnessCatalog.GEMINI);
        assertEquals(HarnessCatalog.GEMINI, lifecycle.getCapabilities());

        lifecycle.stopServer();

        assertEquals(HarnessCatalog.UNKNOWN, lifecycle.getCapabilities());
    }

    @Test
    void stopServerTwiceDoesNotThrow() {
        lifecycle.stopServer();
        lifecycle.stopServer();
        assertTrue(lifecycle.isClosing());
    }

    @Test
    void setHarnessListenerDoesNotThrow() {
        lifecycle.setHarnessListener(cap -> {});
    }

    @Test
    void restartServerAfterStopWorks() {
        lifecycle.stopServer();
        assertTrue(lifecycle.isClosing());
        lifecycle.restartServer();
        assertFalse(lifecycle.isClosing());
    }

    @Test
    void ensureStartedIsIdempotent() {
        lifecycle.ensureStarted();
        lifecycle.ensureStarted();
    }

    @Test
    void rebindRequiresTheExperimentalProjectSwitchSetting() throws Exception {
        File a = Files.createTempDirectory("acp-cwd-a").toFile();
        File b = Files.createTempDirectory("acp-cwd-b").toFile();
        try {
            // Disabled by default while the feature stabilises.
            PluginSettings.setProjectSwitchRestartForTest(false);
            assertFalse(ServerProcessLifecycle.shouldRebind(b, a),
                    "a project switch must not restart the server unless the setting is on");

            PluginSettings.setProjectSwitchRestartForTest(true);
            assertTrue(ServerProcessLifecycle.shouldRebind(b, a));
            assertFalse(ServerProcessLifecycle.shouldRebind(a, a), "same directory never restarts");
            assertFalse(ServerProcessLifecycle.shouldRebind(null, a), "no target never restarts");
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    @Test
    void sameDirectoryResolvesDotSegmentsAndSymlinks() throws Exception {
        File dir = Files.createTempDirectory("acp-cwd").toFile();
        assertTrue(ServerProcessLifecycle.sameDirectory(dir, new File(dir, ".")),
                "a redundant dot segment must not trigger a restart");
        assertFalse(ServerProcessLifecycle.sameDirectory(dir, new File(dir, "other")));
        assertTrue(ServerProcessLifecycle.sameDirectory(null, null));
        assertFalse(ServerProcessLifecycle.sameDirectory(dir, null));
    }

    @Test
    void ensureStartedInBindsAndClearsAVanishedDirectory() throws Exception {
        File dir = Files.createTempDirectory("acp-cwd").toFile();
        PluginSettings.setProjectSwitchRestartForTest(true);
        try {
            lifecycle.ensureStartedIn(dir);
            assertEquals(dir.getAbsoluteFile(), lifecycle.boundWorkDir());

            // The project directory no longer exists: the binding must be cleared,
            // or every later start retries a path ProcessBuilder cannot use.
            lifecycle.ensureStartedIn(new File(dir, "gone"));
            assertNull(lifecycle.boundWorkDir());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    @Test
    void bindingIsIgnoredWhileTheExperimentalSettingIsOff() throws Exception {
        File dir = Files.createTempDirectory("acp-cwd").toFile();
        PluginSettings.setProjectSwitchRestartForTest(false);
        lifecycle.ensureStartedIn(dir);
        assertNull(lifecycle.boundWorkDir(),
                "with the feature off the server must start unbound, as before cwd binding");

        // A binding left over from when the feature was enabled must not be used
        // after the user turns it off: v1.27.0 always spawned unbound.
        PluginSettings.setProjectSwitchRestartForTest(true);
        lifecycle.ensureStartedIn(dir);
        assertEquals(dir.getAbsoluteFile(), lifecycle.boundWorkDir());
        PluginSettings.setProjectSwitchRestartForTest(false);
        assertNull(lifecycle.spawnDirectory());
        PluginSettings.setProjectSwitchRestartForTest(true);
        assertEquals(dir.getAbsoluteFile(), lifecycle.spawnDirectory());
        PluginSettings.setProjectSwitchRestartForTest(false);
    }

    @Test
    void restartInstallsAFreshReadyFutureAndFailsThePrevious() {
        CompletableFuture<Void> previous = lifecycle.readyFuture();
        lifecycle.restartServer();
        assertNotSame(previous, lifecycle.readyFuture(),
                "a restart must not let the old initialize complete the new generation's future");
        assertTrue(previous.isCompletedExceptionally(),
                "waiters of the replaced generation must be unblocked, not left hanging");
    }

    @Test
    void reconnectRPAndTaskManagement() {
        assertNull(lifecycle.reconnectRP());
        lifecycle.setReconnectTask(null);
    }

    @Test
    void sessionResponseStampsDerivedFlags() {
        // A configOptions array on the wire plus model and mode rows proves all three.
        Harness stamped = ServerProcessLifecycle.deriveSessionFlags(flagsFalseBase(),
                selectable("model", "mode"), true);
        assertTrue(stamped.supportsSessionSetConfigOption());
        assertTrue(stamped.supportsModelSelection());
        assertTrue(stamped.supportsAgentList());
    }

    @Test
    void legacyModesOnlyStampAgentButNotConfigOptionRpc() {
        // openhands shape: no configOptions array, legacy modes converted to a mode row.
        Harness stamped = ServerProcessLifecycle.deriveSessionFlags(
                flagsFalseBase(), selectable("mode"), false);
        assertFalse(stamped.supportsSessionSetConfigOption());
        assertFalse(stamped.supportsModelSelection());
        assertTrue(stamped.supportsAgentList());
    }

    @Test
    void derivationWithoutLearningKeepsTheInstance() {
        Harness base = flagsFalseBase();
        assertSame(ServerProcessLifecycle.deriveSessionFlags(base, null, false), base);
        assertNotSame(ServerProcessLifecycle.deriveSessionFlags(
                base, selectable("model", "mode"), true), base);
    }

    @Test
    void applySessionConfigCapabilitiesStampsTheResolvedHarness() {
        lifecycle.applySessionConfigCapabilities(selectable("model"), true);
        assertTrue(lifecycle.getCapabilities().supportsSessionSetConfigOption());
        assertTrue(lifecycle.getCapabilities().supportsModelSelection());
        assertFalse(lifecycle.getCapabilities().supportsAgentList());
    }

    /** A harness with the three session-derived flags off, like a catalog base entry. */
    private static Harness flagsFalseBase() {
        return Harness.builder("t", "T", "t")
                .supportsSessionSetConfigOption(false)
                .supportsModelSelection(false)
                .supportsAgentList(false)
                .build();
    }

    /** One converted config row per named category, each carrying a selectable value. */
    private static List<SessionConfigOption> selectable(String... categories) {
        List<SessionConfigOption> options = new ArrayList<>();
        for (String category : categories) {
            options.add(new SessionConfigOption(category, category, null, category, "select",
                    null, List.of(new SessionConfigSelectOption("v", "V", null))));
        }
        return options;
    }

    /** Minimal ToolExecutor that does nothing. */
    private static class NoOpToolExecutor implements ToolExecutor {
        @Override public void start() {}

        @Override public void setMcpAuthMode(McpAuthMode mode) {}

        @Override public void stop() {}

        @Override public CompletableFuture<Void> waitForReady() { return CompletableFuture.completedFuture(null); }

        @Override public void disable() {}

        @Override public boolean isDisabled() { return false; }

        @Override public void checkServerSupport(Harness c) {}

        @Override public List<Map<String, Object>> getServerConfig() { return List.of(); }

        @Override public McpServerStatus embeddedServerStatus() {
            return new McpServerStatus("nb", "http", McpServerStatus.State.OFF, "");
        }
    }
}
