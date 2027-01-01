package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import java.util.prefs.Preferences;

import org.openide.util.NbPreferences;

import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Harness;

public final class PluginSettings {

    private static final String KEY_PREAMBLE = "preamble";
    public static final String KEY_CUSTOM_USER_ICON = "customUserIcon";
    private static final String KEY_SESSION_IDLE_TIMEOUT = "sessionIdleTimeout";
    private static final String KEY_MAX_MESSAGES = PreferenceKeys.MAX_MESSAGES;
    private static final int DEFAULT_SESSION_IDLE_TIMEOUT = 600;
    private static final int DEFAULT_PROCESS_WARMUP_SECONDS = 5;
    private static final int MAX_PROCESS_WARMUP_SECONDS = 600;
    private static final int DEFAULT_MAX_MESSAGES = 100;
    private static final int DEFAULT_TOOLBAR_ICON_SIZE = 24;

    /** Chat wheel speed in px per unit; the platform's units-per-notch multiplies this. */
    private static final int DEFAULT_CHAT_SCROLL_SPEED = 16;

    /** Slow, Normal, Fast, Fastest. */
    private static final int[] CHAT_SCROLL_SPEED_OPTIONS = {8, 16, 32, 48};
    private static final String DEFAULT_PREAMBLE;

    private static final boolean DEFAULT_GIT_ANNOTATIONS_FIRST_NAME = false;

    private static final Map<String, Setting<?>> SETTINGS = new LinkedHashMap<>();

    private static <T> Setting<T> register(Setting<T> setting) {
        SETTINGS.put(setting.key(), setting);
        return setting;
    }

    private static Setting<Boolean> boolSetting(String key, boolean defaultValue) {
        return register(new Setting<>(Setting.Kind.BOOLEAN, key, defaultValue, v -> v));
    }

    private static Setting<Integer> intSetting(String key, int defaultValue, UnaryOperator<Integer> normalize) {
        return register(new Setting<>(Setting.Kind.INT, key, defaultValue, normalize));
    }

    private static Setting<String> stringSetting(String key, String defaultValue) {
        return register(new Setting<>(Setting.Kind.STRING, key, defaultValue, v -> v));
    }

    private static final Setting<Integer> SESSION_IDLE_TIMEOUT = intSetting(KEY_SESSION_IDLE_TIMEOUT, DEFAULT_SESSION_IDLE_TIMEOUT, v -> v);
    private static final Setting<Integer> PROCESS_WARMUP_SECONDS = intSetting(PreferenceKeys.PROCESS_WARMUP_SECONDS,
            DEFAULT_PROCESS_WARMUP_SECONDS, v -> normalizeProcessWarmupSeconds(v));
    private static final Setting<Integer> MAX_MESSAGES = intSetting(KEY_MAX_MESSAGES, DEFAULT_MAX_MESSAGES, v -> normalizeMaxMessages(v));
    private static final Setting<Integer> TOOLBAR_ICON_SIZE = intSetting(PreferenceKeys.TOOLBAR_ICON_SIZE,
            DEFAULT_TOOLBAR_ICON_SIZE, v -> normalizeToolbarIconSize(v));
    private static final Setting<Integer> CHAT_FONT_SIZE = intSetting(PreferenceKeys.CHAT_FONT_SIZE, -1, v -> normalizeChatFontSize(v));
    private static final Setting<Integer> CHAT_SCROLL_SPEED = intSetting(PreferenceKeys.CHAT_SCROLL_SPEED,
            DEFAULT_CHAT_SCROLL_SPEED, v -> normalizeChatScrollSpeed(v));
    private static final Setting<Integer> MCP_SERVER_PORT = intSetting(PreferenceKeys.MCP_SERVER_PORT, 0, v -> Math.max(0, v));

