package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
    /** One background writer for bubble saves; keeps file I/O off the common pool. */
    private static final RequestProcessor SAVE_RP = new RequestProcessor("beanbot-save", 1);

    private AssistantMessageSaver() {
    }

    /** Maximum tooltip path length; longer directories are shortened in the middle. */
    static final int TOOLTIP_PATH_CHARS = 60;

    /**
     * Two-line HTML tooltip for the bubble Save button: the action on the first
     * line, the (home- and middle-abbreviated) directory on the second.
     */
    public static String saveTooltip(String directory) {
        String dir = directory == null ? "" : directory;
        return "<html>Save content to<br>"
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
        if (rest.charAt(0) != '/' && rest.charAt(0) != '\\' && rest.charAt(0) != java.io.File.separatorChar) {
            return directory;
        }
        return homeMarker() + rest;
    }

    private static String homeMarker() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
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
        for (int n = 2; Files.exists(file); n++) {
            file = directory.resolve("beanbot-" + base + "-" + stamp + "-" + n + ".md");
        }
        Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
        return file;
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
