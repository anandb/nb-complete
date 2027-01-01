package github.anandb.netbeans.support;

/**
 * Central location for NbPreferences module anchor and preference keys.
 * Replaces the upward dependency on ACPOptionsPanel as a classloader anchor.
 */
public final class PreferenceKeys {

    private PreferenceKeys() {}

    /**
     * The class used as the NbPreferences module anchor.
     * This replaces NbPreferences.forModule(ACPOptionsPanel.class) calls
     * that created an upward dependency from manager/ to ui/.
     */
    public static final Class<?> MODULE_ANCHOR = PreferenceKeys.class;

    // Preference keys (must match what ACPOptionsPanel uses)
    public static final String ACP_EXECUTABLE_PATH = "acpExecutablePath";
    public static final String PROCESS_ARGUMENTS = "processArguments";

    /** Seconds to wait after spawning the agent process before the initialize handshake. */
    public static final String PROCESS_WARMUP_SECONDS = "processWarmupSeconds";
    public static final String ACP_HARNESS_ID = "acpHarnessId";
    public static final String ACP_HARNESS_DISPLAY_NAME = "acpHarnessDisplayName";

    /** Max visible message bubbles before older ones are trimmed (0 = unlimited). */
    public static final String MAX_MESSAGES = "maxMessages";

    /** Echo the user's message locally before the server confirms. */
    public static final String ECHO_USER_INPUT = "echoUserInput";

    /** Merge adjacent tool-call + thought bubbles into one activity panel. */
    public static final String COMBINE_TOOL_THOUGHT = "combineToolThought";

    // Input history keys
    public static final String INPUT_HISTORY_COUNT = "inputHistory.count";

    public static final String INPUT_HISTORY_PREFIX = "inputHistory.";

    public static final String AUTO_BACKUP_CHANGES = "behavior.autoBackupChanges";

    /** Folder the assistant-bubble Save button writes to; empty disables the button. */
    public static final String MESSAGE_SAVE_DIRECTORY = "behavior.messageSaveDirectory";

    /** Toolbar icon size: 24 (small), 28 (medium), 32 (large). */
    public static final String TOOLBAR_ICON_SIZE = "toolbarIconSize";

    /** Chat font size in px. -1 = inherited from theme. */
    public static final String CHAT_FONT_SIZE = "chatFontSize";

    /** Wheel scroll speed for the chat thread, in px per wheel unit. */
    public static final String CHAT_SCROLL_SPEED = "chatScrollSpeed";

    // Toolbar button visibility keys
    public static final String TOOLBAR_ARCHIVE = "toolbar.archive";
    public static final String TOOLBAR_NEW_SESSION = "toolbar.newSession";
    public static final String TOOLBAR_RENAME_SESSION = "toolbar.renameSession";
    public static final String TOOLBAR_RELOAD = "toolbar.reload";
    public static final String TOOLBAR_KEEP = "toolbar.keep";
    public static final String TOOLBAR_EXPAND_COLLAPSE = "toolbar.expandCollapse";
    public static final String TOOLBAR_FILTER = "toolbar.filter";
    public static final String TOOLBAR_EXPORT = "toolbar.export";
    public static final String TOOLBAR_RESTART = "toolbar.restart";

    // Update checker preference keys
    public static final String DEFAULT_UPDATE_URL =
            "https://repo1.maven.org/maven2/io/github/anandb/beanbot/maven-metadata.xml";
    public static final String NEXT_UPDATE_CHECK_TIME = "update.nextCheckTime";
    public static final String SKIPPED_UPDATE_VERSION = "update.skippedVersion";
    public static final String CHECK_FOR_UPDATES = "update.checkForUpdates";

    /**
     * System property ({@code -D}) overriding the update metadata URL. Defaults to
     * {@link #DEFAULT_UPDATE_URL} (the artifact's Maven Central
     * {@code maven-metadata.xml}), so a fork or a self-hosted deployment can point
     * at its own {@code maven-metadata.xml}.
     */
    public static final String UPDATE_URL_PROP = "beanbot.update.url";

