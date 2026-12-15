package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Read-only view of a PHP project's {@code composer.json}, enriched with the
 * installed versions from {@code composer.lock} when that file is present.
 *
 * <p>Parsing is deliberately tolerant: a missing, unreadable or malformed
 * manifest yields {@link Optional#empty()} with a {@code fine} log line, never an
 * exception, because callers use it on interactive paths such as tool calls.</p>
 */
public final class ComposerManifest {

    public static final String MANIFEST_NAME = "composer.json";
    public static final String LOCK_NAME = "composer.lock";

    private static final Logger LOG = Logger.from(ComposerManifest.class);

    /** One requirement with its declared constraint and, when known, the installed version. */
    public record Package(String name, String constraint, String installed, boolean dev) {
    }

    private final String name;
    private final String phpConstraint;
    private final List<Package> packages;
    private final Map<String, List<String>> psr4;
    private final Map<String, List<String>> psr4Dev;
    private final List<String> vendorBin;
    private final boolean lockPresent;

    private ComposerManifest(String name, String phpConstraint, List<Package> packages,
            Map<String, List<String>> psr4, Map<String, List<String>> psr4Dev,
            List<String> vendorBin, boolean lockPresent) {
        this.name = name;
        this.phpConstraint = phpConstraint;
        this.packages = packages;
        this.psr4 = psr4;
        this.psr4Dev = psr4Dev;
        this.vendorBin = vendorBin;
        this.lockPresent = lockPresent;
    }

    /** True when {@code root} holds a real {@code composer.json} file. */
    public static boolean isComposerProject(File root) {
        return root != null && new File(root, MANIFEST_NAME).isFile();
    }

    /** Parses the project at {@code root}, or empty when it is not a readable Composer project. */
    public static Optional<ComposerManifest> read(File root) {
        if (!isComposerProject(root)) {
            return Optional.empty();
        }
        JsonNode manifest;
        try {
            manifest = MapperSupplier.get().readTree(Files.readAllBytes(new File(root, MANIFEST_NAME).toPath()));
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.FINE, "Unreadable {0} under {1}", MANIFEST_NAME, root);
            return Optional.empty();
        }
        if (manifest == null || !manifest.isObject()) {
            LOG.log(Level.FINE, "{0} is not a JSON object under {1}", MANIFEST_NAME, root);
            return Optional.empty();
        }
        LockInfo lock = readLock(root);
        return Optional.of(new ComposerManifest(
                text(manifest, "name"),
                requirement(manifest.path("require"), "php", ""),
                packages(manifest, lock),
                psr4(manifest.path("autoload")),
                psr4(manifest.path("autoload-dev")),
                vendorBin(root),
                lock.present()));
    }

    /** The declared project name, or {@code ""} when absent. */
    public String name() {
        return name;
    }

    /** The {@code require.php} constraint, or {@code ""} when the project does not declare one. */
    public String phpConstraint() {
        return phpConstraint;
    }

    /** Declared requirements, sorted by name, with installed versions where the lock file has them. */
    public List<Package> packages() {
        return packages;
    }

    /** PSR-4 autoload map: namespace → source directories. */
    public Map<String, List<String>> psr4() {
        return psr4;
    }

    /** PSR-4 autoload-dev map: namespace → test directories. */
    public Map<String, List<String>> psr4Dev() {
        return psr4Dev;
    }

    /** Executable names in {@code vendor/bin}, sorted; the Windows {@code .bat} twin is folded in. */
    public List<String> vendorBin() {
        return vendorBin;
    }

    /** True when a {@code composer.lock} contributed installed versions. */
    public boolean lockPresent() {
        return lockPresent;
    }

    // --- parsing ---

    private record LockInfo(boolean present, Map<String, String> versions, Set<String> devNames) {
        static LockInfo empty() {
            return new LockInfo(false, Map.of(), Set.of());
        }
    }

    private static LockInfo readLock(File root) {
        File lockFile = new File(root, LOCK_NAME);
        if (!lockFile.isFile()) {
            return LockInfo.empty();
        }
        JsonNode lock;
        try {
            lock = MapperSupplier.get().readTree(Files.readAllBytes(lockFile.toPath()));
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.FINE, "Unreadable {0} under {1}", LOCK_NAME, root);
            return LockInfo.empty();
        }
        if (lock == null || !lock.isObject()) {
            return LockInfo.empty();
        }
        Map<String, String> versions = new LinkedHashMap<>();
        Set<String> devNames = new LinkedHashSet<>();
        collectLocked(lock.path("packages"), versions, null);
        collectLocked(lock.path("packages-dev"), versions, devNames);
        return new LockInfo(true, versions, devNames);
    }

    private static void collectLocked(JsonNode array, Map<String, String> versions, Set<String> devNames) {
        if (!array.isArray()) {
            return;
        }
        for (JsonNode node : array) {
            String packageName = text(node, "name");
            if (packageName.isEmpty()) {
                continue;
            }
            versions.putIfAbsent(packageName, text(node, "version"));
            if (devNames != null) {
                devNames.add(packageName);
            }
        }
    }

    private static List<Package> packages(JsonNode manifest, LockInfo lock) {
        List<Package> result = new ArrayList<>();
        collectRequirements(manifest.path("require"), false, lock, result);
        collectRequirements(manifest.path("require-dev"), true, lock, result);
        result.sort(Comparator.comparing(Package::name));
        return List.copyOf(result);
    }

    private static void collectRequirements(JsonNode requirements, boolean dev, LockInfo lock,
            List<Package> target) {
        for (Map.Entry<String, JsonNode> entry : requirements.properties()) {
            String packageName = entry.getKey();
            if ("php".equalsIgnoreCase(packageName)) {
                continue;
            }
            String installed = lock.versions().get(packageName);
            boolean lockedAsDev = lock.devNames().contains(packageName);
            target.add(new Package(packageName, value(entry.getValue()), installed, dev || lockedAsDev));
        }
    }

    private static Map<String, List<String>> psr4(JsonNode autoload) {
        JsonNode map = autoload.path("psr-4");
        if (!map.isObject()) {
            return Map.of();
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : map.properties()) {
            result.put(entry.getKey(), paths(entry.getValue()));
        }
        return Map.copyOf(result);
    }

    private static List<String> paths(JsonNode node) {
        if (node.isArray()) {
            List<String> result = new ArrayList<>(node.size());
            for (JsonNode element : node) {
                if (!element.asText("").isEmpty()) {
                    result.add(element.asText());
                }
            }
            return List.copyOf(result);
        }
        String single = node.asText("");
        return single.isEmpty() ? List.of() : List.of(single);
    }

    private static List<String> vendorBin(File root) {
        File bin = new File(root, "vendor" + File.separator + "bin");
        File[] entries = bin.listFiles(File::isFile);
        if (entries == null) {
            return List.of();
        }
        Set<String> names = new TreeSet<>();
        for (File entry : entries) {
            String entryName = entry.getName();
            if (entryName.isEmpty() || entryName.startsWith(".")) {
                continue;
            }
            String folded = entryName.toLowerCase(Locale.ROOT).endsWith(".bat")
                    ? entryName.substring(0, entryName.length() - 4)
                    : entryName;
            names.add(folded);
        }
        return List.copyOf(names);
    }

    private static String requirement(JsonNode requirements, String name, String fallback) {
        JsonNode node = requirements.get(name);
        return node == null ? fallback : value(node);
    }

    private static String value(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isArray()) {
            StringBuilder joined = new StringBuilder();
            for (JsonNode element : node) {
                if (!joined.isEmpty()) {
                    joined.append(" || ");
                }
                joined.append(element.asText(""));
            }
            return joined.toString();
        }
        return node.asText("");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }
}
