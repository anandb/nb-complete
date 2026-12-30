package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Enterprise admin preferences overlay: a read-only {@code etc/beanbot.properties}
 * deployed in an administrator-controlled NetBeans cluster directory.
 *
 * <p>Discovery, first existing file wins: {@code <dir>/etc/beanbot.properties} for
 * each {@code netbeans.dirs} entry, then {@code netbeans.home}, then the
 * {@code beanbot.admin.prefs} system property as an explicit fallback. No file
 * means unmanaged mode and every consumer keeps its current behavior.
 *
 * <p>When a file is present it is managed mode: Generic ACP is disallowed unless
 * {@code beanbot.harness.allowGenericAcp=true} or {@code unknown} is allowlisted,
 * and break mode stays allowed unless explicitly disabled. A file that cannot be
 * parsed, or carries an invalid value for a lockable key, fails closed to the
 * safe profile instead of silently dropping the lockdown.
 *
 * <p>Loaded once into a snapshot (restart to apply). Lockable keys are the
 * security-relevant preference keys plus every {@code beanbot.*} link property
 * read by {@link AppLinks}; keys outside that set are ignored.
 */
public final class AdminPrefs {

    private static final Logger LOG = Logger.from(AdminPrefs.class);
    private static final String FILE_NAME = "beanbot.properties";

    /** Catalog id of the Generic ACP harness (kept literal to avoid a support -&gt; model edge). */
    private static final String GENERIC_ACP_ID = "unknown";

    /** Preference keys an admin file may lock, grouped by value kind for validation. */
    private static final Set<String> BOOLEAN_KEYS = Set.of(
            PreferenceKeys.MCP_SERVER_ENABLED,
            PreferenceKeys.CHECK_FOR_UPDATES,
            PreferenceKeys.ACTIONS_SEARCH_WEB,
            PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP,
            PreferenceKeys.ADMIN_BREAK_MODE_ENABLED);
    private static final Set<String> INT_KEYS = Set.of(PreferenceKeys.MCP_SERVER_PORT);
    private static final Set<String> POLICY_KEYS = Set.of(PreferenceKeys.ACP_FS_POLICY);
    private static final Set<String> STRING_KEYS = Set.of(
            PreferenceKeys.RUN_COMMAND_ALLOWLIST,
            PreferenceKeys.RUN_COMMAND_DENYLIST,
            PreferenceKeys.MCP_SERVER_EXTRA,
            PreferenceKeys.WIRE_LOG_PATH,
            PreferenceKeys.ACP_EXECUTABLE_PATH,
            PreferenceKeys.PROCESS_ARGUMENTS);
    private static final Set<String> LINK_KEYS = Set.of(
            PreferenceKeys.UPDATE_URL_PROP,
            PreferenceKeys.UPDATE_NBM_BASE_PROP,
            PreferenceKeys.RELEASES_BASE_PROP,
            PreferenceKeys.CHANGELOG_URL_PROP,
            PreferenceKeys.RAW_CHANGELOG_URL_PROP,
            PreferenceKeys.USER_GUIDE_URL_PROP,
            PreferenceKeys.PROJECT_URL_PROP,
            PreferenceKeys.ISSUES_URL_PROP,
            PreferenceKeys.SUPPORT_URL_PROP);

    /** Preference/link keys the admin file may lock (admin-only keys excluded). */
    static final Set<String> LOCKABLE_KEYS = lockableKeys();

    private static final Map<String, String> SAFE_PROFILE = safeProfile();

    private static volatile AdminPrefs current;

    private final boolean managed;
    private final boolean failClosed;
    private final Map<String, String> locked;
    private final Set<String> harnessAllowlist;

    private AdminPrefs(boolean managed, boolean failClosed,
            Map<String, String> locked, Set<String> harnessAllowlist) {
        this.managed = managed;
        this.failClosed = failClosed;
        this.locked = Map.copyOf(locked);
        this.harnessAllowlist = harnessAllowlist == null ? null : Set.copyOf(harnessAllowlist);
    }

    /** The startup snapshot, loaded on first use. */
    public static AdminPrefs current() {
        AdminPrefs snapshot = current;
        if (snapshot == null) {
            synchronized (AdminPrefs.class) {
                snapshot = current;
                if (snapshot == null) {
                    snapshot = loadDefault();
                    current = snapshot;
                }
            }
        }
        return snapshot;
    }

    /** True when an admin file was found (valid, or invalid and failing closed). */
    public boolean isManaged() {
        return managed;
    }

    /** True when the admin file was present but invalid; the safe profile applies. */
    public boolean isFailClosed() {
        return failClosed;
    }

    /** True when {@code key} has an admin-locked (or fail-closed safe) value. */
    public boolean isLocked(String key) {
        return locked.containsKey(key);
    }

    /** The locked value for {@code key}, or {@code null} when not locked. */
    public String lockedValue(String key) {
        return locked.get(key);
    }

    /**
     * Approved harness ids, or {@code null} when unrestricted (unmanaged, or no
     * allowlist key in a valid file). Empty when fail-closed or explicitly empty.
     */
    public Set<String> harnessAllowlist() {
        return harnessAllowlist;
    }

    /** Generic ACP (`unknown`): allowed unmanaged; in managed mode only on opt-in. */
    public boolean isGenericAcpAllowed() {
        if (failClosed) {
            return false;
        }
        if (!managed) {
            return true;
        }
        if ("true".equalsIgnoreCase(locked.get(PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP))) {
            return true;
        }
        return harnessAllowlist != null && harnessAllowlist.contains(GENERIC_ACP_ID);
    }

