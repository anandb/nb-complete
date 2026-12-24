package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.apache.commons.lang3.StringUtils;
import org.openide.util.RequestProcessor;

/**
 * Writes assistant-bubble content to the configured save directory. Pure filesystem
 * helper: the caller runs it off the EDT and reports the returned path.
 */
public final class AssistantMessageSaver {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    /** Two writers: one stuck save must not hold every later save behind it. */
    private static final RequestProcessor SAVE_RP = new RequestProcessor("beanbot-save", 2);

    private AssistantMessageSaver() {
    }

    /** File name used by the toolbar Scratchpad action inside the save directory. */
    public static final String SCRATCHPAD_NAME = "scratchpad.txt";

    /** Maximum tooltip path length; longer directories are shortened in the middle. */
    static final int TOOLTIP_PATH_CHARS = 60;

    /**
     * Two-line HTML tooltip for the bubble Save button: the action on the first
     * line, the (home- and middle-abbreviated) directory on the second.
     */
    public static String saveTooltip(String directory) {
        return directoryTooltip("Save content to", directory);
    }

    /**
     * Two-line HTML tooltip for the Scratchpad toolbar button: the action on the
     * first line, the (home- and middle-abbreviated) save directory on the second.
     */
    public static String scratchpadTooltip(String directory) {
        return directoryTooltip("Open " + SCRATCHPAD_NAME, directory);
    }

    private static String directoryTooltip(String heading, String directory) {
        String dir = directory == null ? "" : directory;
        return "<html>" + XmlUtils.escapeHtml(heading) + "<br>"
                + XmlUtils.escapeHtml(StringUtils.abbreviateMiddle(shortenHome(dir), "...", TOOLTIP_PATH_CHARS))
                + "</html>";
    }

    /** Replaces the user's home prefix with {@code ~} (Unix) or {@code %USERPROFILE%} (Windows). */
    static String shortenHome(String directory) {
        String home = System.getProperty("user.home", "");
        if (home.isEmpty() || !directory.startsWith(home)) {
            return directory;
        }
        String rest = directory.substring(home.length());
        if (rest.isEmpty()) {
            return homeMarker();
        }
        if (rest.charAt(0) != '/' && rest.charAt(0) != '\\' && rest.charAt(0) != File.separatorChar) {
            return directory;
        }
        return homeMarker() + rest;
    }

    private static String homeMarker() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "%USERPROFILE%" : "~";
    }

    /**
     * Writes {@code content} as a markdown file under {@code directory}, creating the
     * directory when missing.
     *
     * @param content  the message body; UTF-8
     * @param directory target folder
     * @param baseName hint for the file name (session or message id); sanitized
     * @return the file actually written
     * @throws IOException when the directory cannot be created or the file cannot be written
     */
    public static Path save(String content, Path directory, String baseName) throws IOException {
        if (directory == null) {
            throw new IOException("No save directory configured");
        }
        Files.createDirectories(directory);
        String stamp = LocalDateTime.now().format(STAMP);
        String base = sanitize(baseName);
        Path file = directory.resolve("beanbot-" + base + "-" + stamp + ".md");
        // Reserve the name atomically: concurrent saves of the same base take distinct files.
        for (int n = 2; ; n++) {
            try {
                Files.createFile(file);
                break;
            } catch (FileAlreadyExistsException ex) {
                file = directory.resolve("beanbot-" + base + "-" + stamp + "-" + n + ".md");
            }
        }
        try {
            Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Files.deleteIfExists(file);
            throw ex;
        }
        return file;
    }

    /**
     * Ensures {@link #SCRATCHPAD_NAME} exists under {@code directory}, creating the
     * directory and an empty file when missing while leaving existing content intact.
     *
     * @param directory target save folder
     * @return path to {@code scratchpad.txt}
     * @throws IOException when the directory or file cannot be created, or a directory
     *                     already occupies the scratchpad path
     */
    public static Path ensureScratchpad(Path directory) throws IOException {
        if (directory == null) {
            throw new IOException("No save directory configured");
        }
        Files.createDirectories(directory);
        Path scratchpad = directory.resolve(SCRATCHPAD_NAME);
        if (Files.isDirectory(scratchpad)) {
            throw new IOException(SCRATCHPAD_NAME + " is a directory");
        }
        if (!Files.exists(scratchpad)) {
            try {
                Files.createFile(scratchpad);
            } catch (FileAlreadyExistsException ex) {
                if (Files.isDirectory(scratchpad)) {
                    throw new IOException(SCRATCHPAD_NAME + " is a directory", ex);
                }
            }
        }
        return scratchpad;
    }

    /**
     * Runs {@link #save} on the dedicated writer instead of the sharing caller's thread;
     * an {@link IOException} arrives wrapped in a {@link CompletionException}.
     */
    public static CompletableFuture<Path> saveAsync(String content, Path directory, String baseName) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return save(content, directory, baseName);
            } catch (IOException ex) {
                throw new CompletionException(ex);
            }
        }, SAVE_RP);
    }

    /** Keeps [A-Za-z0-9._-] and collapses everything else, so the name is portable. */
    static String sanitize(String baseName) {
        if (baseName == null || baseName.isBlank()) {
            return "assistant";
        }
        String cleaned = baseName.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._-]+", "-")
                .replaceAll("^-+|-+$", "");
        return cleaned.isEmpty() ? "assistant" : cleaned;
    }
}
