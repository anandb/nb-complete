package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
                PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "claude, codex"));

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
    void unknownKeyFailsClosed() {
        AdminPrefs prefs = AdminPrefs.ofValues(Map.of("some.unknown.key", "ignored"));

        assertTrue(prefs.isFailClosed());
    }

    @Test
    void bogusAllowlistIdFailsClosedAndCursorNormalizesToGrok() {
        assertTrue(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "claud")).isFailClosed());

        AdminPrefs prefs = AdminPrefs.ofValues(Map.of(
                PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "cursor,claude"));
        assertEquals(List.of("grok", "claude"), new ArrayList<>(prefs.harnessAllowlist()));
    }

    @Test
    void outOfRangePortAndNonHttpsLinkFailClosed() {
        assertTrue(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.MCP_SERVER_PORT, "70000")).isFailClosed());
        assertTrue(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.UPDATE_URL_PROP, "http://example.test/meta.xml")).isFailClosed());
    }

    @Test
    void bomPrefixedUtf8FileLoads() throws Exception {
        Path file = tempDir.resolve("beanbot.properties");
        Files.write(file, new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        Files.writeString(file, "update.checkForUpdates=false\n",
                StandardCharsets.UTF_8, StandardOpenOption.APPEND);

        AdminPrefs prefs = AdminPrefs.loadFrom(file);

        assertTrue(prefs.isLocked(PreferenceKeys.CHECK_FOR_UPDATES));
        assertFalse(prefs.isFailClosed());
    }

    @Test
    void breakModeGetterIsGatedByAdminSnapshot() {
        try {
            AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                    PreferenceKeys.ADMIN_BREAK_MODE_ENABLED, "false")));
            PermissionAutoAllow.setEnabled(true);
            assertFalse(PermissionAutoAllow.isEnabled());

            AdminPrefs.resetForTest();
            PermissionAutoAllow.setEnabled(true);
            assertTrue(PermissionAutoAllow.isEnabled());

            AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                    PreferenceKeys.ADMIN_BREAK_MODE_ENABLED, "false")));
            assertFalse(PermissionAutoAllow.isEnabled(),
                    "an already-armed break mode must not survive a disallowing snapshot");
        } finally {
            PermissionAutoAllow.setEnabled(false);
            AdminPrefs.resetForTest();
        }
    }

    @Test
    void discoveryFindsClusterEtcFile() throws Exception {
        Path clusterEtc = Files.createDirectories(tempDir.resolve("cluster").resolve("etc"));
        Files.writeString(clusterEtc.resolve("beanbot.properties"),
                "update.checkForUpdates=false\n");
        String oldDirs = System.getProperty("netbeans.dirs");
        String oldHome = System.getProperty("netbeans.home");
        try {
            System.setProperty("netbeans.dirs", tempDir.resolve("cluster").toString());
            System.clearProperty("netbeans.home");
            AdminPrefs.resetForTest();

            AdminPrefs prefs = AdminPrefs.current();

            assertTrue(prefs.isLocked(PreferenceKeys.CHECK_FOR_UPDATES));
            assertFalse(prefs.isFailClosed());
        } finally {
            restoreProperty("netbeans.dirs", oldDirs);
            restoreProperty("netbeans.home", oldHome);
            AdminPrefs.resetForTest();
        }
    }

    @Test
    void nonRegularCandidateFailsClosed() throws Exception {
        Files.createDirectories(tempDir.resolve("cluster").resolve("etc").resolve("beanbot.properties"));
        String oldDirs = System.getProperty("netbeans.dirs");
        String oldHome = System.getProperty("netbeans.home");
        try {
            System.setProperty("netbeans.dirs", tempDir.resolve("cluster").toString());
            System.clearProperty("netbeans.home");
            AdminPrefs.resetForTest();

            assertTrue(AdminPrefs.current().isFailClosed());
        } finally {
            restoreProperty("netbeans.dirs", oldDirs);
            restoreProperty("netbeans.home", oldHome);
            AdminPrefs.resetForTest();
        }
    }

    @Test
    void wellKnownPathMatchesOperatingSystem() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<Path> paths = AdminPrefs.wellKnownPaths();
        assertEquals(1, paths.size());
        if (os.contains("win")) {
            String base = System.getenv("ProgramData");
            if (base == null || base.isBlank()) {
                base = System.getenv("ALLUSERSPROFILE");
            }
            if (base == null || base.isBlank()) {
                base = "C:\\ProgramData";
            }
            assertEquals(Path.of(base, "BeanBot", "beanbot.properties"), paths.get(0));
        } else {
            assertEquals(Path.of("/etc/beanbot/beanbot.properties"), paths.get(0));
        }
    }

    @Test
    void implicitGlobalPathLoadsWithoutConfiguration() throws Exception {
        Path global = Files.writeString(tempDir.resolve("beanbot.properties"),
                "update.checkForUpdates=false\n");
        String oldDirs = System.getProperty("netbeans.dirs");
        String oldHome = System.getProperty("netbeans.home");
        String oldExplicit = System.getProperty(PreferenceKeys.ADMIN_PREFS_PROP);
        try {
            System.clearProperty("netbeans.dirs");
            System.clearProperty("netbeans.home");
            System.clearProperty(PreferenceKeys.ADMIN_PREFS_PROP);

            AdminPrefs prefs = AdminPrefs.loadDefault(List.of(global));

            assertTrue(prefs.isManaged());
            assertFalse(prefs.isFailClosed());
            assertTrue(prefs.isLocked(PreferenceKeys.CHECK_FOR_UPDATES));
            assertEquals("false", prefs.lockedValue(PreferenceKeys.CHECK_FOR_UPDATES));
        } finally {
            restoreProperty("netbeans.dirs", oldDirs);
            restoreProperty("netbeans.home", oldHome);
            restoreProperty(PreferenceKeys.ADMIN_PREFS_PROP, oldExplicit);
        }
    }

    @Test
    void implicitGlobalPathWinsOverExplicitAndInstallFiles() throws Exception {
        Path global = Files.writeString(tempDir.resolve("global.properties"),
                "update.checkForUpdates=false\n");
        Path explicit = Files.writeString(tempDir.resolve("explicit.properties"),
                "update.checkForUpdates=true\n");
        Path installEtc = Files.createDirectories(tempDir.resolve("install").resolve("etc"));
        Files.writeString(installEtc.resolve("beanbot.properties"),
                "update.checkForUpdates=true\n");
        String oldDirs = System.getProperty("netbeans.dirs");
        String oldHome = System.getProperty("netbeans.home");
        String oldExplicit = System.getProperty(PreferenceKeys.ADMIN_PREFS_PROP);
        try {
            System.setProperty("netbeans.dirs", tempDir.resolve("install").toString());
            System.clearProperty("netbeans.home");
            System.setProperty(PreferenceKeys.ADMIN_PREFS_PROP, explicit.toString());

            AdminPrefs prefs = AdminPrefs.loadDefault(List.of(global));

            assertFalse(prefs.isFailClosed());
            assertEquals("false", prefs.lockedValue(PreferenceKeys.CHECK_FOR_UPDATES));
        } finally {
            restoreProperty("netbeans.dirs", oldDirs);
            restoreProperty("netbeans.home", oldHome);
            restoreProperty(PreferenceKeys.ADMIN_PREFS_PROP, oldExplicit);
        }
    }

    @Test
    void nonRegularGlobalPathFailsClosed() throws Exception {
        Path globalDir = Files.createDirectories(tempDir.resolve("global.properties"));
        String oldDirs = System.getProperty("netbeans.dirs");
        String oldHome = System.getProperty("netbeans.home");
        String oldExplicit = System.getProperty(PreferenceKeys.ADMIN_PREFS_PROP);
        try {
            System.clearProperty("netbeans.dirs");
            System.clearProperty("netbeans.home");
            System.clearProperty(PreferenceKeys.ADMIN_PREFS_PROP);

            assertTrue(AdminPrefs.loadDefault(List.of(globalDir)).isFailClosed());
        } finally {
            restoreProperty("netbeans.dirs", oldDirs);
            restoreProperty("netbeans.home", oldHome);
            restoreProperty(PreferenceKeys.ADMIN_PREFS_PROP, oldExplicit);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void installedSnapshotIsVisibleThroughCurrent() {
        AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.MCP_SERVER_ENABLED, "false")));

        assertTrue(AdminPrefs.current().isLocked(PreferenceKeys.MCP_SERVER_ENABLED));
        assertEquals("false", AdminPrefs.current().lockedValue(PreferenceKeys.MCP_SERVER_ENABLED));
    }
}
