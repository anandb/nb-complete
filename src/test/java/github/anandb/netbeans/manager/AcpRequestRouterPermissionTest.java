package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import github.anandb.netbeans.contract.PermissionHandler;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Permission decisions must fail CLOSED, and the standard {@code outcome} field
 * and the legacy {@code allow} boolean must never disagree.
 *
 * <p>Regression cover for a fail-open: an unresolvable (null) decision used to map
 * to {@code "once"} — an allow — and the legacy boolean, keyed off the raw option
 * id, wrote {@code allow:true} even when the outcome said {@code "reject"}. A
 * harness reading the compat field was granted access the standard field had just
 * denied. There is no undo for that.
 */
class AcpRequestRouterPermissionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Completes every permission request with the given decision, including null. */
    private static PermissionHandler handlerReturning(String decision) {
        return (sessionId, params, response) -> response.complete(decision);
    }

    private static JsonNode request() {
        return MAPPER.createObjectNode()
                .put("sessionId", "sess-1")
                .put("toolCallId", "call-1");
    }

    private static JsonNode decide(PermissionHandler handler) throws Exception {
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler(handler);
        CompletableFuture<JsonNode> future = router.handleRequestPermission(request());
        // handleRequestPermission hops to the EDT before consulting the handler.
        SwingUtilities.invokeAndWait(() -> { });
        return future.get(5, TimeUnit.SECONDS);
    }

    private static String optionId(JsonNode response) {
        return response.get("outcome").get("optionId").asText();
    }

    @Test
    void nullDecisionRejects() throws Exception {
        JsonNode response = decide(handlerReturning(null));
        assertEquals("reject", optionId(response),
                "A null decision means 'unknown' and must never resolve to an allow");
    }

    @Test
    void nullDecisionDoesNotGrantAccessViaLegacyField() throws Exception {
        JsonNode response = decide(handlerReturning(null));
        assertFalse(response.get("allow").asBoolean(),
                "The legacy allow field must not contradict the outcome field");
    }

    @Test
    void outcomeAndLegacyFieldAlwaysAgree() throws Exception {
        for (String decision : new String[] {null, "allow", "deny", "reject", "allow_always"}) {
            JsonNode response = decide(handlerReturning(decision));
            boolean standardSaysReject = "reject".equals(optionId(response));
            assertEquals(!standardSaysReject, response.get("allow").asBoolean(),
                    "outcome.optionId and allow disagreed for decision: " + decision);
        }
    }

    @Test
    void allowMapsToOnce() throws Exception {
        assertEquals("once", optionId(decide(handlerReturning("allow"))));
    }

    @Test
    void denyMapsToReject() throws Exception {
        assertEquals("reject", optionId(decide(handlerReturning("deny"))));
    }

    @Test
    void harnessSuppliedOptionIdPassesThroughUnchanged() throws Exception {
        // The panel builds buttons from the harness's own options array, so a harness may
        // offer ids we have never seen. Those must survive intact, not collapse to once/reject.
        assertEquals("allow_always", optionId(decide(handlerReturning("allow_always"))));
    }

    @Test
    void noHandlerRejects() throws Exception {
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler(null);
        JsonNode response = router.handleRequestPermission(request()).get(5, TimeUnit.SECONDS);
        assertEquals("reject", optionId(response));
    }

    @Test
    void withdrawnPermissionClosesTheOpenDialog() throws Exception {
        AtomicReference<CompletableFuture<String>> onScreen = new AtomicReference<>();
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler((sessionId, params, response) -> onScreen.set(response));
        CompletableFuture<JsonNode> outer = router.handleRequestPermission(request());
        SwingUtilities.invokeAndWait(() -> { });
        assertFalse(onScreen.get().isDone(), "the dialog is still waiting on the user");

        // $/cancel_request completes the request's future, not the one the UI holds. Without the
        // propagation the dialog stays open, blocks every send, and never drains the queue.
        outer.completeExceptionally(new RuntimeException("withdrawn"));

        assertEquals("reject", onScreen.get().get(5, TimeUnit.SECONDS),
                "a withdrawn permission must close the dialog instead of wedging the UI");
    }

    @Test
    void snakeCaseSessionIdReachesPermissionHandler() throws Exception {
        AtomicReference<String> receivedSession = new AtomicReference<>();
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler((sessionId, params, response) -> {
            receivedSession.set(sessionId);
            response.complete("allow_once");
        });
        JsonNode params = MAPPER.createObjectNode()
                .put("session_id", "sess-snake")
                .put("tool_call_id", "call-snake");

        CompletableFuture<JsonNode> future = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        JsonNode response = future.get(5, TimeUnit.SECONDS);

        assertEquals("sess-snake", receivedSession.get());
        assertEquals("sess-snake", response.path("sessionId").asText());
        assertEquals("allow_once", optionId(response));
    }

    @Test
    void optionKindRejectClearsPendingAndDoesNotRecordApproval(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setPermissionHandler(handlerReturning("no_opt"));
        String path = dir.resolve("denied.txt").toString();
        cache.recordPending("sess-1", path, false);

        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        params.put("toolCallId", "call-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "read");
        tc.putObject("rawInput").put("path", path);
        ArrayNode options = params.putArray("options");
        options.addObject().put("optionId", "yes_opt").put("kind", "allow_once");
        options.addObject().put("optionId", "no_opt").put("kind", "reject_once");

        CompletableFuture<JsonNode> future = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        future.get(5, TimeUnit.SECONDS);

        assertFalse(cache.hasPending("sess-1", path, false));
        assertFalse(cache.consumeApproval("sess-1", path, false));
    }

    @Test
    void breakModePermissionDoesNotRecordEscalationApproval(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> true);
        router.setPermissionHandler(handlerReturning("allow_once"));
        String path = dir.resolve("break.txt").toString();

        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        params.put("toolCallId", "call-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "read");
        tc.putObject("rawInput").put("path", path);

        CompletableFuture<JsonNode> future = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        future.get(5, TimeUnit.SECONDS);

        assertFalse(cache.consumeApproval("sess-1", path, false));
    }

    @Test
    void executePermissionDoesNotGrantFileEscalation(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setPermissionHandler(handlerReturning("allow_once"));
        String path = dir.resolve("shell-target.txt").toString();

        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        params.put("toolCallId", "call-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "execute");
        tc.putObject("rawInput").put("path", path);

        CompletableFuture<JsonNode> future = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        future.get(5, TimeUnit.SECONDS);

        assertFalse(cache.consumeApproval("sess-1", path, false));
        assertFalse(cache.consumeApproval("sess-1", path, true));
    }

    @Test
    void relativePathInPermissionResolvesAgainstSessionDirectory(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setSessionDirectoryResolver(sid -> dir.resolve("project").toString());
        router.setPermissionHandler(handlerReturning("allow_once"));

        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        params.put("toolCallId", "call-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "read");
        tc.putObject("rawInput").put("path", "../outside.txt");

        CompletableFuture<JsonNode> future = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        future.get(5, TimeUnit.SECONDS);

        assertTrue(cache.consumeApproval("sess-1", dir.resolve("outside.txt").toString(), false));
    }

    @Test
    void mcpAndTitleAndDiffShapesClassifyReadVsWriteCorrectly(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setPermissionHandler(handlerReturning("allow_once"));

        // Title "Read /.../edit_notes.txt" must classify as READ despite "edit" in filename.
        String editNamedFile = dir.resolve("edit_notes.txt").toString();
        ObjectNode readTitle = MAPPER.createObjectNode();
        readTitle.put("sessionId", "sess-1");
        ObjectNode readTc = readTitle.putObject("toolCall");
        readTc.put("title", "Read " + editNamedFile);
        readTc.putArray("locations").addObject().put("path", editNamedFile);
        CompletableFuture<JsonNode> f1 = router.handleRequestPermission(readTitle);
        SwingUtilities.invokeAndWait(() -> { });
        f1.get(5, TimeUnit.SECONDS);
        assertFalse(cache.consumeApproval("sess-1", editNamedFile, true));
        assertTrue(cache.consumeApproval("sess-1", editNamedFile, false));

        // MCP prefixed name mcp__nb__write_to_file must classify as WRITE.
        String mcpWrite = dir.resolve("mcp-out.txt").toString();
        ObjectNode mcpParams = MAPPER.createObjectNode();
        mcpParams.put("sessionId", "sess-1");
        ObjectNode mcpTc = mcpParams.putObject("toolCall");
        mcpTc.put("name", "mcp__nb__write_to_file");
        mcpTc.putObject("rawInput").put("filePath", mcpWrite);
        CompletableFuture<JsonNode> f2 = router.handleRequestPermission(mcpParams);
        SwingUtilities.invokeAndWait(() -> { });
        f2.get(5, TimeUnit.SECONDS);
        assertFalse(cache.consumeApproval("sess-1", mcpWrite, false));
        assertTrue(cache.consumeApproval("sess-1", mcpWrite, true));

        // Diff content block with no kind/title classifies as WRITE.
        String diffFile = dir.resolve("diff-out.txt").toString();
        ObjectNode diffParams = MAPPER.createObjectNode();
        diffParams.put("sessionId", "sess-1");
        ObjectNode diffTc = diffParams.putObject("toolCall");
        diffTc.putArray("content").addObject().put("type", "diff").put("path", diffFile);
        CompletableFuture<JsonNode> f3 = router.handleRequestPermission(diffParams);
        SwingUtilities.invokeAndWait(() -> { });
        f3.get(5, TimeUnit.SECONDS);
        assertFalse(cache.consumeApproval("sess-1", diffFile, false));
        assertTrue(cache.consumeApproval("sess-1", diffFile, true));

        // Chained prefix mcp_nb_read_file and camelCase fs/readTextFile / fs/writeTextFile classify accurately.
        String chainedFile = dir.resolve("chained.txt").toString();
        ObjectNode chainedParams = MAPPER.createObjectNode();
        chainedParams.put("sessionId", "sess-1");
        ObjectNode chainedTc = chainedParams.putObject("toolCall");
        chainedTc.put("name", "mcp_nb_read_file");
        chainedTc.putObject("rawInput").put("filePath", chainedFile);
        CompletableFuture<JsonNode> f4 = router.handleRequestPermission(chainedParams);
        SwingUtilities.invokeAndWait(() -> { });
        f4.get(5, TimeUnit.SECONDS);
        assertFalse(cache.consumeApproval("sess-1", chainedFile, true));
        assertTrue(cache.consumeApproval("sess-1", chainedFile, false));

        String camelWrite = dir.resolve("camel-write.txt").toString();
        ObjectNode camelParams = MAPPER.createObjectNode();
        camelParams.put("sessionId", "sess-1");
        ObjectNode camelTc = camelParams.putObject("toolCall");
        camelTc.put("name", "fs/writeTextFile");
        camelTc.putObject("rawInput").put("path", camelWrite);
        CompletableFuture<JsonNode> f5 = router.handleRequestPermission(camelParams);
        SwingUtilities.invokeAndWait(() -> { });
        f5.get(5, TimeUnit.SECONDS);
        assertFalse(cache.consumeApproval("sess-1", camelWrite, false));
        assertTrue(cache.consumeApproval("sess-1", camelWrite, true));
    }

    @Test
    void unclassifiedMcpToolsNeverGrantPreApprovalAndOnlyPromotePending(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setPermissionHandler(handlerReturning("allow_once"));
        String path = dir.resolve("external.txt").toString();

        // Unclassified read-only MCP tool (e.g. git_diff, composer_info) with no pending entry.
        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "other");
        tc.put("name", "git_diff");
        tc.putObject("rawInput").put("path", path);

        CompletableFuture<JsonNode> f1 = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        f1.get(5, TimeUnit.SECONDS);

        assertEquals(0, cache.approvedSize(), "unclassified tool must not invent pre-approvals");
        assertFalse(cache.consumeApproval("sess-1", path, true));
        assertFalse(cache.consumeApproval("sess-1", path, false));

        // When a pending READ entry already exists, an unclassified confirmation promotes ONLY read.
        cache.recordPending("sess-1", path, false);
        CompletableFuture<JsonNode> f2 = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        f2.get(5, TimeUnit.SECONDS);

        assertFalse(cache.consumeApproval("sess-1", path, true));
        assertTrue(cache.consumeApproval("sess-1", path, false));
    }

    @Test
    void nonAllowOptionKindsAndCancelIdsFailClosedAndClearPending(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        String path = dir.resolve("cancel.txt").toString();

        // Option with kind "cancel" must fail closed and clear pending.
        cache.recordPending("sess-1", path, false);
        router.setPermissionHandler(handlerReturning("cancel_opt"));
        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sess-1");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "read");
        tc.putObject("rawInput").put("path", path);
        ArrayNode options = params.putArray("options");
        options.addObject().put("optionId", "cancel_opt").put("kind", "cancel");

        CompletableFuture<JsonNode> f1 = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        f1.get(5, TimeUnit.SECONDS);
        assertFalse(cache.hasPending("sess-1", path, false));
        assertEquals(0, cache.approvedSize());

        // Fallback cancel/decline/abort IDs without options must also fail closed.
        for (String id : new String[] {"cancel_once", "cancelled", "decline", "abort"}) {
            cache.recordPending("sess-1", path, false);
            router.setPermissionHandler(handlerReturning(id));
            ObjectNode noOpts = MAPPER.createObjectNode();
            noOpts.put("sessionId", "sess-1");
            ObjectNode tc2 = noOpts.putObject("toolCall");
            tc2.put("kind", "read");
            tc2.putObject("rawInput").put("path", path);
            CompletableFuture<JsonNode> f = router.handleRequestPermission(noOpts);
            SwingUtilities.invokeAndWait(() -> { });
            f.get(5, TimeUnit.SECONDS);
            assertFalse(cache.hasPending("sess-1", path, false), "pending must clear for " + id);
            assertEquals(0, cache.approvedSize(), "must not approve for " + id);
        }
    }

    @Test
    void inProjectSecretAndProtectedPathsAreNeverCached(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setSessionDirectoryResolver(sid -> project.toString());
        router.setPermissionHandler(handlerReturning("allow_once"));

        String inProject = project.resolve("src/Main.java").toString();
        String secret = dir.resolve(".env").toString();
        String protectedFile = dir.resolve(".git/hooks/pre-commit").toString();

        for (String[] entry : new String[][] {
            {"read", inProject}, {"read", secret}, {"edit", protectedFile}
        }) {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("sessionId", "sess-1");
            ObjectNode tc = params.putObject("toolCall");
            tc.put("kind", entry[0]);
            tc.putObject("rawInput").put("path", entry[1]);
            CompletableFuture<JsonNode> f = router.handleRequestPermission(params);
            SwingUtilities.invokeAndWait(() -> { });
            f.get(5, TimeUnit.SECONDS);
        }

        assertEquals(0, cache.approvedSize(), "in-project, secret, and protected paths must never enter cache");
    }

    @Test
    void subAgentPermissionCorrelatesWithParentMcpPendingEntry(@TempDir Path dir) throws Exception {
        FileAccessEscalationCache cache = new FileAccessEscalationCache();
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setBreakModeSupplier(() -> false);
        router.setCurrentSessionIdSupplier(() -> "root-session");
        router.setDescendantSessionPredicate("sub-session"::equals);
        router.setPermissionHandler(handlerReturning("allow_once"));

        String path = dir.resolve("mcp-sub.txt").toString();
        cache.recordPending("root-session", path, false);

        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", "sub-session");
        ObjectNode tc = params.putObject("toolCall");
        tc.put("kind", "read");
        tc.putObject("rawInput").put("path", path);

        CompletableFuture<JsonNode> f = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        f.get(5, TimeUnit.SECONDS);

        assertFalse(cache.hasPending("root-session", path, false));
        assertTrue(cache.consumeApproval("root-session", path, false),
                "sub-agent approval must unblock parent-keyed MCP pending entry");
    }
}