    /** Session break mode (auto-allow permissions): allowed unless admin disables it. */
    public boolean isBreakModeAllowed() {
        if (failClosed) {
            return false;
        }
        return !"false".equalsIgnoreCase(locked.get(PreferenceKeys.ADMIN_BREAK_MODE_ENABLED));
    }

    static AdminPrefs unmanaged() {
        return new AdminPrefs(false, false, Map.of(), null);
    }

    /** Builds a snapshot from raw entries, failing closed on any invalid lockable value. */
    static AdminPrefs ofValues(Map<String, String> raw) {
        Map<String, String> locked = new LinkedHashMap<>();
        Set<String> allowlist = null;
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue() == null ? "" : entry.getValue();
            if (PreferenceKeys.ADMIN_HARNESS_ALLOWLIST.equals(key)) {
                allowlist = parseAllowlist(value);
            } else if (BOOLEAN_KEYS.contains(key) && !isBoolean(value)) {
                return failClosed(key + "=" + value);
            } else if (INT_KEYS.contains(key) && !isInt(value)) {
                return failClosed(key + "=" + value);
            } else if (POLICY_KEYS.contains(key) && !isPolicy(value)) {
                return failClosed(key + "=" + value);
            } else if (LOCKABLE_KEYS.contains(key) || isAdminOnlyKey(key)) {
                locked.put(key, value);
            }
            // Unknown and non-lockable keys are ignored.
        }
        return new AdminPrefs(true, false, locked, allowlist);
    }

    /** Loads {@code file}, or unmanaged when it does not exist; fail-closed when unreadable. */
    static AdminPrefs loadFrom(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return unmanaged();
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Enterprise prefs file {0} could not be read; failing closed", file, ex);
            return failClosedInstance();
        }
        Map<String, String> raw = new LinkedHashMap<>();
        for (String name : properties.stringPropertyNames()) {
            raw.put(name, properties.getProperty(name, ""));
        }
        return ofValues(raw);
    }

    static void installForTest(AdminPrefs prefs) {
        current = prefs;
    }

    static void resetForTest() {
        current = null;
    }

    private static AdminPrefs loadDefault() {
        for (Path candidate : candidatePaths()) {
            if (Files.isRegularFile(candidate)) {
                return loadFrom(candidate);
            }
        }
        return unmanaged();
    }

    private static List<Path> candidatePaths() {
        List<Path> candidates = new ArrayList<>();
        String dirs = System.getProperty("netbeans.dirs");
        if (dirs != null && !dirs.isBlank()) {
            for (String dir : dirs.split(File.pathSeparator)) {
                if (!dir.isBlank()) {
                    candidates.add(Path.of(dir.trim(), "etc", FILE_NAME));
                }
            }
        }
        String home = System.getProperty("netbeans.home");
        if (home != null && !home.isBlank()) {
            candidates.add(Path.of(home.trim(), "etc", FILE_NAME));
        }
        String explicit = System.getProperty(PreferenceKeys.ADMIN_PREFS_PROP);
        if (explicit != null && !explicit.isBlank()) {
            candidates.add(Path.of(explicit.trim()));
        }
        return candidates;
    }

    private static AdminPrefs failClosed(String detail) {
        LOG.warn("Invalid enterprise prefs entry {0}; failing closed to the safe profile", detail);
        return failClosedInstance();
    }

    private static AdminPrefs failClosedInstance() {
        return new AdminPrefs(true, true, SAFE_PROFILE, Set.of());
    }

    private static boolean isAdminOnlyKey(String key) {
        return PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP.equals(key)
                || PreferenceKeys.ADMIN_BREAK_MODE_ENABLED.equals(key);
    }

    private static boolean isBoolean(String value) {
        return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
    }

    private static boolean isInt(String value) {
        try {
            Integer.parseInt(value.trim());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static boolean isPolicy(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        for (AcpFsPolicy policy : AcpFsPolicy.values()) {
            if (policy.storedValue().equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> parseAllowlist(String value) {
        Set<String> ids = new LinkedHashSet<>();
        for (String part : value.split(",")) {
            String id = part.trim().toLowerCase(Locale.ROOT);
            if (!id.isEmpty()) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static Set<String> lockableKeys() {
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(BOOLEAN_KEYS);
        keys.addAll(INT_KEYS);
        keys.addAll(POLICY_KEYS);
        keys.addAll(STRING_KEYS);
        keys.addAll(LINK_KEYS);
        keys.remove(PreferenceKeys.ADMIN_ALLOW_GENERIC_ACP);
        keys.remove(PreferenceKeys.ADMIN_BREAK_MODE_ENABLED);
        return Set.copyOf(keys);
    }

    private static Map<String, String> safeProfile() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put(PreferenceKeys.ACP_FS_POLICY, AcpFsPolicy.READ_ONLY.storedValue());
        safe.put(PreferenceKeys.RUN_COMMAND_ALLOWLIST, "");
        safe.put(PreferenceKeys.RUN_COMMAND_DENYLIST, "*");
        safe.put(PreferenceKeys.MCP_SERVER_ENABLED, "false");
        safe.put(PreferenceKeys.MCP_SERVER_PORT, "0");
        safe.put(PreferenceKeys.MCP_SERVER_EXTRA, "");
        safe.put(PreferenceKeys.CHECK_FOR_UPDATES, "false");
        safe.put(PreferenceKeys.ACTIONS_SEARCH_WEB, "false");
        safe.put(PreferenceKeys.WIRE_LOG_PATH, "");
        safe.put(PreferenceKeys.ACP_EXECUTABLE_PATH, "");
        safe.put(PreferenceKeys.PROCESS_ARGUMENTS, "");
        for (String key : LINK_KEYS) {
            safe.put(key, "");
        }
        return Map.copyOf(safe);
    }
}
