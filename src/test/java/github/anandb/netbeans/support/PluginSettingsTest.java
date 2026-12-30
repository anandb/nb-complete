package github.anandb.netbeans.support;

import java.util.prefs.Preferences;

import org.junit.jupiter.api.Test;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.model.HarnessCatalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import github.anandb.netbeans.model.Harness;

class PluginSettingsTest {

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
    void testEveryCatalogHarnessHasAnInlineSection() {
        // Guards id/template drift: adding a harness without an inline conditional
        // in preamble.md (or renaming an id) must fail here.
        String template = PluginSettings.getDefaultPreamble();
        for (Harness harness : HarnessCatalog.ALL) {
            String marker = "harness = \"" + harness.id() + "\"";
            assertTrue(template.contains(marker),
                    "missing inline harness section '" + harness.id() + "' in preamble.md");
        }
    }
}