    private static final Setting<Boolean> SORT_LINES = boolSetting(PreferenceKeys.ACTIONS_SORT_LINES, true);
    private static final Setting<Boolean> COMPACT_JSON = boolSetting(PreferenceKeys.ACTIONS_COMPACT_JSON, true);
    private static final Setting<Boolean> SEARCH_WEB = boolSetting(PreferenceKeys.ACTIONS_SEARCH_WEB, true);
    private static final Setting<Boolean> SHOW_ANNOTATIONS = boolSetting(PreferenceKeys.ACTIONS_SHOW_ANNOTATIONS, true);
    private static final Setting<Boolean> GIT_ANNOTATIONS_FIRST_NAME = boolSetting(PreferenceKeys.GIT_ANNOTATIONS_FIRST_NAME,
            DEFAULT_GIT_ANNOTATIONS_FIRST_NAME);
    private static final Setting<Boolean> VIEW_FILE_HISTORY = boolSetting(PreferenceKeys.ACTIONS_VIEW_FILE_HISTORY, true);
    private static final Setting<Boolean> STASH_DIFF = boolSetting(PreferenceKeys.ACTIONS_STASH_DIFF, true);
    private static final Setting<Boolean> QUICK_JUMP = boolSetting(PreferenceKeys.ACTIONS_QUICK_JUMP, true);
    private static final Setting<Boolean> COPY_ALL_ITEMS = boolSetting(PreferenceKeys.ACTIONS_COPY_ALL_ITEMS, true);
    private static final Setting<Boolean> AUTO_BACKUP_CHANGES = boolSetting(PreferenceKeys.AUTO_BACKUP_CHANGES, true);
    private static final Setting<Boolean> TASK_REPOSITORY_ENABLED = boolSetting(PreferenceKeys.TASK_REPOSITORY_ENABLED, true);
    private static final Setting<Boolean> PREAMBLE_ENABLED = boolSetting(PreferenceKeys.PREAMBLE_ENABLED, true);
    private static final Setting<Boolean> MCP_SERVER_ENABLED = boolSetting(PreferenceKeys.MCP_SERVER_ENABLED, true);
    private static final Setting<Boolean> MARKDOWN_PROJECT_ENABLED = boolSetting(PreferenceKeys.ACTIONS_MARKDOWN_PROJECT, true);
    private static final Setting<Boolean> DIFF_IDE_FONT = boolSetting(PreferenceKeys.DIFF_IDE_FONT, false);
    private static final Setting<Boolean> AI_COMMIT_MESSAGE = boolSetting(PreferenceKeys.AI_COMMIT_MESSAGE, true);
    private static final Setting<Boolean> SHOW_HIDDEN_SESSIONS = boolSetting(PreferenceKeys.SHOW_HIDDEN_SESSIONS, false);
    private static final Setting<Boolean> KEEP_OLDER_MESSAGES = boolSetting(PreferenceKeys.KEEP_OLDER_MESSAGES, false);
    private static final Setting<Boolean> ECHO_USER_INPUT = boolSetting(PreferenceKeys.ECHO_USER_INPUT, true);
    private static final Setting<Boolean> COMBINE_TOOL_THOUGHT = boolSetting(PreferenceKeys.COMBINE_TOOL_THOUGHT, true);
    private static final Setting<Boolean> CHECK_FOR_UPDATES = boolSetting(PreferenceKeys.CHECK_FOR_UPDATES, true);
    private static final Setting<Boolean> USE_WSL = boolSetting(PreferenceKeys.USE_WSL, false);

    private static final Setting<String> USER_BUBBLE_LIGHT = stringSetting(PreferenceKeys.USER_BUBBLE_LIGHT, "");
    private static final Setting<String> USER_BUBBLE_DARK = stringSetting(PreferenceKeys.USER_BUBBLE_DARK, "");
    private static final Setting<String> ASSISTANT_BUBBLE_LIGHT = stringSetting(PreferenceKeys.ASSISTANT_BUBBLE_LIGHT, "");
    private static final Setting<String> ASSISTANT_BUBBLE_DARK = stringSetting(PreferenceKeys.ASSISTANT_BUBBLE_DARK, "");
    private static final Setting<String> CHAT_BACKGROUND_LIGHT = stringSetting(PreferenceKeys.CHAT_BACKGROUND_LIGHT, "");
    private static final Setting<String> CHAT_BACKGROUND_DARK = stringSetting(PreferenceKeys.CHAT_BACKGROUND_DARK, "");
    private static final Setting<String> CHAT_FONT_FAMILY = stringSetting(PreferenceKeys.CHAT_FONT_FAMILY, "");
    private static final Setting<String> MESSAGE_SAVE_DIRECTORY = stringSetting(PreferenceKeys.MESSAGE_SAVE_DIRECTORY, "");
    private static final Setting<String> WIRE_LOG_PATH = stringSetting(PreferenceKeys.WIRE_LOG_PATH, "");
    private static final Setting<String> RUN_COMMAND_ALLOWLIST = stringSetting(PreferenceKeys.RUN_COMMAND_ALLOWLIST, "");
    private static final Setting<String> RUN_COMMAND_DENYLIST = stringSetting(PreferenceKeys.RUN_COMMAND_DENYLIST, "");
    private static final Setting<Boolean> COVERAGE_FILTER_ENABLED =
            boolSetting(PreferenceKeys.ACTIONS_COVERAGE_FILTER, true);
    private static final Setting<String> COVERAGE_FILTER_TEXT = stringSetting(PreferenceKeys.COVERAGE_FILTER_TEXT, "");
    private static final Setting<AcpFsPolicy> ACP_FS_POLICY = register(new Setting<>(Setting.Kind.POLICY,
            PreferenceKeys.ACP_FS_POLICY, AcpFsPolicy.DEFAULT, v -> v != null ? v : AcpFsPolicy.DEFAULT));

