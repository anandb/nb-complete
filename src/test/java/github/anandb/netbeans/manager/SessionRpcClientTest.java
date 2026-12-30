package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.McpServerStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SessionRpcClientTest {

    @Mock
    private ProcessManager processManager;

    private SessionRpcClient client;

    @BeforeEach
    void setUp() {
        client = new SessionRpcClient(processManager);
    }

    @Test
    void getSessionsCallsCorrectMethod() {
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.getSessions("/test/dir");
        verify(processManager).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void getSessionsWithNullDirectory() {
        when(processManager.sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.getSessions(null);
        verify(processManager).sendRequest(eq("session/list"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void createSessionIncludesMcpServersWhenCapabilityEnabled() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.createSession("/project");
        verify(processManager).sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS));
    }

    @Test
    void createSessionOmitsMcpServersWhenHarnessDoesNotAcceptThem() {
        Harness noMcp = Harness.builder("no-mcp", "No MCP", "agent")
                .binaryNames("no-mcp")
                .sendsMcpServerConfig(false)
                .build();
        when(processManager.getCapabilities()).thenReturn(noMcp);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals(List.of(), sent.get("mcpServers"));
        verify(processManager, never()).getToolExecutor();
    }

    @Test
    void createSessionFiltersMcpServersByAdvertisedTransports() {
        Harness mcp = Harness.builder("mcp", "MCP", "agent")
                .binaryNames("mcp")
                .sendsMcpServerConfig(true)
                .build();
        when(processManager.getCapabilities()).thenReturn(mcp);
        when(processManager.supportsMcpHttp()).thenReturn(true);
        when(processManager.supportsMcpSse()).thenReturn(false);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor(List.of(
                Map.of("name", "nb", "type", "http"),
                Map.of("name", "local", "command", "/bin/local"),
                Map.of("name", "legacy", "type", "sse"))));
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) sent.get("mcpServers");
        assertEquals(2, servers.size());
        assertEquals("nb", servers.get(0).get("name"));
        assertEquals("local", servers.get(1).get("name"));
    }

    @Test
    void filterMcpServersKeepsOnlyAdvertisedTransportsAndStdio() {
        List<Map<String, Object>> configured = List.of(
                Map.of("name", "nb", "type", "http"),
                Map.of("name", "local", "command", "/bin/local"),
                Map.of("name", "legacy", "type", "sse"));

        List<Map<String, Object>> accepted =
                SessionRpcClient.filterMcpServersByTransport(configured, false, true);

        assertEquals(List.of("local", "legacy"),
                accepted.stream().map(server -> server.get("name")).toList());
    }

    @Test
    void loadSessionFromServerCallsCorrectMethod() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.loadSessionFromServer("sid", "/cwd");
        verify(processManager).sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void loadSessionReadOnlyAttachSendsEmptyMcpServers() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(new ToolExecutor() {
            @Override public void start() {}

            @Override public void stop() {}

            @Override public CompletableFuture<Void> waitForReady() { return CompletableFuture.completedFuture(null); }

            @Override public List<Map<String, Object>> getServerConfig() {
                return List.of(Map.of("name", "nb", "url", "http://127.0.0.1:1/mcp"));
            }

            @Override public void checkServerSupport(Harness caps) {}

            @Override public void setMcpAuthMode(McpAuthMode mode) {}

            @Override public void disable() {}

            @Override public boolean isDisabled() { return false; }

            @Override public McpServerStatus embeddedServerStatus() {
                return new McpServerStatus("nb", "http", McpServerStatus.State.OFF, "");
            }
        });
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.loadSessionFromServer("sid", "/cwd", false);

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/load"), params.capture(), eq(2L), eq(TimeUnit.MINUTES));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals(List.of(), sent.get("mcpServers"));
    }

    private ToolExecutor createMockToolExecutor() {
        return createMockToolExecutor(List.of());
    }

    private ToolExecutor createMockToolExecutor(List<Map<String, Object>> config) {
        return new ToolExecutor() {
            @Override public void start() {}

            @Override public void stop() {}

            @Override public CompletableFuture<Void> waitForReady() { return CompletableFuture.completedFuture(null); }

            @Override public List<Map<String, Object>> getServerConfig() { return config; }

            @Override public void checkServerSupport(Harness caps) {}

            @Override public void setMcpAuthMode(McpAuthMode mode) {}

            @Override public void disable() {}

            @Override public boolean isDisabled() { return false; }

            @Override public McpServerStatus embeddedServerStatus() {
                return new McpServerStatus("nb", "http", McpServerStatus.State.OFF, "");
            }
        };
    }


    @Test
    void setSessionConfigOptionCallsCorrectMethod() {
        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.setSessionConfigOption("sid", "cfg1", "val1");
        verify(processManager).sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void setBooleanSessionConfigOptionSendsTypedBooleanValue() {
        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.setSessionConfigOption("sid", "fast", true);

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/set_config_option"), params.capture(),
                eq(30L), eq(TimeUnit.SECONDS));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals("boolean", sent.get("type"));
        assertEquals(Boolean.TRUE, sent.get("value"));
        assertEquals("fast", sent.get("configId"));
        assertEquals("sid", sent.get("sessionId"));
    }

    @Test
    void closeBeforeLoadSkipsWhenAgentDoesNotAdvertiseClose() {
        CompletableFuture<Void> future = client.closeBeforeLoad("sid");

        assertNull(future.join(), "the no-op close must complete");
        verify(processManager, never()).stopMessage(any());
        verify(processManager, never())
                .sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void renameSessionUsesGoosesRenameExtension() {
        when(processManager.sendRequest(eq("_goose/unstable/session/rename"), any(), eq(30L),
                eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.renameSession("sid", "New name").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("_goose/unstable/session/rename"), params.capture(),
                eq(30L), eq(TimeUnit.SECONDS));
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals("sid", sent.get("sessionId"));
        assertEquals("New name", sent.get("title"));
    }

    @Test
    void updateWorkingDirectoryUsesGoosesExtension() {
        when(processManager.sendRequest(eq("_goose/unstable/session/working-dir/update"), any(),
                eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.updateWorkingDirectory("sid", "/new/dir").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("_goose/unstable/session/working-dir/update"),
                params.capture(), eq(60L), eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals("sid", sent.get("sessionId"));
        assertEquals("/new/dir", sent.get("workingDir"));
    }

    @Test
    void deleteSessionUsesTheStandardMethod() {
        when(processManager.sendRequest(eq("session/delete"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.deleteSession("sid").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/delete"), params.capture(), eq(30L),
                eq(TimeUnit.SECONDS));
        assertEquals("sid", ((Map<?, ?>) params.getValue()).get("sessionId"));
    }

    @Test
    void forkSessionUsesTheStandardMethod() {
        stubSessionCapabilities();
        when(processManager.sendRequest(eq("session/fork"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.forkSession("sid", "/cwd").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/fork"), params.capture(), eq(2L),
                eq(TimeUnit.MINUTES));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals("sid", sent.get("sessionId"));
        assertEquals("/cwd", sent.get("cwd"));
    }

    @Test
    void resumeSessionUsesTheStandardMethod() {
        stubSessionCapabilities();
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.resumeSession("sid", "/cwd").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/resume"), params.capture(), eq(2L),
                eq(TimeUnit.MINUTES));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals("sid", sent.get("sessionId"));
        assertEquals("/cwd", sent.get("cwd"));
    }

    private void stubSessionCapabilities() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
    }

    @Test
    void closeBeforeLoadCancelsThenClosesWhenAdvertised() {
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.closeBeforeLoad("sid").join();

        // stopMessage() rather than a bare session/cancel notification: it also forgets
        // the session's run id and pending steer echoes, which the cancelled turn owns.
        InOrder order = inOrder(processManager);
        order.verify(processManager).stopMessage("sid");
        order.verify(processManager).sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void filterMcpServersForV2NormalizesTypesAndDropsSseAndRelativeStdio() {
        List<Map<String, Object>> configured = List.of(
                Map.of("name", "nb", "type", "http"),
                Map.of("name", "local", "command", "/bin/local"),
                Map.of("name", "relative", "command", "local"),
                Map.of("name", "legacy", "type", "sse"));

        List<Map<String, Object>> accepted =
                SessionRpcClient.filterMcpServersForV2(configured, true);

        assertEquals(List.of("nb", "local"),
                accepted.stream().map(server -> server.get("name")).toList());
        assertEquals("http", accepted.get(0).get("type"));
        assertEquals("stdio", accepted.get(1).get("type"));
    }

    @Test
    void v2ResumeRequestsReplayFromStart() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.isAcpV2()).thenReturn(true);
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.resumeSession("sid", "/cwd", true, true).join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/resume"), params.capture(), eq(2L),
                eq(TimeUnit.MINUTES));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals(Map.of("type", "start"), sent.get("replayFrom"));
    }

    @Test
    void v2SetConfigOptionSendsTypeDiscriminator() {
        when(processManager.isAcpV2()).thenReturn(true);
        when(processManager.sendRequest(eq("session/set_config_option"), any(), eq(30L),
                eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));

        client.setSessionConfigOption("sid", "model", "provider:model").join();

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/set_config_option"), params.capture(),
                eq(30L), eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals("model", sent.get("configId"));
        assertEquals("id", sent.get("type"));
        assertEquals("provider:model", sent.get("value"));
    }

    @Test
    void closeBeforeLoadNeverSkipsTheLoadThatFollows() {
        when(processManager.isSessionCloseSupported()).thenReturn(true);
        when(processManager.sendRequest(eq("session/close"), any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("no such session")));
        AtomicBoolean loadRan = new AtomicBoolean(false);


        client.closeBeforeLoad("sid")
                .thenCompose(v -> {
                    loadRan.set(true);
                    return CompletableFuture.completedFuture(null);
                })
                .join();

        assertTrue(loadRan.get(), "a failed session/close must not skip the load that follows");
    }

    @Test
    void createSessionIncludesSystemPromptWhenAdvertised() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager,
                () -> "critical rules\n\nuser preamble");

        withPreamble.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals(Map.of("mode", "append",
                "content", List.of(Map.of("type", "text", "text", PreambleBlockPattern.wrap("critical rules\n\nuser preamble")))),
                sent.get("systemPrompt"));
        assertTrue(withPreamble.lastCreateAttachedSystemPrompt(),
                "an advertised non-blank preamble must be reported as attached");
    }

    @Test
    void createSessionOmitsSystemPromptWhenNotAdvertisedOrBlank() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(false);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient unadvertised = new SessionRpcClient(processManager, () -> "rules");

        unadvertised.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        assertNull(((Map<?, ?>) params.getValue()).get("systemPrompt"));
        assertFalse(unadvertised.lastCreateAttachedSystemPrompt(),
                "an unadvertised capability must be reported as not attached");

        when(processManager.supportsSystemPrompt()).thenReturn(true);
        SessionRpcClient blank = new SessionRpcClient(processManager, () -> "   ");
        blank.createSession("/project");
        assertFalse(blank.lastCreateAttachedSystemPrompt(),
                "a blank preamble must be reported as not attached even when advertised");

        ArgumentCaptor<Object> allParams = ArgumentCaptor.forClass(Object.class);
        verify(processManager, times(2)).sendRequest(eq("session/new"), allParams.capture(),
                eq(60L), eq(TimeUnit.SECONDS));
        Map<?, ?> blankSent = (Map<?, ?>) allParams.getAllValues().get(1);
        assertNull(blankSent.get("systemPrompt"),
                "an advertised capability with blank text must omit the systemPrompt parameter");
        assertNull(blankSent.get("_meta"),
                "an advertised capability with blank text must omit the Antigravity _meta block");

        assertNull(SessionRpcClient.systemPromptParam(null));
        assertNull(SessionRpcClient.systemPromptParam("   "));
    }

    @Test
    void resumeAndLoadAttachSystemPromptOnlyWhenNotReadOnly() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/resume"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        when(processManager.sendRequest(eq("session/load"), any(), eq(2L), eq(TimeUnit.MINUTES)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager, () -> "rules");

        withPreamble.resumeSession("sid", "/cwd", true, false);
        withPreamble.loadSessionFromServer("sid", "/cwd", false);

        ArgumentCaptor<Object> resumeParams = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/resume"), resumeParams.capture(), eq(2L),
                eq(TimeUnit.MINUTES));
        assertEquals(Map.of("mode", "append",
                "content", List.of(Map.of("type", "text", "text", PreambleBlockPattern.wrap("rules")))),
                ((Map<?, ?>) resumeParams.getValue()).get("systemPrompt"));

        ArgumentCaptor<Object> loadParams = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/load"), loadParams.capture(), eq(2L),
                eq(TimeUnit.MINUTES));
        assertNull(((Map<?, ?>) loadParams.getValue()).get("systemPrompt"),
                "read-only attach must omit systemPrompt");
    }

    @Test
    void createSessionUsesAntigravityVendorMetaWhenOnlyAntigravitySystemPromptIsAdvertised() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.supportsStandardSystemPrompt()).thenReturn(false);
        when(processManager.supportsAntigravitySystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager,
                () -> "critical rules\n\nuser preamble");

        withPreamble.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertNull(sent.get("systemPrompt"));
        assertEquals(Map.of("antigravity", Map.of("systemPrompt",
                Map.of("append", PreambleBlockPattern.wrap("critical rules\n\nuser preamble")))), sent.get("_meta"));
    }

    @Test
    void createSessionUsesBareMetaSystemPromptWhenOnlyPiShapeIsAdvertised() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.supportsStandardSystemPrompt()).thenReturn(false);
        when(processManager.supportsAntigravitySystemPrompt()).thenReturn(false);
        when(processManager.supportsMetaSystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager, () -> "rules");

        withPreamble.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertNull(sent.get("systemPrompt"));
        assertEquals(Map.of("systemPrompt", Map.of("append", PreambleBlockPattern.wrap("rules"))), sent.get("_meta"));
        assertTrue(withPreamble.lastCreateAttachedSystemPrompt());

        assertNull(SessionRpcClient.metaSystemPromptMeta(null));
        assertNull(SessionRpcClient.metaSystemPromptMeta("   "));
    }

    @Test
    void createSessionPrefersAntigravityVendorMetaOverBareMetaWhenBothAreAdvertised() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.supportsStandardSystemPrompt()).thenReturn(false);
        when(processManager.supportsAntigravitySystemPrompt()).thenReturn(true);
        when(processManager.supportsMetaSystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager, () -> "rules");

        withPreamble.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals(Map.of("antigravity", Map.of("systemPrompt", Map.of("append", PreambleBlockPattern.wrap("rules")))),
                sent.get("_meta"));
    }

    @Test
    void createSessionPrefersStandardSystemPromptOverAntigravityVendorMeta() {
        when(processManager.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);
        when(processManager.getToolExecutor()).thenReturn(createMockToolExecutor());
        when(processManager.supportsSystemPrompt()).thenReturn(true);
        when(processManager.supportsStandardSystemPrompt()).thenReturn(true);
        when(processManager.supportsAntigravitySystemPrompt()).thenReturn(true);
        when(processManager.sendRequest(eq("session/new"), any(), eq(60L), eq(TimeUnit.SECONDS)))
                .thenReturn(CompletableFuture.completedFuture(toJsonNode(obj())));
        SessionRpcClient withPreamble = new SessionRpcClient(processManager, () -> "rules");

        withPreamble.createSession("/project");

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(processManager).sendRequest(eq("session/new"), params.capture(), eq(60L),
                eq(TimeUnit.SECONDS));
        Map<?, ?> sent = (Map<?, ?>) params.getValue();
        assertEquals(Map.of("mode", "append",
                "content", List.of(Map.of("type", "text", "text", PreambleBlockPattern.wrap("rules")))),
                sent.get("systemPrompt"));
        assertNull(sent.get("_meta"));
    }
}
