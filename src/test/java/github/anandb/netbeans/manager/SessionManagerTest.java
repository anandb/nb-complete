package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.typedArray;
import static github.anandb.netbeans.json.Json.val;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.List;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.manager.strategy.StrategyRegistry;
import github.anandb.netbeans.model.HarnessCatalog;


import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.ObjectBuilder;
import github.anandb.netbeans.json.TypedArrayBuilder;

import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.model.MigrationReport;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.model.ContextReport;
import github.anandb.netbeans.model.ModelsInfo;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.model.Harness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SessionManagerTest {

    @Mock
    private ProcessManager processManager;

    @Mock
    private ToolExecutor toolExecutor;

    private SessionManager sessionManager;
    private final ObjectMapper mapper = MapperSupplier.get();
    private MockedStatic<ProcessManager> pmMock;

    @BeforeEach
    void setUp() throws Exception {
        // Mock ProcessManager.getInstance() to return our mock
        pmMock = mockStatic(ProcessManager.class);
        pmMock.when(ProcessManager::getInstance).thenReturn(processManager);

        // Configure mock delegates
        when(processManager.whenReady()).thenReturn(CompletableFuture.completedFuture(null));
        when(processManager.getToolExecutor()).thenReturn(toolExecutor);
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(toolExecutor.waitForReady()).thenReturn(CompletableFuture.completedFuture(null));
        when(toolExecutor.getServerConfig()).thenReturn(List.of());
        // Default stub for 2-param sendRequest (e.g. session/prompt from PreambleSender)
        when(processManager.sendRequest(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(processManager.stopMessage(any())).thenReturn(CompletableFuture.completedFuture(null));

        // Construct directly rather than via getInstance(): SessionManager is
        // registered in META-INF/services (SessionControl), and
        // MetaInfServicesLookup CACHES the instance it instantiates. A later
        // test would get the cached instance whose SessionRpcClient is bound to
        // an EARLIER test's ProcessManager mock, so sendRequest verifies
        // against the wrong mock.
        // Most tests below assert the cwd-binding path; the off-path tests turn
        // it off explicitly. tearDown restores the default.
        PluginSettings.setProjectSwitchRestartForTest(true);
        sessionManager = new SessionManager();
        // Never let a unit test reach the production store: its database lives on
        // disk under the user directory, and these tests must stay in memory.
        sessionManager.setStoreForTest(new InMemorySessionStore());
    }

    @AfterEach
    void tearDown() {
        PluginSettings.setProjectSwitchRestartForTest(false);
        NbPreferences.forModule(PreferenceKeys.class).remove(PreferenceKeys.ACP_HARNESS_ID);
        if (pmMock != null) {
            pmMock.close();
        }
    }

    @Test
    void testCreateSession() throws Exception {
        JsonNode mockResponse = toJsonNode(obj("id", "new-id").put("title", "New"));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));

        sessionManager.createSession("/test/cwd").get(5, TimeUnit.SECONDS);
        // The server must be rebound to the session's cwd BEFORE session/new is issued.
        var order = inOrder(processManager);
        order.verify(processManager).ensureStartedIn(new File("/test/cwd"));
        order.verify(processManager).sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void createSessionDoesNotBindWhenProjectSwitchRestartIsDisabled() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        JsonNode mockResponse = toJsonNode(obj("id", "v127-id").put("title", "V127"));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));

        sessionManager.createSession("/test/cwd").get(5, TimeUnit.SECONDS);

        // v1.27.0 behaviour: a session request never starts or rebinds the server.
        verify(processManager, never()).ensureStartedIn(any());
        verify(processManager).sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void preambleChunksAreGatedByTheEnableToggleAndFollowTheUserText() throws Exception {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        String originalPreamble = PluginSettings.getPreamble();
        try {
            PluginSettings.setPreamble("custom-preamble-a\n---\ncustom-preamble-b");

            PluginSettings.setPreambleEnabled(false);
            assertNull(PreambleSender.preambleChunks(),
                    "checkbox off means no critical rules, WSL block or user preamble");

            PluginSettings.setPreambleEnabled(true);
            // A delayed preference event can briefly replay the previous value.
            String[] chunks = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (chunks == null && System.nanoTime() < deadline) {
                chunks = PreambleSender.preambleChunks();
                if (chunks == null) {
                    Thread.sleep(10);
                }
            }
            assertNotNull(chunks);
            assertEquals(2, chunks.length, "the prompt is split on the --- separator");
            assertTrue(chunks[0].contains("NEVER automatically commit"),
                    "critical rules must lead the first chunk");
            assertTrue(chunks[0].contains("custom-preamble-a"));
            assertEquals("custom-preamble-b", chunks[1]);
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
            PluginSettings.setPreamble(originalPreamble);
        }
    }

    @Test
    void createSessionDoesNotMarkLocalWhenSessionListSupported() throws Exception {
        JsonNode mockResponse = toJsonNode(obj("sessionId", "listed-id").put("title", "Listed"));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);
        sessionManager.createSession("/test/cwd").get(5, TimeUnit.SECONDS);
        assertTrue(cacheManager().getLocallyCreatedIds("opencode").isEmpty());
        assertTrue(cacheManager().getLocallyCreatedIds(null).isEmpty());
    }

    @Test
    void createSessionMarksLocalWhenSessionListUnsupported() throws Exception {
        JsonNode mockResponse = toJsonNode(obj("sessionId", "gemini-id").put("title", "Gemini"));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));
        // session/list is runtime-stamped; the stamp decides local tracking.
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GEMINI.withSessionList(false));
        sessionManager.createSession("/test/cwd").get(5, TimeUnit.SECONDS);
        assertTrue(cacheManager().getLocallyCreatedIds(null).contains("gemini-id"));
    }

    @Test
    void retainSessionsForDirectoriesDropsClosedProjectAndEmptyOpenList() {
        Session open = cachedSession("open", "/p1");
        Session closed = cachedSession("closed", "/p2");
        Session noCwd = Session.builder().id("bare").title("bare")
                .mcpServers(List.of()).configOptions(List.of()).build();
        List<Session> retained = SessionCatalog.retainSessionsForDirectories(
                List.of(open, closed, noCwd), List.of("/p1"));
        assertEquals(1, retained.size());
        assertEquals("open", retained.get(0).id());
        assertTrue(SessionCatalog.retainSessionsForDirectories(List.of(open), List.of()).isEmpty());
    }

    @Test
    void refreshLocalSessionsHidesClosedProjectButKeepsPersistedId(@TempDir Path projectRoot) throws Exception {
        SessionMetadataStore metadata = metadataStore();
        Method updateMeta = SessionMetadataStore.class.getDeclaredMethod("update",
                String.class, Function.class);
        updateMeta.setAccessible(true);
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GEMINI.withSessionList(false));
        ProjectQuery pq = mock(ProjectQuery.class);
        Project project = mock(Project.class);
        String projectPath = projectRoot.toFile().getAbsolutePath();
        FileObject dir = FileUtil.toFileObject(projectRoot.toFile());
        when(project.getProjectDirectory()).thenReturn(dir);
        when(pq.getAllOpenProjects()).thenReturn(new Project[] {project});

        try (MockedStatic<Lookup> lookupMock = mockStatic(Lookup.class)) {
            Lookup mockLookup = mock(Lookup.class);
            lookupMock.when(Lookup::getDefault).thenReturn(mockLookup);
            when(mockLookup.lookup(ProjectQuery.class)).thenReturn(pq);

            cacheManager().addLocallyCreated(cachedSession("keep", projectPath), null);
            cacheManager().addLocallyCreated(cachedSession("gone", "/closed"), null);
            updateMeta.invoke(metadata, "keep",
                    (Function<SessionMetadata, SessionMetadata>)
                    m -> new SessionMetadata(m.title(), m.usage(), m.hidden(), projectPath));
            updateMeta.invoke(metadata, "gone",
                    (Function<SessionMetadata, SessionMetadata>)
                    m -> new SessionMetadata(m.title(), m.usage(), m.hidden(), "/closed"));

            // Drop the live caches: the store is the only remaining record of these
            // sessions, so a refresh has to rebuild them from it.
            Field listField = SessionCacheManager.class.getDeclaredField("cachedSessions");
            listField.setAccessible(true);
            listField.set(cacheManager(), new CopyOnWriteArrayList<>());
            Field mapField = SessionCacheManager.class.getDeclaredField("locallyCreatedSessionToAgentMap");
            mapField.setAccessible(true);
            ((Map<?, ?>) mapField.get(cacheManager())).clear();

            sessionManager.refreshSessions();
            long deadline = System.currentTimeMillis() + 3000;
            while (cacheManager().getCachedSessions().size() != 1
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
        }
        List<Session> shown = cacheManager().getCachedSessions();
        assertEquals(1, shown.size());
        assertEquals("keep", shown.get(0).id());
        assertTrue(cacheManager().getLocallyCreatedIds(null).contains("gone"),
                "closed-project id stays in the store for when that project reopens");
    }

    /**
     * In-memory {@link SessionStore} for the tests. The production store opens an
     * H2 database under the user directory, which a unit test must not touch, so
     * this keeps the contract's observable behaviour — newest-first metadata and an
     * append-only history — without the database.
     */
    static final class InMemorySessionStore implements SessionStore {

        private final List<String> history = new ArrayList<>();
        private final Map<String, Map<String, SessionMetadata>> metadata = new LinkedHashMap<>();
        private final Map<String, String> lastViewed = new LinkedHashMap<>();

        @Override
        public void load() {
            // Nothing to load: the data is already here.
        }

        @Override
        public MigrationReport migrateLegacyPrefs() {
            return MigrationReport.none();
        }

        @Override
        public List<String> inputHistory() {
            return List.copyOf(history);
        }

        @Override
        public void appendInputHistory(String text) {
            if (text == null || text.isEmpty()) {
                return;
            }
            history.add(text);
        }

        @Override
        public void clearInputHistory() {
            history.clear();
        }

        @Override
        public Map<String, SessionMetadata> sessionMetadata(String harnessId) {
            Map<String, SessionMetadata> bucket = metadata.get(SessionStore.bucketName(harnessId));
            return bucket != null ? bucket : Map.of();
        }

        @Override
        public void saveSessionMetadata(String harnessId, String sessionId, SessionMetadata meta) {
            if (sessionId == null || meta == null) {
                return;
            }
            Map<String, SessionMetadata> bucket =
                    metadata.computeIfAbsent(SessionStore.bucketName(harnessId), k -> new LinkedHashMap<>());
            LinkedHashMap<String, SessionMetadata> next = new LinkedHashMap<>();
            next.put(sessionId, meta);
            bucket.forEach((id, value) -> {
                if (!sessionId.equals(id)) {
                    next.put(id, value);
                }
            });
            metadata.put(SessionStore.bucketName(harnessId), next);
        }

        @Override
        public String lastViewedSessionId(String harnessId) {
            return lastViewed.get(SessionStore.bucketName(harnessId));
        }

        @Override
        public void setLastViewedSessionId(String harnessId, String sessionId) {
            String bucket = SessionStore.bucketName(harnessId);
            if (sessionId == null || sessionId.isBlank()) {
                lastViewed.remove(bucket);
            } else {
                lastViewed.put(bucket, sessionId);
            }
        }
    }

    /** Listener that captures the options passed to onSessionLoaded. */
    private volatile List<SessionConfigOption> lastLoadedOptions;
    private volatile String lastLoadedSessionId;
    private volatile Boolean lastLoadedStartup;
    private volatile String lastError;
    private volatile String lastRenamedId;
    private final AtomicBoolean loadingBecameFalse = new AtomicBoolean();
    private final AtomicInteger startedCount = new AtomicInteger();

    private SessionListener mockListener() {
        return new SessionListener() {
            @Override public void onSessionStarted(String sessionId) {
                startedCount.incrementAndGet();
            }

            @Override public void onSessionLoading(boolean isLoading) {
                if (!isLoading) {
                    loadingBecameFalse.set(true);
                }
            }

            @Override public void onSessionLoaded(String sessionId,
                    List<SessionConfigOption> configOptions, boolean isStartup) {
                lastLoadedSessionId = sessionId;
                lastLoadedOptions = configOptions;
                lastLoadedStartup = isStartup;
            }

            @Override public void onSessionListUpdated(List<Session> sessions) {}

            @Override public void onSessionError(String message) {
                lastError = message;
            }

            @Override public void onSessionUpdate(SessionUpdate update) {}

            @Override public void onSessionRenamed(String sessionId) {
                lastRenamedId = sessionId;
            }
        };
    }

    private SessionCacheManager cacheManager() throws Exception {
        Field cacheField = SessionManager.class.getDeclaredField("cacheManager");
        cacheField.setAccessible(true);
        return (SessionCacheManager) cacheField.get(sessionManager);
    }

    private SessionMetadataStore metadataStore() throws Exception {
        Field metadataField = SessionManager.class.getDeclaredField("metadata");
        metadataField.setAccessible(true);
        return (SessionMetadataStore) metadataField.get(sessionManager);
    }

    private Session cachedSession(String id, String cwd) {
        return Session.builder().id(id).title(id).cwd(cwd).updatedAt("2026-09-12T00:00:00Z")
                .mcpServers(List.of()).configOptions(List.of()).build();
    }

    private void seedCachedSession(String id, String cwd) throws Exception {
        cacheManager().addLocallyCreated(cachedSession(id, cwd), null);
    }

    private void stubSessionLoad(JsonNode response) {
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(response));
    }

    private void awaitLoaded() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (lastLoadedSessionId == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
    }

    private void awaitLoaded(String expectedId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!expectedId.equals(lastLoadedSessionId) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
    }

    private void driveToStreaming(String sessionId) throws Exception {
        Field sid = SessionManager.class.getDeclaredField("currentSessionId");
        sid.setAccessible(true);
        sid.set(sessionManager, sessionId);
        assertTrue(sessionManager.getStateMachine().transitionTo(SessionState.LOADING));
        assertTrue(sessionManager.getStateMachine().transitionTo(SessionState.STREAMING));
    }

    @Test
    void testCreateSessionHermesModelsModesBecomeConfigOptions() throws Exception {
        // Hermes-style session/new response: models/modes as structured fields,
        // no title, no configOptions. Models and modes must survive the title
        // fallback and be converted into config options for the dropdowns.
        JsonNode mockResponse = mapper.readTree(
                "{\"sessionId\":\"hermes-1\",\"cwd\":\"/test/cwd\","
                + "\"models\":{\"availableModels\":["
                + "{\"modelId\":\"opencode-go:omen-alpha\",\"name\":\"OpenCode Go · omen-alpha\",\"description\":\"Provider: OpenCode Go\"},"
                + "{\"modelId\":\"opencode-go:glm-5.3\",\"name\":\"OpenCode Go · glm-5.3\",\"description\":\"Provider: OpenCode Go\"}"
                + "],\"currentModelId\":\"opencode-go:omen-alpha\"},"
                + "\"modes\":{\"availableModes\":["
                + "{\"id\":\"default\",\"name\":\"Default\",\"description\":\"Ask before edits.\"}"
                + "],\"currentModeId\":\"default\"}}");
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));

        CompletableFuture<Session> future = sessionManager.createSession("/test/cwd");
        Session created = future.get(5, TimeUnit.SECONDS);

        assertEquals("hermes-1", created.id());
        // Title fallback ran (no title in response) and must not drop models/modes
        assertEquals("hermes-1", created.title());
        assertTrue(created.models() != null && created.models().availableModels().size() == 2);
        assertTrue(created.modes() != null && created.modes().availableModes().size() == 1);

        sessionManager.addSessionListener(mockListener());
        sessionManager.createNewSession("/test/cwd");
        // notifySessionLoaded fires from the async chain; wait for it
        long deadline = System.currentTimeMillis() + 5000;
        List<SessionConfigOption> opts = null;
        while (opts == null && System.currentTimeMillis() < deadline) {
            opts = lastLoadedOptions;
            Thread.sleep(50);
        }
        assertTrue(opts != null && opts.size() == 2, "expected model+mode config options");
        for (SessionConfigOption o : opts) {
            if ("model".equals(o.category())) {
                assertEquals("model", o.id());
                assertTrue(o.options().size() == 2);
                assertEquals("opencode-go:omen-alpha", o.currentValue());
            }
            if ("mode".equals(o.category())) {
                assertEquals("default", o.currentValue());
            }
        }
    }

    @Test
    void testCreateSessionPiRustFlatModelsArray() throws Exception {
        // pi-rust reports models as a flat array ({id,name,provider}) next to
        // configOptions. The array must not abort Session deserialization, and
        // the provider/id combination must match the configOptions values.
        JsonNode mockResponse = mapper.readTree(
                "{\"sessionId\":\"pi-1\",\"cwd\":\"/test/cwd\","
                + "\"models\":[{\"id\":\"anthropic.claude-3-5-haiku-20241022-v1:0\","
                + "\"name\":\"Claude Haiku 3.5\",\"provider\":\"amazon-bedrock\"}],"
                + "\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"type\":\"select\","
                + "\"currentValue\":\"amazon-bedrock/anthropic.claude-3-5-haiku-20241022-v1:0\","
                + "\"options\":[]}]}");
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));

        Session created = sessionManager.createSession("/test/cwd").get(5, TimeUnit.SECONDS);

        assertEquals("pi-1", created.id());
        assertEquals(1, created.models().availableModels().size());
        assertEquals("amazon-bedrock/anthropic.claude-3-5-haiku-20241022-v1:0",
                created.models().availableModels().get(0).modelId());
        assertEquals("Claude Haiku 3.5", created.models().availableModels().get(0).name());
        assertNull(created.models().currentModelId());
        assertEquals(1, created.configOptions().size());
    }

    @Test
    void modelIdFromOptionsMatchesByIdCategoryOrName() {
        assertEquals("m", SessionOptionsCoordinator.modelIdFromOptions(List.of(
                new SessionConfigOption("model", "Model", "", "model", "select", "m", List.of()))));
        assertEquals("by-name", SessionOptionsCoordinator.modelIdFromOptions(List.of(
                new SessionConfigOption("x", "Model", "", null, "select", "by-name", List.of()))));
        assertNull(SessionOptionsCoordinator.modelIdFromOptions(null));
        assertNull(SessionOptionsCoordinator.modelIdFromOptions(List.of()));
        assertNull(SessionOptionsCoordinator.modelIdFromOptions(List.of(
                new SessionConfigOption("mode", "Mode", "", "mode", "select", "default", List.of()))));
        assertNull(SessionOptionsCoordinator.modelIdFromOptions(List.of(
                new SessionConfigOption("model", "Model", "", "model", "select", "  ", List.of()))));
    }

    @Test
    void junieGetsABootstrapModelBeforeTheServerReportsOne() {
        List<SessionConfigOption> options = SessionOptionsCoordinator.withBootstrapModel(HarnessCatalog.JUNIE, null);
        assertEquals(1, options.size());
        assertEquals("model", options.get(0).category());
        assertEquals("junie-lite", options.get(0).currentValue());
        assertEquals("junie-lite", options.get(0).options().get(0).value());
        assertEquals("Lite", options.get(0).options().get(0).name());

        // A server-reported model option (Junie after set_model) is left untouched.
        List<SessionConfigOption> reported = List.of(new SessionConfigOption(
                "model", "Model", "", "model", "select", "v1:12:jetbrains-ai:junie-lite", List.of()));
        assertEquals(reported, SessionOptionsCoordinator.withBootstrapModel(HarnessCatalog.JUNIE, reported));

        // Harnesses that pick their own model get no synthetic row.
        assertNull(SessionOptionsCoordinator.withBootstrapModel(HarnessCatalog.OMP, null));
        assertEquals("", HarnessCatalog.OMP.bootstrapModelId());
    }

    @Test
    void modelIdFromOptionsCanonicalisesTheSeparator() {
        // The store writes the canonical form, so the getter must answer in the
        // same form or a caller comparing the two sees a mismatch.
        assertEquals("opencode-go/deepseek-v4.1-flash", SessionOptionsCoordinator.modelIdFromOptions(List.of(
                new SessionConfigOption("model", "Model", "", "model", "select",
                        "opencode-go:deepseek-v4.1-flash", List.of()))));
    }

    @Test
    void aSessionWithNoModelInfoHasNoModel() {
        // Deliberately null rather than a process-global guess: a model belongs to
        // a session, and answering from another session's last choice would stamp
        // this session's usage row with the wrong model.
        assertNull(sessionManager.getSessionModelId("never-seen"));
        assertNull(sessionManager.getSessionModelId(null));
    }

    @Test
    void gooseStyleModelConfigOptionFeedsSessionModelId() throws Exception {
        // omp/pi-acp report the model only as a "model" config option and send
        // neither a models object nor session/set_model. Attribution must still
        // see the model, or every usage row lands with a null model.
        JsonNode mockResponse = mapper.readTree(
                "{\"sessionId\":\"goose-1\",\"cwd\":\"/test/cwd\",\"modes\":{"
                + "\"availableModes\":[{\"id\":\"default\",\"name\":\"Default\"}],\"currentModeId\":\"default\"},"
                + "\"configOptions\":[{\"id\":\"model\",\"category\":\"model\",\"name\":\"Model\","
                + "\"type\":\"select\",\"currentValue\":\"opencode-go/mimo-v2.5\",\"options\":[]}]}");
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mockResponse));

        sessionManager.addSessionListener(mockListener());
        sessionManager.createNewSession("/test/cwd");
        long deadline = System.currentTimeMillis() + 5000;
        while (lastLoadedSessionId == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }

        assertEquals("goose-1", lastLoadedSessionId);
        assertEquals("opencode-go/mimo-v2.5", sessionManager.getSessionModelId("goose-1"));
    }

    @Test
    void setModelOverridesStaleSessionSnapshot() throws Exception {
        // session/new records the initial model; a later switch leaves models()
        // stale. The recorded switch must win, or usage is misattributed.
        when(processManager.sendRequest(eq("session/set_model"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(null));
        cacheManager().cacheSession(Session.builder().id("s1").title("s1").cwd("/test/cwd")
                .updatedAt("2026-09-12T00:00:00Z").mcpServers(List.of()).configOptions(List.of())
                .models(new ModelsInfo(List.of(), "old-model")).build());

        sessionManager.setSessionModel("s1", "new-model").get(5, TimeUnit.SECONDS);

        assertEquals("new-model", sessionManager.getSessionModelId("s1"));
    }

    @Test
    void constructorRegistersPreRestartHandler() {
        // The restart hook resets session readiness and prompt activity before the next load.
        verify(processManager).setPreRestartHandler(any());
    }

    @Test
    void resetForServerRestartRecoversFromStuckLoadingState() {
        // Simulate a session/load that never completed (server died mid-load):
        // the state machine is wedged in LOADING, which would make the
        // post-restart loadSession() refuse to run.
        assertTrue(sessionManager.getStateMachine().transitionTo(SessionState.LOADING));

        sessionManager.resetForServerRestart();

        assertEquals(SessionState.IDLE, sessionManager.getStateMachine().getState());
        assertTrue(sessionManager.getStateMachine().canSendMessage()
                || sessionManager.getStateMachine().getState() == SessionState.IDLE);
        assertTrue(sessionManager.getStateMachine().canLoadSession());
    }

    @Test
    void resetForServerRestartIsIdempotentFromIdle() {
        sessionManager.resetForServerRestart();
        assertEquals(SessionState.IDLE, sessionManager.getStateMachine().getState());
        // A second reset must not throw or log an invalid-transition warning.
        sessionManager.resetForServerRestart();
        assertEquals(SessionState.IDLE, sessionManager.getStateMachine().getState());
    }

    @Test
    void testGetStateAndCanSendMessage() {
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        // canSendMessage() returns true only in STREAMING state
        assertFalse(sessionManager.canSendMessage());
        assertFalse(sessionManager.canStopMessage());
    }

    @Test
    void testGetAndSetCustomTitle() {
        sessionManager.setCustomTitle("s1", "My Title");
        // Title IS stored, so getCustomTitle returns it regardless of default
        assertEquals("My Title", sessionManager.getCustomTitle("s1", null));
        assertEquals("My Title", sessionManager.getCustomTitle("s1", "default"));
        // Unknown session returns default
        assertEquals("fallback", sessionManager.getCustomTitle("unknown", "fallback"));
    }

    @Test
    void testGetSessionTitle() {
        // No cached session → returns null
        assertNull(sessionManager.getSessionTitle("s2"));
    }

    @Test
    void testHiddenSessions() {
        assertFalse(sessionManager.isHidden("h1"));
        sessionManager.setHidden("h1", true);
        assertTrue(sessionManager.isHidden("h1"));
        sessionManager.setHidden("h1", false);
        assertFalse(sessionManager.isHidden("h1"));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void testSetHiddenBulkHidesEverySessionWithOneStoreWrite() {
        SessionMetadata m1 = new SessionMetadata("S1", "5,10", false, "/p1");
        SessionMetadata m2 = new SessionMetadata("S2", null, false, "/p2");
        SessionStore store = mock(SessionStore.class);
        when(store.sessionMetadata(any())).thenReturn(Map.of("b1", m1, "b2", m2));
        sessionManager.setStoreForTest(store);

        sessionManager.setHiddenBulk(List.of("b1", "b2"), true);

        ArgumentCaptor<Map<String, SessionMetadata>> captor = ArgumentCaptor.forClass(Map.class);
        verify(store, times(1)).saveSessionMetadataBulk(any(), captor.capture());
        verify(store, never()).saveSessionMetadata(any(), any(), any());

        Map<String, SessionMetadata> written = captor.getValue();
        assertEquals(2, written.size());
        assertTrue(written.get("b1").hidden());
        assertTrue(written.get("b2").hidden());
        // Everything except the hidden flag must be carried over untouched.
        assertEquals("S1", written.get("b1").title());
        assertEquals("5,10", written.get("b1").usage());
        assertEquals("/p1", written.get("b1").cwd());
    }

    @Test
    void testContextUsage() {
        assertNull(sessionManager.getContextUsage("s1"));
        sessionManager.setContextUsage("s1", 500, 1000);
        // getContextUsage returns a String like "500,1000"
        String usage = sessionManager.getContextUsage("s1");
        assertTrue(usage != null && usage.contains("500"));
    }

    @Test
    void testGetSessionReturnsNullForUnknown() {
        assertNull(sessionManager.getSession("nonexistent"));
    }

    @Test
    void testGetCurrentSessionIdInitiallyNull() {
        assertNull(sessionManager.getCurrentSessionId());
    }

    @Test
    void testGetCurrentSessionDirectoryInitiallyNull() {
        assertNull(sessionManager.getCurrentSessionDirectory());
    }

    @Test
    void testAddAndRemoveSessionListener() {
        // Just verify no exception on add/remove
        SessionListener listener = new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> s) {}

            @Override public void onSessionStarted(String id) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean l) {}

            @Override public void onSessionError(String m) {}

            @Override public void onSessionUpdate(SessionUpdate u) {}
        };
        sessionManager.addSessionListener(listener);
        sessionManager.removeSessionListener(listener);
    }

    @Test
    void getSessionsLoadsOnlyTheFirstPageAndCapsTheList() throws Exception {
        TypedArrayBuilder<ObjectBuilder> rows = typedArray();
        for (int i = 1; i <= 25; i++) {
            rows.add(obj("sessionId", "s" + i).put("cwd", "/test/cwd"));
        }
        JsonNode page = toJsonNode(obj("nextCursor", "c1").put("sessions", rows));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/test/cwd").get(5, TimeUnit.SECONDS);

        assertEquals(20, sessions.size(), "the dropdown shows the first 20 sessions only");
        assertEquals(List.of("s1"), sessions.stream().map(Session::id).limit(1).toList());
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(processManager, times(1))
                .sendRequest(eq("session/list"), params.capture(), eq(60L), eq(TimeUnit.SECONDS));
        assertNull(params.getValue().get("cursor"), "only the first page is requested");
    }

    @Test
    void getSessionsLiftsChildSessionsFromMetaAndListsRootsOnly() throws Exception {
        // opencode lists subagent sessions as roots and puts the hierarchy in _meta.
        JsonNode page = toJsonNode(obj("sessions", arr(
                obj("sessionId", "root").put("cwd", "/test/cwd").put("title", "Root"),
                obj("sessionId", "kid").put("cwd", "/test/cwd").put("title", "Kid")
                        .put("_meta", obj("opencode/child-session",
                                obj("id", "kid").put("parentID", "root").put("title", "Kid"))))));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/test/cwd").get(5, TimeUnit.SECONDS);

        assertEquals(List.of("root"), sessions.stream().map(Session::id).toList(),
                "subagent sessions are not dropdown rows");
        Session cachedChild = sessionManager.getSession("kid");
        assertNotNull(cachedChild, "the child stays cached so descendant updates route");
        assertEquals("root", cachedChild.parentID());
    }

    @Test
    void aLiveSessionTitleUpdateRenamesTheCachedSession() throws Exception {
        JsonNode page = toJsonNode(obj("sessions", arr(
                obj("sessionId", "s1").put("cwd", "/test/cwd").put("title", "Old"))));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));
        sessionManager.getSessions("/test/cwd").get(5, TimeUnit.SECONDS);

        ArgumentCaptor<Consumer<SessionUpdate>> listener = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(listener.capture());
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, "New", null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        listener.getValue().accept(new SessionUpdate(SessionUpdate.JSONRPC_VERSION,
                SessionUpdate.METHOD, new SessionUpdate.Params("s1", data)));

        assertEquals("New", sessionManager.getSession("s1").title(),
                "a live rename must reach the cached row without a list refresh");
    }

    @Test
    @SuppressWarnings("unchecked")
    void accountWideSystemNoticeReachesTheActivePanelWithoutASessionId() throws Exception {
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        AtomicBoolean routed = new AtomicBoolean();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> sessions) {}

            @Override public void onSessionStarted(String sessionId) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean loading) {}

            @Override public void onSessionError(String message) {}

            @Override public void onSessionUpdate(SessionUpdate update) { routed.set(true); }
        });

        sse.getValue().accept(SessionUpdate.syntheticSystemNotice(
                "warning", "Retrying in 5 minutes."));

        assertTrue(routed.get(),
                "a global notice must not be dropped as a background-session update");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sessionScopedSystemNoticeDoesNotBypassTheBackgroundFilter() throws Exception {
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        AtomicBoolean routed = new AtomicBoolean();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> sessions) {}

            @Override public void onSessionStarted(String sessionId) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean loading) {}

            @Override public void onSessionError(String message) {}

            @Override public void onSessionUpdate(SessionUpdate update) { routed.set(true); }
        });

        SessionUpdate notice = SessionUpdate.syntheticSystemNotice(
                "warning", "Retrying in 5 minutes.");
        // A harness echoing the type back on the wire carries its own session id; it must
        // flow through the ordinary session filter, not the synthetic global bypass.
        sse.getValue().accept(new SessionUpdate(notice.jsonrpc(), notice.method(),
                new SessionUpdate.Params("bg-session", notice.update())));

        assertFalse(routed.get(),
                "a wire-sent system_notice with a session id is that session's update, not a global one");
    }

    @Test
    @SuppressWarnings("unchecked")
    void currentSessionUpdateStillArrivesWhenNoPromptIsRunning() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted("s1");
        sessionManager.onTurnEnded("s1");
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());

        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        AtomicBoolean routed = new AtomicBoolean();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> sessions) {}

            @Override public void onSessionStarted(String sessionId) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean loading) {}

            @Override public void onSessionError(String message) {}

            @Override public void onSessionUpdate(SessionUpdate update) { routed.set(true); }
        });

        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "idle update", "a1")));

        assertTrue(routed.get());
    }

    @Test
    void testGetSessionsWithNullDirectory() {
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.getSessions(null);
        verify(processManager).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void testRefreshSessions() {
        // In headless test env, ProjectQuery lookup returns null → no open
        // projects → empty list returned directly, sendRequest never called.
        // Just verify the chain completes without throwing.
        sessionManager.refreshSessions();
        // Allow async chain to complete
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // No exception = pass. Sessions remain empty (no projects open).
    }

    @Test
    void testIsDescendantOfCurrent() {
        // No current session → false
        assertFalse(sessionManager.isDescendantOfCurrent("any"));
    }

    @Test
    void testDisposeDoesNotThrow() {
        sessionManager.dispose();
    }

    @Test
    void testDecodeHtmlEntities() throws Exception {
        SessionMetadataStore metadata = metadataStore();
        Method m = SessionMetadataStore.class
                .getDeclaredMethod("decodeHtmlEntities", String.class);
        m.setAccessible(true);
        assertEquals("a & b", m.invoke(metadata, "a &amp; b"));
        assertEquals("\"hi\"", m.invoke(metadata, "&quot;hi&quot;"));
    }

    @Test
    void loadSessionHappyPathSetsStreamingAndOptions() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(mapper.readTree(
                "{\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"type\":\"select\",\"currentValue\":\"m1\",\"options\":[]}]}"));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();

        assertEquals("s1", lastLoadedSessionId);
        assertEquals(Boolean.FALSE, lastLoadedStartup);
        assertEquals("s1", sessionManager.getCurrentSessionId());
        assertEquals("/p", sessionManager.getCurrentSessionDirectory());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        assertTrue(lastLoadedOptions != null && lastLoadedOptions.size() == 1);
        assertEquals("m1", lastLoadedOptions.get(0).currentValue());
        // The server must be rebound to the session's cwd BEFORE session/load is issued.
        var order = inOrder(processManager);
        order.verify(processManager).ensureStartedIn(new File("/p"));
        order.verify(processManager).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadMethodNotFoundMarksCapabilityUnsupported() throws Exception {
        seedCachedSession("s1", "/p");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.METHOD_NOT_FOUND,
                                "\"Method not found\": session/load")));

        assertNull(sessionManager.loadSessionFromServer("s1", "/p").get(5, TimeUnit.SECONDS));
        verify(processManager).markSessionLoadUnsupported();
    }

    // ---- background transcript capture (full-session export) ---------------

    @Test
    @SuppressWarnings("unchecked")
    void captureTranscriptReplaysTheTranscriptWithoutTouchingTheDisplay() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        AtomicInteger routedToDisplay = new AtomicInteger();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> s) {}

            @Override public void onSessionStarted(String id) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean l) {}

            @Override public void onSessionError(String m) {}

            @Override public void onSessionUpdate(SessionUpdate u) { routedToDisplay.incrementAndGet(); }

            @Override public void onSessionRenamed(String id) {}
        });

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        assertTrue(sessionManager.isTranscriptCaptureActive());
        sse.getValue().accept(update("s1", chunk(MessageType.user_message_chunk, "hello", "cap-u1")));
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "hi", "cap-a1")));

        List<ProcessedMessage> transcript = future.get(15, TimeUnit.SECONDS);

        assertEquals(2, transcript.size());
        assertEquals(MessageType.user_message_chunk, transcript.get(0).messageType());
        assertEquals("hello", transcript.get(0).text());
        assertEquals(MessageType.agent_message_chunk, transcript.get(1).messageType());
        assertEquals(0, routedToDisplay.get(), "the replay must never reach the display pipeline");
        assertFalse(sessionManager.isTranscriptCaptureActive());
        assertEquals("s1", sessionManager.getCurrentSessionId(), "the current session is untouched");
    }

    @Test
    @SuppressWarnings("unchecked")
    void captureTranscriptKeepsCollectorOpenForReplayAfterLoadResponse() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> loadResponse = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(loadResponse);
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        Thread.sleep(350);
        loadResponse.complete(toJsonNode(obj()));
        Thread.sleep(200);
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk,
                "replayed after response", "late-a1")));

        List<ProcessedMessage> transcript = future.get(5, TimeUnit.SECONDS);

        assertEquals(1, transcript.size());
        assertEquals("replayed after response", transcript.get(0).text());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSlowLoadDoesNotConsumeTheDrainDeadline() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> loadResponse = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(loadResponse);
        driveToStreaming("s1");
        sessionManager.setTranscriptCaptureMaxDrainMsForTest(1000);
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        Thread.sleep(1100);
        loadResponse.complete(toJsonNode(obj()));
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "after", "slow-a1")));

        List<ProcessedMessage> transcript = future.get(5, TimeUnit.SECONDS);

        assertEquals(1, transcript.size());
        assertEquals("after", transcript.get(0).text());
    }

    @Test
    void aRestartOrSessionLoadClearsTurnTracking() throws Exception {
        seedCachedSession("s1", "/p");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(new CompletableFuture<>());
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        assertTrue(turnInFlight());

        sessionManager.resetForServerRestart();
        assertFalse(turnInFlight(), "a server restart must clear the in-flight turn");
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());

        sessionManager.onTurnStarted();
        var load = SessionManager.class.getDeclaredMethod("loadSession",
                String.class, boolean.class, boolean.class);
        load.setAccessible(true);
        load.invoke(sessionManager, "s1", false, false);
        assertFalse(turnInFlight(), "a display session load must clear the in-flight turn");
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
    }

    private boolean turnInFlight() {
        return sessionManager.isTurnInFlight();
    }

    @Test
    @SuppressWarnings("unchecked")
    void captureTranscriptFailsInsteadOfExportingPartialHistoryAtDeadline() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        driveToStreaming("s1");
        sessionManager.setTranscriptCaptureMaxDrainMsForTest(1);
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "partial", "partial-a1")));

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.isTranscriptCaptureActive());
    }

    @Test
    void captureTranscriptRefusesWhileAUserTurnIsRunning() throws Exception {
        seedCachedSession("s1", "/p");
        driveToStreaming("s1");
        sessionManager.onTurnStarted();

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");

        assertTrue(future.isCompletedExceptionally());
        verify(processManager, never()).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void startingATurnAbortsAnActiveCapture() throws Exception {
        seedCachedSession("s1", "/p");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(new CompletableFuture<>());
        driveToStreaming("s1");
        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        assertTrue(sessionManager.isTranscriptCaptureActive());

        sessionManager.onTurnStarted();

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.isTranscriptCaptureActive());
    }

    @Test
    void captureTranscriptFailsWhenLoadNeverCompletes() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> load = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(load);
        driveToStreaming("s1");
        sessionManager.setTranscriptCaptureTimeoutMsForTest(1);

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.isTranscriptCaptureActive());
        assertTrue(load.isCancelled(), "the deadline must cancel the in-flight load, not just fail the export");
    }

    @Test
    @SuppressWarnings("unchecked")
    void lostTurnRetryDoesNotDuplicateCollectedReplay() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> firstLoad = new CompletableFuture<>();
        CompletableFuture<JsonNode> retryLoad = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(firstLoad, retryLoad);
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        SessionUpdate replay = update("s1", chunk(MessageType.agent_message_chunk, "replayed", "retry-a1"));
        sse.getValue().accept(replay);
        JsonNode details = toJsonNode(obj("details", "unknown_execution"));
        firstLoad.completeExceptionally(new AcpRpcException(AcpRpcException.INTERNAL_ERROR,
                "Internal error", details));
        retryLoad.complete(toJsonNode(obj()));
        sse.getValue().accept(replay);

        List<ProcessedMessage> transcript = future.get(5, TimeUnit.SECONDS);

        assertEquals(1, transcript.size());
        assertEquals("replayed", transcript.get(0).text());
    }

    @Test
    @SuppressWarnings("unchecked")
    void mcpFallbackRetryDoesNotDuplicateCollectedReplay() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> firstLoad = new CompletableFuture<>();
        CompletableFuture<JsonNode> retryLoad = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(firstLoad, retryLoad);
        driveToStreaming("s1");
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "replayed", "mcp-a1")));
        firstLoad.completeExceptionally(new AcpRpcException(-32602, "Invalid params"));
        retryLoad.complete(toJsonNode(obj()));
        sse.getValue().accept(update("s1", chunk(MessageType.agent_message_chunk, "replayed", "mcp-a1")));

        List<ProcessedMessage> transcript = future.get(5, TimeUnit.SECONDS);

        assertEquals(1, transcript.size());
        assertEquals("replayed", transcript.get(0).text());
    }

    @Test
    void displayReloadCancelsTheExportLoadRequest() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> exportLoad = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(exportLoad, CompletableFuture.completedFuture(toJsonNode(obj())));
        driveToStreaming("s1");

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        assertTrue(sessionManager.loadSession("s1"));

        assertTrue(exportLoad.isCancelled());
        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serverRestartAbortsTheActiveCapture() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        when(processManager.serverGeneration()).thenReturn(1L);
        driveToStreaming("s1");
        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        assertTrue(sessionManager.isTranscriptCaptureActive());
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());

        when(processManager.serverGeneration()).thenReturn(2L);
        sse.getValue().accept(update("other", chunk(MessageType.agent_message_chunk, "late", "late-1")));

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.isTranscriptCaptureActive());
    }

    @Test
    void captureTranscriptRefusesASessionThatIsNotCurrent() throws Exception {
        driveToStreaming("s1");

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("other");

        assertTrue(future.isCompletedExceptionally());
        assertFalse(sessionManager.isTranscriptCaptureActive());
    }

    @Test
    void captureTranscriptIsAbortedByADisplayReloadOfTheSameSession() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        driveToStreaming("s1");

        CompletableFuture<List<ProcessedMessage>> future = sessionManager.captureTranscript("s1");
        assertTrue(sessionManager.loadSession("s1"));

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.isTranscriptCaptureActive());
    }

    private static SessionUpdate update(String sessionId, SessionUpdate.UpdateData data) {
        return new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, data));
    }

    private static SessionUpdate.UpdateData chunk(MessageType type, String text, String messageId) {
        JsonNode content = toJsonNode(obj("text", text));
        return new SessionUpdate.UpdateData(type, null, null, messageId, content, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void knownUnsupportedLoadIsRefusedWithoutIssuingAnotherRequest() {
        when(processManager.isSessionLoadUnsupported()).thenReturn(true);

        assertFalse(sessionManager.loadSession("s1"));
        verify(processManager, never()).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
        assertNull(sessionManager.getCurrentSessionId());
    }

    @Test
    void failedLoadReportsTheHarnessReasonAndKeepsTheSession() throws Exception {
        seedCachedSession("s1", "/p");
        JsonNode data = toJsonNode(obj("details", "Could not restore model m1"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)));
        List<String> failureReasons = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> s) {}

            @Override public void onSessionStarted(String id) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean l) {}

            @Override public void onSessionError(String m) { errors.add(m); }

            @Override public void onSessionUpdate(SessionUpdate u) {}

            @Override public void onSessionLoadFailed(String id, String reason) {
                failureReasons.add(id + "|" + reason);
            }
        });

        assertTrue(sessionManager.loadSession("s1"));
        long deadline = System.currentTimeMillis() + 5000;
        while (failureReasons.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }

        assertEquals(1, failureReasons.size(), "the failed load must be announced to the UI");
        assertTrue(failureReasons.get(0).startsWith("s1|"), failureReasons.get(0));
        assertTrue(failureReasons.get(0).contains("Could not restore model m1"),
                "the harness's error.data.details must survive, not just 'Internal error': "
                        + failureReasons.get(0));
        assertTrue(errors.isEmpty(), "a failed load is a notice, not a session teardown");
        assertEquals("s1", sessionManager.getCurrentSessionId());
    }

    @Test
    void canLoadSessionsTracksTheCapability() {
        assertTrue(sessionManager.canLoadSessions());
        when(processManager.isSessionLoadUnsupported()).thenReturn(true);
        assertFalse(sessionManager.canLoadSessions());
    }

    /**
     * The unsupported-load message is shown once per server process: an
     * auto-select can try several sessions, and one dialog per attempt buries it.
     * A new server generation is allowed to report again.
     */
    @Test
    void unsupportedLoadIsAnnouncedOncePerServerGeneration() {
        when(processManager.isSessionLoadUnsupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(7L);
        List<String> errors = new ArrayList<>();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> s) {}

            @Override public void onSessionStarted(String id) {}

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> o, boolean b) {}

            @Override public void onSessionLoading(boolean l) {}

            @Override public void onSessionError(String m) { errors.add(m); }

            @Override public void onSessionUpdate(SessionUpdate u) {}
        });

        assertFalse(sessionManager.loadSession("s1"));
        assertFalse(sessionManager.loadSession("s2"));
        assertEquals(1, errors.size(), "one notice per server process");

        when(processManager.serverGeneration()).thenReturn(8L);
        assertFalse(sessionManager.loadSession("s3"));
        assertEquals(2, errors.size(), "a new process may report again");
    }

    @Test
    void readyHandlerDoesNotReloadWhileAnExplicitLoadIsInFlight() throws Exception {
        seedCachedSession("old", "/old-project");
        CompletableFuture<JsonNode> pendingLoad = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(pendingLoad);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("old"));
        // The explicit load registers before its RPC is sent.
        verify(processManager, timeout(2000)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));

        ArgumentCaptor<Runnable> readyHandler = ArgumentCaptor.forClass(Runnable.class);
        verify(processManager).setReadyHandler(readyHandler.capture());

        // Hold the EDT so any auto-load the ready handler schedules can only run
        // after the explicit load has already reached STREAMING. That is the
        // window where it would load the previous session over the new one and
        // rebind the server back to the old project.
        CountDownLatch releaseEdt = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            try {
                releaseEdt.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });

        // The rebind restart fires ready while the explicit load is in flight.
        readyHandler.getValue().run();

        pendingLoad.complete(toJsonNode(obj()));
        awaitLoaded();
        releaseEdt.countDown();
        SwingUtilities.invokeAndWait(() -> {});

        // A second load starts synchronously on the EDT (notifySessionStarted
        // fires before its async bind), so a flushed EDT makes this deterministic.
        assertEquals(1, startedCount.get(),
                "ready handler must not start a second load while an explicit one is in flight");
    }

    @Test
    void loadSessionDoesNotBindWhenProjectSwitchRestartIsDisabled() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();

        // v1.27.0 behaviour: the load only waits for the existing server.
        verify(processManager, never()).ensureStartedIn(any());
        verify(processManager).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
        assertEquals("s1", lastLoadedSessionId);
    }

    @Test
    void switchingSessionsDoesNotCancelOrCloseTheTarget() throws Exception {
        // omp treats session/cancel as cancellation of the following load
        // ("ACP session load was cancelled"), so a switch to a session this
        // process never opened must go straight to session/load.
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        clearInvocations(processManager);

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        verify(processManager, never()).sendNotification(eq("session/cancel"), any());
        verify(processManager, never()).sendRequest(eq("session/close"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
        verify(processManager).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void reloadingTheLoadedSessionClosesItFirst() throws Exception {
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        clearInvocations(processManager);

        assertTrue(sessionManager.loadSession("s1"));
        // Wait for the whole chain; the order check below inspects the recorded history.
        verify(processManager, timeout(2000)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));

        var order = inOrder(processManager);
        // stopMessage() is the cancel: it also drops the session's run id and steer echoes.
        order.verify(processManager).stopMessage("s1");
        order.verify(processManager).sendRequest(eq("session/close"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
        order.verify(processManager).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void reloadingTheLoadedSessionUsesResumeWhenAdvertised() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        clearInvocations(processManager);

        assertTrue(sessionManager.loadSession("s1"));
        verify(processManager, timeout(2000)).sendRequest(eq("session/resume"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void reloadSessionForcesLoadEvenWhenResumeIsAdvertised() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        clearInvocations(processManager);

        assertTrue(sessionManager.reloadSession("s1"));
        verify(processManager, timeout(2000)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendRequest(eq("session/resume"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void aRestartedServerDoesNotCloseASessionItNeverLoaded() throws Exception {
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        clearInvocations(processManager);

        // A restart or rebind replaced the process: its sessions are unknown.
        when(processManager.serverGeneration()).thenReturn(2L);
        assertTrue(sessionManager.loadSession("s1"));

        verify(processManager, timeout(2000)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendNotification(eq("session/cancel"), any());
        verify(processManager, never()).sendRequest(eq("session/close"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void loadSessionStartupFlagPassedToListener() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1", true));
        awaitLoaded();
        assertEquals(Boolean.TRUE, lastLoadedStartup);
    }

    @Test
    void loadSessionHermesModelsModesBecomeConfigOptions() throws Exception {
        seedCachedSession("hermes-1", "/test/cwd");
        stubSessionLoad(mapper.readTree(
                "{\"sessionId\":\"hermes-1\",\"cwd\":\"/test/cwd\","
                + "\"models\":{\"availableModels\":["
                + "{\"modelId\":\"opencode-go:omen-alpha\",\"name\":\"OpenCode Go · omen-alpha\"}"
                + "],\"currentModelId\":\"opencode-go:omen-alpha\"},"
                + "\"modes\":{\"availableModes\":["
                + "{\"id\":\"default\",\"name\":\"Default\"}"
                + "],\"currentModeId\":\"default\"}}"));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("hermes-1"));
        awaitLoaded();
        assertTrue(lastLoadedOptions != null && lastLoadedOptions.size() == 2);
    }

    @Test
    void loadSessionWithoutCwdFailsFastForGemini() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GEMINI.withSessionList(false));
        sessionManager.addSessionListener(mockListener());
        assertFalse(sessionManager.loadSession("s1"));
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        assertNull(sessionManager.getCurrentSessionId());
        assertTrue(lastError != null && lastError.contains("s1"));
        verify(processManager, never()).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void loadSessionWithoutCwdProceedsWhenSessionListSupported() throws Exception {
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);
        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(processManager).sendRequest(eq("session/load"), params.capture(),
                eq(2L), eq(TimeUnit.MINUTES));
        assertFalse(params.getValue().containsKey("cwd"));
        assertEquals("s1", lastLoadedSessionId);
        // A null cwd is still forwarded to the binding step; the lifecycle layer
        // keeps a live server's existing binding (it does not force an unbound start).
        verify(processManager).ensureStartedIn(null);
    }

    @Test
    void loadSessionFallsBackToSingleOpenProjectCwd(@TempDir Path projectRoot) throws Exception {
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());
        ProjectQuery projectQuery = mock(ProjectQuery.class);
        Project project = mock(Project.class);
        String projectPath = projectRoot.toFile().getAbsolutePath();
        FileObject projectDir = FileUtil.toFileObject(projectRoot.toFile());
        when(project.getProjectDirectory()).thenReturn(projectDir);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] { project });

        try (MockedStatic<Lookup> lookupMock = mockStatic(Lookup.class)) {
            Lookup mockLookup = mock(Lookup.class);
            lookupMock.when(Lookup::getDefault).thenReturn(mockLookup);
            when(mockLookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
            assertTrue(sessionManager.loadSession("s1"));
            awaitLoaded();
        }

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(processManager).sendRequest(eq("session/load"), params.capture(),
                eq(2L), eq(TimeUnit.MINUTES));
        assertEquals(projectPath, params.getValue().get("cwd"));
        assertEquals(projectPath, sessionManager.getCurrentSessionDirectory());
        // The single open project is used for the rebind as well as the load params.
        verify(processManager).ensureStartedIn(new File(projectPath));
    }


    @Test
    void loadSessionStaleCompletionIgnoredAfterClose() throws Exception {
        seedCachedSession("s1", "/p");
        CompletableFuture<JsonNode> pending = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(pending);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        sessionManager.closeSession();
        pending.complete(toJsonNode(obj()));

        long deadline = System.currentTimeMillis() + 1000;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNull(lastLoadedSessionId);
        assertNull(sessionManager.getCurrentSessionId());
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
    }

    @Test
    void loadSessionFailedRpcStillCompletesWithNullOptions() throws Exception {
        seedCachedSession("s1", "/p");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("boom")));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();
        assertEquals("s1", lastLoadedSessionId);
        assertNull(lastLoadedOptions);
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
    }

    @Test
    void loadSessionReconnectPromptIsOneShot() throws Exception {
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.scheduleManualReconnectPrompt();
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();
        verify(processManager).sendRequest(eq("session/prompt"), any());

        lastLoadedSessionId = null;
        sessionManager.closeSession();
        seedCachedSession("s1", "/p");
        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();
        verify(processManager, times(1)).sendRequest(eq("session/prompt"), any());
    }

    @Test
    void createNewSessionNullCwdReturnsToIdle() {
        sessionManager.createNewSession(null);
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        verify(processManager, never()).sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }


    @Test
    void createNewSessionRpcFailureReturnsIdleAndNotifiesError() throws Exception {
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("create failed")));
        sessionManager.addSessionListener(mockListener());

        sessionManager.createNewSession("/p");
        long deadline = System.currentTimeMillis() + 5000;
        while (lastError == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        assertTrue(lastError != null && lastError.contains("create failed"));
        assertNull(sessionManager.getCurrentSessionId());
    }

    @Test
    void createNewSessionDiscardedIfClosedBeforeComplete() throws Exception {
        CompletableFuture<JsonNode> pending = new CompletableFuture<>();
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(pending);
        sessionManager.createNewSession("/p");
        assertEquals(SessionState.LOADING, sessionManager.getCurrentState());
        sessionManager.closeSession();
        pending.complete(toJsonNode(obj("sessionId", "orphan").put("title", "Orphan")));

        long deadline = System.currentTimeMillis() + 1000;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNull(sessionManager.getCurrentSessionId());
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
    }

    @Test
    void closeSessionFromStreamingClearsIdAndDirectory() throws Exception {
        seedCachedSession("s1", "/p");
        driveToStreaming("s1");
        assertEquals("/p", sessionManager.getCurrentSessionDirectory());
        sessionManager.addSessionListener(mockListener());

        sessionManager.closeSession();
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        assertNull(sessionManager.getCurrentSessionId());
        assertNull(sessionManager.getCurrentSessionDirectory());
        assertTrue(loadingBecameFalse.get());
    }

    @Test
    void closeSessionFromIdleDoesNotThrow() {
        sessionManager.closeSession();
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        assertNull(sessionManager.getCurrentSessionId());
    }

    @Test
    void closeSessionInvalidatesStrategyRegistry() throws Exception {
        driveToStreaming("s1");
        try (MockedStatic<StrategyRegistry> registry = mockStatic(StrategyRegistry.class)) {
            sessionManager.closeSession();
            registry.verify(() -> StrategyRegistry.invalidateSession("s1"));
        }
    }

    @Test
    void canStopMessageOnlyDuringActiveTurn() throws Exception {
        assertFalse(sessionManager.canStopMessage());
        driveToStreaming("s1");
        assertFalse(sessionManager.canStopMessage(), "session readiness is not a running turn");

        sessionManager.onTurnStarted();
        assertTrue(sessionManager.canStopMessage());
        sessionManager.onTurnEnded();
        assertFalse(sessionManager.canStopMessage());
    }

    @Test
    void stopCurrentMessageWithoutActiveTurnIsNoOpWhenSessionIsReady() throws Exception {
        driveToStreaming("s1");

        sessionManager.stopCurrentMessage();

        verify(processManager, never()).stopMessage(any());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
    }

    @Test
    void stopCurrentMessageCancelsActivePromptWithoutChangingSessionReadiness() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();

        sessionManager.stopCurrentMessage();

        assertEquals(TurnState.STOPPING, sessionManager.getTurnState());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        verify(processManager, timeout(2000)).stopMessage("s1");
    }

    @Test
    void stopCurrentMessageFromIdleIsNoOp() {
        sessionManager.stopCurrentMessage();
        verify(processManager, never()).stopMessage(any());
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
    }

    @Test
    void aStaleStopRequestDoesNotCancelANewerTurn() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        TurnLifecycleController.StopRequest stop = sessionManager.markTurnStopping();
        assertNotNull(stop);
        sessionManager.onTurnEnded("s1");
        sessionManager.onTurnStarted("s1");
        assertEquals(TurnState.RUNNING, sessionManager.getTurnState());

        sessionManager.dispatchStop(stop);

        verify(processManager, never()).stopMessage(any());
    }

    @Test
    void aStaleStopRecoveryDoesNotClearANewerStoppingTurn() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        TurnLifecycleController.StopRequest first = sessionManager.markTurnStopping();
        assertNotNull(first);
        sessionManager.onTurnEnded("s1");
        sessionManager.onTurnStarted("s1");
        assertNotNull(sessionManager.markTurnStopping());
        assertEquals(TurnState.STOPPING, sessionManager.getTurnState());

        sessionManager.expireStop(first);

        assertEquals(TurnState.STOPPING, sessionManager.getTurnState(),
                "a timeout for an older turn must not clear the newer one");
    }

    @Test
    void stopRecoveryClearsTheTurnButKeepsTheCaptureAdmissionMarker() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        TurnLifecycleController.StopRequest stop = sessionManager.markTurnStopping();
        assertNotNull(stop);

        sessionManager.expireStop(stop);

        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
        assertTrue(turnInFlight(), "an unanswered prompt still blocks a transcript capture");
    }

    @Test
    void stoppingTurnHidesStopButStaysActive() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        assertNotNull(sessionManager.markTurnStopping());

        assertFalse(sessionManager.canStopMessage());
        assertTrue(sessionManager.isTurnActive());
    }

    @Test
    void loadingWhileATurnIsStoppingIsAllowed() throws Exception {
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());
        driveToStreaming("s1");
        sessionManager.onTurnStarted("s1");
        assertNotNull(sessionManager.markTurnStopping());

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        assertEquals("s2", sessionManager.getCurrentSessionId());
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
    }

    @Test
    void forceCancelFromStreamingStopsOnlyTheActiveTurn() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();

        sessionManager.forceCancelCurrentMessage();

        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        assertEquals(TurnState.STOPPING, sessionManager.getTurnState());
        verify(processManager, timeout(2000)).stopMessage("s1");
    }

    @Test
    void forceCancelWhenCannotStopIsNoOp() {
        sessionManager.forceCancelCurrentMessage();
        verify(processManager, never()).stopMessage(any());
    }

    @Test
    void onTurnEndedClearsTurnWithoutChangingSessionReadiness() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        assertEquals(TurnState.RUNNING, sessionManager.getTurnState());

        sessionManager.onTurnEnded("s1");

        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
    }

    @Test
    void turnEndForAnotherSessionDoesNotClearCurrentTurn() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted("s1");

        sessionManager.onTurnEnded("s2");

        assertEquals(TurnState.RUNNING, sessionManager.getTurnState());
        assertTrue(sessionManager.canStopMessage());
    }

    @Test
    void switchingSessionsResetsOldTurnAndIgnoresItsLateEnd() throws Exception {
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());
        driveToStreaming("s1");
        sessionManager.onTurnStarted("s1");

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        assertEquals("s2", sessionManager.getCurrentSessionId());
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
        assertFalse(sessionManager.canStopMessage());
        sessionManager.onTurnStarted("s2");
        sessionManager.onTurnEnded("s1");
        assertEquals(TurnState.RUNNING, sessionManager.getTurnState());
        assertTrue(sessionManager.canStopMessage());
    }

    @Test
    void onTurnEndedFromIdleAndStreamingLeavesSessionLifecycleUnchanged() throws Exception {
        sessionManager.onTurnEnded();
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        sessionManager.onTurnEnded();
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        assertEquals(TurnState.IDLE, sessionManager.getTurnState());
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void stopSafetyTimeoutClearsTurnButKeepsSessionReady() throws Exception {
        driveToStreaming("s1");
        sessionManager.onTurnStarted();
        sessionManager.stopCurrentMessage();
        assertEquals(TurnState.STOPPING, sessionManager.getTurnState());

        await().atMost(8, TimeUnit.SECONDS)
                .untilAsserted(() -> assertEquals(TurnState.IDLE, sessionManager.getTurnState()));
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        assertTrue(turnInFlight(), "the recovery timeout must not release the capture admission marker");
    }

    @Test
    void setSessionConfigOptionNotifiesWhenCurrentSession() throws Exception {
        driveToStreaming("s1");
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mapper.readTree(
                        "{\"configOptions\":[{\"id\":\"effort\",\"name\":\"Effort\","
                        + "\"category\":\"effort\",\"type\":\"select\",\"currentValue\":\"high\","
                        + "\"options\":[]}]}")));
        sessionManager.addSessionListener(mockListener());
        sessionManager.setSessionConfigOption("s1", "effort", "high").get(5, TimeUnit.SECONDS);
        awaitLoaded();
        assertEquals("s1", lastLoadedSessionId);
        assertEquals(Boolean.FALSE, lastLoadedStartup);
        assertEquals("high", lastLoadedOptions.get(0).currentValue());
    }

    @Test
    void setBooleanSessionConfigOptionSendsTypedPayload() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.setSessionConfigOption("s1", "fast", true).get(5, TimeUnit.SECONDS);
        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/set_config_option"), params.capture(),
                eq(30L), eq(TimeUnit.SECONDS));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals("boolean", sent.get("type"));
        assertEquals(Boolean.TRUE, sent.get("value"));
        assertEquals("fast", sent.get("configId"));
    }

    @Test
    void setSessionConfigOptionSkippedWhenUnsupported() throws Exception {
        // supportsSessionSetConfigOption is runtime-stamped; simulate a harness the
        // stamp has disabled (the pre-session default is "supported").
        when(processManager.getCapabilities()).thenReturn(Harness.builder("gemini", "Gemini CLI", "gemini")
                .binaryNames("gemini")
                .supportsSessionSetConfigOption(false)
                .build());
        sessionManager.setSessionConfigOption("s1", "effort", "high").get(5, TimeUnit.SECONDS);
        verify(processManager, never()).sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void setSessionConfigOptionRejectedValueDoesNotLoad() throws Exception {
        driveToStreaming("s1");
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("rejected")));
        sessionManager.addSessionListener(mockListener());
        CompletableFuture<Void> future = sessionManager.setSessionConfigOption("s1", "effort", "bad");
        assertTrue(future.isCompletedExceptionally()
                || future.handle((v, ex) -> ex != null).get(5, TimeUnit.SECONDS));
        assertNull(lastLoadedSessionId);
    }

    @Test
    void setSessionConfigOptionForOtherSessionDoesNotNotify() throws Exception {
        driveToStreaming("current");
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(mapper.readTree(
                        "{\"configOptions\":[{\"id\":\"effort\",\"currentValue\":\"high\"}]}")));
        sessionManager.addSessionListener(mockListener());
        sessionManager.setSessionConfigOption("other", "effort", "high").get(5, TimeUnit.SECONDS);
        Thread.sleep(100);
        assertNull(lastLoadedSessionId);
    }

    @Test
    void setSessionConfigOptionRoutesModelToSetModel() throws Exception {
        // A harness may support session/set_model without set_config_option;
        // the routing check must run before the set_config_option guard so the
        // model switch is not silently dropped.
        Harness setModelOnly = Harness
                .builder("setmodel-only", "SetModel Only", "agent")
                .binaryNames("agent")
                .supportsMessageIds(true)
                .supportsSessionSetConfigOption(false)
                .supportsSessionSetModel(true)
                .build();
        when(processManager.getCapabilities()).thenReturn(setModelOnly);

        when(processManager.sendRequest(eq("session/set_model"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.setSessionConfigOption("s1", "model", "m2").get(5, TimeUnit.SECONDS);
        verify(processManager).sendRequest(eq("session/set_model"), any(), eq(30L), eq(TimeUnit.SECONDS));
        verify(processManager, never()).sendRequest(eq("session/set_config_option"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void setSessionConfigOptionKeepsConfigRpcForNonModelIds() throws Exception {
        // Hermes supports set_model AND set_config_option; only the "model"
        // configId is routed to the dedicated RPC, other configs go through
        // set_config_option as before.
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.HERMES);

        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.setSessionConfigOption("s1", "effort", "high").get(5, TimeUnit.SECONDS);
        verify(processManager).sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS));
        verify(processManager, never()).sendRequest(eq("session/set_model"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void setSessionConfigOptionSendsModelViaConfigWhenSetModelUnsupported() throws Exception {
        // UNKNOWN has setModel=false, setConfigOption=true: the "model" config
        // must still flow through set_config_option as before the routing.
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);

        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.setSessionConfigOption("s1", "model", "m2").get(5, TimeUnit.SECONDS);
        verify(processManager).sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS));
        verify(processManager, never()).sendRequest(eq("session/set_model"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void getSessionsGatesOnServerReadinessBeforeMcp() throws Exception {
        when(processManager.sendRequest(any(), any(), anyLong(), any(TimeUnit.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        toJsonNode(obj("sessions", arr()))));

        assertTrue(sessionManager.getSessions("/test/cwd").get(5, TimeUnit.SECONDS).isEmpty());

        // The ACP process gate (whenReady) must complete before the MCP tool
        // executor gate (waitForReady) — waitForReady returns immediately when
        // the embedded MCP server is disabled, so it cannot be the only gate.
        InOrder readiness = inOrder(processManager, toolExecutor);
        readiness.verify(processManager).whenReady();
        readiness.verify(toolExecutor).waitForReady();
    }

    @Test
    void setSessionModeSendsRpc() throws Exception {
        when(processManager.sendRequest(eq("session/set_mode"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.setSessionMode("s1", "default").get(5, TimeUnit.SECONDS);
        verify(processManager).sendRequest(eq("session/set_mode"), any(), eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void setSessionModeFailureCompletesExceptionally() throws Exception {
        when(processManager.sendRequest(eq("session/set_mode"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("mode rejected")));
        CompletableFuture<Void> future = sessionManager.setSessionMode("s1", "bad");
        assertTrue(future.handle((v, ex) -> ex != null).get(5, TimeUnit.SECONDS));
    }

    @Test
    void renameSessionBlankTitleIsNoOp() throws Exception {
        seedCachedSession("s1", "/p");
        sessionManager.addSessionListener(mockListener());
        sessionManager.renameSession("s1", "  ");
        assertNull(lastRenamedId);
        assertEquals("s1", cacheManager().getCachedSession("s1").title());
    }

    @Test
    void renameSessionUpdatesCacheAndNotifies() throws Exception {
        seedCachedSession("s1", "/p");
        sessionManager.addSessionListener(mockListener());
        sessionManager.renameSession("s1", "New Title");
        assertEquals("New Title", sessionManager.getCustomTitle("s1", null));
        assertEquals("New Title", cacheManager().getCachedSession("s1").title());
        assertEquals("s1", lastRenamedId);
    }

    @Test
    void renameSessionTellsAGooseHarnessTheNewName() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        when(processManager.sendRequest(eq("_goose/unstable/session/rename"), any(), eq(30L),
                eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        sessionManager.renameSession("s1", "Named on the server");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("_goose/unstable/session/rename"), params.capture(),
                eq(30L), eq(TimeUnit.SECONDS));
        assertEquals("Named on the server", ((Map<?, ?>) params.getValue()).get("title"));
    }

    @Test
    void renameSessionDoesNotUseTheExtensionForOtherHarnesses() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

        sessionManager.renameSession("s1", "Local only");

        verify(processManager, never()).sendRequest(eq("_goose/unstable/session/rename"), any(),
                anyLong(), any(TimeUnit.class));
    }

    @Test
    void contextReportIsNotAskedOfAHarnessThatCannotReport() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

        assertFalse(sessionManager.canReportContext());
        assertNull(sessionManager.reportContext("s1").get(5, TimeUnit.SECONDS));
        verify(processManager, never()).sendRequest(eq("_goose/unstable/context/report"), any(),
                anyLong(), any(TimeUnit.class));
    }

    @Test
    void contextReportMapsGoosesSegments() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        JsonNode report = mapper.readTree("""
                {"model":{"provider":"openrouter","modelName":"claude-sonnet-4","contextLimit":200000},
                 "totalTokens":160000,
                 "segments":[
                   {"category":"system_prompt","label":"System prompt","tokenCount":1200},
                   {"category":"tool","label":"read_file","source":"18 tools","tokenCount":8000},
                   {"category":"conversation","label":"User turn 3","tokenCount":150800}],
                 "providerManagesContext":false,
                 "autoCompactionPending":true}
                """);
        when(processManager.sendRequest(eq("_goose/unstable/context/report"), any(), eq(30L),
                eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(report));

        ContextReport parsed = sessionManager.reportContext("s1").get(5, TimeUnit.SECONDS);

        assertEquals("openrouter", parsed.provider());
        assertEquals("claude-sonnet-4", parsed.modelName());
        assertEquals(200000, parsed.contextLimit());
        assertEquals(160000, parsed.totalTokens());
        assertEquals(3, parsed.segments().size());
        assertEquals("18 tools", parsed.segments().get(1).source());
        assertEquals(8000, parsed.segments().get(1).tokenCount());
        assertTrue(parsed.autoCompactionPending());
        assertEquals(80, parsed.usedPercent());
    }

    @Test
    void aFailedContextReportYieldsNull() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        when(processManager.sendRequest(eq("_goose/unstable/context/report"), any(), eq(30L),
                eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("boom")));

        assertNull(sessionManager.reportContext("s1").get(5, TimeUnit.SECONDS),
                "a diagnostic panel must not fail its refresh");
    }

    @Test
    void changeWorkingDirectoryIsRefusedWithoutTheExtension() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

        assertFalse(sessionManager.canChangeWorkingDirectory());
        assertFalse(sessionManager.changeWorkingDirectory("s1", "/elsewhere").get(5, TimeUnit.SECONDS));
        verify(processManager, never()).sendRequest(
                eq("_goose/unstable/session/working-dir/update"), any(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void changeWorkingDirectoryMovesTheCachedSession() throws Exception {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        when(processManager.sendRequest(eq("_goose/unstable/session/working-dir/update"), any(),
                eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        Session seeded = cachedSession("s1", "/old");
        cacheManager().cacheSession(seeded);
        cacheManager().setCachedSessions(List.of(seeded), "unknown", false);

        assertTrue(sessionManager.changeWorkingDirectory("s1", "/new").get(5, TimeUnit.SECONDS));

        assertEquals("/new", cacheManager().getCachedSession("s1").cwd(),
                "the header and a later reload must agree with the server");
        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("_goose/unstable/session/working-dir/update"),
                params.capture(), eq(60L), eq(TimeUnit.SECONDS));
        assertEquals("/new", ((Map<?, ?>) params.getValue()).get("workingDir"));
    }

    @Test
    void withTheFlagOffALoadMovesTheSessionCwdLive() throws Exception {
        // setUp turns the restart flag on; this test is the disabled-flag load path.
        PluginSettings.setProjectSwitchRestartForTest(false);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
            when(processManager.sendRequest(eq("_goose/unstable/session/working-dir/update"), any(),
                    eq(60L), eq(TimeUnit.SECONDS)))
                    .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

            prepareSessionLoad("s1", "/new/project");

            ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
            verify(processManager).sendRequest(eq("_goose/unstable/session/working-dir/update"),
                    params.capture(), eq(60L), eq(TimeUnit.SECONDS));
            Map<?, ?> sent = (Map<?, ?>) params.getValue();
            assertEquals("s1", sent.get("sessionId"));
            assertEquals("/new/project", sent.get("workingDir"),
                    "the session follows the directory it is loaded in, without a restart");
            verify(processManager, never()).ensureStartedIn(any());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(true);
        }
    }

    @Test
    void withTheFlagOffAReloadInItsOwnDirectorySkipsTheMove() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
            seedCachedSession("s1", "/proj");

            prepareSessionLoad("s1", "/proj");

            // The move is not free: the harness re-wires its extensions while answering
            // it, so a stored MCP config with a stale token rejects and retries before
            // session/load is sent.
            verify(processManager, never()).sendRequest(
                    eq("_goose/unstable/session/working-dir/update"), any(), anyLong(),
                    any(TimeUnit.class));
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(true);
        }
    }

    @Test
    void withTheFlagOffAHarnessWithoutTheExtensionIsLeftAlone() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

            prepareSessionLoad("s1", "/new/project");

            verify(processManager, never()).sendRequest(
                    eq("_goose/unstable/session/working-dir/update"), any(), anyLong(), any(TimeUnit.class));
            verify(processManager, never()).ensureStartedIn(any());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(true);
        }
    }

    @Test
    void withTheFlagOffAFailedCwdMoveStillLetsTheLoadProceed() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
            CompletableFuture<JsonNode> failed = new CompletableFuture<>();
            failed.completeExceptionally(new AcpRpcException(-32603, "cannot reopen the session"));
            when(processManager.sendRequest(eq("_goose/unstable/session/working-dir/update"), any(),
                    eq(60L), eq(TimeUnit.SECONDS)))
                    .thenReturn(failed);

            // A failed move must never fail the load that follows it.
            prepareSessionLoad("s1", "/new/project");

            verify(processManager, timeout(2000)).sendRequest(
                    eq("_goose/unstable/session/working-dir/update"), any(), eq(60L),
                    eq(TimeUnit.SECONDS));
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(true);
        }
    }

    @Test
    void withTheFlagOffALoadWithoutACwdMovesNothing() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);

            prepareSessionLoad("s1", null);

            verify(processManager, never()).sendRequest(
                    eq("_goose/unstable/session/working-dir/update"), any(), anyLong(),
                    any(TimeUnit.class));
            verify(processManager, never()).ensureStartedIn(any());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(true);
        }
    }

    @Test
    void withTheFlagOnALoadRebindsInsteadOfMovingTheCwd() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(true);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);

            prepareSessionLoad("s1", "/new/project");

            verify(processManager, timeout(2000)).ensureStartedIn(any());
            verify(processManager, never()).sendRequest(
                    eq("_goose/unstable/session/working-dir/update"), any(), anyLong(),
                    any(TimeUnit.class));
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    /** Runs the private pre-load hook that decides between a rebind and a live cwd move. */
    private void prepareSessionLoad(String sessionId, String cwd) throws Exception {
        Method prepare = SessionManager.class.getDeclaredMethod("prepareSessionLoad",
                String.class, String.class);
        prepare.setAccessible(true);
        ((CompletableFuture<?>) prepare.invoke(sessionManager, sessionId, cwd)).get(5, TimeUnit.SECONDS);
    }

    @Test
    void theProjectSwitchFlagAppliesEvenWhenTheHarnessCanMoveCwd() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(true);
        try {
            // goose can move a session's cwd live, but the setting is an explicit user
            // choice: it must still rebind (and restart) the server.
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);

            bindServerTo("/p");

            verify(processManager, timeout(2000)).ensureStartedIn(any());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    @Test
    void projectSwitchRebindsTheProcessWhenTheFlagIsOn() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(true);
        try {
            when(processManager.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

            bindServerTo("/p");

            verify(processManager, timeout(2000)).ensureStartedIn(any());
        } finally {
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    /** Runs the private cwd-binding hook applied before session/new and session/load. */
    private void bindServerTo(String cwd) throws Exception {
        Method bind = SessionManager.class.getDeclaredMethod("prepareServerBind", String.class);
        bind.setAccessible(true);
        ((CompletableFuture<?>) bind.invoke(sessionManager, cwd)).get(5, TimeUnit.SECONDS);
    }

    @Test
    void deleteSessionIsRefusedWhenTheAgentCannotDelete() throws Exception {
        when(processManager.isSessionDeleteSupported()).thenReturn(false);

        assertFalse(sessionManager.deleteSession("s1").get(5, TimeUnit.SECONDS),
                "no capability means the row must not disappear locally");
        verify(processManager, never()).sendRequest(eq("session/delete"), any(), anyLong(),
                any(TimeUnit.class));
    }

    @Test
    void deleteSessionDropsTheRowAndNotifies() throws Exception {
        when(processManager.isSessionDeleteSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        cacheManager().setCachedSessions(
                List.of(cachedSession("s1", "/p"), cachedSession("s2", "/p")), "unknown", false);
        AtomicReference<List<Session>> shown = new AtomicReference<>();
        sessionManager.addSessionListener(new SessionListener() {
            @Override public void onSessionListUpdated(List<Session> sessions) {
                shown.set(sessions);
            }

            @Override public void onSessionStarted(String sessionId) { }

            @Override public void onSessionLoaded(String id, List<SessionConfigOption> opts, boolean startup) { }

            @Override public void onSessionLoading(boolean loading) { }

            @Override public void onSessionError(String message) { }

            @Override public void onSessionUpdate(SessionUpdate update) { }
        });

        assertTrue(sessionManager.deleteSession("s1").get(5, TimeUnit.SECONDS));

        List<String> ids = cacheManager().getCachedSessions().stream().map(Session::id).toList();
        assertEquals(List.of("s2"), ids, "the deleted row leaves the dropdown");
        assertEquals(List.of("s2"), shown.get().stream().map(Session::id).toList(),
                "the dropdown is rebuilt from what is left");
    }

    @Test
    void aFailedDeleteKeepsTheRow() throws Exception {
        when(processManager.isSessionDeleteSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("not found")));
        cacheManager().setCachedSessions(List.of(cachedSession("s1", "/p")), "unknown", false);

        assertFalse(sessionManager.deleteSession("s1").get(5, TimeUnit.SECONDS));
        assertEquals(1, cacheManager().getCachedSessions().size(),
                "a failed delete must not hide a session that still exists");
    }

    @Test
    void forkSessionIsRefusedWhenTheAgentCannotFork() throws Exception {
        when(processManager.isSessionForkSupported()).thenReturn(false);

        assertNull(sessionManager.forkSession("s1").get(5, TimeUnit.SECONDS),
                "no capability means no fork id");
        verify(processManager, never()).sendRequest(eq("session/fork"), any(), anyLong(),
                any(TimeUnit.class));
    }

    @Test
    void forkSessionReturnsTheNewSessionId() throws Exception {
        when(processManager.isSessionForkSupported()).thenReturn(true);
        JsonNode response = toJsonNode(obj("sessionId", "s1-fork"));
        when(processManager.sendRequest(eq("session/fork"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(response));

        assertEquals("s1-fork", sessionManager.forkSession("s1").get(5, TimeUnit.SECONDS));
        verify(processManager).sendRequest(eq("session/fork"), any(), eq(2L),
                eq(TimeUnit.MINUTES));
    }

    @Test
    void aForkOnAHarnessWithoutSessionListIsRegisteredLocally() throws Exception {
        // Jcode advertises session/fork but not session/list: a fork the local list
        // does not know about would be dropped by the next refresh.
        NbPreferences.forModule(PreferenceKeys.class).put(PreferenceKeys.ACP_HARNESS_ID, "jcode");
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.JCODE.withSessionList(false));
        when(processManager.isSessionForkSupported()).thenReturn(true);
        // Hold the refresh so it cannot rebuild the list from the (empty) project set.
        when(processManager.whenReady()).thenReturn(new CompletableFuture<>());
        JsonNode response = toJsonNode(obj("sessionId", "s1-fork"));
        when(processManager.sendRequest(eq("session/fork"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(response));
        cacheManager().addLocallyCreated(cachedSession("s1", "/p"), "jcode");

        assertEquals("s1-fork", sessionManager.forkSession("s1").get(5, TimeUnit.SECONDS));

        assertTrue(cacheManager().getCachedSessions().stream().anyMatch(s -> "s1-fork".equals(s.id())),
                "the fork must be in the dropdown list");
        assertEquals("Fork of s1", metadataStore().customTitle("s1-fork", null));
        // The rebuild a later refresh runs must keep it.
        metadataStore().loadLocallyCreatedSessions(cacheManager());
        assertTrue(cacheManager().getCachedSessions().stream().anyMatch(s -> "s1-fork".equals(s.id())),
                "the persisted fork must survive a local-list rebuild");
    }

    @Test
    void aFailedForkReturnsNoSessionId() throws Exception {
        when(processManager.isSessionForkSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/fork"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("nope")));

        assertNull(sessionManager.forkSession("s1").get(5, TimeUnit.SECONDS));
    }

    @Test
    void renameUnknownSessionStillSetsCustomTitle() {
        sessionManager.addSessionListener(mockListener());
        sessionManager.renameSession("missing", "Solo");
        assertEquals("Solo", sessionManager.getCustomTitle("missing", "fallback"));
        assertEquals("missing", lastRenamedId);
    }

    @Test
    void renameSessionPersistsWhenSessionListUnsupported() throws Exception {
        seedCachedSession("s1", "/p");
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.GEMINI);
        sessionManager.renameSession("s1", "Persisted");
        // Drop the live caches: the renamed title has to come back from the store.
        Field mapField = SessionCacheManager.class.getDeclaredField("locallyCreatedSessionToAgentMap");
        mapField.setAccessible(true);
        ((Map<?, ?>) mapField.get(cacheManager())).clear();
        Field listField = SessionCacheManager.class.getDeclaredField("cachedSessions");
        listField.setAccessible(true);
        listField.set(cacheManager(), new CopyOnWriteArrayList<>());
        SessionMetadataStore metadata = metadataStore();
        Method loadMethod = SessionMetadataStore.class.getDeclaredMethod("loadLocallyCreatedSessions",
                SessionCacheManager.class);
        loadMethod.setAccessible(true);
        loadMethod.invoke(metadata, cacheManager());
        List<Session> restored = cacheManager().getLocallyCreatedSessions(null);
        assertTrue(restored.stream().anyMatch(s -> "s1".equals(s.id()) && "Persisted".equals(s.title())));
    }

    @Test
    void getSessionsForDirectoriesNullOrEmpty() throws Exception {
        assertTrue(sessionManager.getSessionsForDirectories(null).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(sessionManager.getSessionsForDirectories(List.of()).get(5, TimeUnit.SECONDS).isEmpty());
        verify(processManager, never()).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void getSessionsForDirectoriesQueriesEachDir() throws Exception {
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> params = inv.getArgument(1);
                    String cwd = String.valueOf(params.get("cwd"));
                    return CompletableFuture.completedFuture(mapper.readTree(
                            "{\"sessions\":[{\"sessionId\":\"s-" + cwd + "\",\"cwd\":\"" + cwd + "\"}]}"));
                });
        List<Session> sessions = sessionManager.getSessionsForDirectories(List.of("/a", "/b"))
                .get(5, TimeUnit.SECONDS);
        verify(processManager, times(2)).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
        assertEquals(2, sessions.size());
    }

    @Test
    void sessionListRetriesInternalErrorWhileHarnessIsStarting() throws Exception {
        // A harness that has just started answers session/list with a generic
        // internal error until its own activation finishes (opencode#57204),
        // so the startup window retries instead of showing an empty dropdown.
        sessionManager.setHarnessStartupPendingForTest(true);
        sessionManager.setStartupRetryDelaysForTest(new long[]{1});
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error")))
                .thenReturn(CompletableFuture.completedFuture(
                        mapper.readTree("{\"sessions\":[{\"sessionId\":\"a\",\"cwd\":\"/x\"}]}")));

        List<Session> sessions = sessionManager.getSessions("/x").get(5, TimeUnit.SECONDS);

        assertEquals(1, sessions.size());
        verify(processManager, times(2)).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void sessionListDoesNotRetryOnceHarnessIsWarm() {
        sessionManager.setHarnessStartupPendingForTest(false);
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error")));

        CompletableFuture<List<Session>> future = sessionManager.getSessions("/x");

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        verify(processManager, times(1)).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void sessionLoadRetriesInternalErrorWhileHarnessIsStarting() throws Exception {
        sessionManager.setHarnessStartupPendingForTest(true);
        sessionManager.setStartupRetryDelaysForTest(new long[]{1});
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error")))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        verify(processManager, times(2)).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadDoesNotRetryMethodNotFoundEvenDuringStartup() {
        // -32601 is a permanent answer: the harness cannot load sessions at all,
        // so retrying would only delay marking it unsupported.
        sessionManager.setHarnessStartupPendingForTest(true);
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.METHOD_NOT_FOUND, "Method not found")));

        assertNull(sessionManager.loadSessionFromServer("sid", "/x").join());
        verify(processManager, times(1)).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadDoesNotRetryUnrestorableModelEvenDuringStartup() {
        // omp refuses to open a stored session whose saved model is gone; the same
        // answer comes back forever, so the startup retry must not spin on it.
        sessionManager.setHarnessStartupPendingForTest(true);
        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/iceman-contributor-free"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)));

        assertNull(sessionManager.loadSessionFromServer("sid", "/x").join());
        verify(processManager, times(1)).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadRetriesUnrestorableModelForOmpUntilItSucceeds() throws Exception {
        // OMP populates its model catalogue after initialize; a load issued before
        // that finishes answers -32603/"Could not restore model ..." and succeeds
        // seconds later. Retry inside the ~10 s model-restore window.
        NbPreferences.forModule(PreferenceKeys.class)
                .put(PreferenceKeys.ACP_HARNESS_ID, "omp");
        sessionManager.setModelRestoreRetryDelaysForTest(new long[]{1, 1, 1});
        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/hy4-flash-free"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        // Three attempts: two model-restore failures, then success. The exact options
        // list depends on the harness response shape, so assert the retry count only.
        verify(processManager, times(3)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadRetriesWrappedUnrestorableModelErrorForOmp() throws Exception {
        // In production the failure arrives wrapped (CompletionException from the
        // async chain), not as a bare AcpRpcException: the shared predicate must
        // see through the wrapper or the retry silently never fires.
        NbPreferences.forModule(PreferenceKeys.class)
                .put(PreferenceKeys.ACP_HARNESS_ID, "omp");
        sessionManager.setModelRestoreRetryDelaysForTest(new long[]{1, 1, 1});
        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/hy4-flash-free"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(new CompletionException(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data))))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        verify(processManager, times(2)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadSkipsCloseBeforeLoadOnModelRestoreRetries() throws Exception {
        // The first attempt already closed the server-side session; retries must not
        // re-close a session they are about to load.
        NbPreferences.forModule(PreferenceKeys.class)
                .put(PreferenceKeys.ACP_HARNESS_ID, "omp");
        sessionManager.setModelRestoreRetryDelaysForTest(new long[]{1, 1, 1});
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/hy4-flash-free"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        verify(processManager, times(1)).sendRequest(eq("session/close"), any(),
                eq(30L), eq(TimeUnit.SECONDS));
        verify(processManager, times(4)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadGivesUpWhenModelRestoreBudgetIsExhausted() throws Exception {
        NbPreferences.forModule(PreferenceKeys.class)
                .put(PreferenceKeys.ACP_HARNESS_ID, "omp");
        sessionManager.setModelRestoreRetryDelaysForTest(new long[]{1, 1, 1});
        sessionManager.setModelRestoreRetryBudgetForTest(0);
        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/gone"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)));

        assertNull(sessionManager.loadSessionFromServer("sid", "/x").join());
        verify(processManager, times(1)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadGivesUpOnUnrestorableModelForOmpAfterTheWindow() throws Exception {
        NbPreferences.forModule(PreferenceKeys.class)
                .put(PreferenceKeys.ACP_HARNESS_ID, "omp");
        sessionManager.setModelRestoreRetryDelaysForTest(new long[]{1, 1, 1});
        JsonNode data = toJsonNode(
                obj("details", "Could not restore model opencode-go/gone"));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data)));

        assertNull(sessionManager.loadSessionFromServer("sid", "/x").join());
        verify(processManager, times(4)).sendRequest(eq("session/load"), any(),
                eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sessionLoadFallsBackToReadOnlyAttachWhenLostTurnBlocksEditorMcp() throws Exception {
        // Hermes 0.23's gateway refuses the editor-MCP mutation of a session/load while the
        // session holds a turn lost when the gateway restarted (-32603, details
        // unknown_execution). A read-only attach (empty mcpServers) still loads the history.
        sessionManager.setHarnessStartupPendingForTest(true);
        sessionManager.setStartupRetryDelaysForTest(new long[]{1});
        when(processManager.supportsMcpHttp()).thenReturn(true);
        when(toolExecutor.getServerConfig()).thenReturn(
                List.of(Map.of("name", "nb", "type", "http", "url", "http://127.0.0.1:1/mcp")));
        JsonNode lostTurn = toJsonNode(obj("details", "unknown_execution"));
        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        when(processManager.sendRequest(eq("session/load"), params.capture(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(
                        new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", lostTurn)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        sessionManager.loadSessionFromServer("sid", "/x").get(5, TimeUnit.SECONDS);

        // Two attempts only: the lost turn is never startup-retried, the read-only attach is.
        verify(processManager, times(2)).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) params.getAllValues().get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> retry = (Map<String, Object>) params.getAllValues().get(1);
        assertEquals(1, ((List<?>) first.get("mcpServers")).size());
        assertEquals(List.of(), retry.get("mcpServers"));
    }

    @Test
    void rootMessageSurfacesHarnessErrorDetails() {
        JsonNode data = toJsonNode(obj("details", "Could not restore model provider/model"));
        AcpRpcException rpc = new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data);

        assertEquals("AcpRpcException: Internal error: Could not restore model provider/model",
                SessionErrors.rootMessage(new CompletionException(rpc)));
    }

    @Test
    void rootMessageSurfacesTextualHarnessErrorData() {
        // goose puts provider failures in a bare-string error.data, not data.details.
        JsonNode data = toJsonNode(
                val("Error getting agent reply: missing required key OPENCODE_API_KEY"));
        AcpRpcException rpc = new AcpRpcException(AcpRpcException.INTERNAL_ERROR, "Internal error", data);

        assertEquals("AcpRpcException: Internal error: Error getting agent reply: "
                + "missing required key OPENCODE_API_KEY",
                SessionErrors.rootMessage(new CompletionException(rpc)));
    }

    @Test
    void getSessionsFallbackTitleToSessionIdWhenServerOmitsTitle() throws Exception {
        // Pi's session/list may return sessions without a title field.
        // The dropdown should show the GUID, not null.
        String sid = "abc-123-def-456";
        JsonNode response = mapper.readTree(
                "{\"sessions\":[{\"sessionId\":\"" + sid + "\",\"cwd\":\"/proj\"}]}");
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(response));

        List<Session> sessions = sessionManager.getSessions("/proj")
                .get(5, TimeUnit.SECONDS);

        assertEquals(1, sessions.size());
        Session s = sessions.get(0);
        assertEquals(sid, s.id());
        assertEquals(sid, s.title(), "title must fall back to session ID when server omits it");
    }

    @Test
    void getSessionsPreservesServerTitleWhenPresent() throws Exception {
        String sid = "abc-123";
        JsonNode response = mapper.readTree(
                "{\"sessions\":[{\"sessionId\":\"" + sid + "\",\"title\":\"My Chat\",\"cwd\":\"/proj\"}]}");
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(response));

        List<Session> sessions = sessionManager.getSessions("/proj")
                .get(5, TimeUnit.SECONDS);

        assertEquals(1, sessions.size());
        assertEquals("My Chat", sessions.get(0).title(),
                "server-provided title must be preserved");
    }

    @Test
    void getSessionsFiltersOutOffProjectRowsFromUnfilteredHarness() throws Exception {
        // Antigravity (agy) ignores session/list's cwd filter and returns sessions from
        // every workspace (/tmp, /tmp/agytest, ~/.gemini, open project).
        JsonNode page = toJsonNode(obj("sessions", arr(
                obj("sessionId", "s-gemini").put("cwd", "/home/user/.gemini"),
                obj("sessionId", "s-proj").put("cwd", "/workspace/nb-complete"),
                obj("sessionId", "s-tmp").put("cwd", "/tmp"),
                obj("sessionId", "s-sib").put("cwd", "/workspace/nb-complete-2"),
                obj("sessionId", "s-sub").put("cwd", "/workspace/nb-complete/docs"))));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/workspace/nb-complete")
                .get(5, TimeUnit.SECONDS);

        assertEquals(List.of("s-proj"), sessions.stream().map(Session::id).toList(),
                "only sessions matching the queried project root must be retained");
    }

    @Test
    void getSessionsFiltersByDirectoryBeforeApplyingListLimit() throws Exception {
        TypedArrayBuilder<ObjectBuilder> rows = typedArray();
        for (int i = 1; i <= 15; i++) {
            rows.add(obj("sessionId", "off-" + i).put("cwd", "/tmp"));
        }
        for (int i = 1; i <= 10; i++) {
            rows.add(obj("sessionId", "in-" + i).put("cwd", "/workspace/proj"));
        }
        JsonNode page = toJsonNode(obj("sessions", rows));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/workspace/proj")
                .get(5, TimeUnit.SECONDS);

        assertEquals(10, sessions.size(),
                "off-project rows must not consume the 20-row dropdown cap");
        assertTrue(sessions.stream().allMatch(s -> s.id().startsWith("in-")));
    }

    @Test
    void getSessionsRetainsRowsOmittingCwdAndNormalizesTrailingSlashesAndSymlinks(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path realProj = java.nio.file.Files.createDirectories(tempDir.resolve("real-proj"));
        java.nio.file.Path linkProj = tempDir.resolve("link-proj");
        java.nio.file.Files.createSymbolicLink(linkProj, realProj);

        JsonNode page = toJsonNode(obj("sessions", arr(
                obj("sessionId", "s-trailing").put("cwd", realProj + "/"),
                obj("sessionId", "s-link").put("cwd", linkProj.toString()),
                obj("sessionId", "s-nocwd"),
                obj("sessionId", "s-other").put("cwd", tempDir.toString()))));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions(realProj.toString())
                .get(5, TimeUnit.SECONDS);

        assertEquals(List.of("s-trailing", "s-link", "s-nocwd"),
                sessions.stream().map(Session::id).toList());
    }

    @Test
    void getSessionsForDirectoriesDeduplicatesAcrossEquivalentRoots(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path realProj = java.nio.file.Files.createDirectories(tempDir.resolve("proj"));
        java.nio.file.Path linkProj = tempDir.resolve("proj-link");
        java.nio.file.Files.createSymbolicLink(linkProj, realProj);

        JsonNode page = mapper.readTree("{\"sessions\":[{\"sessionId\":\"shared\",\"cwd\":\""
                + realProj.toString().replace("\\", "\\\\") + "\"}]}");
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessionsForDirectories(
                        List.of(realProj.toString(), linkProj.toString()))
                .get(5, TimeUnit.SECONDS);

        assertEquals(List.of("shared"), sessions.stream().map(Session::id).toList(),
                "merged multi-directory queries must deduplicate by session id");
    }

    @Test
    void getSessionsSortsByUpdatedAtDescendingBeforeApplyingListLimit() throws Exception {
        TypedArrayBuilder<ObjectBuilder> rows = typedArray();
        // Server returns 25 sessions oldest-first; the 5 newest are beyond index 20.
        for (int i = 1; i <= 25; i++) {
            String ts = String.format("2026-12-12T00:%02d:00Z", i);
            rows.add(obj("sessionId", "s-" + i)
                    .put("cwd", "/proj")
                    .put("updatedAt", ts));
        }
        JsonNode page = toJsonNode(obj("sessions", rows));
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/proj")
                .get(5, TimeUnit.SECONDS);

        assertEquals(20, sessions.size(), "limit must cap at 20 after sorting");
        assertEquals("s-25", sessions.get(0).id(), "newest session must sort first");
        assertEquals("s-6", sessions.get(19).id(), "oldest 5 sessions must be the ones dropped");
    }

    @Test
    void getSessionsSupportsTimestampAliasesAndCreatedAtFallbackWithoutOverwritingUpdatedAt() throws Exception {
        JsonNode page = mapper.readTree("{\"sessions\":["
                + "{\"sessionId\":\"created-only\",\"cwd\":\"/proj\",\"createdAt\":\"2026-12-10T00:00:00Z\"},"
                + "{\"sessionId\":\"snake-updated\",\"cwd\":\"/proj\",\"updated_at\":\"2026-12-12T00:00:00\"},"
                + "{\"sessionId\":\"both-fields\",\"cwd\":\"/proj\","
                + "\"updatedAt\":\"2026-12-11T00:00:00Z\",\"createdAt\":\"2026-01-01T00:00:00Z\"}"
                + "]}");
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(page));

        List<Session> sessions = sessionManager.getSessions("/proj")
                .get(5, TimeUnit.SECONDS);

        assertEquals(List.of("snake-updated", "both-fields", "created-only"),
                sessions.stream().map(Session::id).toList(),
                "updated_at, updatedAt (not overwritten by createdAt), and createdAt fallback must sort descending");
    }

    @Test
    void createSessionStampsUpdatedAtWhenServerOmitsIt() throws Exception {
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(
                        toJsonNode(obj("sessionId", "new-1").put("title", "New"))));

        Session created = sessionManager.createSession("/proj").get(5, TimeUnit.SECONDS);

        assertNotNull(created.updatedAt(), "missing updatedAt on session/new must be stamped");
        assertFalse(created.updatedAt().isBlank());
    }

    @Test
    void createNewSessionUsesRequestedProjectDirectoryOverServerCwd() throws Exception {
        JsonNode response = toJsonNode(obj("sessionId", "created-1")
                .put("title", "Created").put("cwd", "/stale/project"));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(response));
        sessionManager.addSessionListener(mockListener());

        sessionManager.createNewSession("/requested/project");
        awaitLoaded("created-1");

        assertEquals("/requested/project", sessionManager.getCurrentSessionDirectory());
        assertEquals("/requested/project", sessionManager.getSessionDirectory("created-1"));
        Session cached = sessionManager.getSession("created-1");
        assertNotNull(cached);
        assertEquals("/requested/project", cached.effectiveDirectory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadSessionUsesExplicitProjectDirectoryOverCachedDirectory() throws Exception {
        seedCachedSession("s1", "/old/project");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession(cachedSession("s1", "/selected/project")));
        awaitLoaded("s1");

        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(processManager).sendRequest(eq("session/load"), params.capture(),
                eq(2L), eq(TimeUnit.MINUTES));
        assertEquals("/selected/project", params.getValue().get("cwd"));
        assertEquals("/selected/project", sessionManager.getCurrentSessionDirectory());
    }

    @Test
    void activateCachedSessionUsesExplicitProjectDirectory() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/old/project");
        seedCachedSession("s2", "/other/project");
        stubSessionLoad(toJsonNode(obj()));
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");
        clearInvocations(processManager);

        Session selected = cachedSession("s1", "/selected/project");
        assertTrue(sessionManager.canActivateCachedSession(selected));
        assertTrue(sessionManager.activateCachedSession(selected));
        assertEquals("/selected/project", sessionManager.getCurrentSessionDirectory());
    }

    @Test
    void lastViewedSessionRecordedOnLoadPreservedOnCloseAndClearedOnDelete() throws Exception {
        seedCachedSession("s1", "/proj");
        stubSessionLoad(toJsonNode(obj()));
        when(processManager.isSessionDeleteSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded();
        assertEquals("s1", sessionManager.getLastViewedSessionId(),
                "loading a session must record it as last viewed");

        sessionManager.closeSession();
        assertEquals("s1", sessionManager.getLastViewedSessionId(),
                "closing a session (including IDE shutdown) must keep the last viewed id");

        assertTrue(sessionManager.deleteSession("s1").get(5, TimeUnit.SECONDS));
        assertNull(sessionManager.getLastViewedSessionId(),
                "explicitly deleting the last viewed session must clear it");
    }

    @Test
    void activateCachedSessionSkipsServerLoadAndRestoresOptionsWhenResumeUnsupported() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        JsonNode s1Response = mapper.readTree(
                "{\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"currentValue\":\"gpt-5\",\"options\":[{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]}]}");
        JsonNode s2Response = mapper.readTree(
                "{\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"currentValue\":\"claude\",\"options\":[{\"value\":\"claude\",\"name\":\"Claude\"}]}]}");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(s1Response))
                .thenReturn(CompletableFuture.completedFuture(s2Response));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");
        clearInvocations(processManager, listener);

        assertTrue(sessionManager.canActivateCachedSession("s1"));
        assertTrue(sessionManager.activateCachedSession("s1"));

        assertEquals("s1", sessionManager.getCurrentSessionId());
        assertEquals(SessionState.STREAMING, sessionManager.getCurrentState());
        verify(processManager, never()).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES));
        verify(listener, never()).onSessionStarted("s1");
        assertNotNull(lastLoadedOptions, "cached session options must be restored on cache-only switch");
        assertEquals("gpt-5", lastLoadedOptions.get(0).currentValue());
    }

    @Test
    void activateCachedSessionCallsResumeWithoutLoadOrClearWhenResumeSupported() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        JsonNode s1Response = mapper.readTree(
                "{\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"currentValue\":\"gpt-5\",\"options\":[{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]}]}");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(s1Response))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        // Empty resume response should fall back to s1's previously cached options.
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");
        clearInvocations(processManager, listener);
        lastLoadedSessionId = null;
        lastLoadedOptions = null;

        assertTrue(sessionManager.canActivateCachedSession("s1"));
        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");

        verify(processManager).sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
        verify(processManager, never()).sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS));
        verify(listener, never()).onSessionStarted("s1");
        assertNotNull(lastLoadedOptions, "empty session/resume reply must retain cached options");
        assertEquals("gpt-5", lastLoadedOptions.get(0).currentValue());
    }

    @Test
    void canActivateCachedSessionRejectsUnknownRestartedOrDeletedSessions() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionDeleteSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertFalse(sessionManager.canActivateCachedSession("s1"), "never-loaded session cannot activate from cache");

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.canActivateCachedSession("s1"));

        // Server restart bumps generation: cached session is no longer live.
        when(processManager.serverGeneration()).thenReturn(2L);
        assertFalse(sessionManager.canActivateCachedSession("s1"));

        // Re-load on generation 2, then delete: cache activation must be rejected.
        lastLoadedSessionId = null;
        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.canActivateCachedSession("s1"));
        assertTrue(sessionManager.deleteSession("s1").get(5, TimeUnit.SECONDS));
        assertFalse(sessionManager.canActivateCachedSession("s1"));
    }

    @Test
    void resetForServerRestartFlushesSessionCachesAndNotifiesListeners() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.canActivateCachedSession("s1"));

        sessionManager.resetForServerRestart();

        assertFalse(sessionManager.canActivateCachedSession("s1"),
                "server restart must flush loaded session caches");
        verify(listener).onServerRestarted();
    }

    @Test
    void deleteAndCloseSessionNotifyEvictionListeners() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionDeleteSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        // Deleting a non-active session fires onSessionEvicted once.
        assertTrue(sessionManager.deleteSession("s2").get(5, TimeUnit.SECONDS));
        verify(listener).onSessionEvicted("s2");

        // Closing the active session fires onSessionEvicted once.
        sessionManager.closeSession();
        verify(listener).onSessionEvicted("s1");
    }

    @Test
    void activateCachedSessionFallsBackToFullLoadWhenResumeFails() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        // Load s1, then switch to s2 so s1 is in loadedSessionIds.
        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        // Next resume fails on the server; fallback session/load succeeds.
        org.mockito.Mockito.clearInvocations(listener);
        lastLoadedSessionId = null;
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(new AcpRpcException(-32603, "session evicted")));
        stubSessionLoad(toJsonNode(obj()));

        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");

        verify(listener).onSessionEvicted("s1");
        verify(listener, never()).onSessionLoadFailed(eq("s1"), any());
        verify(listener).onSessionStarted("s1");
        verify(processManager).sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES));
        // session/load ran 3 times total: initial s1, s2, and fallback s1.
        verify(processManager, times(3)).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void canActivateCachedSessionRejectsNullCwdWhenResumeSupported() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        seedCachedSession("s1", null);
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        assertFalse(sessionManager.canActivateCachedSession("s1"),
                "session/resume requires a cwd, so cached activation must be rejected when cwd is null");
    }

    @Test
    void activateCachedSessionWithoutResumeHonorsManualReconnectPending() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.sendRequest(eq("session/prompt"), any()))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        sessionManager.scheduleManualReconnectPrompt();
        lastLoadedSessionId = null;
        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");

        verify(processManager).sendRequest(eq("session/prompt"), any());
    }

    @Test
    void closeBeforeLoadForgetsSessionWhenSubsequentLoadFails() throws Exception {
        when(processManager.serverGeneration()).thenReturn(1L);
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.canActivateCachedSession("s1"));

        // Force a reload whose closeBeforeLoad succeeds, then session/load fails.
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.failedFuture(new AcpRpcException(-32603, "load failed")));
        lastLoadedSessionId = null;
        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        verify(processManager).sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS));
        assertFalse(sessionManager.canActivateCachedSession("s1"),
                "closed session whose reload failed must not remain marked loaded");
    }

    @Test
    void cachedOptionsReflectModelModeAndConfigMutations() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        JsonNode s1Response = mapper.readTree("{\"configOptions\":["
                + "{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\",\"currentValue\":\"gpt-4\","
                + "\"options\":[{\"value\":\"gpt-4\",\"name\":\"GPT-4\"},{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]},"
                + "{\"id\":\"mode\",\"name\":\"Mode\",\"category\":\"mode\",\"currentValue\":\"ask\","
                + "\"options\":[{\"value\":\"ask\",\"name\":\"Ask\"},{\"value\":\"code\",\"name\":\"Code\"}]},"
                + "{\"id\":\"effort\",\"name\":\"Effort\",\"category\":\"thought_level\",\"currentValue\":\"low\","
                + "\"options\":[{\"value\":\"low\",\"name\":\"Low\"},{\"value\":\"high\",\"name\":\"High\"}]},"
                + "{\"id\":\"auto\",\"name\":\"Auto\",\"type\":\"boolean\",\"currentValue\":\"false\"}"
                + "]}");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(s1Response))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        when(processManager.sendRequest(eq("session/set_model"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        when(processManager.sendRequest(eq("session/set_mode"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        sessionManager.setSessionModel("s1", "gpt-5").get(5, TimeUnit.SECONDS);
        sessionManager.setSessionMode("s1", "code").get(5, TimeUnit.SECONDS);
        sessionManager.setSessionConfigOption("s1", "effort", "high").get(5, TimeUnit.SECONDS);
        sessionManager.setSessionConfigOption("s1", "auto", true).get(5, TimeUnit.SECONDS);

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        lastLoadedSessionId = null;
        lastLoadedOptions = null;
        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");

        assertNotNull(lastLoadedOptions);
        Map<String, String> valuesById = lastLoadedOptions.stream()
                .collect(java.util.stream.Collectors.toMap(
                        SessionConfigOption::id, SessionConfigOption::currentValue));
        assertEquals("gpt-5", valuesById.get("model"));
        assertEquals("code", valuesById.get("mode"));
        assertEquals("high", valuesById.get("effort"));
        assertEquals("true", valuesById.get("auto"));
    }

    @Test
    void serverStopHandlerFlushesSessionCachesAndNotifiesListeners() throws Exception {
        ArgumentCaptor<Runnable> stopCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(processManager).setServerStopHandler(stopCaptor.capture());

        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.canActivateCachedSession("s1"));

        // Direct server stop (e.g. project-switch rebind) invokes the stop hook without preRestartHandler.
        stopCaptor.getValue().run();

        assertFalse(sessionManager.canActivateCachedSession("s1"),
                "server stop hook must flush loaded session caches");
        verify(listener).onServerRestarted();
    }

    @Test
    void configOptionUpdateSseMergesIntoCachedOptionsAndDoesNotSeedPartialSnapshot() throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        JsonNode s1Response = mapper.readTree("{\"configOptions\":["
                + "{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\",\"currentValue\":\"gpt-4\","
                + "\"options\":[{\"value\":\"gpt-4\",\"name\":\"GPT-4\"},{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]},"
                + "{\"id\":\"effort\",\"name\":\"Effort\",\"category\":\"thought_level\",\"currentValue\":\"low\","
                + "\"options\":[{\"value\":\"low\",\"name\":\"Low\"},{\"value\":\"high\",\"name\":\"High\"}]}"
                + "]}");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(s1Response))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        // Harness pushes partial config_option_update for s1 (which has full snapshot) and s2 (no snapshot).
        SessionUpdate s1Push = mapper.readValue("{\"jsonrpc\":\"2.0\",\"method\":\"session/update\","
                + "\"params\":{\"sessionId\":\"s1\",\"update\":{\"sessionUpdate\":\"config_option_update\","
                + "\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"currentValue\":\"gpt-5\",\"options\":[{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]}]}}}",
                SessionUpdate.class);
        SessionUpdate s2Push = mapper.readValue("{\"jsonrpc\":\"2.0\",\"method\":\"session/update\","
                + "\"params\":{\"sessionId\":\"s2\",\"update\":{\"sessionUpdate\":\"config_option_update\","
                + "\"configOptions\":[{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\","
                + "\"currentValue\":\"gpt-5\",\"options\":[{\"value\":\"gpt-5\",\"name\":\"GPT-5\"}]}]}}}",
                SessionUpdate.class);
        sse.getValue().accept(s1Push);
        sse.getValue().accept(s2Push);

        // Cached switch back to s1 must carry merged model=gpt-5 AND retained effort=low.
        lastLoadedSessionId = null;
        lastLoadedOptions = null;
        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");
        assertNotNull(lastLoadedOptions);
        Map<String, String> s1Values = lastLoadedOptions.stream()
                .collect(java.util.stream.Collectors.toMap(
                        SessionConfigOption::id, SessionConfigOption::currentValue));
        assertEquals("gpt-5", s1Values.get("model"));
        assertEquals("low", s1Values.get("effort"));

        // Cached switch back to s2 must NOT have been seeded with a partial snapshot.
        lastLoadedSessionId = null;
        lastLoadedOptions = null;
        assertTrue(sessionManager.activateCachedSession("s2"));
        awaitLoaded("s2");
        assertNull(lastLoadedOptions, "partial config_option_update must not seed cache when no full snapshot exists");
    }

    @Test
    void updateCachedOptionValuePreservesCategorySiblingsAndSupportsNameMatchedModel() throws Exception {
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        JsonNode s1Response = mapper.readTree("{\"configOptions\":["
                + "{\"id\":\"model\",\"name\":\"Model\",\"category\":\"model\",\"currentValue\":\"gpt-4\"},"
                + "{\"id\":\"temperature\",\"name\":\"Temperature\",\"category\":\"model\",\"currentValue\":\"0.2\"}"
                + "]}");
        JsonNode s2Response = mapper.readTree("{\"configOptions\":["
                + "{\"id\":\"llm_choice\",\"name\":\"Model\",\"currentValue\":\"claude-3\"}"
                + "]}");
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(s1Response))
                .thenReturn(CompletableFuture.completedFuture(s2Response));
        when(processManager.sendRequest(eq("session/set_model"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        sessionManager.setSessionModel("s1", "gpt-5").get(5, TimeUnit.SECONDS);

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");
        sessionManager.setSessionModel("s2", "claude-4").get(5, TimeUnit.SECONDS);

        // s1: exact id 'model' updated; sibling 'temperature' under category 'model' untouched.
        lastLoadedSessionId = null;
        lastLoadedOptions = null;
        assertTrue(sessionManager.activateCachedSession("s1"));
        awaitLoaded("s1");
        Map<String, String> s1Values = lastLoadedOptions.stream()
                .collect(java.util.stream.Collectors.toMap(
                        SessionConfigOption::id, SessionConfigOption::currentValue));
        assertEquals("gpt-5", s1Values.get("model"));
        assertEquals("0.2", s1Values.get("temperature"),
                "sibling option sharing category must not be overwritten with model id");

        // s2: name-matched "Model" option updated when no 'model' id exists.
        lastLoadedSessionId = null;
        lastLoadedOptions = null;
        assertTrue(sessionManager.activateCachedSession("s2"));
        awaitLoaded("s2");
        assertEquals("claude-4", lastLoadedOptions.get(0).currentValue());
    }

    @Test
    void canActivateCachedSessionRejectsDifferingDirectoryWithoutWorkingDirUpdate() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        Harness noDirUpdate = mock(Harness.class);
        when(noDirUpdate.supportsWorkingDirUpdate()).thenReturn(false);
        when(noDirUpdate.id()).thenReturn("claude");
        when(processManager.getCapabilities()).thenReturn(noDirUpdate);
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");
        assertTrue(sessionManager.loadSession(cachedSession("s1", "/p")));
        awaitLoaded("s1");

        assertFalse(sessionManager.canActivateCachedSession("s1"),
                "non-resume session whose directory is not confirmed to match workingCwd must fall back to load");
    }

    @Test
    void activateCachedSessionReturnsFalseWhenResumeSetupThrowsSynchronously() throws Exception {
        PluginSettings.setProjectSwitchRestartForTest(false);
        when(processManager.isSessionResumeSupported()).thenReturn(true);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        stubSessionLoad(toJsonNode(obj()));
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");

        when(processManager.getCapabilities()).thenThrow(new RuntimeException("boom"));
        assertFalse(sessionManager.activateCachedSession("s1"),
                "synchronous failure in activateCachedSession must return false so caller falls back to loadSession");
        assertEquals(SessionState.IDLE, sessionManager.getCurrentState());
        assertNull(sessionManager.getCurrentSessionId());
    }

    @Test
    void recoverProvisionalSessionReloadsCacheOnlySwitchUntilLiveUpdateArrives() throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<SessionUpdate>> sse = ArgumentCaptor.forClass(Consumer.class);
        verify(processManager).addSseListener(sse.capture());
        when(processManager.isSessionResumeSupported()).thenReturn(false);
        when(processManager.serverGeneration()).thenReturn(1L);
        seedCachedSession("s1", "/p");
        seedCachedSession("s2", "/p");
        stubSessionLoad(toJsonNode(obj()));
        SessionListener listener = mock(SessionListener.class);
        sessionManager.addSessionListener(listener);
        sessionManager.addSessionListener(mockListener());

        assertTrue(sessionManager.loadSession("s1"));
        awaitLoaded("s1");
        assertTrue(sessionManager.loadSession("s2"));
        awaitLoaded("s2");

        // Cache-only switch to s1 marks it provisional.
        org.mockito.Mockito.clearInvocations(listener);
        assertTrue(sessionManager.activateCachedSession("s1"));
        lastLoadedSessionId = null;
        assertTrue(sessionManager.recoverProvisionalSession("s1"),
                "provisional cache-only session must recover via full session/load on first failure");
        awaitLoaded("s1");
        verify(listener).onSessionEvicted("s1");
        verify(listener).onSessionStarted("s1");

        // Second cache-only switch cleared once a live SSE update arrives.
        assertTrue(sessionManager.activateCachedSession("s2"));
        sse.getValue().accept(update("s2", chunk(MessageType.agent_message_chunk, "live", "m-1")));
        assertFalse(sessionManager.recoverProvisionalSession("s2"),
                "live SSE update proves server holds the session; no provisional reload needed");
    }
}
