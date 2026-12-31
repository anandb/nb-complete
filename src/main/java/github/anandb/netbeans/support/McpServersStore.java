package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.SwingUtilities;

/**
 * User-dir storage for the extra MCP servers at {@code beanbot/mcp_over_acp.toml} under the
 * NetBeans user directory, mirroring {@link PreambleTemplateStore}: a file rather than a
 * preference value, so it has no 8,192-character cap, writes are atomic, and TOML gives the
 * file native {@code #} comments (seeded HTTP/STDIO examples on creation; common services
 * insert via editor code templates). The in-memory API stays the ACP JSON text:
 * {@link #loadFrom(Path)} converts the TOML file to JSON, {@link #saveTo(Path, String)}
 * converts JSON back to TOML.
 *
 * <p>Migration, in precedence order: an existing TOML file wins, except that a differing
 * legacy {@code mcpServer.extra} preference backs it up to {@code .orig} and replaces it
 * (the preamble refresh strategy); otherwise a legacy {@code mcp_over_acp.json} file is
 * converted and moved aside to {@code .orig}; otherwise a legacy preference is migrated.
 * With neither file nor preference, load does nothing and creates nothing — the file is
 * always user-defined. Failures are logged and never thrown to callers.
 */
public final class McpServersStore {

    private static final Logger LOG = Logger.from(McpServersStore.class);

    public static final String FILE_NAME = "mcp_over_acp.toml";

    static final String LEGACY_JSON_FILE_NAME = "mcp_over_acp.json";

    private static final String SEED_MARKER = "# Extra MCP servers";

    private static final Pattern HREF_PATTERN = Pattern.compile("href=\"([^\"]+)\"");

    private static final Object FILE_LOCK = new Object();

    private static volatile Cached cached;

    private record Cached(Path directory, String json) { }

    private McpServersStore() {
    }

    /** Directory holding the file: {@code <userdir>/beanbot}. */
    public static Path storeDirectory() {
        return storeDirectory(PreambleTemplateStore.userDirectory());
    }

    public static Path storeDirectory(Path userDirectory) {
        return userDirectory.resolve("beanbot");
    }

    /** The {@code mcp_over_acp.toml} file in the default store directory. */
    public static Path storeFile() {
        return storeFile(storeDirectory());
    }

    public static Path storeFile(Path storeDirectory) {
        return storeDirectory.resolve(FILE_NAME);
    }

    static Path legacyJsonFile(Path storeDirectory) {
        return storeDirectory.resolve(LEGACY_JSON_FILE_NAME);
    }

    /** Loads (migrating legacy JSON/preference when needed) and returns the servers as JSON text. */
    public static String load() {
        String locked = lockedValue();
        if (locked != null) {
            return locked;
        }
        return loadFrom(storeDirectory());
    }

    /** Preloads the cache off the EDT at startup; safe to call repeatedly. */
    public static void preload() {
        load();
    }

    public static String loadFrom(Path storeDirectory) {
        Cached current = cached;
        if (current != null && current.directory().equals(storeDirectory)
                && SwingUtilities.isEventDispatchThread()) {
            return current.json();
        }
        synchronized (FILE_LOCK) {
            return loadFromLocked(storeDirectory);
        }
    }

