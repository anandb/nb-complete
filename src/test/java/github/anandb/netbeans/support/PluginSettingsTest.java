package github.anandb.netbeans.support;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.HarnessCatalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginSettingsTest {

    private static final Pattern HARNESS_CONDITION =
            Pattern.compile("\\{\\{#harness_([A-Za-z0-9_]+)\\}\\}");

    @Test
    void testCopyAllItemsPreferenceDefaultsEnabledAndCanBeDisabled() throws Exception {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        // Force the node to load from the backing store before reading its
        // default: a lazy node could answer get(key, null) from an empty cache
        // and then getBoolean(key, true) after loading the stored value.
        prefs.sync();
        String previous = prefs.get(PreferenceKeys.ACTIONS_COPY_ALL_ITEMS, null);
        try {
            if (previous == null) {
                assertTrue(prefs.getBoolean(PreferenceKeys.ACTIONS_COPY_ALL_ITEMS, true));
            }
            PluginSettings.setCopyAllItemsEnabled(false);
            assertFalse(PluginSettings.isCopyAllItemsEnabled());
            assertFalse(prefs.getBoolean(PreferenceKeys.ACTIONS_COPY_ALL_ITEMS, true));
            PluginSettings.setCopyAllItemsEnabled(true);
            assertTrue(PluginSettings.isCopyAllItemsEnabled());
        } finally {
            if (previous == null) {
                prefs.remove(PreferenceKeys.ACTIONS_COPY_ALL_ITEMS);
                PluginSettings.setCopyAllItemsEnabled(true);
            } else {
                PluginSettings.setCopyAllItemsEnabled(Boolean.parseBoolean(previous));
            }
        }
    }

    @Test
    void testProjectSwitchRestartIsCapturedAtStartup() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        try {
            PluginSettings.setProjectSwitchRestartForTest(false);
            PluginSettings.setProjectSwitchRestartEnabled(false);
            assertFalse(prefs.getBoolean(PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, true),
                    "a missing key must leave the experimental feature off");
            assertFalse(PluginSettings.isProjectSwitchRestartConfigured());
            assertFalse(PluginSettings.isProjectSwitchRestartEnabled());

            // Storing the option must not change the running behaviour: it is a
            // startup setting, so the new value applies after an IDE restart.
            PluginSettings.setProjectSwitchRestartEnabled(true);
            assertTrue(PluginSettings.isProjectSwitchRestartConfigured());
            assertFalse(PluginSettings.isProjectSwitchRestartEnabled(),
                    "changing the option requires an IDE restart");

            // Simulate the next startup reading the stored value.
            PluginSettings.setProjectSwitchRestartForTest(
                    PluginSettings.isProjectSwitchRestartConfigured());
            assertTrue(PluginSettings.isProjectSwitchRestartEnabled());
        } finally {
            PluginSettings.setProjectSwitchRestartEnabled(false);
            PluginSettings.setProjectSwitchRestartForTest(false);
        }
    }

    @Test
    void testPreambleToggleRoundTrip() {
        // Assert the persisted values only: the cached accessor is updated
        // asynchronously by the PreferenceChangeListener and can briefly lag.
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        PluginSettings.setPreambleEnabled(false);
        assertFalse(prefs.getBoolean(PreferenceKeys.PREAMBLE_ENABLED, true));
        PluginSettings.setPreambleEnabled(true);
        assertTrue(prefs.getBoolean(PreferenceKeys.PREAMBLE_ENABLED, false));
    }

    @Test
    void configuredHarnessIdIsCatalogValidated() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        String previous = prefs.get(PreferenceKeys.ACP_HARNESS_ID, null);
        try {
            prefs.put(PreferenceKeys.ACP_HARNESS_ID, "claude");
            assertEquals("claude", PluginSettings.getConfiguredHarnessId());

            prefs.put(PreferenceKeys.ACP_HARNESS_ID, "../preamble");
            assertEquals("", PluginSettings.getConfiguredHarnessId(),
                    "unknown or escaping harness ids must resolve to empty");
        } finally {
            if (previous == null) {
                prefs.remove(PreferenceKeys.ACP_HARNESS_ID);
            } else {
                prefs.put(PreferenceKeys.ACP_HARNESS_ID, previous);
            }
        }
    }

    @Test
    void imageGuidelinesAreInlinedInPreambleTemplate() {
        String template = PluginSettings.getDefaultPreamble();
        assertTrue(template.contains("Images:"));
        assertTrue(template.contains("Math:"));
        assertFalse(template.contains("<#include"));
    }

    @Test
    void testAllHarnessConditionsInPreambleReferenceKnownCatalogIds() {
        // Guards against typos, duplicates, or dead harness ids (such as removed aliases) in preamble.md.
        String template = PluginSettings.getDefaultPreamble();
        Set<String> knownIds = HarnessCatalog.ALL.stream()
                .map(Harness::id)
                .collect(Collectors.toSet());
        Set<String> seen = new HashSet<>();
        Matcher matcher = HARNESS_CONDITION.matcher(template);
        while (matcher.find()) {
            String id = matcher.group(1);
            assertTrue(knownIds.contains(id), "unknown harness id '" + id + "' in preamble.md");
            assertTrue(seen.add(id), "duplicate harness section '" + id + "' in preamble.md");
        }
        assertFalse(seen.isEmpty(), "expected at least one harness-specific section in preamble.md");
    }

    @AfterEach
    void resetAdminPrefs() {
        AdminPrefs.resetForTest();
    }

    @Test
    void lockedAdminValueWinsOverPreferenceWrites() {
        boolean previous = PluginSettings.isCheckForUpdates();
        AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                PreferenceKeys.CHECK_FOR_UPDATES, "false",
                PreferenceKeys.ACP_FS_POLICY, "read_only")));
        try {
            assertTrue(PluginSettings.isLocked(PreferenceKeys.CHECK_FOR_UPDATES));
            PluginSettings.setCheckForUpdates(true);
            assertFalse(PluginSettings.isCheckForUpdates());

            PluginSettings.setAcpFsPolicy(AcpFsPolicy.ALLOW);
            assertEquals(AcpFsPolicy.READ_ONLY, PluginSettings.getAcpFsPolicy());
        } finally {
            AdminPrefs.resetForTest();
            PluginSettings.setCheckForUpdates(previous);
        }
    }

    @Test
    void harnessAllowlistClampsConfiguredIdAndGenericAcp() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        String previous = prefs.get(PreferenceKeys.ACP_HARNESS_ID, null);
        try {
            prefs.put(PreferenceKeys.ACP_HARNESS_ID, "goose");
            AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                    PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "codex,claude")));
            assertEquals("codex", PluginSettings.getConfiguredHarnessId(),
                    "clamp follows admin file order, not alphabetical order");

            prefs.put(PreferenceKeys.ACP_HARNESS_ID, HarnessCatalog.UNKNOWN.id());
            assertEquals("codex", PluginSettings.getConfiguredHarnessId(),
                    "Generic ACP is disallowed in managed mode by default");

            AdminPrefs.installForTest(AdminPrefs.ofValues(Map.of(
                    PreferenceKeys.ADMIN_HARNESS_ALLOWLIST, "codex,claude",
                    PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP, "true")));
            assertEquals("", PluginSettings.getConfiguredHarnessId(),
                    "opted-in Generic ACP keeps the unknown-harness empty id");
        } finally {
            AdminPrefs.resetForTest();
            if (previous == null) {
                prefs.remove(PreferenceKeys.ACP_HARNESS_ID);
            } else {
                prefs.put(PreferenceKeys.ACP_HARNESS_ID, previous);
            }
        }
    }
}
