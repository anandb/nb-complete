package github.anandb.netbeans.db;

import github.anandb.netbeans.model.AvailableModel;
import github.anandb.netbeans.model.MigrationReport;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.model.UsageRecords.MessageEvent;
import github.anandb.netbeans.model.UsageRecords.MessageKind;
import github.anandb.netbeans.model.UsageRecords.MessageUsageRow;
import github.anandb.netbeans.model.UsageRecords.PromptUsageRow;
import github.anandb.netbeans.model.UsageRecords.ToolCallExecution;
import github.anandb.netbeans.model.UsageRecords.ToolCallStatus;
import github.anandb.netbeans.model.UsageRecords.ToolTotals;
import github.anandb.netbeans.model.UsageRecords.UsageSummary;
import github.anandb.netbeans.model.UsageRecords.UsageUpdateRow;
import github.anandb.netbeans.model.UsageRecords.GroupTotals;
import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.support.PreferenceKeys;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.modules.Places;
import org.openide.util.NbPreferences;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless H2 tests for the usage-stats store. Each test runs against a private
 * in-memory database; the reopen test uses a temp-directory file database.
 */
class H2UsageStatsStoreTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final long DAY = 86_400_000L;
    private static final long HOUR = 3_600_000L;

    private String url;
    private H2UsageStatsStore store;

    @BeforeEach
    void setUp() {
        url = "jdbc:h2:mem:usage-" + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1";
        store = new H2UsageStatsStore(url);
    }

    @AfterEach
    void tearDown() {
        store.shutdown();
    }

    private static Attribution att(String sessionId, String harness, String model, String project) {
        return new Attribution(sessionId, harness, model, project);
    }

    private void costRow(double amount, long at) {
        store.recordUsageUpdate(new UsageUpdateRow(att("s1", "opencode", "m1", "/proj/a"), at,
                70281, 1000000L, amount, "USD"));
    }

    private long scalarLong(String sql) throws SQLException {
        Object value = scalar(sql);
        return value == null ? 0 : ((Number) value).longValue();
    }

    private Object scalar(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(url);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getObject(1) : null;
        }
    }

    private void execute(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(url);
                Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private void insertModel(String harnessId, int position, String modelId, String name,
            long lastSeen) throws SQLException {
        execute("INSERT INTO harness_model (harness_id, position, model_id, name, description, last_seen)"
                + " VALUES ('" + harnessId + "', " + position + ", '" + modelId + "', '" + name
                + "', NULL, " + lastSeen + ")");
    }

    @Test
    void toolCallRowsCountEveryExecutionAndScopeByProject() {
        Attribution a = att("s1", "omp", "m1", "/proj/a");
        store.recordToolCall(new ToolCallExecution(a, NOW, "read_file", 12, ToolCallStatus.OK));
        store.recordToolCall(new ToolCallExecution(a, NOW, "read_file", 30, ToolCallStatus.ERROR));
        store.recordToolCall(new ToolCallExecution(a, NOW, "read_file", 4, ToolCallStatus.OK));
        store.recordToolCall(new ToolCallExecution(att("s2", "omp", "m1", "/proj/b"), NOW,
                "run_command", 900, ToolCallStatus.NOT_FOUND));
        store.recordToolCall(new ToolCallExecution(a, NOW - 2 * DAY, "stale_tool", 1, ToolCallStatus.OK));
        store.recordToolCall(null); // never throws

        List<ToolTotals> all = store.queryToolTotals(1, null, NOW);
        List<ToolTotals> projA = store.queryToolTotals(1, "/proj/a", NOW);

        assertEquals(2, all.size(), "read_file and run_command, the stale row excluded");
        assertEquals("read_file", all.get(0).toolName(), "most-called first");
        assertEquals(3, all.get(0).calls(), "one row per execution, summed");
        assertEquals(1, all.get(0).failures(), "the error execution is counted as a failure");
        assertEquals("run_command", all.get(1).toolName());
        assertEquals(1, all.get(1).calls());
        assertEquals(1, all.get(1).failures(), "an unknown tool is a failed execution");
        assertEquals(1, projA.size(), "the project scope filters other projects out");
        assertEquals("read_file", projA.get(0).toolName());
        assertEquals(3, projA.get(0).calls());
    }

    @Test
    void toolCallRowKeepsDurationOutcomeAndNullSession() throws SQLException {
        store.recordToolCall(new ToolCallExecution(null, NOW, "list_projects", 7, ToolCallStatus.OK));
        store.recordToolCall(new ToolCallExecution(att("s1", "omp", "m1", "/proj/a"), NOW,
                "write_to_file", -5, ToolCallStatus.ERROR));

        store.queryToolTotals(1, null, NOW); // FIFO: the writes above have landed

        try (Connection c = DriverManager.getConnection(url);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT session_id, tool_name, call_count, duration_ms, status"
                                + " FROM tool_call_usage ORDER BY id")) {
            assertTrue(rs.next(), "the session-less execution is stored, not dropped");
            assertNull(rs.getString(1), "no active session is recorded as null");
            assertEquals("list_projects", rs.getString(2));
            assertEquals(1, rs.getLong(3), "call_count stays 1 per execution row");
            assertEquals(7, rs.getLong(4));
            assertEquals("ok", rs.getString(5).toLowerCase(Locale.ROOT));

            assertTrue(rs.next());
            assertEquals(0, rs.getLong(4), "a negative duration is stored as zero");
            assertEquals("error", rs.getString(5).toLowerCase(Locale.ROOT));
            assertFalse(rs.next());
        }
    }

    /**
     * Version-7 rows are turn aggregates without an outcome; the upgrade must add
     * the two columns, keep the old rows (still summing through call_count) and
     * accept per-execution rows afterwards.
     */
    @Test
    void versionSevenToolRowsGainDurationAndStatusOnUpgrade(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage-v7").toAbsolutePath().toString().replace('\\', '/');
        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE usage_meta (meta_key VARCHAR(64) PRIMARY KEY,"
                    + " meta_value VARCHAR(64))");
            st.execute("INSERT INTO usage_meta VALUES ('schema_version','7')");
            st.execute("CREATE TABLE tool_call_usage (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + " session_id VARCHAR(512), harness_id VARCHAR(128), model_id VARCHAR(512),"
                    + " project VARCHAR(2048), captured_at BIGINT NOT NULL, tool_name VARCHAR(128) NOT NULL,"
                    + " call_count BIGINT NOT NULL)");
            st.execute("INSERT INTO tool_call_usage (session_id, captured_at, tool_name, call_count)"
                    + " VALUES ('s1', " + NOW + ", 'read_file', 4)");
        }

        H2UsageStatsStore upgraded = new H2UsageStatsStore(fileUrl);
        upgraded.recordToolCall(new ToolCallExecution(att("s1", "omp", "m1", "/proj/a"), NOW,
                "read_file", 20, ToolCallStatus.OK));

        List<ToolTotals> totals = upgraded.queryToolTotals(1, null, NOW);
        assertEquals(1, totals.size());
        assertEquals(5, totals.get(0).calls(), "the legacy turn aggregate still sums with the new row");
        assertEquals(0, totals.get(0).failures(), "legacy rows are treated as successful");
        assertEquals("11", upgradedScalarVersion(fileUrl));

        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT duration_ms, status FROM tool_call_usage WHERE session_id = 's1' ORDER BY id")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getLong(1), "a legacy row has no recorded duration");
            assertEquals("ok", rs.getString(2).toLowerCase(Locale.ROOT));
            assertTrue(rs.next());
            assertEquals(20, rs.getLong(1));
        }
        upgraded.shutdown();
    }

    @Test
    void bothSeparatorFormsOfOneModelGroupTogether() throws SQLException {
        // Hermes reports "provider:model", the config options report
        // "provider/model"; the same model must not become two groups.
        store.recordPromptUsage(new PromptUsageRow(
                att("s1", "hermes", "opencode-go:deepseek-v4.1-flash", "/p"), NOW, 10, 1, 11, null, null));
        store.recordPromptUsage(new PromptUsageRow(
                att("s2", "omp", "opencode-go/deepseek-v4.1-flash", "/p"), NOW, 20, 2, 22, null, null));

        List<GroupTotals> groups = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);

        assertEquals(1, groups.size(), "one model, not two");
        assertEquals("opencode-go/deepseek-v4.1-flash", groups.get(0).groupKey());
        assertEquals(30, groups.get(0).inputTokens());
        assertEquals("opencode-go/deepseek-v4.1-flash",
                scalar("SELECT model_id FROM prompt_usage WHERE session_id = 's1'"),
                "the colon form is canonicalised before it reaches the column");
    }

    @Test
    void legacyRowsWithTheColonSeparatorAreNormalisedOnOpen() throws SQLException {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "hermes", "m", "/p"), NOW, 1, 1, 2, null, null));
        store.query(1, null, NOW); // FIFO: the write above has landed and the schema exists

        // Store the row the way a pre-normalisation build would have, and mark the
        // database as that old version so opening it again runs the upgrade.
        execute("UPDATE prompt_usage SET model_id = 'opencode-go:deepseek-v4.1-flash'");
        execute("MERGE INTO usage_meta (meta_key, meta_value) VALUES ('schema_version', '3')");

        H2UsageStatsStore reopened = new H2UsageStatsStore(url);
        try {
            List<GroupTotals> groups = reopened.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
            assertEquals("opencode-go/deepseek-v4.1-flash", groups.get(0).groupKey(),
                    "an existing row is rewritten, so old data joins the same group");
        } finally {
            reopened.shutdown();
        }
    }

    @Test
    void aModelIdThatIsAbsentStaysAbsent() throws SQLException {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "omp", "   ", "/p"), NOW, 1, 1, 2, null, null));
        store.query(1, null, NOW);

        assertNull(scalar("SELECT model_id FROM prompt_usage"),
                "a blank model must not become an empty group key");
    }

    @Test
    void theTestUserDirectoryLivesUnderTarget() {
        // Outside a real IDE getUserDirectory() is null, and
        // `new File(null, "beanbot")` silently yields a *relative* path — which is
        // how a database ended up in the repository root. The build pins the test
        // JVM's user directory under target/, so nothing a test resolves can write
        // into the working tree.
        File userDir = Places.getUserDirectory();
        assertNotNull(userDir, "the test JVM must be given a NetBeans user directory");
        Path target = new File("target").toPath().toAbsolutePath().normalize();
        assertTrue(userDir.toPath().toAbsolutePath().normalize().startsWith(target),
                "the test user directory must live under target/, was " + userDir);
    }

    @Test
    void messageUsageRowRoundTripsWithTimingAndCompactionFlag() throws SQLException {
        Attribution a = att("s1", "goose", "provider:model", "/proj/a");
        store.recordMessageUsage(new MessageUsageRow(a, NOW, "msg-1", 10, 20, 30, 5L, 7L,
                0.002, 900L, 120L, false));
        store.recordMessageUsage(new MessageUsageRow(a, NOW, null, 0, 0, 0, null, null,
                null, null, null, true));

        // Writes are serialized on the store's executor; a query drains that queue.
        store.query(1, null, NOW);

        assertEquals(30L, scalarLong(
                "SELECT total_tokens FROM message_usage WHERE message_id = 'msg-1'"));
        assertEquals(5L, scalarLong(
                "SELECT cache_read_tokens FROM message_usage WHERE message_id = 'msg-1'"));
        assertEquals(7L, scalarLong(
                "SELECT cache_write_tokens FROM message_usage WHERE message_id = 'msg-1'"));
        assertEquals(120L, scalarLong(
                "SELECT ttft_ms FROM message_usage WHERE message_id = 'msg-1'"));
        assertEquals("provider/model", scalar(
                "SELECT model_id FROM message_usage WHERE message_id = 'msg-1'"),
                "model ids are canonicalised before they reach the column");
        assertEquals(2L, scalarLong("SELECT COUNT(*) FROM message_usage"),
                "compaction usage has no message id and is still stored");
        assertEquals(Boolean.TRUE, scalar(
                "SELECT is_compaction FROM message_usage WHERE message_id IS NULL"));
    }

    @Test
    void usageUpdateKeepsGaugeAndReportsUsd() throws SQLException {        costRow(0, NOW);

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(1, summary.sessions());
        assertEquals(0.0, summary.totalCost());
        assertEquals(70281L, scalarLong("SELECT used_tokens FROM usage_update"));
        assertEquals(1000000L, scalarLong("SELECT size_tokens FROM usage_update"));
        assertEquals("USD", scalar("SELECT cost_currency FROM usage_update"));
    }

    @Test
    void costlessUpdateStillWritesARowAndKeepsAbsentSize() throws SQLException {
        store.recordUsageUpdate(new UsageUpdateRow(att("s1", "omp", "m1", "/proj/a"), NOW,
                1234, null, 0, "USD"));

        assertEquals(1, store.query(1, null, NOW).sessions());
        assertNull(scalar("SELECT size_tokens FROM usage_update"));
    }

    @Test
    void promptUsageSumsEachFieldOnlyWithItsOwnKind() {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                5481, 47, 70358, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                100, 20, 120, 5L, 200L));

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(5581, summary.inputTokens());
        assertEquals(67, summary.outputTokens());
        assertEquals(200, summary.cachedReadTokens());
    }

    @Test
    void absentOptionalTokenFieldsStayAbsentOnTheRow() throws SQLException {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                5481, 47, 70358, null, null));
        store.query(1, null, NOW);

        assertNull(scalar("SELECT thought_tokens FROM prompt_usage"));
        assertNull(scalar("SELECT cached_read_tokens FROM prompt_usage"));
    }

    @Test
    void projectFilterNarrowsAggregatesAcrossAModelSwitch() throws SQLException {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                10, 1, 11, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m2", "/proj/a"), NOW,
                20, 2, 22, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s2", "goose", "m3", "/proj/b"), NOW,
                100, 5, 105, null, null));

        UsageSummary all = store.query(1, null, NOW);
        assertEquals(2, all.sessions());
        assertEquals(130, all.inputTokens());

        UsageSummary projectA = store.query(1, "/proj/a", NOW);
        assertEquals(1, projectA.sessions());
        assertEquals(30, projectA.inputTokens());
        assertEquals(2, scalarLong("SELECT COUNT(DISTINCT model_id) FROM prompt_usage WHERE project = '/proj/a'"));
    }

    @Test
    void overviewMessageCountSpansAllFourKinds() {        for (int i = 0; i < 3; i++) {
            store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.USER));
        }
        for (int i = 0; i < 5; i++) {
            store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.ASSISTANT));
        }
        for (int i = 0; i < 2; i++) {
            store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.TOOL));
        }
        for (int i = 0; i < 4; i++) {
            store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.THOUGHT));
        }

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(14, summary.messages());
        assertEquals(1, summary.sessions());
    }

    @Test
    void resetAllEmptiesEveryCaptureTableAndKeepsEverythingElse() throws SQLException {
        Attribution a = att("s1", "goose", "provider:model", "/proj/a");
        store.recordUsageUpdate(new UsageUpdateRow(a, NOW, 70281, 1_000_000L, 1.25, "USD"));
        store.recordPromptUsage(new PromptUsageRow(a, NOW, 100, 20, 120, null, null));
        store.recordMessage(new MessageEvent(a, NOW, MessageKind.ASSISTANT));
        store.recordMessageUsage(new MessageUsageRow(a, NOW, "msg-1", 10, 20, 30, 5L, 7L,
                0.002, 900L, 120L, false));
        store.recordToolCall(new ToolCallExecution(a, NOW, "read_file", 12, ToolCallStatus.OK));
        // Data a reset must not touch: the session list, pins, history and model lists.
        store.saveSessionMetadata("goose", "s1",
                new SessionMetadata("Session s1", null, false, "/proj/a"));
        store.appendInputHistory("hello");
        store.setPinned("s1", "msg-1", true);

        assertTrue(store.resetAll(), "the reset must report success");

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(0, summary.sessions());
        assertEquals(0, summary.messages());
        assertEquals(0, summary.days());
        assertEquals(0.0, summary.totalCost(), 0.0001);
        assertEquals(0, summary.inputTokens());
        assertEquals(0, summary.outputTokens());
        assertTrue(store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL).isEmpty());
        assertTrue(store.queryToolTotals(1, null, NOW).isEmpty());
        for (String table : new String[]{"usage_update", "prompt_usage", "message_usage",
                "message_event", "tool_call_usage"}) {
            assertEquals(0, scalarLong("SELECT COUNT(*) FROM " + table), table + " must be empty");
        }

        assertEquals(List.of("hello"), store.inputHistory());
        assertTrue(store.isPinned("s1", "msg-1"), "pins survive a reset");
        assertFalse(store.sessionMetadata("goose").isEmpty(), "session metadata survives a reset");

        // A reset is a clean slate: a still-active session reports its cumulative cost
        // again on the next notification, and that figure is recorded in full.
        store.recordUsageUpdate(new UsageUpdateRow(a, NOW + 1_000, 70281, 1_000_000L, 1.25, "USD"));
        assertEquals(1.25, store.query(1, null, NOW + 2_000).totalCost(), 0.0001,
                "the cumulative figure is the first row of the fresh history");
        store.recordUsageUpdate(new UsageUpdateRow(a, NOW + 2_000, 70281, 1_000_000L, 1.50, "USD"));
        assertEquals(1.50, store.query(1, null, NOW + 3_000).totalCost(), 0.0001,
                "only the growth over the new row is added");
    }

    @Test
    void negativeReportedFiguresAreStoredAsZero() throws SQLException {
        // Claude has reported negative cost and cache figures. A negative row can only
        // distort a sum, so it is stored as zero rather than skipped.
        Attribution a = att("s1", "claude", "m1", "/proj/a");
        store.recordUsageUpdate(new UsageUpdateRow(a, NOW, -5, -100L, -0.9, "USD"));
        store.recordPromptUsage(new PromptUsageRow(a, NOW, -10, -2, -12, -3L, -4L));
        store.recordMessageUsage(new MessageUsageRow(a, NOW, "m-1", -1, -2, -3, -4L, -5L,
                -0.6, -7L, -8L, false));
        store.recordToolCall(new ToolCallExecution(a, NOW, "read_file", -9, ToolCallStatus.OK));

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(0.0, summary.totalCost(), 1e-9);
        assertEquals(0, summary.inputTokens());
        assertEquals(0, summary.outputTokens());
        assertEquals(0, summary.cachedReadTokens());
        assertEquals(0L, scalarLong("SELECT used_tokens FROM usage_update"));
        assertEquals(0L, scalarLong("SELECT size_tokens FROM usage_update"));
        assertEquals(0L, scalarLong("SELECT cost_amount FROM usage_update"));
        assertEquals(0L, scalarLong("SELECT cached_read_tokens FROM prompt_usage"));
        assertEquals(0L, scalarLong("SELECT cache_write_tokens FROM message_usage"));
        assertEquals(0L, scalarLong("SELECT cost_amount FROM message_usage"));
        assertEquals(0L, scalarLong("SELECT duration_ms FROM tool_call_usage"));

        List<GroupTotals> byModel = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
        assertEquals(1, byModel.size());
        assertEquals(0.0, byModel.get(0).cost(), 1e-9);
        assertEquals(0, byModel.get(0).inputTokens());
        assertEquals(0, byModel.get(0).outputTokens());
    }

    @Test
    void aFallingCumulativeCostNeverStoresANegativeDelta() {
        // A harness that reports a lower cumulative figure than before means no new spend,
        // not a refund: the total must not drop.
        store.recordUsageUpdate(new UsageUpdateRow(att("s1", "claude", "m1", "/proj/a"), NOW,
                0, null, 0.50, "USD"));
        store.recordUsageUpdate(new UsageUpdateRow(att("s1", "claude", "m1", "/proj/a"), NOW + 1,
                0, null, 0.20, "USD"));

        assertEquals(0.50, store.query(1, null, NOW + 2).totalCost(), 1e-9);
    }

    @Test
    void negativeRowsFromAnEarlierBuildDoNotMakeTheTotalsNegative() throws SQLException {
        // Rows already stored before the clamp existed: the aggregates must ignore them,
        // so the panel is not negative until the user resets.
        store.query(1, null, NOW);
        execute("INSERT INTO usage_update (session_id, harness_id, model_id, project, captured_at,"
                + " used_tokens, size_tokens, cost_amount, cost_currency)"
                + " VALUES ('s1','claude','m1','/proj/a'," + NOW + ",-5,-100,-0.9,'USD')");
        execute("INSERT INTO prompt_usage (session_id, harness_id, model_id, project, captured_at,"
                + " input_tokens, output_tokens, total_tokens, thought_tokens, cached_read_tokens)"
                + " VALUES ('s1','claude','m1','/proj/a'," + NOW + ",-10,-2,-12,-3,-4)");

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(0.0, summary.totalCost(), 1e-9);
        assertEquals(0, summary.inputTokens());
        assertEquals(0, summary.outputTokens());
        assertEquals(0, summary.cachedReadTokens());
        assertEquals(0.0, summary.avgTokensPerSession(), 1e-9);

        List<GroupTotals> byModel = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
        assertEquals(1, byModel.size());
        assertEquals(0.0, byModel.get(0).cost(), 1e-9);
        assertEquals(0, byModel.get(0).inputTokens());
        assertEquals(0, byModel.get(0).outputTokens());
        assertEquals(0, byModel.get(0).cachedReadTokens());
    }

    @Test
    void totalCostSumsAmountsAndAveragesOverActiveDays() {
        costRow(100.0, NOW);
        costRow(137.33, NOW - DAY);

        UsageSummary summary = store.query(30, null, NOW);
        assertEquals(137.33, summary.totalCost(), 0.001);
        assertEquals(2, summary.days());
        assertEquals(68.665, summary.avgCostPerDay(), 0.001);
    }

    /**
     * Harnesses (pi-acp) repeat the session's cumulative cost across
     * usage_update notifications. Deltas against the previous row keep the
     * summed cost equal to the final running total.
     */
    @Test
    void repeatedCumulativeCostStoresDeltasNotGross() {
        costRow(0.0, NOW);            // reported running total: 0
        costRow(0.0538927, NOW);      // first non-zero running total
        costRow(0.0538927, NOW);      // duplicate notification, no new spend
        costRow(0.05805822, NOW - DAY);
        costRow(0.0738938, NOW - DAY);

        UsageSummary summary = store.query(30, null, NOW);
        assertEquals(0.0738938, summary.totalCost(), 1e-5);
        // Five gauge rows in scope, one session.
        assertEquals(1, summary.sessions());
    }

    @Test
    void averageAndMedianUsePerSessionTokenSums() {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                900, 100, 1000, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s2", "opencode", "m1", "/proj/a"), NOW,
                3000, 0, 3000, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s3", "opencode", "m1", "/proj/a"), NOW,
                9000, 0, 9000, null, null));

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(4333.33, summary.avgTokensPerSession(), 0.01);
        assertEquals(3000.0, summary.medianTokensPerSession(), 0.01);
    }

    @Test
    void promptUsageCostSumsIntoOverviewAndGroupedTotals() {
        Attribution grok = att("s-grok", "grok", "grok-4.7", "/proj/a");
        store.recordPromptUsage(new PromptUsageRow(grok, NOW, 15074, 171, 15245, 170L, 1664L, 0.028678));
        store.recordPromptUsage(new PromptUsageRow(grok, NOW, 1000, 100, 1100, null, null, 0.011322));
        // Combine with a standard usage_update harness in the same window.
        store.recordUsageUpdate(new UsageUpdateRow(att("s-omp", "omp", "m1", "/proj/a"), NOW,
                5000, 100000L, 0.10, "USD"));

        UsageSummary summary = store.query(1, null, NOW);
        assertEquals(0.14, summary.totalCost(), 1e-6);
        assertEquals(0.14, summary.avgCostPerDay(), 1e-6);

        List<GroupTotals> byModel = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
        GroupTotals grokModel = byModel.stream().filter(g -> "grok-4.7".equals(g.groupKey())).findFirst().orElseThrow();
        assertEquals(0.04, grokModel.cost(), 1e-6);

        List<GroupTotals> byAgent = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.HARNESS);
        GroupTotals grokAgent = byAgent.stream().filter(g -> "grok".equals(g.groupKey())).findFirst().orElseThrow();
        assertEquals(0.04, grokAgent.cost(), 1e-6);
    }

    @Test
    void versionTenPromptRowsGainCostAmountOnUpgrade(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage-v10").toAbsolutePath().toString().replace('\\', '/');
        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE usage_meta (meta_key VARCHAR(64) PRIMARY KEY,"
                    + " meta_value VARCHAR(64))");
            st.execute("INSERT INTO usage_meta VALUES ('schema_version','10')");
            st.execute("CREATE TABLE prompt_usage (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + " session_id VARCHAR(512), harness_id VARCHAR(128), model_id VARCHAR(512),"
                    + " project VARCHAR(2048), captured_at BIGINT NOT NULL, input_tokens BIGINT NOT NULL,"
                    + " output_tokens BIGINT NOT NULL, total_tokens BIGINT NOT NULL,"
                    + " thought_tokens BIGINT, cached_read_tokens BIGINT)");
            st.execute("INSERT INTO prompt_usage (session_id, harness_id, model_id, project,"
                    + " captured_at, input_tokens, output_tokens, total_tokens)"
                    + " VALUES ('s1', 'grok', 'grok-4.7', '/p', " + NOW + ", 100, 10, 110)");
        }

        H2UsageStatsStore upgraded = new H2UsageStatsStore(fileUrl);
        try {
            upgraded.recordPromptUsage(new PromptUsageRow(att("s1", "grok", "grok-4.7", "/p"),
                    NOW, 200, 20, 220, null, null, 0.025));
            UsageSummary summary = upgraded.query(1, null, NOW);
            assertEquals(300, summary.inputTokens());
            assertEquals(0.025, summary.totalCost(), 1e-6);
            assertEquals("11", upgradedScalarVersion(fileUrl));
        } finally {
            upgraded.shutdown();
        }
    }

    @Test
    void daysCountsDistinctTwentyFourHourIntervals() {
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW - DAY, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s2", "opencode", "m1", "/proj/a"), NOW - 2 * DAY, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s2", "opencode", "m1", "/proj/a"), NOW, MessageKind.USER));

        UsageSummary summary = store.query(3, null, NOW);
        assertEquals(4, summary.messages());
        assertEquals(3, summary.days());
    }

    @Test
    void oneDayWindowAcrossUtcMidnightCountsAsOneActiveDay() {
        // 2026-12-26 17:50:00 UTC: a 24-hour window straddles 2026-12-26 00:00:00 UTC.
        long utcEvening = 1_798_307_400_000L;
        long previousUtcDay = utcEvening - 20 * HOUR; // 2026-12-25 21:50:00 UTC
        long currentUtcDay = utcEvening - 1 * HOUR;   // 2026-12-26 16:50:00 UTC

        assertEquals(previousUtcDay / DAY + 1, currentUtcDay / DAY,
                "fixture must straddle UTC midnight");

        costRow(1.50, previousUtcDay);
        costRow(4.00, currentUtcDay);
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), previousUtcDay, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), currentUtcDay, MessageKind.USER));

        UsageSummary summary = store.query(1, null, utcEvening);
        assertEquals(2, summary.messages());
        assertEquals(1, summary.days(), "a 24-hour window must never report 2 days across UTC midnight");
        assertEquals(4.00, summary.totalCost(), 0.001);
        assertEquals(4.00, summary.avgCostPerDay(), 0.001);
    }

    @Test
    void windowUsesExactTwentyFourHourTimestampInterval() {
        // Exact cutoff (NOW - DAY) is outside a 1-day window; 1 ms later is inside.
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW - DAY, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW - DAY + 1, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.USER));

        UsageSummary oneDay = store.query(1, null, NOW);
        assertEquals(2, oneDay.messages(), "exact 24h cutoff is excluded from 1-day window");
        assertEquals(1, oneDay.days());

        UsageSummary twoDays = store.query(2, null, NOW);
        assertEquals(3, twoDays.messages(), "exact 24h cutoff falls in the second 24h interval");
        assertEquals(2, twoDays.days());
    }

    @Test
    void rowsSurviveReopeningTheDatabase(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage").toAbsolutePath().toString().replace('\\', '/');

        H2UsageStatsStore first = new H2UsageStatsStore(fileUrl);

        first.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.ASSISTANT));
        assertEquals(1, first.query(1, null, NOW).messages());
        first.shutdown();

        assertTrue(Files.exists(tempDir.resolve("usage.mv.db")), "database file must live under the user directory");

        H2UsageStatsStore second = new H2UsageStatsStore(fileUrl);
        assertEquals(1, second.query(1, null, NOW).messages());
        second.shutdown();
    }

    @Test
    void legacyDatabaseWithoutSchemaVersionIsResetOnce() throws SQLException {
        String legacyUrl = "jdbc:h2:mem:legacy-"
                + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1";
        // A pre-version database: one message row and no schema_version marker,
        // as written by the build that counted replayed history on every load.
        try (Connection c = DriverManager.getConnection(legacyUrl);
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE message_event (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + " session_id VARCHAR(512), harness_id VARCHAR(128), model_id VARCHAR(512),"
                    + " project VARCHAR(2048), captured_at BIGINT NOT NULL, kind VARCHAR(16) NOT NULL)");
            st.execute("INSERT INTO message_event (session_id, captured_at, kind)"
                    + " VALUES ('s1', " + NOW + ", 'USER')");
        }

        H2UsageStatsStore migrated = new H2UsageStatsStore(legacyUrl);
        assertEquals(0, migrated.query(1, null, NOW).messages(),
                "rows captured before replay suppression must be dropped once");
        migrated.recordMessage(new MessageEvent(att("s1", "pi", "m1", "/proj/a"), NOW, MessageKind.USER));
        assertEquals(1, migrated.query(1, null, NOW).messages());
        migrated.shutdown();

        H2UsageStatsStore versioned = new H2UsageStatsStore(legacyUrl);
        assertEquals(1, versioned.query(1, null, NOW).messages(),
                "versioned rows must survive a normal reopen");
        versioned.shutdown();
    }

    /**
     * Version-2 databases (DOUBLE cost column, valid delta rows) must keep
     * their rows when the store widens cost_amount to NUMERIC(20,6), and
     * must accept further delta inserts after the in-place migration.
     */
    @Test
    void versionTwoCostRowsSurviveTheNumericMigration(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage-v2").toAbsolutePath().toString().replace('\\', '/');
        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE usage_meta (meta_key VARCHAR(64) PRIMARY KEY,"
                    + " meta_value VARCHAR(64))");
            st.execute("INSERT INTO usage_meta VALUES ('schema_version','2')");
            st.execute("CREATE TABLE usage_update (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + " session_id VARCHAR(512), harness_id VARCHAR(128), model_id VARCHAR(512),"
                    + " project VARCHAR(2048), captured_at BIGINT NOT NULL, used_tokens BIGINT NOT NULL,"
                    + " size_tokens BIGINT, cost_amount DOUBLE NOT NULL, cost_currency VARCHAR(16))");
            st.execute("INSERT INTO usage_update (session_id, captured_at, used_tokens, cost_amount)"
                    + " VALUES ('s1', " + NOW + ", 10, 0.5)");
        }

        H2UsageStatsStore upgraded = new H2UsageStatsStore(fileUrl);
        UsageSummary summary = upgraded.query(1, null, NOW);
        assertEquals(0.5, summary.totalCost(), 1e-9, "v2 gross row must survive as the first delta");
        // A new cumulative gross of 0.6 over the preserved 0.5 stores a 0.1 delta.
        upgraded.recordUsageUpdate(new UsageUpdateRow(att("s1", "pi", "m1", "/proj/a"), NOW, 20, null, 0.6, "USD"));
        assertEquals(0.6, upgraded.query(1, null, NOW).totalCost(), 1e-9);

        assertEquals("11", upgradedScalarVersion(fileUrl),
                "version 11 adds prompt_usage.cost_amount on top of version 10");
        upgraded.shutdown();
    }

    @Test
    void versionSixModelRowsGainLastSeenOnUpgrade(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage-v6").toAbsolutePath().toString().replace('\\', '/');
        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE usage_meta (meta_key VARCHAR(64) PRIMARY KEY,"
                    + " meta_value VARCHAR(64))");
            st.execute("INSERT INTO usage_meta VALUES ('schema_version','6')");
            st.execute("CREATE TABLE harness_model (harness_id VARCHAR(128) NOT NULL,"
                    + " position INT NOT NULL, model_id VARCHAR(512) NOT NULL, name VARCHAR(512),"
                    + " description CLOB, PRIMARY KEY (harness_id, position))");
            st.execute("INSERT INTO harness_model (harness_id, position, model_id, name)"
                    + " VALUES ('omp', 0, 'a', 'A')");
        }

        H2UsageStatsStore upgraded = new H2UsageStatsStore(fileUrl);
        upgraded.load();
        assertEquals(List.of(new AvailableModel("a", "A", null)), upgraded.getModels("omp"));
        assertEquals("11", upgradedScalarVersion(fileUrl));
        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT last_seen FROM harness_model WHERE harness_id = 'omp'")) {
            assertTrue(rs.next());
            assertTrue(rs.getLong(1) > 0L, "migrated rows are stamped so they are not pruned");
        }
        upgraded.shutdown();
    }

    private static String upgradedScalarVersion(String url) throws SQLException {
        try (Connection c = DriverManager.getConnection(url);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT meta_value FROM usage_meta WHERE meta_key = 'schema_version'")) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static long tableRows(String url, String table) throws SQLException {
        try (Connection c = DriverManager.getConnection(url);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getLong(1) : -1L;
        }
    }

    /**
     * A version row that cannot be read is not a legacy database: the legacy branch
     * drops every capture table, so reading 0 for a damaged or unreadable value would
     * wipe the user's history over a fault that repaired itself on the next launch.
     */
    @Test
    void anUnreadableSchemaVersionDisablesCaptureInsteadOfDroppingRows(@TempDir Path tempDir) throws SQLException {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("usage-junk-version").toAbsolutePath()
                .toString().replace('\\', '/');
        H2UsageStatsStore writer = new H2UsageStatsStore(fileUrl);
        writer.recordMessage(new MessageEvent(att("s1", "omp", "m1", "/p"), NOW, MessageKind.USER));
        assertEquals(1, writer.query(1, null, NOW).messages());
        writer.shutdown();

        try (Connection c = DriverManager.getConnection(fileUrl);
                Statement st = c.createStatement()) {
            st.execute("MERGE INTO usage_meta (meta_key, meta_value)"
                    + " VALUES ('schema_version', 'not-a-number')");
        }

        H2UsageStatsStore reopened = new H2UsageStatsStore(fileUrl);
        try {
            assertEquals(0, reopened.query(1, null, NOW).messages(),
                    "an unreadable version disables capture for the session");
            assertEquals(1, tableRows(fileUrl, "message_event"),
                    "it must not be mistaken for a legacy database: that branch drops every capture table");
        } finally {
            reopened.shutdown();
        }
    }

    @Test
    void readsAndWritesAfterCloseAnswerTheFallbackInsteadOfThrowing() {
        store.recordMessage(new MessageEvent(att("s1", "omp", "m1", "/p"), NOW, MessageKind.USER));
        assertEquals(1, store.query(1, null, NOW).messages());
        store.shutdown();

        // A late read (the usage dialog, a session update still in flight) must not
        // surface RejectedExecutionException from the stopped executor.
        assertDoesNotThrow(() -> store.query(1, null, NOW));
        assertEquals(0, store.query(1, null, NOW).messages());
        assertTrue(store.queryToolTotals(1, null, NOW).isEmpty());
        assertDoesNotThrow(() -> store.recordMessage(
                new MessageEvent(att("s2", "omp", "m1", "/p"), NOW, MessageKind.USER)));
    }

    @Test
    void groupedByModelAggregatesAllThreeTables() {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                100, 10, 110, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                60, 2, 62, null, 80L));
        store.recordUsageUpdate(new UsageUpdateRow(att("s1", "opencode", "m1", "/proj/a"), NOW,
                70281, 1000000L, 0.25, "USD"));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.TOOL));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.TOOL));
        store.recordMessage(new MessageEvent(att("s1", "opencode", "m1", "/proj/a"), NOW, MessageKind.ASSISTANT));

        List<GroupTotals> rows = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
        assertEquals(1, rows.size());
        GroupTotals m1 = rows.get(0);
        assertEquals("m1", m1.groupKey());
        assertEquals(1, m1.sessions());
        assertEquals(1, m1.messages(), "tool events must not inflate the message column");
        assertEquals(2, m1.toolCalls());
        assertEquals(160, m1.inputTokens());
        assertEquals(12, m1.outputTokens());
        assertEquals(80, m1.cachedReadTokens());
        assertEquals(0.25, m1.cost(), 1e-9);
    }

    @Test
    void groupedByHarnessSplitsModelsOfSameAgent() {
        store.recordPromptUsage(new PromptUsageRow(att("s1", "omp", "mA", "/proj/a"), NOW, 10, 1, 11, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s1", "omp", "mB", "/proj/a"), NOW, 100, 5, 105, null, null));
        store.recordPromptUsage(new PromptUsageRow(att("s2", "goose", "mC", "/proj/b"), NOW, 500, 50, 550, null, null));
        store.recordMessage(new MessageEvent(att("s1", "omp", "mA", "/proj/a"), NOW, MessageKind.USER));
        store.recordMessage(new MessageEvent(att("s2", "goose", "mC", "/proj/b"), NOW, MessageKind.TOOL));

        List<GroupTotals> rows = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.HARNESS);
        assertEquals(2, rows.size());
        GroupTotals omp = rows.stream().filter(r -> "omp".equals(r.groupKey())).findFirst().orElseThrow();
        GroupTotals goose = rows.stream().filter(r -> "goose".equals(r.groupKey())).findFirst().orElseThrow();
        assertEquals(1, omp.sessions(), "one model-less harness row shares one session id");
        assertEquals(110, omp.inputTokens());
        assertEquals(1, omp.messages());
        assertEquals(0, omp.toolCalls());
        assertEquals(500, goose.inputTokens());
        assertEquals(1, goose.toolCalls());
    }

    @Test
    void groupedUnknownAttributionSurfacesAsNullKey() {
        store.recordMessage(new MessageEvent(new Attribution("sx", null, null, null), NOW, MessageKind.USER));
        store.recordPromptUsage(new PromptUsageRow(new Attribution("sx", null, "mx", null), NOW,
                42, 2, 44, null, null));

        List<GroupTotals> byModel = store.queryGrouped(1, null, NOW, UsageStatsStore.GroupBy.MODEL);
        assertEquals(2, byModel.size(), "one group for the mx prompt row, one for the unattributed message");
        GroupTotals unknown = byModel.stream().filter(r -> r.groupKey() == null).findFirst().orElseThrow();
        assertEquals(1, unknown.messages());
        assertEquals(0, unknown.inputTokens());
        GroupTotals mx = byModel.stream().filter(r -> "mx".equals(r.groupKey())).findFirst().orElseThrow();
        assertEquals(42, mx.inputTokens());
        assertEquals(0, mx.messages());
    }

    // ---- SessionStore: migration and the two migrated datasets ----

    @Test
    void migrationMovesHistoryAndMetadataThenDeletesTheSources() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put(PreferenceKeys.INPUT_HISTORY_COUNT, "2");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", "first");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "1", "second");
        root.put("caveman.enabled", "true");
        root.put("gemini_local_sessions_omp", "s1,s2");
        root.node("sessmeta_omp").put("s1",
                "{\"title\":\"T1\",\"hidden\":true,\"cwd\":\"/p\",\"usage\":\"100,200\"}");
        root.node("sessmeta_omp").put("s2", "{\"hidden\":false}");
        // 0 is the newest in the old id lists, so s2 must come back first.
        root.node("sessids_omp").put("s1", "1");
        root.node("sessids_omp").put("s2", "0");
        root.flush();

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(0, report.skipped(), "nothing in this fixture is unreadable");
        assertEquals(List.of("first", "second"), store.inputHistory());
        Map<String, SessionMetadata> sessions = store.sessionMetadata("omp");
        assertEquals(List.of("s2", "s1"), new ArrayList<>(sessions.keySet()),
                "newest first, as the dropped id list ordered it");
        assertEquals("T1", sessions.get("s1").title());
        assertTrue(sessions.get("s1").hidden());
        assertEquals("/p", sessions.get("s1").cwd());
        assertEquals("100,200", sessions.get("s1").usage());

        assertNull(root.get(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", null), "migrated keys are deleted");
        assertNull(root.get("caveman.enabled", null), "an obsolete key goes with them");
        assertNull(root.get("gemini_local_sessions_omp", null), "the legacy CSV list is superseded");
        assertFalse(hasChildNode("sessmeta_omp"), "the metadata node is gone");
        assertFalse(hasChildNode("sessids_omp"), "the id node is gone");

        MigrationReport second = store.migrateLegacyPrefs();
        assertEquals(0, second.total(), "a completed migration does not run again");
        assertEquals(2, store.sessionMetadata("omp").size());
    }

    @Test
    void migrationSkipsUnreadableEntriesAndKeepsTheirKeys() throws Exception {
        clearMigratedPrefs();
        Preferences node = prefs().node("sessmeta_omp");
        node.put("good", "{\"title\":\"G\"}");
        node.put("bad", "{not json");
        node.put("worse", "{");
        prefs().flush();

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(1, report.migrated());
        assertEquals(2, report.skipped());
        assertTrue(report.hasSkips());
        assertEquals(2, report.reasons().size(), "one reason per skipped entry");
        assertEquals("G", store.sessionMetadata("omp").get("good").title());
        assertTrue(hasChildNode("sessmeta_omp"), "a node with skipped entries is kept for inspection");
        assertEquals("{not json", node.get("bad", null));
    }

    @Test
    void migrationSurvivesADatabaseItCannotOpenAndKeepsThePreferences() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", "kept");
        root.node("sessmeta_omp").put("s1", "{\"title\":\"T\"}");
        root.flush();

        // A regular file where a directory would have to be: opening must fail.
        File blocker = File.createTempFile("beanbot-not-a-dir", ".tmp");
        blocker.deleteOnExit();
        H2UsageStatsStore broken = new H2UsageStatsStore("jdbc:h2:" + blocker.getAbsolutePath() + "/db");
        try {
            MigrationReport report = broken.migrateLegacyPrefs();

            assertNotNull(report, "the migration always reports, even when it can do nothing");
            assertEquals(0, report.skipped(),
                    "a locked database is not skipped preference data, so it must not be reported as such");
            assertTrue(broken.inputHistory().isEmpty());
            assertTrue(broken.sessionMetadata("omp").isEmpty());
            assertEquals("kept", root.get(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", null),
                    "data must survive a database that cannot be written");
            assertTrue(hasChildNode("sessmeta_omp"));
        } finally {
            broken.shutdown();
        }
    }

    /**
     * H2 refuses a second process on the database file. Retrying cannot fix that,
     * and every retry used to log its own stack trace while the migration counted
     * the failed writes as skipped preferences. Startup gets one attempt and an
     * explicit user action one retry; every later operation stays silent.
     */
    @Test
    void anUnopenableDatabaseIsAttemptedOnceAndThenLeftAlone() throws Exception {
        File blocker = File.createTempFile("beanbot-not-a-dir-once", ".tmp");
        blocker.deleteOnExit();
        H2UsageStatsStore broken = new H2UsageStatsStore("jdbc:h2:" + blocker.getAbsolutePath() + "/db");

        Logger jul = Logger.getLogger(DbLifecycle.class.getName());
        List<LogRecord> warnings = new ArrayList<>();
        Level previousLevel = jul.getLevel();
        jul.setLevel(Level.WARNING);
        Handler capture = captureWarnings(jul, warnings);
        try {
            broken.load();
            broken.migrateLegacyPrefs();
            broken.appendInputHistory("still usable in memory");
            broken.updateModels("omp", List.of(new AvailableModel("m1", "M1", null)));
            broken.recordMessage(new MessageEvent(att("s1", "omp", "m1", "/p"), NOW, MessageKind.USER));
            broken.flush();

            synchronized (warnings) {
                assertEquals(1, warnings.size(), "the failure must be reported once, not once per write");
            }
        } finally {
            jul.removeHandler(capture);
            jul.setLevel(previousLevel);
            broken.shutdown();
        }
    }

    @Test
    void anExplicitRetryIsTheOnlyAdditionalOpenAttempt() throws Exception {
        File blocker = File.createTempFile("beanbot-not-a-dir-retry", ".tmp");
        blocker.deleteOnExit();
        H2UsageStatsStore broken = new H2UsageStatsStore("jdbc:h2:" + blocker.getAbsolutePath() + "/db");

        Logger jul = Logger.getLogger(DbLifecycle.class.getName());
        List<LogRecord> warnings = new ArrayList<>();
        Level previousLevel = jul.getLevel();
        jul.setLevel(Level.WARNING);
        Handler capture = captureWarnings(jul, warnings);
        try {
            broken.load();
            broken.retryAfterFailure();
            broken.retryAfterFailure();
            broken.load();

            synchronized (warnings) {
                assertEquals(2, warnings.size(), "the startup attempt plus exactly one retry");
            }
        } finally {
            jul.removeHandler(capture);
            jul.setLevel(previousLevel);
            broken.shutdown();
        }
    }

    @Test
    void aSuccessfulRetryResumesCapture(@TempDir Path tempDir) throws Exception {
        Path blocker = Files.createTempFile(tempDir, "beanbot-blocker", ".tmp");
        String fileUrl = "jdbc:h2:" + blocker.toAbsolutePath().toString().replace('\\', '/') + "/db";
        H2UsageStatsStore broken = new H2UsageStatsStore(fileUrl);
        try {
            broken.load();
            assertTrue(Files.deleteIfExists(blocker), "the startup attempt must have failed on this path");

            broken.retryAfterFailure();
            broken.recordMessage(new MessageEvent(att("s1", "omp", "m1", "/p"), NOW, MessageKind.USER));
            assertEquals(1, broken.query(1, null, NOW).messages(),
                    "after a successful retry, writes reach the database");
        } finally {
            broken.shutdown();
        }
    }

    private static Handler captureWarnings(Logger logger, List<LogRecord> sink) {
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    synchronized (sink) {
                        sink.add(record);
                    }
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(capture);
        return capture;
    }

    @Test
    void unqualifiedMetadataLandsInTheUnconfiguredBucket() throws Exception {
        clearMigratedPrefs();
        prefs().node("sessmeta").put("x", "{\"title\":\"Unqualified\",\"hidden\":true}");
        prefs().flush();

        store.migrateLegacyPrefs();

        assertEquals("Unqualified", store.sessionMetadata(null).get("x").title(),
                "metadata written before a harness existed has no harness bucket of its own");
        assertTrue(store.sessionMetadata("omp").isEmpty());
    }

    @Test
    void legacyPerSessionKeysAreFoldedIntoTheRow() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put("session_title_x", "Legacy");
        root.put("session_hidden_x", "true");
        root.put("session_usage_x", "5,10");
        root.flush();

        store.migrateLegacyPrefs();

        SessionMetadata meta = store.sessionMetadata(null).get("x");
        assertNotNull(meta, "a session known only from per-session keys is still migrated");
        assertEquals("Legacy", meta.title());
        assertTrue(meta.hidden());
        assertEquals("5,10", meta.usage());
        assertNull(root.get("session_title_x", null), "the folded keys are deleted");
    }

    @Test
    void sessionIdsContainingSeparatorsRoundTrip() throws Exception {
        store.saveSessionMetadata("omp", "id,with,commas", new SessionMetadata("C", null, false, "/p"));
        store.load();

        assertEquals("C", store.sessionMetadata("omp").get("id,with,commas").title(),
                "a session id is an opaque key, not a delimited field");
    }

    @Test
    void bulkMetadataWriteStoresEveryRowInOneTransaction() throws SQLException {
        store.saveSessionMetadata("opencode", "existing", new SessionMetadata("E", null, false, "/p"));
        barrier();
        // Load first: before the cache is loaded, a save fills blanks from the stored
        // row and the stored hidden flag wins (startup-race rule).
        store.load();
        long existingOrdinal = scalarLong(
                "SELECT ordinal FROM session_meta WHERE session_id = 'existing'");

        Map<String, SessionMetadata> batch = new LinkedHashMap<>();
        batch.put("a", new SessionMetadata("A", null, true, "/p"));
        batch.put("b", new SessionMetadata("B", null, true, "/p"));
        batch.put("existing", new SessionMetadata("E2", null, true, "/p"));
        store.saveSessionMetadataBulk("opencode", batch);
        barrier();

        assertEquals(3, scalarLong("SELECT COUNT(*) FROM session_meta"),
                "every session in the batch must reach the database");
        assertEquals(1, scalarLong(
                        "SELECT COUNT(*) FROM session_meta WHERE session_id = 'existing' AND title = 'E2'"),
                "an existing session must be replaced, not duplicated");
        assertEquals(existingOrdinal, scalarLong(
                        "SELECT ordinal FROM session_meta WHERE session_id = 'existing'"),
                "an existing session keeps its ordinal");
        assertTrue(scalarLong("SELECT ordinal FROM session_meta WHERE session_id = 'a'") > existingOrdinal,
                "a new session sorts after the existing ones");
        assertTrue(scalarLong("SELECT ordinal FROM session_meta WHERE session_id = 'b'")
                        > scalarLong("SELECT ordinal FROM session_meta WHERE session_id = 'a'"),
                "new sessions keep their batch order");
        assertEquals(3, scalarLong("SELECT COUNT(*) FROM session_meta WHERE hidden = TRUE"),
                "the hidden flag is written for the whole batch");

        assertEquals(List.of("a", "b", "existing"),
                new ArrayList<>(store.sessionMetadata("opencode").keySet()),
                "in memory: new sessions first in batch order, existing stay in place");
    }

    /** Orders the database executor behind every write issued so far. */
    private void barrier() {
        store.query(1, null, NOW);
    }

    @Test
    void historyIsCappedAndDropsTheOldest() throws SQLException {
        int cap = SessionStore.INPUT_HISTORY_CAP;
        for (int i = 0; i < cap + 6; i++) {
            store.appendInputHistory("entry-" + i);
        }
        List<String> history = store.inputHistory();

        assertEquals(cap, history.size());
        assertEquals("entry-6", history.get(0), "the oldest entries are dropped first");
        assertEquals("entry-" + (cap + 5), history.get(history.size() - 1), "the newest is last");
        barrier();
        assertEquals(cap, scalarLong("SELECT COUNT(*) FROM input_history"),
                "the table is pruned to the same cap, not just the in-memory list");
    }

    @Test
    void clearInputHistoryRemovesAllStoredEntries() throws SQLException {
        store.appendInputHistory("first");
        store.appendInputHistory("second");
        barrier();
        assertEquals(2, scalarLong("SELECT COUNT(*) FROM input_history"));

        store.clearInputHistory();

        assertTrue(store.inputHistory().isEmpty(), "in-memory snapshot clears immediately");
        barrier();
        assertEquals(0, scalarLong("SELECT COUNT(*) FROM input_history"),
                "all rows are deleted from input_history");
        store.load();
        assertTrue(store.inputHistory().isEmpty(), "reloading after clear stays empty");
    }

    @Test
    void aHistoryWrittenByAnEarlierBuildIsTrimmedOnLoad() throws SQLException {
        int cap = SessionStore.INPUT_HISTORY_CAP;
        store.query(1, null, NOW);
        for (int i = 0; i < cap + 40; i++) {
            execute("INSERT INTO input_history (text) VALUES ('old-" + i + "')");
        }

        store.load();

        List<String> history = store.inputHistory();
        assertEquals(cap, history.size(), "a longer stored history is trimmed to the cap on load");
        assertEquals("old-" + (cap + 39), history.get(history.size() - 1), "the newest survives");
        assertEquals(cap, scalarLong("SELECT COUNT(*) FROM input_history"),
                "the table is trimmed too, so the cap holds without waiting for an append");
    }

    @Test
    void anInterruptedMigrationDoesNotDuplicateHistoryOnRetry() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", "first");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "1", "second");
        root.node("sessmeta_omp").put("s1", "{\"title\":\"T\"}");
        root.flush();

        store.migrateLegacyPrefs();
        assertEquals(List.of("first", "second"), store.inputHistory());

        // A run interrupted after its inserts but before its marker leaves exactly
        // this state: rows present, marker absent, preferences still in place.
        execute("DELETE FROM usage_meta WHERE meta_key = 'prefs_migrated'");
        store.migrateLegacyPrefs();

        assertEquals(List.of("first", "second"), store.inputHistory(),
                "a retry must not duplicate what the interrupted run already wrote");
        assertEquals(2, scalarLong("SELECT COUNT(*) FROM input_history"));
        assertEquals("T", store.sessionMetadata("omp").get("s1").title(),
                "the metadata upsert absorbs the retry");
    }

    @Test
    void aRowThatFailsToWriteKeepsItsPreferenceData() throws Exception {
        clearMigratedPrefs();
        // A directory longer than the cwd column: the row cannot be stored, so its
        // preference entry is the only surviving copy and must not be deleted.
        String tooLong = "/" + "x".repeat(2100);
        String json = "{\"title\":\"T\",\"cwd\":\"" + tooLong + "\"}";
        Preferences node = prefs().node("sessmeta_omp");
        node.put("s1", json);
        prefs().node("sessids_omp").put("s1", "0");
        prefs().flush();

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(1, report.skipped(), "the oversized row cannot be stored");
        assertNull(store.sessionMetadata("omp").get("s1"), "and it is absent from the database");
        assertTrue(hasChildNode("sessmeta_omp"), "its only copy must survive the run");
        assertEquals(json, node.get("s1", null));
        assertTrue(hasChildNode("sessids_omp"),
                "the ordering that node still needs must survive with it");
    }

    @Test
    void aHistoryEntryThatFailsToStoreKeepsItsKeyAndTheMarkerUnset() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put(PreferenceKeys.INPUT_HISTORY_COUNT, "2");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", "stored");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "1", "far-too-long-for-the-check");
        root.flush();
        // Stands in for a transient write failure: this one entry cannot be stored.
        store.load();
        execute("ALTER TABLE input_history ADD CONSTRAINT history_fits CHECK (LENGTH(text) < 10)");

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(1, report.migrated(), "the storable entry still migrates");
        assertEquals(1, report.skipped());
        assertEquals(List.of("stored"), store.inputHistory());
        assertEquals("far-too-long-for-the-check",
                root.get(PreferenceKeys.INPUT_HISTORY_PREFIX + "1", null),
                "an entry that never reached the database must keep its only copy");
        assertNull(root.get(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", null),
                "the entry that did reach it is superseded");
        assertEquals(0, scalarLong("SELECT COUNT(*) FROM usage_meta WHERE meta_key = 'prefs_migrated'"),
                "a failed write must leave the marker unset, or the next launch could never retry");
    }

    @Test
    void aFailedRowAndItsFoldedKeysAreRetriedOnTheNextLaunch() throws Exception {
        clearMigratedPrefs();
        Preferences node = prefs().node("sessmeta_omp");
        node.put("s1", "{\"title\":\"A\",\"cwd\":\"/p\"}");
        node.put("s2", "{\"title\":\"B\",\"cwd\":\"/a-longer-project-path\"}");
        prefs().put("session_hidden_s2", "true");
        prefs().flush();
        // A transient write failure: for now no cwd of that length may be stored.
        store.load();
        execute("ALTER TABLE session_meta ADD CONSTRAINT cwd_fits CHECK (cwd IS NULL OR LENGTH(cwd) < 8)");

        MigrationReport first = store.migrateLegacyPrefs();

        assertEquals(1, first.migrated());
        assertEquals(1, first.skipped());
        assertEquals(0, scalarLong("SELECT COUNT(*) FROM usage_meta WHERE meta_key = 'prefs_migrated'"),
                "the marker waits for a run that stored everything");
        assertEquals("true", prefs().get("session_hidden_s2", null),
                "a value only the failed bucket holds must survive");
        assertTrue(hasChildNode("sessmeta_omp"), "so must the row's own node");

        execute("ALTER TABLE session_meta DROP CONSTRAINT cwd_fits");
        store.migrateLegacyPrefs();

        assertEquals(2, store.sessionMetadata("omp").size(), "the retry writes what the failed run could not");
        assertEquals("B", store.sessionMetadata("omp").get("s2").title());
        assertTrue(store.sessionMetadata("omp").get("s2").hidden(), "with the folded flag");
        assertEquals(1, scalarLong("SELECT COUNT(*) FROM usage_meta WHERE meta_key = 'prefs_migrated'"),
                "and only now may the marker be recorded");
        assertFalse(hasChildNode("sessmeta_omp"), "the node goes with it");
        assertNull(prefs().get("session_hidden_s2", null), "and so does the folded key it carried");
    }

    @Test
    void migrationLeavesKeysItDoesNotOwnAlone() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put("acpHarnessId", "keep-me");
        root.put(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", "gone");
        root.flush();

        store.migrateLegacyPrefs();

        assertEquals("keep-me", root.get("acpHarnessId", null),
                "a root key outside the legacy families must never be touched");
        assertNull(root.get(PreferenceKeys.INPUT_HISTORY_PREFIX + "0", null));
    }

    @Test
    void writeBeforeTheCacheLoadsKeepsTheStoredFields() {
        // Seed a row through a store whose cache has loaded, so the database holds it.
        store.saveSessionMetadata("omp", "s1", new SessionMetadata("Saved", "10,20", true, "/p"));
        store.load();
        assertEquals("Saved", store.sessionMetadata("omp").get("s1").title());

        // A second store on the same database starts with an empty cache — the state
        // a write racing startup sees. Its caller derives the record from nothing,
        // so its blank fields mean "unknown" and must not wipe the stored row.
        H2UsageStatsStore racing = new H2UsageStatsStore(url);
        try {
            racing.saveSessionMetadata("omp", "s1", new SessionMetadata(null, null, false, null));
            racing.load();

            SessionMetadata stored = racing.sessionMetadata("omp").get("s1");
            assertEquals("Saved", stored.title(), "an unknown field must not overwrite a saved one");
            assertEquals("10,20", stored.usage());
            assertTrue(stored.hidden(), "the stored flag stands until the cache has loaded");
            assertEquals("/p", stored.cwd());
        } finally {
            racing.shutdown();
        }
    }

    @Test
    void writeAfterTheCacheLoadsReplacesTheFieldsAsGiven() {
        store.saveSessionMetadata("omp", "s1", new SessionMetadata("Saved", "10,20", true, "/p"));
        store.load();

        // Now the caller can see the row, so a blank means "clear this".
        store.saveSessionMetadata("omp", "s1", new SessionMetadata("Renamed", null, false, null));
        store.load();

        SessionMetadata stored = store.sessionMetadata("omp").get("s1");
        assertEquals("Renamed", stored.title());
        assertNull(stored.usage(), "clearing a field is honoured once the cache has loaded");
        assertFalse(stored.hidden());
        assertNull(stored.cwd());
    }

    @Test
    void metadataRoundTripsThroughTheDatabase() {
        store.saveSessionMetadata("omp", "s1", new SessionMetadata("One", "10,20", true, "/p"));
        store.saveSessionMetadata("omp", "s2", new SessionMetadata(null, null, false, null));

        store.load();

        Map<String, SessionMetadata> sessions = store.sessionMetadata("omp");
        assertEquals(2, sessions.size());
        assertEquals("One", sessions.get("s1").title());
        assertEquals("10,20", sessions.get("s1").usage());
        assertTrue(sessions.get("s1").hidden());
        assertEquals("/p", sessions.get("s1").cwd());
        assertNull(sessions.get("s2").title(), "an absent title stays absent");
    }

    // ---- Pinned messages and model lists (the ex-preference datasets) ----

    @Test
    void pinnedMessagesPersistAndSurviveReopen(@TempDir Path tempDir) {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("pins").toAbsolutePath().toString().replace('\\', '/');
        H2UsageStatsStore first = new H2UsageStatsStore(fileUrl);
        first.setPinned("s1", "m1", true);
        first.setPinned("s1", "m2", true);
        first.setPinned("s1", "m2", false);
        assertTrue(first.isPinned("s1", "m1"));
        assertFalse(first.isPinned("s1", "m2"), "unpinning takes effect in memory immediately");
        first.flush();
        first.shutdown();

        H2UsageStatsStore second = new H2UsageStatsStore(fileUrl);
        second.load();
        assertTrue(second.isPinned("s1", "m1"), "pins survive a restart");
        assertFalse(second.isPinned("s1", "m2"), "an unpinned id stays gone");
        second.shutdown();
    }

    @Test
    void retainPinnedDropsIdsMissingFromTheLoadedSession() throws SQLException {
        store.setPinned("s1", "m1", true);
        store.setPinned("s1", "m2", true);
        store.flush();

        store.retainPinned("s1", Set.of("m2"));
        store.flush();

        assertFalse(store.isPinned("s1", "m1"));
        assertTrue(store.isPinned("s1", "m2"));
        assertEquals(1L, scalarLong("SELECT COUNT(*) FROM pinned_message WHERE session_id = 's1'"),
                "the stale id is gone from the table, not only from memory");
    }

    @Test
    void modelListsKeepOrderAndRetentionWindow() throws SQLException {
        List<AvailableModel> first = List.of(
                new AvailableModel("a", "A", "first"),
                new AvailableModel("b", "B", null));
        store.updateModels("omp", first, NOW);
        assertEquals(first, store.getModels("omp"));

        List<AvailableModel> second = List.of(new AvailableModel("c", "C", "only"));
        store.updateModels("omp", second, NOW + 1_000);
        store.flush();

        assertEquals(List.of(
                new AvailableModel("c", "C", "only"),
                new AvailableModel("a", "A", "first"),
                new AvailableModel("b", "B", null)),
                store.getModels("omp"),
                "incoming models come first, then fresh models the harness stopped reporting");
        assertEquals(3L, scalarLong("SELECT COUNT(*) FROM harness_model WHERE harness_id = 'omp'"));
        assertTrue(store.getModels(null).isEmpty(), "a blank harness id yields no list");
    }

    @Test
    void receivingTheSameListRefreshesTheTimestamps() throws SQLException {
        List<AvailableModel> list = List.of(new AvailableModel("a", "A", null));
        store.updateModels("omp", list, NOW);
        store.flush();
        assertEquals(NOW, scalarLong("SELECT last_seen FROM harness_model WHERE model_id = 'a'"));

        store.updateModels("omp", list, NOW + 60_000);
        store.flush();
        assertEquals(NOW + 60_000, scalarLong("SELECT last_seen FROM harness_model WHERE model_id = 'a'"),
                "an unchanged list must still count as a sighting");
    }

    @Test
    void omittedModelsArePrunedOnlyAfterTheRetentionWindow() throws SQLException {
        store.load();
        long stale = NOW - 2 * HOUR;
        long fresh = NOW - HOUR / 2;
        insertModel("omp", 0, "old", "Old", stale);
        insertModel("omp", 1, "keep", "Keep", fresh);
        store.load();
        assertEquals(2, store.getModels("omp").size());

        store.updateModels("omp", List.of(new AvailableModel("new", "New", null)), NOW);
        store.flush();

        assertEquals(List.of(
                new AvailableModel("new", "New", null),
                new AvailableModel("keep", "Keep", null)),
                store.getModels("omp"),
                "a model outside the window is dropped, one inside it is kept");
        assertEquals(0L, scalarLong("SELECT COUNT(*) FROM harness_model WHERE model_id = 'old'"));
        assertEquals(2L, scalarLong("SELECT COUNT(*) FROM harness_model WHERE harness_id = 'omp'"));
    }

    @Test
    void loadingAfterALongBreakKeepsModelsUntilTheHarnessReportsAgain() throws SQLException {
        store.load();
        long longAgo = NOW - 10 * DAY;
        insertModel("omp", 0, "a", "A", longAgo);
        insertModel("omp", 1, "b", "B", longAgo);
        store.load();

        assertEquals(2, store.getModels("omp").size(),
                "retention is measured from a report, not from the clock at load");
        assertEquals(2L, scalarLong("SELECT COUNT(*) FROM harness_model WHERE harness_id = 'omp'"),
                "loading must not prune rows");
    }

    @Test
    void anotherHarnesssReportDoesNotPruneThisHarnesssModels() throws SQLException {
        store.load();
        insertModel("omp", 0, "a", "A", NOW - 10 * DAY);
        store.load();

        store.updateModels("other", List.of(new AvailableModel("x", "X", null)), NOW);
        store.flush();

        assertEquals(1L, scalarLong("SELECT COUNT(*) FROM harness_model WHERE harness_id = 'omp'"),
                "pruning is per harness");
        assertEquals(1, store.getModels("omp").size());
    }

    @Test
    void pinsAndModelListsMigrateAfterTheFirstMigrationAlreadyRan() throws Exception {
        clearMigratedPrefs();
        // The earlier release recorded prefs_migrated; the newer datasets carry
        // their own markers, so a shared guard would leave them in preferences.
        store.load();
        execute("MERGE INTO usage_meta (meta_key, meta_value) VALUES ('prefs_migrated', 'true')");
        Preferences root = prefs();
        root.put("pinnedMessages.s1", "[\"m1\",\"m2\"]");
        root.put("modelList.omp", "[{\"modelId\":\"a\",\"name\":\"A\",\"description\":\"d\"}]");
        root.flush();

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(2, report.migrated(), "one pins session and one harness");
        assertEquals(0, report.skipped());
        assertTrue(store.isPinned("s1", "m1"));
        assertTrue(store.isPinned("s1", "m2"));
        assertEquals(List.of(new AvailableModel("a", "A", "d")), store.getModels("omp"));
        assertNull(root.get("pinnedMessages.s1", null), "a migrated pin key is deleted");
        assertNull(root.get("modelList.omp", null), "a migrated model key is deleted");

        MigrationReport second = store.migrateLegacyPrefs();
        assertEquals(0, second.total(), "a completed migration does not run again");
        assertTrue(store.isPinned("s1", "m1"));
    }

    @Test
    void migrationKeepsUnreadablePinAndModelKeys() throws Exception {
        clearMigratedPrefs();
        Preferences root = prefs();
        root.put("pinnedMessages.bad", "{not json");
        root.put("modelList.bad", "[{not json");
        root.put("pinnedMessages.good", "[\"m1\"]");
        root.flush();

        MigrationReport report = store.migrateLegacyPrefs();

        assertEquals(1, report.migrated());
        assertEquals(2, report.skipped(), "one unreadable key per dataset");
        assertNotNull(root.get("pinnedMessages.bad", null), "a bad key is kept for inspection");
        assertNotNull(root.get("modelList.bad", null), "a bad key is kept for inspection");
        assertNull(root.get("pinnedMessages.good", null), "the readable key is deleted");
        assertTrue(store.isPinned("good", "m1"));
    }

    @Test
    void lastViewedSessionPersistsAcrossReopenAndSurvivesReset(@TempDir Path tempDir) {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("last-viewed").toAbsolutePath().toString().replace('\\', '/');
        H2UsageStatsStore first = new H2UsageStatsStore(fileUrl);
        try {
            first.load();
            assertNull(first.lastViewedSessionId("agy"));

            first.setLastViewedSessionId("agy", "sess-42");
            first.setLastViewedSessionId("omp", "omp-7");
            assertEquals("sess-42", first.lastViewedSessionId("agy"));
            assertTrue(first.resetAll(), "resetAll clears usage stats only");
            first.flush();
        } finally {
            first.shutdown();
        }

        H2UsageStatsStore reopened = new H2UsageStatsStore(fileUrl);
        try {
            reopened.load();
            assertEquals("sess-42", reopened.lastViewedSessionId("agy"),
                    "last viewed session must survive restart and resetAll");
            assertEquals("omp-7", reopened.lastViewedSessionId("omp"));

            reopened.setLastViewedSessionId("agy", null);
            assertNull(reopened.lastViewedSessionId("agy"));
            reopened.flush();
        } finally {
            reopened.shutdown();
        }

        H2UsageStatsStore afterClear = new H2UsageStatsStore(fileUrl);
        try {
            afterClear.load();
            assertNull(afterClear.lastViewedSessionId("agy"), "clearing must remove the row");
            assertEquals("omp-7", afterClear.lastViewedSessionId("omp"));
        } finally {
            afterClear.shutdown();
        }
    }

    @Test
    void lastViewedSessionWriteBeforeLoadIsNotOverwrittenByOlderSnapshot(@TempDir Path tempDir) {
        String fileUrl = "jdbc:h2:" + tempDir.resolve("last-viewed-race").toAbsolutePath().toString().replace('\\', '/');
        H2UsageStatsStore seed = new H2UsageStatsStore(fileUrl);
        try {
            seed.load();
            seed.setLastViewedSessionId("agy", "old-sess");
            seed.flush();
        } finally {
            seed.shutdown();
        }

        H2UsageStatsStore racing = new H2UsageStatsStore(fileUrl);
        try {
            // Write arrives before load() finishes reading the older DB row.
            racing.setLastViewedSessionId("agy", "new-sess");
            racing.load();
            assertEquals("new-sess", racing.lastViewedSessionId("agy"),
                    "in-memory write racing startup load must win over older snapshot");
        } finally {
            racing.shutdown();
        }
    }

    private static Preferences prefs() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
    }

    private static boolean hasChildNode(String name) throws BackingStoreException {
        for (String child : prefs().childrenNames()) {
            if (name.equals(child)) {
                return true;
            }
        }
        return false;
    }

    /** Removes only the keys and nodes the migration consumes, leaving other prefs alone. */
    private static void clearMigratedPrefs() throws BackingStoreException {
        Preferences root = prefs();
        for (String key : root.keys()) {
            if (key.startsWith(PreferenceKeys.INPUT_HISTORY_PREFIX)
                    || key.equals(PreferenceKeys.INPUT_HISTORY_COUNT)
                    || key.startsWith("session_title_")
                    || key.startsWith("session_hidden_")
                    || key.startsWith("session_usage_")
                    || key.startsWith("gemini_local_sessions")
                    || key.startsWith("pinnedMessages.")
                    || key.startsWith("modelList.")
                    || "caveman.enabled".equals(key)) {
                root.remove(key);
            }
        }
        for (String child : root.childrenNames()) {
            if (child.startsWith("sessmeta") || child.startsWith("sessids")) {
                root.node(child).removeNode();
            }
        }
        root.flush();
    }
}

