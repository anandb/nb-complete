package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;

class McpSessionStatusBuilderTest {

    private static final McpServerStatus NB_READY =
            new McpServerStatus("nb", "http", McpServerStatus.State.READY, "http://127.0.0.1:51234/mcp");

    @Test
    void rowsComeFromTheAcceptedRequestWithTheEmbeddedServerFirst() {
        McpSessionStatus status = build(
                List.of(entry("nb", "http"), entry("laravel-boost", "stdio"), entry("playwright", "stdio")),
                NB_READY, List.of(), true, false, false, true);

        assertEquals(List.of("nb", "laravel-boost", "playwright"),
                status.servers().stream().map(McpServerStatus::name).toList());
        assertEquals(McpServerStatus.State.READY, status.servers().get(0).state());
        assertEquals(McpServerStatus.State.ATTACHED, status.servers().get(1).state());
        assertEquals("stdio", status.servers().get(1).transport());
        assertEquals(3, status.postedCount());
        assertFalse(status.rejected());
    }

    @Test
    void aStartingEmbeddedServerIsShownWithoutDroppingAcceptedExtras() {
        McpSessionStatus status = build(
                List.of(entry("laravel-boost", "stdio")),
                new McpServerStatus("nb", "http", McpServerStatus.State.STARTING, ""),
                List.of(), true, false, false, true);

        assertEquals(List.of("nb", "laravel-boost"),
                status.servers().stream().map(McpServerStatus::name).toList());
        assertEquals(McpServerStatus.State.STARTING, status.servers().get(0).state());
        assertEquals(McpServerStatus.State.ATTACHED, status.servers().get(1).state());
        assertEquals(1, status.postedCount());
    }

    @Test
    void aFailedEmbeddedServerRowCarriesTheReason() {
        McpSessionStatus status = build(List.of(),
                new McpServerStatus("nb", "http", McpServerStatus.State.FAILED, "Address already in use"),
                List.of(), true, false, false, true);

        assertEquals(1, status.servers().size());
        assertEquals(McpServerStatus.State.FAILED, status.servers().get(0).state());
        assertEquals("Address already in use", status.servers().get(0).detail());
        assertEquals(0, status.postedCount());
    }

    @Test
    void aDisabledEmbeddedServerIsExplainedWhenExtrasWereSent() {
        McpSessionStatus status = build(List.of(entry("laravel-boost", "stdio")),
                new McpServerStatus("nb", "http", McpServerStatus.State.OFF, ""),
                List.of(), true, false, false, false);

        assertEquals(List.of("nb", "laravel-boost"),
                status.servers().stream().map(McpServerStatus::name).toList());
        assertEquals(McpServerStatus.State.OFF, status.servers().get(0).state());
    }

    @Test
    void everythingConfiguredIsListedAsNotAttachedWhenTheRequestWasRejected() {
        McpSessionStatus status = build(List.of(), NB_READY,
                List.of(entry("laravel-boost", "stdio"), entry("playwright", "stdio")),
                true, true, false, true);

        assertTrue(status.rejected());
        assertEquals(List.of("nb", "laravel-boost", "playwright"),
                status.servers().stream().map(McpServerStatus::name).toList());
        assertTrue(status.servers().stream()
                .allMatch(server -> server.state() == McpServerStatus.State.NOT_ATTACHED));
        assertEquals(0, status.postedCount());
    }

    @Test
    void theRejectedLayoutOmitsTheEmbeddedRowWhenItsPreferenceIsOff() {
        McpSessionStatus status = build(List.of(), NB_READY,
                List.of(entry("laravel-boost", "stdio")), true, true, false, false);

        assertEquals(List.of("laravel-boost"),
                status.servers().stream().map(McpServerStatus::name).toList());
    }

    @Test
    void aLatchFromAnEarlierRejectionLeavesNoRows() {
        McpSessionStatus status = build(List.of(),
                new McpServerStatus("nb", "http", McpServerStatus.State.OFF, ""),
                List.of(), true, false, true, false);

        assertTrue(status.servers().isEmpty());
        assertTrue(status.disabledForProcess());
    }

    @Test
    void aHarnessWithoutMcpSupportHasNoRows() {
        McpSessionStatus status = build(List.of(), NB_READY, List.of(), false, false, false, true);

        assertFalse(status.harnessAcceptsMcp());
        assertTrue(status.servers().isEmpty());
    }

    @Test
    void onlyNamesAndTransportsAreCopiedOutOfTheServerConfig() {
        // The config carries a token in the URL and in a header; nothing of it may reach a row.
        Map<String, Object> secret = Map.of(
                "name", "laravel-boost",
                "type", "http",
                "url", "https://example.test/mcp?token=SECRET-TOKEN",
                "headers", List.of(Map.of("name", "Authorization", "value", "Bearer SECRET-TOKEN")));

        McpSessionStatus status = build(List.of(secret), NB_READY, List.of(), true, false, false, true);

        McpServerStatus row = status.servers().get(0);
        assertEquals("laravel-boost", row.name());
        assertEquals("http", row.transport());
        assertEquals("", row.detail());
    }

    @Test
    void anAcceptedNbEntrySurfacesTheEmbeddedFailureInsteadOfClaimingAttached() {
        McpSessionStatus status = build(List.of(entry("nb", "http"), entry("laravel-boost", "stdio")),
                new McpServerStatus("nb", "http", McpServerStatus.State.FAILED, "Address already in use"),
                List.of(), true, false, false, true);

        assertEquals(McpServerStatus.State.FAILED, status.servers().get(0).state());
        assertEquals("Address already in use", status.servers().get(0).detail());
        assertEquals(McpServerStatus.State.ATTACHED, status.servers().get(1).state());
    }

    @Test
    void theRejectedLayoutKeepsTheEmbeddedFailureReason() {
        McpSessionStatus status = build(List.of(),
                new McpServerStatus("nb", "http", McpServerStatus.State.FAILED, "Address already in use"),
                List.of(entry("laravel-boost", "stdio")), true, true, false, true);

        assertTrue(status.rejected());
        assertEquals(McpServerStatus.State.NOT_ATTACHED, status.servers().get(0).state());
        assertEquals("Address already in use", status.servers().get(0).detail());
    }

    @Test
    void anUnnamedEntryRendersAPlaceholderInsteadOfABlankBullet() {
        McpSessionStatus status = build(List.of(Map.of("type", "stdio")), NB_READY,
                List.of(), true, false, false, true);

        assertEquals("(unnamed server)", status.servers().get(0).name());
    }

    private static McpSessionStatus build(List<Map<String, Object>> accepted, McpServerStatus embedded,
            List<Map<String, Object>> extras, boolean accepts, boolean rejected, boolean latch,
            boolean embeddedEnabled) {
        return McpSessionStatusBuilder.build("s1", accepted, embedded, extras, accepts, rejected, latch,
                embeddedEnabled);
    }

    private static Map<String, Object> entry(String name, String type) {
        return Map.of("name", name, "type", type);
    }
}
