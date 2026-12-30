package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdminPrefsTest {

    @TempDir
    Path tempDir;

    @AfterEach
    void reset() {
        AdminPrefs.resetForTest();
    }

    @Test
    void absentFileIsUnmanaged() {
        AdminPrefs prefs = AdminPrefs.loadFrom(tempDir.resolve("missing.properties"));

        assertFalse(prefs.isManaged());
        assertFalse(prefs.isFailClosed());
        assertFalse(prefs.isLocked(PreferenceKeys.ACP_FS_POLICY));
        assertNull(prefs.lockedValue(PreferenceKeys.ACP_FS_POLICY));
        assertNull(prefs.harnessAllowlist());
        assertTrue(prefs.isGenericAcpAllowed());
        assertTrue(prefs.isBreakModeAllowed());
    }

    @Test
    void validFileLocksPresentKeysOnly() {
        AdminPrefs prefs = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ACP_FS_POLICY, "read_only",
                PreferenceKeys.UPDATE_URL_PROP, "https://example.test/meta.xml",
                PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "claude, codex",
                "some.unknown.key", "ignored"));

        assertTrue(prefs.isManaged());
        assertFalse(prefs.isFailClosed());
        assertTrue(prefs.isLocked(PreferenceKeys.ACP_FS_POLICY));
        assertEquals("read_only", prefs.lockedValue(PreferenceKeys.ACP_FS_POLICY));
        assertEquals("https://example.test/meta.xml", prefs.lockedValue(PreferenceKeys.UPDATE_URL_PROP));
        assertFalse(prefs.isLocked(PreferenceKeys.RUN_COMMAND_DENYLIST));
        assertEquals(Set.of("claude", "codex"), prefs.harnessAllowlist());
    }

    @Test
    void managedModeDisallowsGenericAcpUnlessOptedIn() {
        AdminPrefs disallowing = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ADMIN_BREAK_MODE_ENABLED, "true"));
        assertFalse(disallowing.isGenericAcpAllowed());
        assertTrue(disallowing.isBreakModeAllowed());

        AdminPrefs allowing = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP, "true"));
        assertTrue(allowing.isGenericAcpAllowed());

        AdminPrefs allowlisted = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "unknown,claude"));
        assertTrue(allowlisted.isGenericAcpAllowed());
    }

    @Test
    void invalidValueFailsClosedToSafeProfile() {
        AdminPrefs prefs = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ACP_FS_POLICY, "bogus",
                PreferenceKeys.CHECK_FOR_UPDATES, "true"));

        assertTrue(prefs.isManaged());
        assertTrue(prefs.isFailClosed());
        assertEquals(AcpFsPolicy.READ_ONLY.storedValue(),
                prefs.lockedValue(PreferenceKeys.ACP_FS_POLICY));
        assertEquals("*", prefs.lockedValue(PreferenceKeys.RUN_COMMAND_DENYLIST));
        assertEquals("false", prefs.lockedValue(PreferenceKeys.CHECK_FOR_UPDATES));
        assertEquals("false", prefs.lockedValue(PreferenceKeys.MCP_SERVER_ENABLED));
        assertTrue(prefs.harnessAllowlist().isEmpty());
        assertFalse(prefs.isGenericAcpAllowed());
        assertFalse(prefs.isBreakModeAllowed());
        assertEquals("", prefs.lockedValue(PreferenceKeys.UPDATE_URL_PROP));
    }

    @Test
    void malformedFileFailsClosed() throws Exception {
        Path file = Files.writeString(tempDir.resolve("beanbot.properties"),
                "key=\\uZZZZ\n");

        AdminPrefs prefs = AdminPrefs.loadFrom(file);

        assertTrue(prefs.isManaged());
        assertTrue(prefs.isFailClosed());
    }

    @Test
    void loadFromReadsPropertiesFile() throws Exception {
        Path file = Files.writeString(tempDir.resolve("beanbot.properties"),
                "update.checkForUpdates=false\nbeanbot.harness.allowlist=claude\n");

        AdminPrefs prefs = AdminPrefs.loadFrom(file);

        assertTrue(prefs.isLocked(PreferenceKeys.CHECK_FOR_UPDATES));
        assertEquals("false", prefs.lockedValue(PreferenceKeys.CHECK_FOR_UPDATES));
        assertEquals(Set.of("claude"), prefs.harnessAllowlist());
    }

    @Test
    void installedSnapshotIsVisibleThroughCurrent() {
        AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.MCP_SERVER_ENABLED, "false")));

        assertTrue(AdminPrefs.current().isLocked(PreferenceKeys.MCP_SERVER_ENABLED));
        assertEquals("false", AdminPrefs.current().lockedValue(PreferenceKeys.MCP_SERVER_ENABLED));
    }
}
