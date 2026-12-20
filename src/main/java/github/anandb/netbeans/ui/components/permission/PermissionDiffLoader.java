package github.anandb.netbeans.ui.components.permission;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.fasterxml.jackson.databind.JsonNode;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.support.ToolCallDiffParser;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/** Parses and expands permission diff previews off the Event Dispatch Thread. */
final class PermissionDiffLoader {

    /** File-change preparation (reads every changed file); keeps the common pool free. */
    private static final RequestProcessor DIFF_RP = new RequestProcessor("ACP-PermissionDiff", 2);

    private PermissionDiffLoader() {
    }

    static CompletableFuture<List<FileChange>> load(JsonNode toolCall) {
        return CompletableFuture.supplyAsync(() -> prepareFileChanges(toolCall), DIFF_RP);
    }

    /**
     * Runs on a background thread. Parses diff data from the tool call,
     * reads files from disk to expand fragments into full-file diffs,
     * and deduplicates. No Swing components are created here.
     */
    private static List<FileChange> prepareFileChanges(JsonNode toolCall) {
        List<FileChange> fragmentChanges = ToolCallDiffParser.parse(toolCall);
        if (fragmentChanges.isEmpty()) {
            return List.of();
        }

        // Expand each fragment individually (read full file, apply just this
        // fragment's change) without merging. A file with 3 edits produces 3
        // entries, each showing full-file diff with that one hunk applied.
        String cwd = getSessionDirectory();
        List<FileChange> expanded = new ArrayList<>();
        for (FileChange fc : fragmentChanges) {
            if (fc.status() == 'M' && !"unknown".equals(fc.filePath())
                    && !fc.oldContent().isEmpty()) {
                File f = resolveFilePath(fc.filePath(), cwd);
                if (f != null && f.isFile()) {
                    try {
                        String fullContent = Files.readString(f.toPath());
                        if (fullContent.contains(fc.oldContent())) {
                            String modified = fullContent.replace(fc.oldContent(), fc.newContent());
                            expanded.add(new FileChange(fc.filePath(), fullContent, modified, 'M'));
                            continue;
                        }
                    } catch (IOException e) {
                        // fall through to add fragment as-is
                    }
                }
            }
            expanded.add(fc);
        }

        // Dedup again after expansion — rawInput.diff and content[] can both
        // describe the same change and produce identical expanded files.
        // Ignore trailing newlines when comparing to handle diff parser variations.
        List<FileChange> dedupedExpanded = new ArrayList<>();
        for (FileChange fc : expanded) {
            boolean duplicate = false;
            for (FileChange ex : dedupedExpanded) {
                if (ex.filePath().equals(fc.filePath()) &&
                    ex.status() == fc.status() &&
                    trimSafe(ex.oldContent()).equals(trimSafe(fc.oldContent())) &&
                    trimSafe(ex.newContent()).equals(trimSafe(fc.newContent()))) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                dedupedExpanded.add(fc);
            }
        }
        return dedupedExpanded;
    }

    /** Strips the session working directory prefix from a file path for display. */
    static String displayPath(String filePath) {
        String cwd = getSessionDirectory();
        if (cwd != null && filePath.startsWith(cwd + "/")) {
            return filePath.substring(cwd.length() + 1);
        }
        return new File(filePath).getName();
    }

    /** Returns the current session's working directory, or null. */
    private static String getSessionDirectory() {
        SessionQuery sq = PlatformBridge.serviceSafe(SessionQuery.class);
        return sq != null ? sq.getCurrentSessionDirectory() : null;
    }

    /** Resolves a possibly-relative file path against the session directory. */
    private static File resolveFilePath(String path, String cwd) {
        if (path.startsWith("/")) return new File(path);
        if (cwd != null) return new File(cwd, path);
        return new File(path);
    }

    private static String trimSafe(String s) {
        if (s == null) return "";
        return s.trim();
    }
}
