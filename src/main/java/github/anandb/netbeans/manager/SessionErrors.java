package github.anandb.netbeans.manager;

import java.io.IOException;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.contract.RpcFailure;

/** Classification and message extraction for session RPC failures. */
final class SessionErrors {

    private SessionErrors() {
    }

    /**
     * True for the failures a harness emits before it can serve sessions: a
     * generic internal error, or the connection dropping while the process is
     * still booting. A missing method ({@code -32601}) and invalid params are
     * permanent answers and are never retried.
     */
    static boolean isStartupRetryable(Throwable ex) {
        // A stored session whose saved model is gone fails identically on every
        // attempt; the OMP-only model-restore retry owns that case, and retrying
        // it here too would only delay telling the user why.
        if (modelRestoreFailure(ex) != null) {
            return false;
        }
        // A lost turn is settled or discarded by the user, never by waiting:
        // the read-only attach is the recovery this retry would otherwise delay.
        if (isLostTurn(ex)) {
            return false;
        }
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof AcpRpcException rpc) {
                return rpc.code() == AcpRpcException.INTERNAL_ERROR;
            }
            if (cause instanceof IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** True when the harness rejected the call because a session's saved model no longer resolves. */
    static boolean isUnrestorableModel(RpcFailure failure) {
        String details = failure.dataField("details");
        return details != null && details.startsWith("Could not restore model");
    }

    /**
     * The model-restore failure when {@code ex} wraps one, else {@code null}. Single
     * predicate shared by both retry paths, so a wrapped answer cannot slip between
     * the startup retry's manual cause-walk and this path's {@code RpcFailure.find}.
     */
    static RpcFailure modelRestoreFailure(Throwable ex) {
        RpcFailure failure = RpcFailure.find(ex);
        return failure != null && isUnrestorableModel(failure) ? failure : null;
    }

    /**
     * True when Hermes' gateway answered {@code -32603 with data.details=unknown_execution}:
     * the session holds a turn lost when the gateway restarted, so every session mutation
     * (including the editor-MCP binding of an attach) is refused until it is discarded.
     */
    static boolean isLostTurn(Throwable ex) {
        RpcFailure failure = RpcFailure.find(ex);
        return failure != null && "unknown_execution".equals(failure.dataField("details"));
    }

    /**
     * Unwrap the cause chain and return the root error message, appending the
     * harness's {@code error.data.details} (or its textual {@code error.data}) when it
     * sent one — a generic "Internal error" alone hides the actual cause, such as an
     * unstorable model or goose's missing provider key.
     */
    static String rootMessage(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String msg = ExceptionUtils.getMessage(cause);
        if (msg == null) {
            msg = ExceptionUtils.getMessage(ex);
        }
        if (cause instanceof RpcFailure failure) {
            String details = failure.serverDetail();
            if (details != null && (msg == null || !msg.contains(details))) {
                return msg == null ? details : msg + ": " + details;
            }
        }
        return msg;
    }

    /** True when the cause chain contains a JSON-RPC "Method not found" error. */
    static boolean isMethodNotFound(Throwable ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof AcpRpcException acpRpcException) {
                if (acpRpcException.isMethodNotFound()) {
                    return true;
                }
            }
            cause = cause.getCause();
        }
        return false;
    }

    static boolean isInvalidParamsError(Throwable t) {
        if (t == null) {
            return false;
        }
        String msg = ExceptionUtils.getMessage(t);
        return msg != null && msg.contains("Invalid params");
    }
}