    /**
     * Effective project-switch rebind toggle, captured at startup. Changing the
     * option requires an IDE restart, so the preference listener deliberately
     * does not update it. Defaults to false.
     */
    private static volatile boolean projectSwitchRestartEnabled = false;

    private static final PreferenceChangeListener listener = PluginSettings::onPreferenceChanged;

    static {
        DEFAULT_PREAMBLE = nullToEmpty(AgentUtils.readResource("preamble.md"));

        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        SETTINGS.values().forEach(Setting::reload);
        projectSwitchRestartEnabled = prefs.getBoolean(PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, false);
        prefs.addPreferenceChangeListener(listener);
    }

    private PluginSettings() {
    }

    /** Returns the default preamble loaded from the bundled resources. */
    public static String getDefaultPreamble() {
        return DEFAULT_PREAMBLE;
    }

    /** True when {@code key} is locked by the enterprise admin prefs file. */
    public static boolean isLocked(String key) {
        return AdminPrefs.current().isLocked(key);
    }

    /**
     * Catalog id of the selected harness, or "" when unknown. Read live so a
     * switch applies immediately. Under an admin allowlist, an id outside the
     * list (including Generic ACP when it is not permitted) clamps to the
     * first allowed id; nothing is written back.
     */
    public static String getConfiguredHarnessId() {
        String id = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.ACP_HARNESS_ID, null);
        Harness harness = HarnessCatalog.byId(id);
        AdminPrefs admin = AdminPrefs.current();
        Set<String> allowlist = admin.harnessAllowlist();
        if (allowlist != null) {
            if (harness == HarnessCatalog.UNKNOWN) {
                return admin.isGenericAcpAllowed() ? "" : firstAllowed(allowlist);
            }
            return allowlist.contains(harness.id()) ? harness.id() : firstAllowed(allowlist);
        }
        return harness == HarnessCatalog.UNKNOWN ? "" : harness.id();
    }

    /** First admin-listed harness id in file order, skipping Generic ACP; "" when none. */
    private static String firstAllowed(Set<String> allowlist) {
        for (String id : allowlist) {
            if (!HarnessCatalog.UNKNOWN.id().equals(id)) {
                return id;
            }
        }
        return "";
    }

    /** Stores the configured executable path; no-op when admin-locked. */
    public static void setExecutablePath(String path) {
        if (isExecutablePathLocked()) {
            return;
        }
        prefs().put(PreferenceKeys.ACP_EXECUTABLE_PATH, nullToEmpty(path));
    }

    /** Stores extra harness launch arguments; no-op when admin-locked. */
    public static void setProcessArguments(String arguments) {
        if (isProcessArgumentsLocked()) {
            return;
        }
        prefs().put(PreferenceKeys.PROCESS_ARGUMENTS, nullToEmpty(arguments));
    }

    /**
     * Stores the selected harness id. Under an admin allowlist a disallowed
     * id (or Generic ACP when not permitted) is stored as its clamped
     * effective value instead, so persistence cannot resurrect it later.
     */
    public static void setConfiguredHarnessId(String id) {
        String value = nullToEmpty(id);
        AdminPrefs admin = AdminPrefs.current();
        Set<String> allowlist = admin.harnessAllowlist();
        if (allowlist != null) {
            Harness harness = HarnessCatalog.byId(value);
            boolean allowed = harness == HarnessCatalog.UNKNOWN
                    ? admin.isGenericAcpAllowed() : allowlist.contains(harness.id());
            if (!allowed) {
                value = firstAllowed(allowlist);
            }
        }
        prefs().put(PreferenceKeys.ACP_HARNESS_ID, value);
    }

    /** Stores the harness display name paired with {@link #setConfiguredHarnessId(String)}. */
    public static void setConfiguredHarnessDisplayName(String displayName) {
        prefs().put(PreferenceKeys.ACP_HARNESS_DISPLAY_NAME, nullToEmpty(displayName));
    }

    /** Display name paired with {@link #getConfiguredHarnessId()}; catalog name wins under an allowlist. */
    public static String getConfiguredHarnessDisplayName() {
        String id = getConfiguredHarnessId();
        if (!id.isEmpty()) {
            Harness harness = HarnessCatalog.byId(id);
            if (harness != HarnessCatalog.UNKNOWN) {
                return harness.displayName();
            }
        }
        return nullToEmpty(NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.ACP_HARNESS_DISPLAY_NAME, ""));
    }

    /** Configured harness executable path, admin-locked when present; {@code null} means auto-resolve. */
    public static String getExecutablePath() {
        String locked = AdminPrefs.current().lockedValue(PreferenceKeys.ACP_EXECUTABLE_PATH);
        if (locked != null) {
            return locked;
        }
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.ACP_EXECUTABLE_PATH, null);
    }

    public static boolean isExecutablePathLocked() {
        return isLocked(PreferenceKeys.ACP_EXECUTABLE_PATH);
    }

    /** Extra harness launch arguments, admin-locked when present; default {@code "acp"}. */
    public static String getProcessArguments() {
        String locked = AdminPrefs.current().lockedValue(PreferenceKeys.PROCESS_ARGUMENTS);
        if (locked != null) {
            return locked;
        }
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.PROCESS_ARGUMENTS, "acp");
    }

    public static boolean isProcessArgumentsLocked() {
        return isLocked(PreferenceKeys.PROCESS_ARGUMENTS);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Legacy stored preamble, read only once for migration to the userdir template. */
    public static String getLegacyPreamblePreference() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).get(KEY_PREAMBLE, null);
    }

    /** Clears the legacy stored preamble after migration so it cannot regenerate the template. */
    public static void clearLegacyPreamblePreference() {
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).remove(KEY_PREAMBLE);
    }

    /** Legacy stored extra MCP servers, read only for migration to {@code mcp_over_acp.json}. */
    public static String getLegacyExtraMcpServersPreference() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).get(PreferenceKeys.MCP_SERVER_EXTRA, null);
    }

    /** Clears the legacy extra MCP servers preference after migration to the userdir file. */
    public static void clearLegacyExtraMcpServersPreference() {
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).remove(PreferenceKeys.MCP_SERVER_EXTRA);
    }

    public static String getCustomUserIcon() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).get(KEY_CUSTOM_USER_ICON, "");
    }

    public static void setCustomUserIcon(String path) {
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).put(KEY_CUSTOM_USER_ICON, path == null ? "" : path);
    }

    public static int getSessionIdleTimeout() {
        return SESSION_IDLE_TIMEOUT.get();
    }

    public static void setSessionIdleTimeout(int seconds) {
        SESSION_IDLE_TIMEOUT.set(seconds);
    }

    /** Seconds to wait after spawning the agent process before the initialize handshake. */
    public static int getProcessWarmupSeconds() {
        return PROCESS_WARMUP_SECONDS.get();
    }

    public static void setProcessWarmupSeconds(int seconds) {
        PROCESS_WARMUP_SECONDS.setNormalized(seconds);
    }

    /** Negative values fall back to the default; values above the cap are clamped. */
    private static int normalizeProcessWarmupSeconds(int value) {
        if (value < 0) {
            return DEFAULT_PROCESS_WARMUP_SECONDS;
        }
        return Math.min(value, MAX_PROCESS_WARMUP_SECONDS);
    }

    /** Clamp shared by the listener and {@link #setMaxMessages(int)}. */
    private static int normalizeMaxMessages(int value) {
        return value < 0 ? DEFAULT_MAX_MESSAGES : value;
    }

    /** Accepted sizes shared by the listener and {@link #setToolbarIconSize(int)}. */
    private static int normalizeToolbarIconSize(int value) {
        return (value == 16 || value == 24 || value == 28 || value == 32 || value == 48) ? value : DEFAULT_TOOLBAR_ICON_SIZE;
    }

    /** Any negative size means "inherited from the theme". */
    private static int normalizeChatFontSize(int value) {
        return value < 0 ? -1 : value;
    }

    /** Only the offered speed presets are stored; anything else falls back to Normal. */
    private static int normalizeChatScrollSpeed(int value) {
        for (int option : CHAT_SCROLL_SPEED_OPTIONS) {
            if (option == value) {
                return value;
            }
        }
        return DEFAULT_CHAT_SCROLL_SPEED;
    }

    private static Preferences prefs() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
    }

    private static void onPreferenceChanged(PreferenceChangeEvent evt) {
        // Re-read the stored value instead of trusting the event payload: events are
        // delivered asynchronously on the JDK's preference dispatcher, so a queued event
        // can arrive after a newer write and would otherwise revert the cache.
        Setting<?> setting = SETTINGS.get(evt.getKey());
        if (setting != null) {
            setting.reload();
        }
        // PROJECT_SWITCH_RESTART_ENABLED is intentionally not registered: it is read once
        // at startup, so a change takes effect only after an IDE restart.
    }

    /** Whether auto backup of uncommitted changes is enabled on turn start. */
    public static boolean isAutoBackupChanges() {
        return AUTO_BACKUP_CHANGES.get();
    }

    public static void setAutoBackupChanges(boolean enabled) {
        AUTO_BACKUP_CHANGES.set(enabled);
    }

    /** Folder the assistant-bubble Save button writes to; empty disables the button. */
    public static String getMessageSaveDirectory() {
        return MESSAGE_SAVE_DIRECTORY.get();
    }

    public static void setMessageSaveDirectory(String directory) {
        String value = directory == null ? "" : directory.trim();
        if (!value.equals(MESSAGE_SAVE_DIRECTORY.get())) {
            MESSAGE_SAVE_DIRECTORY.set(value);
        }
    }

    /** Path locating the wire log; empty falls through to the ACP_WIRE_LOG property/env. */
    public static String getWireLogPath() {
        return WIRE_LOG_PATH.get();
    }

    public static void setWireLogPath(String path) {
        String value = path == null ? "" : path.trim();
        if (!value.equals(WIRE_LOG_PATH.get())) {
            WIRE_LOG_PATH.set(value);
        }
    }

    /** Max visible message bubbles before older ones are trimmed. 0 = unlimited. */
    public static int getMaxMessages() {
        return MAX_MESSAGES.get();
    }

    public static void setMaxMessages(int count) {
        MAX_MESSAGES.set(count);
    }

    /** Toolbar icon size: 24 (small), 28 (medium), 32 (large). */
    public static int getToolbarIconSize() {
        return TOOLBAR_ICON_SIZE.get();
    }

    /**
     * Chat font size in px. Returns -1 if inherited from theme.
     * The effective size is computed as: (size == -1) ? ThemeManager.getFont().getSize() - 2 : size.
     */
    public static int getChatFontSize() {
        return CHAT_FONT_SIZE.get();
    }

    public static void setChatFontSize(int size) {
        CHAT_FONT_SIZE.set(size);
    }

    /** Chat wheel speed in px per wheel unit; see {@link #getChatScrollSpeedOptions()}. */
    public static int getChatScrollSpeed() {
        return CHAT_SCROLL_SPEED.get();
    }

    public static void setChatScrollSpeed(int speed) {
        CHAT_SCROLL_SPEED.set(speed);
    }

    /** The selectable speeds, in px per wheel unit: Slow, Normal, Fast, Fastest. */
    public static int[] getChatScrollSpeedOptions() {
        return CHAT_SCROLL_SPEED_OPTIONS.clone();
    }

    public static void setToolbarIconSize(int size) {
        TOOLBAR_ICON_SIZE.set(size);
    }

    /** Whether the Sort Lines editor context menu actions are enabled. */
    public static boolean isSortLinesEnabled() {
        return SORT_LINES.get();
    }

    public static void setSortLinesEnabled(boolean enabled) {
        SORT_LINES.set(enabled);
    }

    /** Whether the Minify JSON editor context menu action is enabled. */
    public static boolean isCompactJsonEnabled() {
        return COMPACT_JSON.get();
    }

    public static void setCompactJsonEnabled(boolean enabled) {
        COMPACT_JSON.set(enabled);
    }

    /** Whether the Search Web editor context menu action is enabled. */
    public static boolean isSearchWebEnabled() {
        return SEARCH_WEB.get();
    }

    public static void setSearchWebEnabled(boolean enabled) {
        SEARCH_WEB.set(enabled);
    }

    /** Whether the Toggle Annotations editor context menu action is enabled. */
    public static boolean isShowAnnotationsEnabled() {
        return SHOW_ANNOTATIONS.get();
    }

    public static void setShowAnnotationsEnabled(boolean enabled) {
        SHOW_ANNOTATIONS.set(enabled);
    }

    /** Whether git blame annotations show the author's first name (off by default). */
    public static boolean isGitAnnotationsFirstName() {
        return GIT_ANNOTATIONS_FIRST_NAME.get();
    }

    public static void setGitAnnotationsFirstName(boolean enabled) {
        GIT_ANNOTATIONS_FIRST_NAME.set(enabled);
    }

    /** Whether AI commit message generation is injected into Git and Mercurial commit dialogs. */
    public static boolean isAiCommitMessageEnabled() {
        return AI_COMMIT_MESSAGE.get();
    }

    public static void setAiCommitMessageEnabled(boolean enabled) {
        AI_COMMIT_MESSAGE.set(enabled);
    }

    /** Whether the Code Coverage report filter feature is enabled. */
    public static boolean isCoverageFilterEnabled() {
        return COVERAGE_FILTER_ENABLED.get();
    }

    public static void setCoverageFilterEnabled(boolean enabled) {
        COVERAGE_FILTER_ENABLED.set(enabled);
    }

    /** The persisted Code Coverage report filter text; empty means no filter. */
    public static String getCoverageFilterText() {
        String text = COVERAGE_FILTER_TEXT.get();
        return text == null ? "" : text;
    }

    /** Persists the Code Coverage report filter text exactly as entered (case sensitive). */
    public static void setCoverageFilterText(String text) {
        COVERAGE_FILTER_TEXT.set(text == null ? "" : text);
    }

    /** Whether the View File History editor context menu action is enabled. */
    public static boolean isViewFileHistoryEnabled() {
        return VIEW_FILE_HISTORY.get();
    }

    public static void setViewFileHistoryEnabled(boolean enabled) {
        VIEW_FILE_HISTORY.set(enabled);
    }

    /** Whether the Stash Diff toolbar button and action are enabled. */
    public static boolean isStashDiffEnabled() {
        return STASH_DIFF.get();
    }

    public static void setStashDiffEnabled(boolean enabled) {
        STASH_DIFF.set(enabled);
    }

    /** Whether the Quick Jump (Go To File) action is enabled. */
    public static boolean isQuickJumpEnabled() {
        return QUICK_JUMP.get();
    }

    public static void setQuickJumpEnabled(boolean enabled) {
        QUICK_JUMP.set(enabled);
    }

    /** Whether the NetBeans Action Items window has its Copy All toolbar button. */
    public static boolean isCopyAllItemsEnabled() {
        return COPY_ALL_ITEMS.get();
    }

    public static void setCopyAllItemsEnabled(boolean enabled) {
        COPY_ALL_ITEMS.set(enabled);
    }

    /** Whether the TaskRepository (todo.txt) feature is enabled. */
    public static boolean isTaskRepositoryEnabled() {
        return TASK_REPOSITORY_ENABLED.get();
    }

    public static void setTaskRepositoryEnabled(boolean enabled) {
        TASK_REPOSITORY_ENABLED.set(enabled);
    }

    /** Raw comma/space-separated allowlist for {@code run_command}; empty means unrestricted. */
    public static String getRunCommandAllowlist() {
        return RUN_COMMAND_ALLOWLIST.get();
    }

    public static void setRunCommandAllowlist(String allowlist) {
        RUN_COMMAND_ALLOWLIST.set(nullToEmpty(allowlist).trim());
    }

    /** Raw comma/space-separated denylist for {@code run_command}. */
    public static String getRunCommandDenylist() {
        return RUN_COMMAND_DENYLIST.get();
    }

    public static void setRunCommandDenylist(String denylist) {
        RUN_COMMAND_DENYLIST.set(nullToEmpty(denylist).trim());
    }

    /** The ACP file-access policy (allow, read-only or deny); all modes are project-confined. */
    public static AcpFsPolicy getAcpFsPolicy() {
        return ACP_FS_POLICY.get();
    }

    public static void setAcpFsPolicy(AcpFsPolicy policy) {
        ACP_FS_POLICY.setNormalized(policy);
    }

    /** Whether the user-editable session preamble is sent at turn start. */
    public static boolean isPreambleEnabled() {
        return PREAMBLE_ENABLED.get();
    }

    public static void setPreambleEnabled(boolean enabled) {
        PREAMBLE_ENABLED.set(enabled);
    }

    /** Whether the embedded MCP server is enabled. */
    public static boolean isMcpServerEnabled() {
        return MCP_SERVER_ENABLED.get();
    }

    public static void setMcpServerEnabled(boolean enabled) {
        MCP_SERVER_ENABLED.set(enabled);
    }

    /**
     * Internal MCP server HTTP port. Returns 0 (default) to pick a random
     * free port at startup; a positive value binds the embedded server to
     * that fixed port.
     */
    public static int getMcpServerPort() {
        return MCP_SERVER_PORT.get();
    }

    public static void setMcpServerPort(int port) {
        MCP_SERVER_PORT.setNormalized(port);
    }

    /**
     * Raw ACP {@code mcpServers} JSON supplied by the user, stored in the userdir file
     * {@code beanbot/mcp_over_acp.json} ({@link McpServersStore}), not in preferences.
     * Parsing and validation live in {@link ExtraMcpServers}.
     */
    public static String getExtraMcpServers() {
        return McpServersStore.load();
    }

    public static void setExtraMcpServers(String json) {
        McpServersStore.save(json);
    }

    /** Whether the Markdown project type is enabled (default true). */
    public static boolean isMarkdownProjectEnabled() {
        return MARKDOWN_PROJECT_ENABLED.get();
    }

    public static void setMarkdownProjectEnabled(boolean enabled) {
        MARKDOWN_PROJECT_ENABLED.set(enabled);
    }

    /** Whether the IDE's own diff windows take the plugin's smaller diff font. */
    public static boolean isDiffIdeFontEnabled() {
        return DIFF_IDE_FONT.get();
    }

    public static void setDiffIdeFontEnabled(boolean enabled) {
        DIFF_IDE_FONT.set(enabled);
    }

    /** User bubble background ({@code #rrggbb}) for the light theme; empty keeps the theme colour. */
    public static String getUserBubbleBackgroundLight() {
        return USER_BUBBLE_LIGHT.get();
    }

    public static void setUserBubbleBackgroundLight(String color) {
        USER_BUBBLE_LIGHT.set(nullToEmpty(color).trim());
    }

    /** User bubble background ({@code #rrggbb}) for the dark theme; empty keeps the theme colour. */
    public static String getUserBubbleBackgroundDark() {
        return USER_BUBBLE_DARK.get();
    }

    public static void setUserBubbleBackgroundDark(String color) {
        USER_BUBBLE_DARK.set(nullToEmpty(color).trim());
    }

    /** Assistant bubble background ({@code #rrggbb}) for the light theme; empty keeps the theme colour. */
    public static String getAssistantBubbleBackgroundLight() {
        return ASSISTANT_BUBBLE_LIGHT.get();
    }

    public static void setAssistantBubbleBackgroundLight(String color) {
        ASSISTANT_BUBBLE_LIGHT.set(nullToEmpty(color).trim());
    }

    /** Assistant bubble background ({@code #rrggbb}) for the dark theme; empty keeps the theme colour. */
    public static String getAssistantBubbleBackgroundDark() {
        return ASSISTANT_BUBBLE_DARK.get();
    }

    public static void setAssistantBubbleBackgroundDark(String color) {
        ASSISTANT_BUBBLE_DARK.set(nullToEmpty(color).trim());
    }

    /** Sunken background override ({@code #rrggbb}) for the light theme; empty keeps the theme. */
    public static String getChatBackgroundLight() {
        return CHAT_BACKGROUND_LIGHT.get();
    }

    public static void setChatBackgroundLight(String color) {
        CHAT_BACKGROUND_LIGHT.set(nullToEmpty(color).trim());
    }

    /** Sunken background override ({@code #rrggbb}) for the dark theme; empty keeps the theme. */
    public static String getChatBackgroundDark() {
        return CHAT_BACKGROUND_DARK.get();
    }

    public static void setChatBackgroundDark(String color) {
        CHAT_BACKGROUND_DARK.set(nullToEmpty(color).trim());
    }

    /** Chat font family for all chat text; empty keeps the LAF / system-property choice. */
    public static String getChatFontFamily() {
        return CHAT_FONT_FAMILY.get();
    }

    public static void setChatFontFamily(String family) {
        CHAT_FONT_FAMILY.set(nullToEmpty(family).trim());
    }

    /** Whether to show hidden sessions in the session list. */
    public static boolean isShowHiddenSessions() {
        return SHOW_HIDDEN_SESSIONS.get();
    }

    public static void setShowHiddenSessions(boolean show) {
        SHOW_HIDDEN_SESSIONS.set(show);
    }

    /** Whether to keep older messages instead of trimming. */
    public static boolean isKeepOlderMessages() {
        return KEEP_OLDER_MESSAGES.get();
    }

    public static void setKeepOlderMessages(boolean keep) {
        KEEP_OLDER_MESSAGES.set(keep);
    }

    /** Whether to echo user input locally before server confirms. */
    public static boolean isEchoUserInput() {
        return ECHO_USER_INPUT.get();
    }

    public static void setEchoUserInput(boolean enabled) {
        ECHO_USER_INPUT.set(enabled);
    }

    /** Whether to combine adjacent tool + thought bubbles into one activity panel. */
    public static boolean isCombineToolThoughtEnabled() {
        return COMBINE_TOOL_THOUGHT.get();
    }

    public static void setCombineToolThoughtEnabled(boolean enabled) {
        COMBINE_TOOL_THOUGHT.set(enabled);
    }

    /** Whether to check for updates on startup. */
    public static boolean isCheckForUpdates() {
        return CHECK_FOR_UPDATES.get();
    }

    public static void setCheckForUpdates(boolean enabled) {
        CHECK_FOR_UPDATES.set(enabled);
    }

    /** Whether to use WSL when available (Windows only). */
    public static boolean isUseWsl() {
        return USE_WSL.get();
    }

    public static void setUseWsl(boolean enabled) {
        USE_WSL.set(enabled);
    }

    /**
     * Whether switching a session to another project restarts the ACP server so its
     * working directory follows the session (experimental, disabled by default).
     *
     * <p>The effective value is captured at startup; changing the option in the
     * Options dialog requires an IDE restart to take effect.</p>
     */
    public static boolean isProjectSwitchRestartEnabled() {
        return projectSwitchRestartEnabled;
    }

    /** The stored option value, which may differ from the effective value until restart. */
    public static boolean isProjectSwitchRestartConfigured() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).getBoolean(PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, false);
    }

    /** Persists the option; the effective value changes only after an IDE restart. */
    public static void setProjectSwitchRestartEnabled(boolean enabled) {
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).putBoolean(PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, enabled);
    }

    /** Test seam: simulate the value captured by an IDE restart, without touching preferences. */
    public static void setProjectSwitchRestartForTest(boolean enabled) {
        projectSwitchRestartEnabled = enabled;
    }

    private static final String DEFAULT_PROCESS_ARGUMENTS = "acp";

    /**
     * Records the value of every restart-scoped preference this IDE process started
     * with. Called once from {@code @OnStart}: without a snapshot every option looks
     * like a pending restart, and reverting a change could never clear the marker.
     */
    public static void refreshEffectiveSnapshot() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        for (String key : IdeRestartKeys.getRestartScopedKeys()) {
            prefs.put(PreferenceKeys.EFFECTIVE_SNAPSHOT + key, snapshotValue(prefs, key));
        }
    }

    /**
     * Whether {@code key} was changed since this IDE started and therefore still needs
     * a restart. Compares values, not flags, so reverting a change clears the marker.
     */
    public static boolean isRestartPending(String key) {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        String snapshot = prefs.get(PreferenceKeys.EFFECTIVE_SNAPSHOT + key, null);
        return snapshot != null && !snapshot.equals(snapshotValue(prefs, key));
    }

    /** Restart-scoped keys changed since this IDE started, in panel order. */
    public static List<String> getAllPendingRestartKeys() {
        List<String> keys = IdeRestartKeys.getRestartScopedKeys();
        List<String> pending = new ArrayList<>(keys.size());
        for (String key : keys) {
            if (isRestartPending(key)) {
                pending.add(key);
            }
        }
        return pending;
    }

    /** Canonical string form of a preference value, independent of its stored type. */
    private static String snapshotValue(Preferences prefs, String key) {
        return switch (key) {
            case PreferenceKeys.ACP_EXECUTABLE_PATH -> prefs.get(key, "");
            case PreferenceKeys.PROCESS_ARGUMENTS -> prefs.get(key, DEFAULT_PROCESS_ARGUMENTS);
            case PreferenceKeys.USE_WSL -> String.valueOf(prefs.getBoolean(key, false));
            case PreferenceKeys.TOOLBAR_ICON_SIZE -> String.valueOf(prefs.getInt(key, DEFAULT_TOOLBAR_ICON_SIZE));
            case PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED -> String.valueOf(prefs.getBoolean(key, false));
            case PreferenceKeys.MCP_SERVER_ENABLED -> String.valueOf(prefs.getBoolean(key, true));
            case PreferenceKeys.MCP_SERVER_PORT -> String.valueOf(prefs.getInt(key, 0));
            default -> throw new IllegalArgumentException("Not a restart-scoped preference: " + key);
        };
    }
}
