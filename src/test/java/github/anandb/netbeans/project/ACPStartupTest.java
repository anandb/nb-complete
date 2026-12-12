package github.anandb.netbeans.project;

import java.util.HashMap;
import java.util.Map;
import java.util.prefs.AbstractPreferences;
import java.util.prefs.Preferences;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.PreferenceKeys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ACPStartupTest {

    @Test
    void firstInstallArmsHelpFlashAndRecordsVersion() {
        Preferences prefs = new InMemoryPreferences();

        boolean changed = ACPStartup.recordVersionChange(prefs, prefs, "1.36.0");

        assertTrue(changed);
        assertEquals("1.36.0", prefs.get("lastVersion", ""));
        assertEquals("true", prefs.get(PreferenceKeys.HELP_FLASH_PENDING, "false"));
    }

    @Test
    void upgradeDoesNotArmHelpFlashAndClearsPendingFlag() {
        Preferences prefs = new InMemoryPreferences();
        prefs.put("lastVersion", "1.35.1");
        prefs.put(PreferenceKeys.HELP_FLASH_PENDING, "true");

        boolean changed = ACPStartup.recordVersionChange(prefs, prefs, "1.36.0");

        assertTrue(changed);
        assertEquals("1.36.0", prefs.get("lastVersion", ""));
        assertEquals("false", prefs.get(PreferenceKeys.HELP_FLASH_PENDING, ""));
    }

    @Test
    void upgradeWithoutPriorFlagLeavesHelpFlashDisabled() {
        Preferences prefs = new InMemoryPreferences();
        prefs.put("lastVersion", "1.35.1");

        boolean changed = ACPStartup.recordVersionChange(prefs, prefs, "1.36.0");

        assertTrue(changed);
        assertEquals("1.36.0", prefs.get("lastVersion", ""));
        assertEquals("false", prefs.get(PreferenceKeys.HELP_FLASH_PENDING, ""));
    }

    @Test
    void sameVersionPreservesPendingHelpFlashUntilClicked() {
        Preferences prefs = new InMemoryPreferences();
        prefs.put("lastVersion", "1.36.0");
        prefs.put(PreferenceKeys.HELP_FLASH_PENDING, "true");

        boolean changed = ACPStartup.recordVersionChange(prefs, prefs, "1.36.0");

        assertFalse(changed);
        assertEquals("true", prefs.get(PreferenceKeys.HELP_FLASH_PENDING, "false"));
    }

    @Test
    void sameVersionAfterHelpClickedStaysFalse() {
        Preferences prefs = new InMemoryPreferences();
        prefs.put("lastVersion", "1.36.0");
        prefs.put(PreferenceKeys.HELP_FLASH_PENDING, "false");

        boolean changed = ACPStartup.recordVersionChange(prefs, prefs, "1.36.0");

        assertFalse(changed);
        assertEquals("false", prefs.get(PreferenceKeys.HELP_FLASH_PENDING, "true"));
    }

    private static final class InMemoryPreferences extends AbstractPreferences {
        private final Map<String, String> values = new HashMap<>();

        InMemoryPreferences() {
            super(null, "");
        }

        @Override
        protected void putSpi(String key, String value) {
            values.put(key, value);
        }

        @Override
        protected String getSpi(String key) {
            return values.get(key);
        }

        @Override
        protected void removeSpi(String key) {
            values.remove(key);
        }

        @Override
        protected void removeNodeSpi() {
            values.clear();
        }

        @Override
        protected String[] keysSpi() {
            return values.keySet().toArray(String[]::new);
        }

        @Override
        protected String[] childrenNamesSpi() {
            return new String[0];
        }

        @Override
        protected AbstractPreferences childSpi(String name) {
            return new InMemoryPreferences();
        }

        @Override
        protected void syncSpi() {
            // In-memory store needs no sync.
        }

        @Override
        protected void flushSpi() {
            // In-memory store needs no flush.
        }
    }
}
