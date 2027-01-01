package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import github.anandb.netbeans.model.HarnessCatalog;

/**
 * Enterprise admin preferences overlay: a read-only {@code beanbot.properties}
 * provisioned outside the NetBeans installation.
 *
 * <p>Discovery, first existing file wins: the administrator-provisioned global
 * path ({@code /etc/beanbot/beanbot.properties} on Unix,
 * {@code %ProgramData%\BeanBot\beanbot.properties} on Windows), then the
 * {@code beanbot.admin.prefs} system property, then {@code <dir>/etc/beanbot.properties}
 * for each {@code netbeans.dirs} entry and {@code netbeans.home}. No file means
 * unmanaged mode and every consumer keeps its current behavior.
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

    /** Removed catalog id that resolves to Grok; normalized in allowlists. */
    private static final String CURSOR_ALIAS = "cursor";
    private static final String GROK_ID = "grok";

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
        this.harnessAllowlist = harnessAllowlist == null ? null
                : Collections.unmodifiableSet(new LinkedHashSet<>(harnessAllowlist));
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
        return harnessAllowlist != null && harnessAllowlist.contains(HarnessCatalog.UNKNOWN.id());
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

    /** Builds a snapshot from raw entries, failing closed on any invalid or unknown entry. Test seam. */
    public static AdminPrefs ofValues(Map<String, String> raw) {
        Map<String, String> locked = new LinkedHashMap<>();
        Set<String> allowlist = null;
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue() == null ? "" : entry.getValue();
            if (PreferenceKeys.ADMIN_HARNESS_ALLOWLIST.equals(key)) {
                allowlist = parseAllowlist(value);
                if (allowlist == null) {
                    return failClosed(key + "=" + value);
                }
            } else if (BOOLEAN_KEYS.contains(key)) {
                if (!isBoolean(value)) {
                    return failClosed(key + "=" + value);
                }
                locked.put(key, value);
            } else if (INT_KEYS.contains(key)) {
                if (!isPort(value)) {
                    return failClosed(key + "=" + value);
                }
                locked.put(key, value);
            } else if (POLICY_KEYS.contains(key)) {
                if (!isPolicy(value)) {
                    return failClosed(key + "=" + value);
                }
                locked.put(key, value);
            } else if (LINK_KEYS.contains(key)) {
                if (!isValidLink(value)) {
                    return failClosed(key + "=" + value);
                }
                locked.put(key, value);
            } else if (STRING_KEYS.contains(key)) {
                locked.put(key, value);
            } else {
                return failClosed("unknown key " + key);
            }
        }
        return new AdminPrefs(true, false, locked, allowlist);
    }

    /** Loads {@code file}, or unmanaged when it does not exist; fail-closed when unreadable. */
    static AdminPrefs loadFrom(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return unmanaged();
        }
        Properties properties = new Properties();
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            properties.load(new StringReader(text));
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Enterprise prefs file {0} could not be read; failing closed", file, ex);
            return failClosedInstance();
        }
        LOG.info("Enterprise admin prefs loaded from {0}", file);
        Map<String, String> raw = new LinkedHashMap<>();
        for (String name : properties.stringPropertyNames()) {
            raw.put(name, properties.getProperty(name, ""));
        }
        return ofValues(raw);
    }

    /** Test seam: installs a snapshot as the current one. */
    public static void installForTest(AdminPrefs prefs) {
        current = prefs;
    }

    /** Test seam: clears the installed snapshot so the next {@link #current()} reloads. */
    public static void resetForTest() {
        current = null;
    }

    private static AdminPrefs loadDefault() {
        return loadDefault(wellKnownPaths());
    }

    /** Test seam: loads with the given implicit global paths. */
    static AdminPrefs loadDefault(List<Path> globalPaths) {
        for (Path candidate : globalPaths) {
            AdminPrefs found = fromCandidate(candidate);
            if (found != null) {
                return found;
            }
        }
        String explicit = System.getProperty(PreferenceKeys.ADMIN_PREFS_PROP);
        if (explicit != null && !explicit.isBlank()) {
            Path path = pathOf(explicit);
            if (path == null) {
                LOG.warn("Invalid {0} path {1}; failing closed", PreferenceKeys.ADMIN_PREFS_PROP, explicit);
                return failClosedInstance();
            }
            if (Files.isRegularFile(path)) {
                return loadFrom(path);
            }
            LOG.warn("Enterprise prefs file {0} not found; failing closed", path);
            return failClosedInstance();
        }
        for (Path candidate : candidatePaths()) {
            AdminPrefs found = fromCandidate(candidate);
            if (found != null) {
                return found;
            }
        }
        return unmanaged();
    }

    /** Returns a loaded snapshot, or {@code null} when the candidate does not exist. */
    private static AdminPrefs fromCandidate(Path candidate) {
        if (!Files.exists(candidate)) {
            return null;
        }
        if (Files.isRegularFile(candidate)) {
            return loadFrom(candidate);
        }
        LOG.warn("Enterprise prefs candidate {0} exists but is not a file; failing closed",
                candidate);
        return failClosedInstance();
    }

    /** Administrator-provisioned paths outside the NetBeans installation. */
    static List<Path> wellKnownPaths() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            String programData = System.getenv("ProgramData");
            if (programData == null || programData.isBlank()) {
                programData = System.getenv("ALLUSERSPROFILE");
            }
            if (programData == null || programData.isBlank()) {
                programData = "C:\\ProgramData";
            }
            return List.of(Path.of(programData, "BeanBot", FILE_NAME));
        }
        return List.of(Path.of("/etc/beanbot", FILE_NAME));
    }

    private static List<Path> candidatePaths() {
        List<Path> candidates = new ArrayList<>();
        String dirs = System.getProperty("netbeans.dirs");
        if (dirs != null && !dirs.isBlank()) {
            for (String dir : dirs.split(File.pathSeparator)) {
                Path base = pathOf(dir);
                if (base != null) {
                    candidates.add(base.resolve(Path.of("etc", FILE_NAME)));
                }
            }
        }
        Path home = pathOf(System.getProperty("netbeans.home"));
        if (home != null) {
            candidates.add(home.resolve(Path.of("etc", FILE_NAME)));
        }
        return candidates;
    }

    private static Path pathOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        try {
            return Path.of(value);
        } catch (InvalidPathException ex) {
            LOG.warn("Ignoring invalid path {0}: {1}", value, ex.getMessage());
            return null;
        }
    }

    private static AdminPrefs failClosed(String detail) {
        LOG.warn("Invalid enterprise prefs entry {0}; failing closed to the safe profile", detail);
        return failClosedInstance();
    }

    private static AdminPrefs failClosedInstance() {
        return new AdminPrefs(true, true, SAFE_PROFILE, Set.of());
    }

    private static boolean isBoolean(String value) {
        return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
    }

    private static boolean isPort(String value) {
        try {
            int port = Integer.parseInt(value.trim());
            return port >= 0 && port <= 65535;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static boolean isValidLink(String value) {
        String compact = value.trim();
        if (compact.isEmpty()) {
            return true;
        }
        if (compact.length() > 2048) {
            return false;
        }
        try {
            URI uri = URI.create(compact);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean isKnownHarnessId(String id) {
        if (HarnessCatalog.UNKNOWN.id().equals(id)) {
            return true;
        }
        return HarnessCatalog.ALL.stream().anyMatch(harness -> harness.id().equals(id));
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

    /** Ordered allowlist ids, or {@code null} when any id is not a known harness. */
    private static Set<String> parseAllowlist(String value) {
        Set<String> ids = new LinkedHashSet<>();
        for (String part : value.split(",")) {
            String id = part.trim().toLowerCase(Locale.ROOT);
            if (CURSOR_ALIAS.equals(id)) {
                id = GROK_ID;
            }
            if (!id.isEmpty()) {
                if (!isKnownHarnessId(id)) {
                    return null;
                }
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