    private static String loadFromLocked(Path storeDirectory) {
        Path tomlFile = storeFile(storeDirectory);
        Path jsonFile = legacyJsonFile(storeDirectory);
        String legacy = PluginSettings.getLegacyExtraMcpServersPreference();

        if (Files.isRegularFile(tomlFile)) {
            List<Map<String, Object>> servers;
            try {
                servers = ExtraMcpServers.parseToml(readText(tomlFile));
            } catch (IOException | IllegalArgumentException ex) {
                LOG.log(Level.WARNING, "Failed to read {0}; keeping the previous value",
                        new Object[] {tomlFile, ex});
                return cachedTextOr(storeDirectory, legacyJsonOrEmpty(legacy));
            }
            if (legacy != null) {
                List<Map<String, Object>> legacyServers = parseLegacyOrNull(legacy);
                if (legacyServers != null && !legacyServers.equals(servers)) {
                    String replaced = backupAndReplaceToml(storeDirectory, tomlFile, legacyServers);
                    if (replaced != null) {
                        PluginSettings.clearLegacyExtraMcpServersPreference();
                        cached = new Cached(storeDirectory, replaced);
                        return replaced;
                    }
                } else if (legacyServers != null) {
                    PluginSettings.clearLegacyExtraMcpServersPreference();
                }
            }
            String json = ExtraMcpServers.pretty(servers);
            cached = new Cached(storeDirectory, json);
            return json;
        }
        if (Files.isRegularFile(jsonFile)) {
            return migrateLegacyJson(storeDirectory, jsonFile, legacy);
        }
        if (Files.exists(tomlFile) || Files.exists(jsonFile)) {
            LOG.log(Level.WARNING, "MCP servers path is not a file; ignoring it: {0}", tomlFile);
            return cachedTextOr(storeDirectory, legacyJsonOrEmpty(legacy));
        }
        if (legacy == null) {
            // Never pre-seeded and always user-defined: nothing to migrate, create nothing.
            return "";
        }
        List<Map<String, Object>> legacyServers = parseLegacyOrNull(legacy);
        if (legacyServers == null) {
            return legacy;
        }
        try {
            saveTomlLocked(storeDirectory, legacyServers);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Failed to migrate MCP servers to {0}; keeping the preference",
                    new Object[] {tomlFile, ex});
            return legacy;
        }
        PluginSettings.clearLegacyExtraMcpServersPreference();
        String json = ExtraMcpServers.pretty(legacyServers);
        cached = new Cached(storeDirectory, json);
        return json;
    }

    private static String migrateLegacyJson(Path storeDirectory, Path jsonFile, String legacy) {
        List<Map<String, Object>> servers;
        try {
            servers = ExtraMcpServers.parse(readText(jsonFile));
        } catch (IOException | IllegalArgumentException ex) {
            LOG.log(Level.WARNING, "Failed to read legacy MCP servers file {0}", new Object[] {jsonFile, ex});
            String legacyJson = legacyJsonOrEmpty(legacy);
            return cachedTextOr(storeDirectory, legacyJson);
        }
        try {
            saveTomlLocked(storeDirectory, servers);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Failed to migrate MCP servers to TOML; keeping the JSON file",
                    new Object[] {jsonFile, ex});
            String json = ExtraMcpServers.pretty(servers);
            cached = new Cached(storeDirectory, json);
            return json;
        }
        try {
            Files.move(jsonFile, backupPath(jsonFile));
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Migrated MCP servers to TOML but could not move {0} aside",
                    new Object[] {jsonFile, ex});
        }
        if (legacy != null) {
            PluginSettings.clearLegacyExtraMcpServersPreference();
        }
        String json = ExtraMcpServers.pretty(servers);
        cached = new Cached(storeDirectory, json);
        return json;
    }

    /** Saves through the store unless an administrator preference locks the value. */
    public static void save(String json) {
        if (isLocked()) {
            LOG.log(Level.WARNING, "Extra MCP servers are locked by administrator preferences; not saving");
            return;
        }
        saveTo(storeDirectory(), json);
    }

    /** Converts JSON server text to TOML and writes it; invalid JSON keeps the previous file. */
    public static void saveTo(Path storeDirectory, String json) {
        List<Map<String, Object>> servers;
        try {
            servers = ExtraMcpServers.parse(json);
        } catch (IllegalArgumentException ex) {
            LOG.log(Level.WARNING, "Extra MCP servers not saved: {0}", ex.getMessage());
            return;
        }
        synchronized (FILE_LOCK) {
            try {
                saveTomlLocked(storeDirectory, servers);
                cached = new Cached(storeDirectory, ExtraMcpServers.pretty(servers));
                PluginSettings.clearLegacyExtraMcpServersPreference();
            } catch (IOException ex) {
                LOG.log(Level.WARNING, "Failed to save {0}; keeping the previous value",
                        new Object[] {storeFile(storeDirectory), ex});
            }
        }
    }

    /**
     * Creates the store file when absent — seeded with commented TOML HTTP/STDIO examples
     * above an empty server list, or with the migrated legacy JSON/preference — and returns
     * its path. An existing file is left untouched (beyond the usual load/migration).
     */
    public static Path ensureFileForEditor() {
        return ensureFileForEditorIn(storeDirectory());
    }

    static Path ensureFileForEditorIn(Path storeDirectory) {
        Path file = storeFile(storeDirectory);
        synchronized (FILE_LOCK) {
            loadFromLocked(storeDirectory);
            if (Files.exists(file)) {
                return file;
            }
            try {
                String written = saveTomlLocked(storeDirectory, List.of());
                cached = new Cached(storeDirectory, ExtraMcpServers.pretty(List.of()));
            } catch (IOException ex) {
                LOG.log(Level.WARNING, "Failed to create {0}", new Object[] {file, ex});
            }
            return file;
        }
    }

    /** Writes the servers as TOML (seeded with example comments on a new file); returns the cache JSON. */
    private static String saveTomlLocked(Path storeDirectory, List<Map<String, Object>> servers)
            throws IOException {
        Files.createDirectories(storeDirectory);
        Path file = storeFile(storeDirectory);
        String toml = ExtraMcpServers.toToml(servers);
        String written = Files.isRegularFile(file) ? toml : withSeedComments(toml);
        writeAtomically(file, written);
        return ExtraMcpServers.pretty(servers);
    }

    /** Backs the current TOML file up aside, then replaces it with the legacy servers. */
    private static String backupAndReplaceToml(Path storeDirectory, Path file,
                                               List<Map<String, Object>> legacyServers) {
        Path backup = backupPath(file);
        try {
            Files.move(file, backup);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Failed to back up {0} before migration; keeping it",
                    new Object[] {file, ex});
            return null;
        }
        try {
            saveTomlLocked(storeDirectory, legacyServers);
            LOG.log(Level.WARNING,
                    "Migrated extra MCP servers from preferences; previous file backed up to {0}", backup);
            return ExtraMcpServers.pretty(legacyServers);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Failed to replace {0} during migration; restoring the backup",
                    new Object[] {file, ex});
            try {
                Files.move(backup, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException restoreEx) {
                LOG.log(Level.WARNING, "Failed to restore {0} from {1}", new Object[] {file, backup}, restoreEx);
            }
            return null;
        }
    }

    private static List<Map<String, Object>> parseLegacyOrNull(String legacy) {
        try {
            return ExtraMcpServers.parse(legacy);
        } catch (IllegalArgumentException ex) {
            LOG.log(Level.WARNING, "Ignoring invalid legacy MCP servers preference: {0}", ex.getMessage());
            return null;
        }
    }

    private static String legacyJsonOrEmpty(String legacy) {
        if (legacy == null) {
            return ExtraMcpServers.pretty(List.of());
        }
        List<Map<String, Object>> servers = parseLegacyOrNull(legacy);
        return servers == null ? legacy : ExtraMcpServers.pretty(servers);
    }

    private static String cachedTextOr(Path storeDirectory, String fallback) {
        Cached current = cached;
        return current != null && current.directory().equals(storeDirectory) ? current.json() : fallback;
    }

    private static boolean isLocked() {
        return AdminPrefs.current().isLocked(PreferenceKeys.MCP_SERVER_EXTRA);
    }

    private static String lockedValue() {
        String locked = AdminPrefs.current().lockedValue(PreferenceKeys.MCP_SERVER_EXTRA);
        return locked == null ? null : locked;
    }

    /**
     * The first lines of a newly created file: both examples plus every common service as
     * a commented TOML block, every line a {@code #} comment.
     */
    static String seedComments() {
        StringBuilder sb = new StringBuilder();
        sb.append(SEED_MARKER).append(" sent with each session (ACP mcpServers array).\n");
        sb.append("# Edit the TOML below; # comments are ignored by the TOML parser.\n\n");
        appendExample(sb, "HTTP example", ExtraMcpServers.HTTP_EXAMPLE);
        appendExample(sb, "STDIO example", ExtraMcpServers.STDIO_EXAMPLE);
        appendCommonServices(sb);
        return sb.toString();
    }

    private static void appendCommonServices(StringBuilder sb) {
        List<ExtraMcpServers.Template> templates = ExtraMcpServers.TEMPLATES.stream()
                .sorted(Comparator.comparing(ExtraMcpServers.Template::label, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (templates.isEmpty()) {
            return;
        }
        sb.append("# Common services: copy a block into the file and uncomment it.\n");
        for (ExtraMcpServers.Template template : templates) {
            sb.append("# ").append(template.label()).append(" (").append(template.id()).append(")");
            String description = plainDescription(template.description());
            if (!description.isEmpty()) {
                sb.append(" — ").append(description);
            }
            sb.append("\n");
            String toml = ExtraMcpServers.toToml(ExtraMcpServers.parse(template.json()));
            for (String line : toml.split("\n", -1)) {
                sb.append("#");
                if (!line.isEmpty()) {
                    sb.append(' ').append(line);
                }
                sb.append("\n");
            }
            sb.append("\n");
        }
    }

    /** Template description as one plain comment line: tags stripped, link targets kept. */
    private static String plainDescription(String html) {
        if (html == null) {
            return "";
        }
        StringBuilder urls = new StringBuilder();
        Matcher matcher = HREF_PATTERN.matcher(html);
        while (matcher.find()) {
            if (!urls.isEmpty()) {
                urls.append(' ');
            }
            urls.append(matcher.group(1));
        }
        String text = html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").strip();
        return urls.isEmpty() ? text : (text + " " + urls).strip();
    }

    private static void appendExample(StringBuilder sb, String title, String exampleJson) {
        sb.append("# ").append(title).append(":\n");
        String toml = ExtraMcpServers.toToml(ExtraMcpServers.parse(exampleJson));
        for (String line : toml.split("\n", -1)) {
            sb.append("#");
            if (!line.isEmpty()) {
                sb.append(' ').append(line);
            }
            sb.append("\n");
        }
        sb.append("\n");
    }

    private static String withSeedComments(String toml) {
        String text = toml == null ? "" : toml;
        if (text.stripLeading().startsWith(SEED_MARKER)) {
            return text;
        }
        String separator = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
        return seedComments() + separator + text;
    }

    private static String readText(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static void writeAtomically(Path destination, String content) throws IOException {
        Path temp = Files.createTempFile(destination.getParent(), ".mcp-", ".tmp");
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            moveAtomically(temp, destination);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // Best-effort cleanup of a failed atomic write.
            }
        }
    }

    private static void moveAtomically(Path temp, Path destination) throws IOException {
        try {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** First free backup path: {@code <file>.orig}, then {@code <file>.orig1}, {@code <file>.orig2}, … */
    private static Path backupPath(Path destination) {
        Path backup = destination.resolveSibling(destination.getFileName() + ".orig");
        int suffix = 1;
        while (Files.exists(backup)) {
            backup = destination.resolveSibling(destination.getFileName() + ".orig" + suffix++);
        }
        return backup;
    }
}
