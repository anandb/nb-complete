package github.anandb.netbeans.model;

import java.util.Locale;

/**
 * How the embedded MCP server authenticates one harness's requests. The
 * manager derives both the session configuration and the server check from
 * this one value, so the advertised and enforced credential stay together.
 */
public enum McpAuthMode {

    /** No token. The server accepts requests without credentials. */
    NONE,

    /** The token is appended to the MCP URL as {@code ?token=...}. */
    QUERY,

    /** The token is sent in the {@code Authorization: Bearer} header. */
    BEARER;

    /** Query parameter that carries the token in {@link #QUERY} mode. */
    public static final String TOKEN_PARAMETER = "token";

    /** Authorization scheme used in {@link #BEARER} mode. */
    public static final String BEARER_SCHEME = "Bearer";

    /**
     * Parses a catalog value. An absent value keeps the default ({@link #BEARER});
     * a blank or unknown value is a catalog error, not a silent fallback.
     */
    public static McpAuthMode fromCatalogValue(String value) {
        if (value == null) {
            return BEARER;
        }
        String normalized = value.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("mcpAuth must not be blank");
        }
        try {
            return valueOf(normalized.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "mcpAuth must be one of none, query or bearer: " + value, e);
        }
    }

    /** Short name of the credential location, for logs and diagnostics. */
    public String credentialLocation() {
        return switch (this) {
            case NONE -> "no credentials";
            case QUERY -> TOKEN_PARAMETER + " query parameter";
            case BEARER -> "Authorization: " + BEARER_SCHEME + " header";
        };
    }
}