    /**
     * System property ({@code -D}) setting a custom user-guide URL. Used only when the
     * bundled guide cannot be opened; unset means no remote fallback.
     */
    public static final String USER_GUIDE_URL_PROP = "beanbot.user.guide.url";

    /** System property ({@code -D}) for the update download base; see {@code AppLinks}. */
    public static final String UPDATE_NBM_BASE_PROP = "beanbot.nbm.base";

    /** System property ({@code -D}) for the release-notes base; see {@code AppLinks}. */
    public static final String RELEASES_BASE_PROP = "beanbot.releases.base";

    /** System property ({@code -D}) for the changelog URL; see {@code AppLinks}. */
    public static final String CHANGELOG_URL_PROP = "beanbot.changelog.url";

    /** System property ({@code -D}) for the raw changelog URL; see {@code AppLinks}. */
    public static final String RAW_CHANGELOG_URL_PROP = "beanbot.changelog.raw.url";

    /** System property ({@code -D}) for the support-funding link; see {@code AppLinks}. */
    public static final String SUPPORT_URL_PROP = "beanbot.support.url";

    /** System property ({@code -D}) for the issue-tracker link; see {@code AppLinks}. */
    public static final String ISSUES_URL_PROP = "beanbot.issues.url";

    /** System property ({@code -D}) for the project-home link; see {@code AppLinks}. */
    public static final String PROJECT_URL_PROP = "beanbot.project.url";

    /** System property ({@code -D}) pointing at the admin enterprise prefs file. */
    public static final String ADMIN_PREFS_PROP = "beanbot.admin.prefs";

    /** Admin-only key: comma-separated harness ids the user may select. */
    public static final String ADMIN_HARNESS_ALLOWLIST = "beanbot.harness.allowlist";

    /** Admin-only key: whether the Generic ACP (`unknown`) harness may be selected. */
    public static final String ADMIN_ALLOW_GENERIC_ACP = "beanbot.harness.allowGenericAcp";

    /** Admin-only key: whether session break mode (auto-allow permissions) may be armed. */
    public static final String ADMIN_BREAK_MODE_ENABLED = "beanbot.permissions.breakMode.enabled";

    /** Set to "true" on first install, cleared when the user clicks the help button or on upgrade. */
    public static final String HELP_FLASH_PENDING = "helpFlashPending";

    // Actions toggle keys (enabled by default)
    public static final String ACTIONS_SORT_LINES = "actions.sortLines";
    public static final String ACTIONS_COMPACT_JSON = "actions.compactJson";
    public static final String ACTIONS_SEARCH_WEB = "actions.searchWeb";
    public static final String ACTIONS_SHOW_ANNOTATIONS = "actions.showAnnotations";
    public static final String ACTIONS_VIEW_FILE_HISTORY = "actions.viewFileHistory";
    public static final String ACTIONS_STASH_DIFF = "actions.stashDiff";
    public static final String ACTIONS_QUICK_JUMP = "actions.quickJump";
    public static final String ACTIONS_COPY_ALL_ITEMS = "actions.copyAllItems";

    /** Whether git blame annotations show the commit author's first name instead of the email user name. */
    public static final String GIT_ANNOTATIONS_FIRST_NAME = "git.annotationsFirstName";

    /** Whether the Markdown project type factory is enabled (enabled by default). */
    public static final String ACTIONS_MARKDOWN_PROJECT = "actions.markdownProject";

    /** Whether the IDE's own diff windows take the plugin's smaller diff font (enabled by default). */
    public static final String DIFF_IDE_FONT = "diff.ideFont";

    /** Whether AI commit message generation is injected into Git and Mercurial commit dialogs (enabled by default). */
    public static final String AI_COMMIT_MESSAGE = "actions.aiCommitMessage";

    /** Whether the Code Coverage report filter feature is enabled (enabled by default). */
    public static final String ACTIONS_COVERAGE_FILTER = "actions.coverageFilter";

    /** Fully-qualified-name filter applied to Code Coverage report rows; empty means no filter. */
    public static final String COVERAGE_FILTER_TEXT = "coverageFilterText";

