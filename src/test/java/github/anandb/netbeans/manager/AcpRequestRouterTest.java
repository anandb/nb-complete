package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import github.anandb.netbeans.contract.ToolCallRecorder;
import github.anandb.netbeans.model.UsageRecords.ToolCallStatus;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.MapperSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the ACP {@code fs/read_text_file} line/limit window. */
class AcpRequestRouterTest {

    private static final String CONTENT = "one\ntwo\nthree\nfour\n";

    @Test
    void handleReadTextFileAppliesLineWindow(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sample.txt");
        Files.writeString(file, CONTENT);
        ObjectNode params = MapperSupplier.get().createObjectNode();
        params.put("path", file.toString());
        params.put("line", 2);
        params.put("limit", 2);

        AcpRequestRouter router = routerFor(dir, AcpFsPolicy.ALLOW);
        JsonNode result = router.handleReadTextFile(params).get(5, TimeUnit.SECONDS);

        assertEquals("two\nthree\n", result.get("content").asText());
    }

    private static AcpRequestRouter routerFor(Path projectDirectory, AcpFsPolicy policy) {
        AcpRequestRouter router = new AcpRequestRouter();
        router.setSessionDirectoryResolver(sessionId -> projectDirectory.toString());
        router.setFsPolicySupplier(() -> policy);
        router.setBreakModeSupplier(() -> false);
        return router;
    }

    private static AcpRequestRouter routerFor(Path projectDirectory, AcpFsPolicy policy,
            FileAccessEscalationCache cache, AtomicBoolean breakMode) {
        AcpRequestRouter router = new AcpRequestRouter(cache);
        router.setSessionDirectoryResolver(sessionId -> projectDirectory.toString());
        router.setFsPolicySupplier(() -> policy);
        router.setBreakModeSupplier(breakMode::get);
        return router;
    }

    private static ObjectNode permissionParams(String sessionId, String kind, String path) {
        ObjectNode params = MapperSupplier.get().createObjectNode();
        params.put("sessionId", sessionId);
        params.put("toolCallId", "tc-1");
        ObjectNode toolCall = params.putObject("toolCall");
        if (kind != null) {
            toolCall.put("kind", kind);
        }
        toolCall.putObject("rawInput").put("path", path);
        return params;
    }

    private static void approvePermission(AcpRequestRouter router, ObjectNode params, String decision)
            throws Exception {
        router.setPermissionHandler((sid, p, response) -> response.complete(decision));
        CompletableFuture<JsonNode> fut = router.handleRequestPermission(params);
        SwingUtilities.invokeAndWait(() -> { });
        fut.get(5, TimeUnit.SECONDS);
    }

    private static ObjectNode readParams(Path file) {
        ObjectNode params = MapperSupplier.get().createObjectNode();
        params.put("path", file.toString());
        params.put("sessionId", "s1");
        return params;
    }

    private static ObjectNode writeParams(Path file) {
        ObjectNode params = readParams(file);
        params.put("content", "x");
        return params;
    }

    /** A path outside both the project and the temp directory, under the build output. */
    private static Path outsidePath(String name) {
        Path path = Path.of("target", "acp-router-outside", name).toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return path;
    }

    private static String rejectionMessage(ExecutionException ex) {
        Throwable cause = ex.getCause();
        return cause != null ? cause.getMessage() : ex.getMessage();
    }

