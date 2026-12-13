package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import java.util.concurrent.CompletableFuture;

/** Handles session/request_permission from the ACP server. */
@HexagonalPort
public interface PermissionHandler {

    /** Completes response future with user's decision ("allow" or "deny"). */
    void handlePermissionRequest(String sessionId, JsonNode params, CompletableFuture<String> response);

    /**
     * Returns a monotonically increasing "message epoch" that advances whenever a
     * new user message is sent to the server. The ACP request router captures this
     * when a permission request arrives and compares it against the current value
     * before displaying the panel, so a permission request that belongs to a turn
     * that was superseded by a newer user message is rejected instead of shown.
     */
    default long currentPermissionEpoch() {
        return 0L;
    }

    /**
     * Handles one {@code elicitation/create} request. Harnesses that send a form elicitation
     * block on the answer, so a client that does not render it must cancel immediately rather
     * than leave the agent waiting.
     */
    default void handleElicitationRequest(
            ElicitationRequest request, CompletableFuture<ElicitationOutcome> response) {
        response.complete(ElicitationOutcome.cancel());
    }
}
