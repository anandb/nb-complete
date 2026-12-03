package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Builds a PHP declaration index from the files the project's file cache already holds.
 *
 * <p>Only {@code .php} files are read, and the caller passes the list — this class knows nothing
 * about projects or the file cache, which keeps it in the leaf {@code support} layer. The
 * {@code project} argument is the project root path, echoed in every {@link Type}. Files are
 * decoded as UTF-8 with replacement, because a PHP project may mix encodings; a file that cannot
 * be read is skipped rather than failing the query.</p>
 *
 * <p>Parses are cached per file and validated by modification time and length, so a rebuild after
 * one edit re-reads only the changed files; entries for files that later disappear stay cached but
 * are never consulted again.</p>
 */
public final class PhpSourceIndex {

    /** One declaration with the file it lives in. */
    public record Type(String name, PhpSourceParser.Kind kind, String path, int line, String project) {
    }

    /** Dependency code is never project source, whatever the ignore rules do. */
    static final String VENDOR_DIRECTORY = "vendor";

    /** Upper bound on files parsed per build, so one unbounded project cannot stall a query. */
    static final int MAX_FILES = 20_000;

    private static final Logger LOG = Logger.from(PhpSourceIndex.class);

    private record CachedParse(long modified, long length, List<PhpSourceParser.Declaration> declarations) {
    }

    private static final Map<String, CachedParse> PARSES = new ConcurrentHashMap<>();

    private PhpSourceIndex() {
    }

    /**
     * Parses {@code files} and returns every declaration, in the order the files were given.
     * {@code projectRoot} is echoed into {@link Type#project()}.
     */
    public static List<Type> build(String projectRoot, List<File> files) {
        List<Type> result = new ArrayList<>();
        int considered = 0;
        for (File file : files) {
            if (file == null || !file.isFile() || !isPhpFile(file) || insideVendor(file)) {
                continue;
            }
            if (considered >= MAX_FILES) {
                LOG.log(Level.FINE, "PHP index stopped at {0} files for {1}", MAX_FILES, projectRoot);
                break;
            }
            considered++;
            List<PhpSourceParser.Declaration> declarations = parseCached(file);
            for (PhpSourceParser.Declaration declaration : declarations) {
                result.add(new Type(declaration.name(), declaration.kind(),
                        file.getAbsolutePath(), declaration.line(), projectRoot));
            }
        }
        return List.copyOf(result);
    }

    private static boolean insideVendor(File file) {
        for (File parent = file.getParentFile(); parent != null; parent = parent.getParentFile()) {
            if (VENDOR_DIRECTORY.equals(parent.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Parses {@code file}, reusing the previous parse while modification time and length are
     * unchanged. An unreadable file yields no declarations.
     */
    private static List<PhpSourceParser.Declaration> parseCached(File file) {
        String key = file.getAbsolutePath();
        long modified = file.lastModified();
        long length = file.length();
        CachedParse cached = PARSES.get(key);
        if (cached != null && cached.modified() == modified && cached.length() == length) {
            return cached.declarations();
        }
        List<PhpSourceParser.Declaration> declarations;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            declarations = PhpSourceParser.parse(text);
        } catch (IOException e) {
            LOG.log(Level.FINE, "Skipping unreadable PHP source {0}", file);
            declarations = List.of();
        }
        PARSES.put(key, new CachedParse(modified, length, declarations));
        return declarations;
    }

    private static boolean isPhpFile(File file) {
        return file.getName().toLowerCase(Locale.ROOT).endsWith(".php");
    }
}