    @Test
    void readOutsideTheProjectDirectoryIsRejected(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("outside.txt");
        Files.writeString(outside, "secret");

        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> routerFor(project, AcpFsPolicy.ALLOW)
                        .handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));

        assertTrue(rejectionMessage(ex).contains("outside the project directory"),
                "rejection must name the confinement, got: " + rejectionMessage(ex));
    }

    @Test
    void tempDirectoryIsReadableAndWritable(@TempDir Path dir) throws Exception {
        Path temp = Files.createTempFile("beanbot-acp-", ".txt");
        Path tempWrite = temp.resolveSibling(temp.getFileName() + "-out.txt");
        try {
            Files.writeString(temp, "scratch");
            AcpRequestRouter router = routerFor(dir, AcpFsPolicy.ALLOW);

            assertEquals("scratch", router.handleReadTextFile(readParams(temp))
                    .get(5, TimeUnit.SECONDS).get("content").asText(),
                    "the temp directory is the agent's scratch area");
            router.handleWriteTextFile(writeParams(tempWrite)).get(5, TimeUnit.SECONDS);
            assertEquals("x", Files.readString(tempWrite));
        } finally {
            Files.deleteIfExists(temp);
            Files.deleteIfExists(tempWrite);
        }
    }

    @Test
    void readAnyWriteProjectAllowsExternalReadsAndConfinesWrites(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("outside.txt");
        Files.writeString(outside, "external");
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.READ_ANY_WRITE_PROJECT);

        JsonNode result = router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS);
        assertEquals("external", result.get("content").asText(),
                "this policy allows reads outside the project");

        Path outsideWrite = outsidePath("outside-write.txt");
        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(outsideWrite)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(ex).contains("outside the project directory"),
                "writes stay confined to the project, got: " + rejectionMessage(ex));
        assertFalse(Files.exists(outsideWrite), "the rejected write must not create the file");
    }

    @Test
    void readOnlyPolicyRejectsWritesInsideTheProject(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("readonly.txt");

        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> routerFor(dir, AcpFsPolicy.READ_ONLY)
                        .handleWriteTextFile(writeParams(file)).get(5, TimeUnit.SECONDS));

        assertTrue(rejectionMessage(ex).contains("read-only"), rejectionMessage(ex));
        assertFalse(Files.exists(file), "a rejected write must not create the file");
    }

    @Test
    void secretFilesAreRejectedForReadAndWrite(@TempDir Path dir) throws Exception {
        Path env = dir.resolve(".env");
        Files.writeString(env, "TOKEN=secret");
        AcpRequestRouter router = routerFor(dir, AcpFsPolicy.READ_ANY_WRITE_PROJECT);

        ExecutionException read = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(env)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(read).contains("secrets file"), rejectionMessage(read));

        Path key = dir.resolve("server.key");
        ExecutionException write = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(key)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(write).contains("secrets file"), rejectionMessage(write));
        assertFalse(Files.exists(key));
    }

    @Test
    void protectedVcsDirectoriesRejectWrites(@TempDir Path dir) throws Exception {
        Path hook = dir.resolve(".git/hooks/pre-commit");

        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> routerFor(dir, AcpFsPolicy.ALLOW)
                        .handleWriteTextFile(writeParams(hook)).get(5, TimeUnit.SECONDS));

        assertTrue(rejectionMessage(ex).contains("protected"), rejectionMessage(ex));
        assertFalse(Files.exists(hook), "the refused write must not create the hook");
    }

    @Test
    void unknownProjectDirectoryRejectsAccess(@TempDir Path dir) throws Exception {
        Path file = outsidePath("no-project.txt");
        Files.writeString(file, "x");
        AcpRequestRouter router = new AcpRequestRouter();
        router.setSessionDirectoryResolver(sessionId -> null);
        router.setFsPolicySupplier(() -> AcpFsPolicy.ALLOW);

        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(file)).get(5, TimeUnit.SECONDS));

        assertTrue(rejectionMessage(ex).contains("No project directory"), rejectionMessage(ex));
        assertFalse(rejectionMessage(ex).contains("session/request_permission"), rejectionMessage(ex));
        assertFalse(router.escalationCache().hasPending("s1", file.toString(), false));
    }

    @Test
    void fsRequestsAreRecordedAsToolCalls(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("recorded.txt");
        Files.writeString(file, "x");
        RecordingRecorder recorder = new RecordingRecorder();
        AcpRequestRouter router = routerFor(dir, AcpFsPolicy.ALLOW);
        router.setToolCallRecorderForTest(recorder);

        router.handleReadTextFile(readParams(file)).get(5, TimeUnit.SECONDS);
        assertEquals("fs/read_text_file", recorder.lastTool());
        assertEquals(ToolCallStatus.OK, recorder.lastStatus());

        // A new file completes without the EDT-bound editor document path.
        router.handleWriteTextFile(writeParams(dir.resolve("created.txt"))).get(5, TimeUnit.SECONDS);
        assertEquals("fs/write_text_file", recorder.lastTool());
        assertEquals(ToolCallStatus.OK, recorder.lastStatus());

        assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(dir.resolve(".env")))
                        .get(5, TimeUnit.SECONDS));
        assertEquals("fs/read_text_file", recorder.lastTool());
        assertEquals(ToolCallStatus.ERROR, recorder.lastStatus());
        assertEquals(3, recorder.count);
    }

    @Test
    void absentLineAndLimitReturnsWholeContent() {
        assertEquals(CONTENT, AcpRequestRouter.selectLines(CONTENT, 1, null));
    }

    @Test
    void startLineWithoutLimitReadsToEnd() {
        assertEquals("two\nthree\nfour\n", AcpRequestRouter.selectLines(CONTENT, 2, null));
    }

    @Test
    void limitCountsLinesFromStartLine() {
        assertEquals("one\ntwo\n", AcpRequestRouter.selectLines(CONTENT, 1, 2));
        assertEquals("two\n", AcpRequestRouter.selectLines(CONTENT, 2, 1));
        assertEquals("three\nfour\n", AcpRequestRouter.selectLines(CONTENT, 3, 10));
    }

    @Test
    void startLinePastEndReturnsEmpty() {
        assertEquals("", AcpRequestRouter.selectLines(CONTENT, 5, null));
        assertEquals("", AcpRequestRouter.selectLines(CONTENT, 5, 3));
    }

    @Test
    void nonPositiveLimitReturnsEmpty() {
        assertEquals("", AcpRequestRouter.selectLines(CONTENT, 1, 0));
        assertEquals("", AcpRequestRouter.selectLines(CONTENT, 1, -4));
    }

    @Test
    void lastLineWithoutTrailingNewlineIsIncluded() {
        assertEquals("four", AcpRequestRouter.selectLines("one\ntwo\nthree\nfour", 4, null));
        assertEquals("three\nfour", AcpRequestRouter.selectLines("one\ntwo\nthree\nfour", 3, 5));
    }

    @Test
    void emptyContentReturnsEmptyForAnyWindow() {
        assertEquals("", AcpRequestRouter.selectLines("", 1, null));
        assertEquals("", AcpRequestRouter.selectLines("", 2, 1));
    }

    @Test
    void allowRegularExternalReadHandshakeAndOneShotConsumption(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa1-read.txt");
        Files.writeString(outside, "hello-outside");
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, new AtomicBoolean(false));

        // First call caches 30s pending and asks harness for confirmation.
        ExecutionException first = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(first).contains("session/request_permission"), rejectionMessage(first));
        assertTrue(cache.hasPending("s1", outside.toString(), false));

        // Harness confirms within 30s -> approval granted.
        clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
        approvePermission(router, permissionParams("s1", "read", outside.toString()), "allow");
        assertFalse(cache.hasPending("s1", outside.toString(), false));

        // Retry consumes one-shot approval and succeeds.
        JsonNode result = router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS);
        assertEquals("hello-outside", result.get("content").asText());

        // Subsequent call must re-prompt.
        ExecutionException second = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(second).contains("session/request_permission"), rejectionMessage(second));
        assertTrue(cache.hasPending("s1", outside.toString(), false));

        // Approved missing file returns normal file-not-found.
        Path missing = outsidePath("fa1-missing.txt");
        Files.deleteIfExists(missing);
        approvePermission(router, permissionParams("s1", "read", missing.toString()), "allow");
        ExecutionException missingEx = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(missing)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(missingEx).contains("File not found"), rejectionMessage(missingEx));
    }

    @Test
    void allowRegularExternalWriteBlockedImmediatelyWithoutPending(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa2-write.txt");
        Files.deleteIfExists(outside);
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, new AtomicBoolean(false));

        ExecutionException ex = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(outside)).get(5, TimeUnit.SECONDS));

        assertTrue(rejectionMessage(ex).contains("outside the project directory"), rejectionMessage(ex));
        assertFalse(rejectionMessage(ex).contains("session/request_permission"), rejectionMessage(ex));
        assertFalse(cache.hasPending("s1", outside.toString(), true));
        assertFalse(Files.exists(outside));
    }

    @Test
    void readOnlyRegularBlocksWritesAndEscalatesExternalRead(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa3-read.txt");
        Files.writeString(outside, "ro-external");
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.READ_ONLY, cache, new AtomicBoolean(false));

        // Writes stay blocked without caching pending.
        ExecutionException writeEx = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(writeEx).contains("read-only"), rejectionMessage(writeEx));
        assertFalse(cache.hasPending("s1", outside.toString(), true));

        // External read uses 30s handshake.
        ExecutionException readEx = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(readEx).contains("session/request_permission"), rejectionMessage(readEx));
        assertTrue(cache.hasPending("s1", outside.toString(), false));

        approvePermission(router, permissionParams("s1", "read", outside.toString()), "allow_once");
        JsonNode result = router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS);
        assertEquals("ro-external", result.get("content").asText());
    }

    @Test
    void readAnyWriteProjectRegularEscalatesExternalWrite(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa4-write.txt");
        Files.deleteIfExists(outside);
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.READ_ANY_WRITE_PROJECT,
                cache, new AtomicBoolean(false));

        try {
            ExecutionException first = assertThrows(ExecutionException.class,
                    () -> router.handleWriteTextFile(writeParams(outside)).get(5, TimeUnit.SECONDS));
            assertTrue(rejectionMessage(first).contains("session/request_permission"), rejectionMessage(first));
            assertTrue(cache.hasPending("s1", outside.toString(), true));
            assertFalse(Files.exists(outside));

            approvePermission(router, permissionParams("s1", "edit", outside.toString()), "allow_once");
            router.handleWriteTextFile(writeParams(outside)).get(5, TimeUnit.SECONDS);
            assertEquals("x", Files.readString(outside));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void pendingExpiresAfter30SecondsAndResendsConfirmationError(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa5-expiry.txt");
        Files.writeString(outside, "data");
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, new AtomicBoolean(false));

        ExecutionException first = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(first).contains("session/request_permission"));
        assertTrue(cache.hasPending("s1", outside.toString(), false));

        // >30s passes without permission request -> pending expires.
        clock.addAndGet(TimeUnit.SECONDS.toNanos(31));
        assertFalse(cache.hasPending("s1", outside.toString(), false));

        // Subsequent call records fresh pending entry and resends confirmation error.
        ExecutionException second = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outside)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(second).contains("session/request_permission"));
        assertTrue(cache.hasPending("s1", outside.toString(), false));
    }

    @Test
    void breakModeStrictlyEnforcesPolicyEvenAfterCachedApproval(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outsideRead = outsidePath("fa6-read.txt");
        Files.writeString(outsideRead, "outside");
        Path outsideWrite = outsidePath("fa6-write.txt");
        Files.deleteIfExists(outsideWrite);
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AtomicBoolean breakMode = new AtomicBoolean(false);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, breakMode);

        // Cache an approval while in Regular mode.
        approvePermission(router, permissionParams("s1", "read", outsideRead.toString()), "allow");

        // Arm Break mode -> cached approval must not be consumed and no pending cached.
        breakMode.set(true);
        ExecutionException allowRead = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outsideRead)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(allowRead).contains("outside the project directory"));
        assertFalse(rejectionMessage(allowRead).contains("session/request_permission"));
        assertFalse(cache.hasPending("s1", outsideRead.toString(), false));

        // READ_ONLY in Break mode denies external reads and all writes with no escalation.
        router.setFsPolicySupplier(() -> AcpFsPolicy.READ_ONLY);
        ExecutionException roRead = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(outsideRead)).get(5, TimeUnit.SECONDS));
        assertFalse(rejectionMessage(roRead).contains("session/request_permission"));
        assertFalse(cache.hasPending("s1", outsideRead.toString(), false));

        // READ_ANY_WRITE_PROJECT in Break mode denies external writes with no escalation.
        router.setFsPolicySupplier(() -> AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        ExecutionException rawWrite = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(outsideWrite)).get(5, TimeUnit.SECONDS));
        assertFalse(rejectionMessage(rawWrite).contains("session/request_permission"));
        assertFalse(cache.hasPending("s1", outsideWrite.toString(), true));
        assertFalse(Files.exists(outsideWrite));
    }

    @Test
    void secretAndProtectedPathsNeverEscalateEvenIfPreApproved(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path secret = outsidePath(".env");
        Files.writeString(secret, "SECRET=1");
        Path protectedFile = outsidePath(".git/hooks/pre-commit");
        Files.deleteIfExists(protectedFile);
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.READ_ANY_WRITE_PROJECT,
                cache, new AtomicBoolean(false));

        approvePermission(router, permissionParams("s1", "read", secret.toString()), "allow");
        approvePermission(router, permissionParams("s1", "edit", protectedFile.toString()), "allow");
        assertEquals(0, cache.approvedSize(), "secret and protected paths must never be cached");

        ExecutionException secretEx = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(secret)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(secretEx).contains("secrets file"), rejectionMessage(secretEx));
        assertFalse(cache.hasPending("s1", secret.toString(), false));

        ExecutionException protEx = assertThrows(ExecutionException.class,
                () -> router.handleWriteTextFile(writeParams(protectedFile)).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(protEx).contains("protected"), rejectionMessage(protEx));
        assertFalse(cache.hasPending("s1", protectedFile.toString(), true));
    }

    @Test
    void preApprovedFlowAndSlowUserDeliberationAndRejection(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path preFile = outsidePath("fa8-pre.txt");
        Files.writeString(preFile, "pre-ok");
        Path slowFile = outsidePath("fa8-slow.txt");
        Files.writeString(slowFile, "slow-ok");
        Path rejectedFile = outsidePath("fa8-reject.txt");
        Files.writeString(rejectedFile, "nope");
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, new AtomicBoolean(false));

        // Pre-approved harness flow: permission arrives before fs/read_text_file.
        approvePermission(router, permissionParams("s1", "read", preFile.toString()), "allow");
        assertEquals("pre-ok", router.handleReadTextFile(readParams(preFile))
                .get(5, TimeUnit.SECONDS).get("content").asText());

        // Slow user deliberation (>30s after prompt arrives within 30s) still succeeds.
        assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(slowFile)).get(5, TimeUnit.SECONDS));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(10));
        AtomicReference<CompletableFuture<String>> pendingDecision = new AtomicReference<>();
        router.setPermissionHandler((sid, p, response) -> pendingDecision.set(response));
        CompletableFuture<JsonNode> permFuture = router.handleRequestPermission(
                permissionParams("s1", "read", slowFile.toString()));
        SwingUtilities.invokeAndWait(() -> { });
        // User deliberates 60 seconds (>30s).
        clock.addAndGet(TimeUnit.SECONDS.toNanos(60));
        pendingDecision.get().complete("allow_once");
        permFuture.get(5, TimeUnit.SECONDS);
        assertEquals("slow-ok", router.handleReadTextFile(readParams(slowFile))
                .get(5, TimeUnit.SECONDS).get("content").asText());

        // Rejection clears pending entry and keeps access blocked.
        assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(rejectedFile)).get(5, TimeUnit.SECONDS));
        assertTrue(cache.hasPending("s1", rejectedFile.toString(), false));
        approvePermission(router, permissionParams("s1", "read", rejectedFile.toString()), "reject_once");
        assertFalse(cache.hasPending("s1", rejectedFile.toString(), false));
        assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(readParams(rejectedFile)).get(5, TimeUnit.SECONDS));
    }

    @Test
    void fsReadWithoutSessionIdCorrelatesUsingActiveSessionId(@TempDir Path dir) throws Exception {
        Path project = dir.resolve("project");
        Files.createDirectories(project);
        Path outside = outsidePath("fa-no-sid.txt");
        Files.writeString(outside, "active-sid-ok");
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        AcpRequestRouter router = routerFor(project, AcpFsPolicy.ALLOW, cache, new AtomicBoolean(false));
        router.setCurrentSessionIdSupplier(() -> "active-s1");

        ObjectNode noSidParams = MapperSupplier.get().createObjectNode();
        noSidParams.put("path", outside.toString());

        ExecutionException first = assertThrows(ExecutionException.class,
                () -> router.handleReadTextFile(noSidParams).get(5, TimeUnit.SECONDS));
        assertTrue(rejectionMessage(first).contains("session/request_permission"));
        assertTrue(cache.hasPending("active-s1", outside.toString(), false));

        approvePermission(router, permissionParams("active-s1", "read", outside.toString()), "allow_once");
        JsonNode result = router.handleReadTextFile(noSidParams).get(5, TimeUnit.SECONDS);
        assertEquals("active-sid-ok", result.get("content").asText());
    }

    private static final class RecordingRecorder implements ToolCallRecorder {
        private String lastTool;
        private ToolCallStatus lastStatus;
        private int count;

        @Override
        public void record(String toolName, long capturedAt, long durationMs, ToolCallStatus status) {
            lastTool = toolName;
            lastStatus = status;
            count++;
        }

        String lastTool() {
            return lastTool;
        }

        ToolCallStatus lastStatus() {
            return lastStatus;
        }
    }
}
