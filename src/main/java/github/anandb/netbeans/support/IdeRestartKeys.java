package github.anandb.netbeans.support;

import java.util.List;

/**
 * Preferences whose stored value this IDE process reads only while starting, so a
 * change needs a restart before it takes effect. Order is the Options panel's
 * reading order and is reused for the pending-restart bar.
 */
final class IdeRestartKeys {
    private static final List<String> IDE_RESTART_KEYS = List.of(PreferenceKeys.ACP_EXECUTABLE_PATH,
            PreferenceKeys.PROCESS_ARGUMENTS, PreferenceKeys.USE_WSL, PreferenceKeys.TOOLBAR_ICON_SIZE,
            PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, PreferenceKeys.MCP_SERVER_ENABLED, PreferenceKeys.MCP_SERVER_PORT);

    private IdeRestartKeys() {
    }

    /** Restart-scoped keys in panel order. */
    static List<String> getRestartScopedKeys() {
        return IDE_RESTART_KEYS;
    }
}
