package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.model.UsageRecords.PromptUsageRow;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import github.anandb.netbeans.contract.UsageStatsStore;

class PromptUsageRowsTest {

    private static final JsonMapper MAPPER = MapperSupplier.get();

    private static final Attribution ATTRIBUTION =
            new Attribution("s1", "grok", "grok-4.7", "/proj");

    @Test
    void totalFallsBackToInputPlusOutput() throws Exception {
        PromptUsageRow row = PromptUsageRows.from(ATTRIBUTION,
                MAPPER.readTree("{\"inputTokens\":10,\"outputTokens\":5}"));

        assertEquals(10, row.inputTokens());
        assertEquals(5, row.outputTokens());
        assertEquals(15, row.totalTokens());
    }

    @Test
    void explicitTotalAndThoughtTokensWin() throws Exception {
        PromptUsageRow row = PromptUsageRows.from(ATTRIBUTION, MAPPER.readTree("""
                {"inputTokens":10,"outputTokens":5,"totalTokens":99,
                 "thoughtTokens":7,"reasoningTokens":8,"cachedReadTokens":3}"""));

        assertEquals(99, row.totalTokens());
        assertEquals(7L, row.thoughtTokens(), "thoughtTokens wins over reasoningTokens");
        assertEquals(3L, row.cachedReadTokens());
    }

    @Test
    void reasoningTokensAreTheFallback() throws Exception {
        PromptUsageRow row = PromptUsageRows.from(ATTRIBUTION,
                MAPPER.readTree("{\"reasoningTokens\":8}"));

        assertEquals(8L, row.thoughtTokens());
        assertNull(row.cachedReadTokens());
    }

    @Test
    void missingStoreDoesNotConsumeTheDedupeClaim() throws Exception {
        JsonNode usage = MAPPER.readTree("{\"inputTokens\":10,\"outputTokens\":5}");
        UsageStatsStore store = mock(UsageStatsStore.class);

        // A capture attempted while the store is absent must not claim the turn:
        // the same (session, turn) retry with a real store still records.
        PromptUsageRows.recordFirst(null, null, "sess-dedupe-order", usage, "turn-1");
        PromptUsageRows.recordFirst(store, null, "sess-dedupe-order", usage, "turn-1");

        verify(store, times(1)).recordPromptUsage(any());
    }

    @Test
    void nonNumericFieldsStayNull() throws Exception {
        JsonNode usage = MAPPER.readTree(
                "{\"thoughtTokens\":\"7\",\"cachedReadTokens\":\"3\",\"costUsdTicks\":\"100\"}");

        PromptUsageRow row = PromptUsageRows.from(ATTRIBUTION, usage);

        assertNull(row.thoughtTokens(), "a text value is not a token count");
        assertNull(row.cachedReadTokens());
        assertNull(row.costAmount(), "a text value is not a tick count");
    }

    @Test
    void costUsdTicksConvertsTenBillionthsOfADollar() throws Exception {
        PromptUsageRow positive = PromptUsageRows.from(ATTRIBUTION,
                MAPPER.readTree("{\"inputTokens\":15074,\"outputTokens\":171,\"costUsdTicks\":286780000}"));
        assertEquals(0.028678, positive.costAmount(), 1e-9);

        PromptUsageRow negative = PromptUsageRows.from(ATTRIBUTION,
                MAPPER.readTree("{\"inputTokens\":1,\"outputTokens\":1,\"costUsdTicks\":-500}"));
        assertEquals(0.0, negative.costAmount(), 1e-9);

        PromptUsageRow absent = PromptUsageRows.from(ATTRIBUTION,
                MAPPER.readTree("{\"inputTokens\":1,\"outputTokens\":1}"));
        assertNull(absent.costAmount());
    }
}
