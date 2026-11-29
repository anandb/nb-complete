package github.anandb.netbeans.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Parsing rules for the catalog's {@code mcpAuth} value. */
class McpAuthModeTest {

    @Test
    void parsesCatalogValuesCaseInsensitively() {
        assertEquals(McpAuthMode.NONE, McpAuthMode.fromCatalogValue("none"));
        assertEquals(McpAuthMode.QUERY, McpAuthMode.fromCatalogValue("Query"));
        assertEquals(McpAuthMode.BEARER, McpAuthMode.fromCatalogValue("BEARER"));
    }

    @Test
    void absentValueKeepsTheBearerDefault() {
        assertEquals(McpAuthMode.BEARER, McpAuthMode.fromCatalogValue(null));
    }

    @Test
    void blankValueIsACatalogError() {
        assertThrows(IllegalArgumentException.class, () -> McpAuthMode.fromCatalogValue(" "));
    }

    @Test
    void unknownValueIsACatalogError() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> McpAuthMode.fromCatalogValue("header"));

        assertTrue(ex.getMessage().contains("none, query or bearer"), ex.getMessage());
    }
}
