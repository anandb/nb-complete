package github.anandb.netbeans.model;

import java.util.Locale;

/** ACP wire protocol version selected for one server connection. */
public enum AcpProtocolVersion {
    V1(1),
    V2(2);

    private final int wireValue;

    AcpProtocolVersion(int wireValue) {
        this.wireValue = wireValue;
    }

    /** Integer sent in {@code initialize.protocolVersion}. */
    public int wireValue() {
        return wireValue;
    }

    public boolean isV2() {
        return this == V2;
    }

    /** Parses a catalog value ({@code "2"}, {@code "v2"}, {@code "V2"}); default is V1. */
    public static AcpProtocolVersion fromCatalogValue(String value) {
        if (value == null || value.isBlank()) {
            return V1;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if ("2".equals(normalized) || "v2".equals(normalized)) {
            return V2;
        }
        if ("1".equals(normalized) || "v1".equals(normalized)) {
            return V1;
        }
        throw new IllegalArgumentException("unsupported ACP protocol version: " + value);
    }
}
