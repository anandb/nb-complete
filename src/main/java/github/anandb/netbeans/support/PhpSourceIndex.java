package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

/**
 * Builds a PHP declaration index from the files the project's file cache already holds.
 *
 * <p>Only {@code .php} files are read, and the caller passes the list — this class knows nothing
 * about projects or the file cache, which keeps it in the leaf {@code support} layer. Files are
 * decoded as UTF-8 with replacement, because a PHP project may mix encodings; a file that cannot
 * be read is skipped rather than failing the query.</p>
 */
public final class PhpSourceIndex {

    /** One declaration with the file it lives in. */
    public record Type(String name, PhpSourceParser.Kind kind, String path, int line, String project) {
    }

    private static final Logger LOG = Logger.from(PhpSourceIndex.class);

    private PhpSourceIndex() {
    }

    /** Parses {@code files} and returns every declaration, in the order the files were given. */
    public static List<Type> build(String project, List<File> files) {
        List<Type> result = new ArrayList<>();
        for (File file : files) {
            if (file == null || !file.isFile() || !isPhpFile(file)) {
                continue;
            }
            String text;
            try {
                text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOG.log(Level.FINE, "Skipping unreadable PHP source {0}", file);
                continue;
            }
            for (PhpSourceParser.Declaration declaration : PhpSourceParser.parse(text)) {
                result.add(new Type(declaration.name(), declaration.kind(),
                        file.getAbsolutePath(), declaration.line(), project));
            }
        }
        return List.copyOf(result);
    }

    private static boolean isPhpFile(File file) {
        return file.getName().toLowerCase(Locale.ROOT).endsWith(".php");
    }
}
