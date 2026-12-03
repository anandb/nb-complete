package github.anandb.netbeans.model;

/**
 * One MCP server entry as the session-start receipt knows it: what it is, and the single
 * fact the IDE can honestly state about it.
 *
 * <p>{@link State#ATTACHED} means the accepted {@code session/new} request carried this entry;
 * it does not mean the agent connected to it, which ACP does not report.</p>
 */
public record McpServerStatus(String name, String transport, State state, String detail) {

    /** The six words the receipt may use. No synonyms. */
    public enum State {
        /** The embedded server is bound and in the accepted list. */
        READY,
        /** The embedded server is enabled but not yet bound. */
        STARTING,
        /** The embedded server is disabled in Options. */
        OFF,
        /** The embedded server could not start; {@link #detail} carries the reason. */
        FAILED,
        /** An extra server was in the accepted request. Connection is not reported. */
        ATTACHED,
        /** The list was rejected, or the agent cannot take MCP servers at all. */
        NOT_ATTACHED
    }

    public McpServerStatus {
        detail = detail == null ? "" : detail;
    }
}