    /** Bubble colours and chat font family; empty means "use the theme / system property". */
    public static final String USER_BUBBLE_LIGHT = "appearance.userBubbleLight";
    public static final String USER_BUBBLE_DARK = "appearance.userBubbleDark";
    public static final String ASSISTANT_BUBBLE_LIGHT = "appearance.assistantBubbleLight";
    public static final String ASSISTANT_BUBBLE_DARK = "appearance.assistantBubbleDark";

    /** Appearance override for the theme's sunken background (the chat panel surface). */
    public static final String CHAT_BACKGROUND_LIGHT = "appearance.chatBackgroundLight";
    public static final String CHAT_BACKGROUND_DARK = "appearance.chatBackgroundDark";
    public static final String CHAT_FONT_FAMILY = "appearance.chatFontFamily";

    /** Whether to show hidden sessions in the session list. */
    public static final String SHOW_HIDDEN_SESSIONS = "showHiddenSessions";

    /** Whether to keep older messages instead of trimming. */
    public static final String KEEP_OLDER_MESSAGES = "keepOlderMessages";

    /** Whether the TaskRepository (todo.txt) feature is enabled (enabled by default). */
    public static final String TASK_REPOSITORY_ENABLED = "taskRepository.enabled";

    /** Whether the embedded MCP server is enabled (enabled by default). */
    public static final String MCP_SERVER_ENABLED = "mcpServer.enabled";

    /** Whether the user-editable session preamble is sent at turn start (enabled by default). */
    public static final String PREAMBLE_ENABLED = "preamble.enabled";

    /** Internal MCP server HTTP port. 0 (default) = pick a random free port. */
    public static final String MCP_SERVER_PORT = "mcpServer.port";

    /** User-supplied ACP {@code mcpServers} JSON, combined with the internal server. */
    public static final String MCP_SERVER_EXTRA = "mcpServer.extra";

    /** Whether switching to a session in another project restarts the ACP server to rebind its
     *  working directory (experimental, disabled by default). */
    public static final String PROJECT_SWITCH_RESTART_ENABLED = "projectSwitchRestart.enabled";

    /** Whether to launch the agent through WSL when available (Windows only, enabled by default). */
    public static final String USE_WSL = "useWsl";

    /**
     * Prefix of the effective-value snapshot taken at IDE start. One child key per
     * restart-scoped preference holds the value the running IDE actually uses, so a
     * pending restart is "stored value differs from the value this IDE started with".
     */
    public static final String EFFECTIVE_SNAPSHOT = "effective.snapshot.v1.";

    /** Dock area (mode name) the main assistant sidebar was last docked in. */
    public static final String ASSISTANT_DOCK_MODE = "assistant.dockMode";

    /** Preferred width (px) of the assistant sidebar dock. */
    public static final String ASSISTANT_DOCK_WIDTH = "assistant.dockWidth";


    /**
     * Access policy for the ACP {@code fs/read_text_file} and
     * {@code fs/write_text_file} tools: {@code allow}, {@code read_only} or
     * {@code deny}. All modes confine paths to the session's project directory.
     * Read through {@link PluginSettings#getAcpFsPolicy()}.
     */
    public static final String ACP_FS_POLICY = "acp.fs.policy";

    /**
     * Comma-separated executable names {@code run_command} may invoke. Empty
     * (the default) allows any command; a non-empty list also rejects shell
     * operators and environment assignments.
     */
    public static final String RUN_COMMAND_ALLOWLIST = "runCommand.allowlist";

    /** Comma-separated executable names {@code run_command} may never invoke. */
    public static final String RUN_COMMAND_DENYLIST = "runCommand.denylist";

    /**
     * Path locating the ACP wire-protocol log (see {@code WireLogger}): only its directory
     * is used. Empty (the default) falls through to the {@code ACP_WIRE_LOG} system property,
     * then the {@code ACP_WIRE_LOG} environment variable; empty everywhere disables logging.
     */
    public static final String WIRE_LOG_PATH = "developer.wireLogPath";
}
