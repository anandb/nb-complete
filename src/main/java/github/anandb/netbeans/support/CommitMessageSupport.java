package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/**
 * Pure VCS diff collection, prompt construction, and reply sanitization for AI commit message
 * generation. Stays strictly in {@code support/} with no Swing or {@code model/} dependencies.
 */
public final class CommitMessageSupport {

    private static final Logger LOG = Logger.from(CommitMessageSupport.class);

    /** Maximum diff body characters included in the prompt (24 KB). */
    public static final int MAX_DIFF_CHARS = 24 * 1024;

    /** Maximum bytes read per untracked file before truncating. */
    static final int MAX_UNTRACKED_FILE_BYTES = 8 * 1024;

    /** Number of recent commit subjects included as style context. */
    static final int RECENT_COMMIT_COUNT = 5;

    /** Timeout in seconds for each VCS subprocess call. */
    private static final int VCS_TIMEOUT_SECONDS = 15;

    private static final String TRUNCATION_NOTICE =
            "\n... [diff truncated at 24 KB; see diff summary above for full file list]";

    private static final String FILE_TRUNCATION_NOTICE = "... [file truncated at 8 KB]\n";

    /** Maximum characters kept in a single-line VCS error summary. */
    static final int MAX_ERROR_CHARS = 200;

    /** Scope of changes to diff against the repository. */
    public enum DiffScope {
        /** Staged changes only (Git {@code HEAD_VS_INDEX}). */
        STAGED_ONLY,
        /** Working-tree changes against HEAD including untracked files (Git {@code HEAD_VS_WORKING}). */
        WORKING_TREE,
        /** Fallback / VCS default: Git staged else HEAD; Mercurial working diff. */
        AUTO
    }

    /** Collected repository diff context ready for prompt construction. */
    public record CommitDiffContext(
            String stat,
            String diff,
            List<String> recentSubjects,
            boolean truncated,
            String errorMessage) {

        public CommitDiffContext {
            stat = stat == null ? "" : stat;
            diff = diff == null ? "" : diff;
            recentSubjects = recentSubjects == null ? List.of() : List.copyOf(recentSubjects);
        }

        public boolean hasChanges() {
            return !diff.isBlank();
        }

        public boolean hasError() {
            return errorMessage != null && !errorMessage.isBlank();
        }

        public static CommitDiffContext empty() {
            return new CommitDiffContext("", "", List.of(), false, null);
        }

        public static CommitDiffContext error(String message) {
            String safe = message == null || message.isBlank() ? "VCS command failed" : message.strip();
            return new CommitDiffContext("", "", List.of(), false, safe);
        }
    }

    /** Bounded truncation outcome. */
    record TruncatedText(String text, boolean truncated) {}

    private CommitMessageSupport() {
    }

    /**
     * Collects the diff, diff summary ({@code --stat}), and up to 5 recent commit subjects for
     * the given repository. Must be called off the EDT.
     *
     * @param vcsInfo repository root and VCS type
     * @param includedFiles files checked in the Commit dialog, or {@code null} when reflection
     *                      could not read the dialog table (triggers repository-wide fallback)
     * @param scope diff mode selected by the dialog (Git staged-only vs working-tree vs fallback)
     * @return collected diff context, empty when no changes exist, or an error context on failure
     */
    public static CommitDiffContext collectDiff(
            VcsUtils.VcsInfo vcsInfo, List<File> includedFiles, DiffScope scope) {
        if (vcsInfo == null || vcsInfo.rootDir() == null || !vcsInfo.rootDir().isDirectory()) {
            return CommitDiffContext.error("Repository root could not be resolved");
        }
        DiffScope effectiveScope = scope == null ? DiffScope.AUTO : scope;
        List<String> relativePaths = null;
        if (includedFiles != null) {
            if (includedFiles.isEmpty()) {
                return CommitDiffContext.empty();
            }
            relativePaths = relativizePaths(vcsInfo.rootDir(), includedFiles);
            if (relativePaths.isEmpty()) {
                return CommitDiffContext.empty();
            }
        }
        try {
            if (vcsInfo.type() == VcsUtils.VcsType.HG) {
                return collectHgDiff(vcsInfo.rootDir(), relativePaths);
            }
            return collectGitDiff(vcsInfo.rootDir(), relativePaths, effectiveScope);
        } catch (Exception ex) {
            LOG.log(Level.FINE, "Failed to collect commit diff: {0}", ex.getMessage());
            String msg = ex.getMessage();
            return CommitDiffContext.error(msg != null && !msg.isBlank() ? msg : ex.getClass().getSimpleName());
        }
    }

    private static CommitDiffContext collectGitDiff(
            File rootDir, List<String> relativePaths, DiffScope scope) throws Exception {
        String stat;
        String diff;
        boolean rawTruncated = false;

        if (relativePaths != null) {
            if (scope == DiffScope.STAGED_ONLY) {
                StatDiff pair = statAndDiff(
                        runGit(rootDir, relativePaths, "diff", "--cached", "--stat"),
                        runGit(rootDir, relativePaths, "diff", "--cached"), true);
                if (pair.error() != null) {
                    return CommitDiffContext.error(pair.error());
                }
                stat = pair.stat();
                diff = pair.diff();
                rawTruncated = pair.rawTruncated();
            } else {
                boolean hasHead = hasGitHead(rootDir);
                String[] statArgs = hasHead ? new String[] {"diff", "HEAD", "--stat"}
                        : new String[] {"diff", "--cached", "--stat"};
                String[] diffArgs = hasHead ? new String[] {"diff", "HEAD"}
                        : new String[] {"diff", "--cached"};
                StatDiff pair = statAndDiff(
                        runGit(rootDir, relativePaths, statArgs),
                        runGit(rootDir, relativePaths, diffArgs), true);
                if (pair.error() != null) {
                    return CommitDiffContext.error(pair.error());
                }
                stat = pair.stat();
                diff = pair.diff();
                rawTruncated = pair.rawTruncated();

                UntrackedAppend extra = appendUntracked(rootDir, stat, diff, rawTruncated,
                        listGitUntracked(rootDir, relativePaths));
                stat = extra.stat();
                diff = extra.diff();
                rawTruncated = extra.truncated();
            }
        } else {
            // Reflection fallback: git diff --staged, else git diff HEAD (unless STAGED_ONLY).
            VcsUtils.CapturedCommand stagedStat = runGit(rootDir, null, "diff", "--staged", "--stat");
            VcsUtils.CapturedCommand stagedDiff = runGit(rootDir, null, "diff", "--staged");
            String stagedErr = firstError(stagedDiff);
            if (stagedErr != null) {
                return CommitDiffContext.error(stagedErr);
            }
            if (!stagedDiff.output().isBlank() || scope == DiffScope.STAGED_ONLY) {
                StatDiff pair = statAndDiff(stagedStat, stagedDiff, true);
                stat = pair.stat();
                diff = pair.diff();
                rawTruncated = pair.rawTruncated();
            } else if (hasGitHead(rootDir)) {
                StatDiff pair = statAndDiff(
                        runGit(rootDir, null, "diff", "HEAD", "--stat"),
                        runGit(rootDir, null, "diff", "HEAD"), true);
                if (pair.error() != null) {
                    return CommitDiffContext.error(pair.error());
                }
                stat = pair.stat();
                diff = pair.diff();
                rawTruncated = pair.rawTruncated();
            } else {
                stat = "";
                diff = "";
            }
        }

        if (diff.isBlank()) {
            return CommitDiffContext.empty();
        }
        TruncatedText bounded = truncateDiff(diff, MAX_DIFF_CHARS);
        List<String> recent = readGitRecentSubjects(rootDir);
        return new CommitDiffContext(stat, bounded.text(), recent, rawTruncated || bounded.truncated(), null);
    }

    private static CommitDiffContext collectHgDiff(File rootDir, List<String> relativePaths) throws Exception {
        StatDiff pair = statAndDiff(
                runHg(rootDir, relativePaths, "diff", "--stat"),
                runHg(rootDir, relativePaths, "diff"), false);
        if (pair.error() != null) {
            return CommitDiffContext.error(pair.error());
        }
        String stat = pair.stat();
        String diff = pair.diff();
        boolean rawTruncated = pair.rawTruncated();

        if (relativePaths != null) {
            UntrackedAppend extra = appendUntracked(rootDir, stat, diff, rawTruncated,
                    listHgUntracked(rootDir, relativePaths));
            stat = extra.stat();
            diff = extra.diff();
            rawTruncated = extra.truncated();
        }

        if (diff.isBlank()) {
            return CommitDiffContext.empty();
        }
        TruncatedText bounded = truncateDiff(diff, MAX_DIFF_CHARS);
        List<String> recent = readHgRecentSubjects(rootDir);
        return new CommitDiffContext(stat, bounded.text(), recent, rawTruncated || bounded.truncated(), null);
    }

    private static boolean hasGitHead(File rootDir) {
        try {
            VcsUtils.CapturedCommand cmd = VcsUtils.runCaptured(
                    rootDir, VCS_TIMEOUT_SECONDS, "git", "rev-parse", "--verify", "--quiet", "HEAD");
            return !cmd.timedOut() && cmd.exitCode() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    /** Stat/diff pair from one diff invocation; {@code error} non-null when the diff command failed. */
    private record StatDiff(String stat, String diff, boolean rawTruncated, String error) {}

    /**
     * Combines a {@code diff --stat} and a {@code diff} capture. {@code truncatedStatUsable}
     * keeps the stat text when the stat command was truncated (git), which hg does not do.
     */
    private static StatDiff statAndDiff(VcsUtils.CapturedCommand statCmd, VcsUtils.CapturedCommand diffCmd,
                                        boolean truncatedStatUsable) {
        String err = firstError(diffCmd);
        if (err != null) {
            return new StatDiff(null, null, false, err);
        }
        String stat = (statCmd.exitCode() == 0 || (truncatedStatUsable && statCmd.truncated()))
                ? statCmd.output().strip() : "";
        return new StatDiff(stat, diffCmd.output(), diffCmd.truncated(), null);
    }

    /** Appends untracked files to stat/diff, or returns the inputs unchanged when there are none. */
    private static UntrackedAppend appendUntracked(File rootDir, String stat, String diff, boolean rawTruncated,
                                                   List<String> untracked) {
        if (untracked.isEmpty()) {
            return new UntrackedAppend(stat, diff, rawTruncated);
        }
        UntrackedAppend extra = appendUntrackedFiles(rootDir, stat, diff, untracked);
        return new UntrackedAppend(extra.stat(), extra.diff(), rawTruncated || extra.truncated());
    }

    private static List<String> listGitUntracked(File rootDir, List<String> relativePaths) {
        return listUntracked(rootDir, relativePaths, true);
    }

    private static List<String> listHgUntracked(File rootDir, List<String> relativePaths) {
        return listUntracked(rootDir, relativePaths, false);
    }

    private static List<String> listUntracked(File rootDir, List<String> relativePaths, boolean git) {
        try {
            VcsUtils.CapturedCommand cmd = git
                    ? runGit(rootDir, relativePaths, "ls-files", "--others", "--exclude-standard")
                    : runHg(rootDir, relativePaths, "status", "-un");
            if (cmd.timedOut() || cmd.exitCode() != 0 || cmd.output().isBlank()) {
                return List.of();
            }
            return parseNonBlankLines(cmd.output());
        } catch (Exception ex) {
            LOG.log(Level.FINE, "Could not list untracked {0} files: {1}", git ? "git" : "hg", ex.getMessage());
            return List.of();
        }
    }

    private static List<String> readGitRecentSubjects(File rootDir) {
        return readRecentSubjects(rootDir, true);
    }

    private static List<String> readHgRecentSubjects(File rootDir) {
        return readRecentSubjects(rootDir, false);
    }

    private static List<String> readRecentSubjects(File rootDir, boolean git) {
        try {
            VcsUtils.CapturedCommand cmd = git
                    ? VcsUtils.runCaptured(rootDir, VCS_TIMEOUT_SECONDS, "git", "log", "-n",
                            String.valueOf(RECENT_COMMIT_COUNT), "--format=%s")
                    : VcsUtils.runCaptured(rootDir, VCS_TIMEOUT_SECONDS, "hg", "log", "-l",
                            String.valueOf(RECENT_COMMIT_COUNT), "--template", "{desc|firstline}\n");
            if (cmd.timedOut() || cmd.exitCode() != 0 || cmd.output().isBlank()) {
                return List.of();
            }
            return parseNonBlankLines(cmd.output(), RECENT_COMMIT_COUNT);
        } catch (Exception ex) {
            LOG.log(Level.FINE, "Could not read recent {0} subjects: {1}", git ? "git" : "hg", ex.getMessage());
            return List.of();
        }
    }

    private static VcsUtils.CapturedCommand runGit(
            File rootDir, List<String> relativePaths, String... args) throws Exception {
        return runVcs(rootDir, List.of("git", "-c", "core.quotepath=false"), relativePaths, args);
    }

    private static VcsUtils.CapturedCommand runHg(
            File rootDir, List<String> relativePaths, String... args) throws Exception {
        return runVcs(rootDir, List.of("hg"), relativePaths, args);
    }

    private static VcsUtils.CapturedCommand runVcs(File rootDir, List<String> prefix,
            List<String> relativePaths, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(prefix.size() + args.length
                + (relativePaths == null ? 0 : relativePaths.size()));
        cmd.addAll(prefix);
        Collections.addAll(cmd, args);
        if (relativePaths != null && !relativePaths.isEmpty()) {
            cmd.add("--");
            cmd.addAll(relativePaths);
        }
        return VcsUtils.runCaptured(rootDir, VCS_TIMEOUT_SECONDS, cmd.toArray(String[]::new));
    }

    static String firstError(VcsUtils.CapturedCommand cmd) {
        if (cmd.timedOut()) {
            return "VCS command timed out";
        }
        // runCaptured destroys the subprocess once stdout hits CAPTURE_MAX_CHARS (2 MB), yielding
        // a non-zero exit code despite capturing usable diff output that will be capped at 24 KB.
        if (cmd.truncated() && cmd.output() != null && !cmd.output().isBlank()) {
            return null;
        }
        if (cmd.exitCode() != 0) {
            String out = summarizeError(cmd.output());
            return out.isEmpty() ? "exit code " + cmd.exitCode() : out;
        }
        return null;
    }

    private static String summarizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder collapsed = new StringBuilder(Math.min(raw.length(), MAX_ERROR_CHARS + 1));
        boolean inWhitespace = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!inWhitespace) {
                    collapsed.append(' ');
                    inWhitespace = true;
                }
            } else {
                collapsed.append(c);
                inWhitespace = false;
            }
            if (collapsed.length() > MAX_ERROR_CHARS) {
                return collapsed.substring(0, MAX_ERROR_CHARS - 1).stripTrailing() + "\u2026";
            }
        }
        return collapsed.toString().strip();
    }

    private record UntrackedAppend(String stat, String diff, boolean truncated) {}

    private static UntrackedAppend appendUntrackedFiles(
            File rootDir, String stat, String existingDiff, List<String> untrackedPaths) {
        StringBuilder statBuilder = new StringBuilder(stat == null ? "" : stat);
        StringBuilder diffBuilder = new StringBuilder(existingDiff == null ? "" : existingDiff);
        boolean truncated = false;
        Path rootPath = rootDir.toPath().toAbsolutePath().normalize();

        for (String rel : untrackedPaths) {
            String normalizedRel = rel.replace('\\', '/');
            if (!statBuilder.isEmpty()) {
                statBuilder.append('\n');
            }
            statBuilder.append(' ').append(normalizedRel).append(" | (new untracked file)");

            if (diffBuilder.length() >= MAX_DIFF_CHARS) {
                truncated = true;
                continue;
            }
            Path target = rootPath.resolve(normalizedRel).normalize();
            if (!target.startsWith(rootPath) || !Files.isRegularFile(target)) {
                continue;
            }
            if (!diffBuilder.isEmpty() && diffBuilder.charAt(diffBuilder.length() - 1) != '\n') {
                diffBuilder.append('\n');
            }
            int remaining = MAX_DIFF_CHARS - diffBuilder.length();
            int byteLimit = Math.min(MAX_UNTRACKED_FILE_BYTES, Math.max(256, remaining));
            UntrackedContent content = readBoundedFile(target, byteLimit);
            diffBuilder.append("diff --git a/").append(normalizedRel).append(" b/").append(normalizedRel)
                    .append("\nnew file (untracked)\n--- /dev/null\n+++ b/").append(normalizedRel).append('\n');
            if (content.binary()) {
                diffBuilder.append("Binary file ").append(normalizedRel).append(" added\n");
            } else {
                String text = content.text().replace("\r\n", "\n").replace('\r', '\n');
                if (!text.isEmpty()) {
                    String[] lines = text.split("\n", -1);
                    int count = (lines.length > 1 && lines[lines.length - 1].isEmpty())
                            ? lines.length - 1 : lines.length;
                    for (int i = 0; i < count; i++) {
                        diffBuilder.append('+').append(lines[i]).append('\n');
                    }
                }
                if (content.truncated()) {
                    if (!diffBuilder.isEmpty() && diffBuilder.charAt(diffBuilder.length() - 1) != '\n') {
                        diffBuilder.append('\n');
                    }
                    diffBuilder.append(FILE_TRUNCATION_NOTICE);
                    truncated = true;
                }
            }
        }
        return new UntrackedAppend(statBuilder.toString(), diffBuilder.toString(), truncated);
    }

    private record UntrackedContent(String text, boolean binary, boolean truncated) {}

    private static UntrackedContent readBoundedFile(Path path, int maxBytes) {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buf = in.readNBytes(maxBytes + 1);
            boolean truncated = buf.length > maxBytes;
            int len = truncated ? maxBytes : buf.length;
            for (int i = 0; i < len; i++) {
                if (buf[i] == 0) {
                    return new UntrackedContent("", true, false);
                }
            }
            return new UntrackedContent(new String(buf, 0, len, StandardCharsets.UTF_8), false, truncated);
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Could not read untracked file {0}: {1}", new Object[] {path, ex.getMessage()});
            return new UntrackedContent("", false, false);
        }
    }

    /**
     * Converts absolute files to unique repository-relative forward-slash paths, dropping any
     * path outside {@code rootDir}.
     */
    static List<String> relativizePaths(File rootDir, List<File> files) {
        Path root = normalizePath(rootDir);
        Set<String> unique = new LinkedHashSet<>();
        for (File file : files) {
            if (file == null) {
                continue;
            }
            Path candidate = normalizePath(file);
            if (!candidate.startsWith(root) || candidate.equals(root)) {
                continue;
            }
            String rel = root.relativize(candidate).toString().replace('\\', '/');
            if (!rel.isEmpty() && !rel.startsWith("..")) {
                unique.add(rel);
            }
        }
        return List.copyOf(unique);
    }

    private static Path normalizePath(File file) {
        Path path = file.toPath().toAbsolutePath().normalize();
        try {
            if (Files.exists(path)) {
                return path.toRealPath();
            }
            Path parent = path.getParent();
            if (parent != null && Files.exists(parent)) {
                return parent.toRealPath().resolve(path.getFileName());
            }
        } catch (IOException ignored) {
            // Fall back to lexical normalization when real-path resolution fails.
        }
        return path;
    }

    /** Caps {@code diff} at {@code maxChars}, breaking cleanly on a newline when possible. */
    static TruncatedText truncateDiff(String diff, int maxChars) {
        if (diff == null || diff.isEmpty()) {
            return new TruncatedText("", false);
        }
        if (diff.length() <= maxChars) {
            return new TruncatedText(diff, false);
        }
        int cut = maxChars;
        int lastNewline = diff.lastIndexOf('\n', maxChars);
        if (lastNewline > maxChars / 2) {
            cut = lastNewline;
        }
        return new TruncatedText(diff.substring(0, cut) + TRUNCATION_NOTICE, true);
    }

    /**
     * Builds the no-tools commit message generation prompt from the collected diff context.
     */
    public static String buildPrompt(CommitDiffContext context) {
        if (context == null || !context.hasChanges()) {
            throw new IllegalArgumentException("CommitDiffContext must contain changes");
        }
        StringBuilder sb = new StringBuilder(Math.min(context.diff().length() + 1024, MAX_DIFF_CHARS + 2048));
        sb.append("Write a git/mercurial commit message for the changes below.\n\n");
        sb.append("Rules:\n");
        sb.append("- Do NOT call any tools, read files, or run commands. Use ONLY the diff and context below.\n");
        sb.append("- Output ONLY the raw commit message text with no Markdown code fences, no quotes, ");
        sb.append("and no preamble or explanation.\n");
        sb.append("- Write a concise, imperative subject line (under 72 characters). ");
        sb.append("Add a blank line and a short body only if the changes need extra context.\n");
        if (!context.recentSubjects().isEmpty()) {
            sb.append("- Match the style and conventions of the recent commits below when appropriate.\n");
        }

        if (!context.recentSubjects().isEmpty()) {
            sb.append("\nRecent commit subjects:\n");
            for (String subject : context.recentSubjects()) {
                sb.append("- ").append(subject).append('\n');
            }
        }

        if (!context.stat().isBlank()) {
            sb.append("\nDiff summary (--stat):\n");
            sb.append(context.stat().strip()).append('\n');
        }

        sb.append("\nDiff:\n");
        sb.append(context.diff().stripTrailing()).append('\n');
        return sb.toString();
    }

    /**
     * Strips accidental surrounding Markdown code fences ({@code ```} or {@code ~~~}) and trims
     * whitespace from the assistant's reply. Returns an empty string when no text remains.
     */
    public static String sanitizeReply(String rawReply) {
        if (rawReply == null || rawReply.isBlank()) {
            return "";
        }
        String text = rawReply.replace("\r\n", "\n").replace('\r', '\n').strip();
        for (int pass = 0; pass < 2; pass++) {
            String unwrapped = stripOuterCodeFence(text);
            if (unwrapped.equals(text)) {
                break;
            }
            text = unwrapped.strip();
        }
        return text;
    }

    private static String stripOuterCodeFence(String text) {
        if (text.length() < 6) {
            return text;
        }
        char fenceChar = text.charAt(0);
        if (fenceChar != '`' && fenceChar != '~') {
            return text;
        }
        int openLen = countLeading(text, fenceChar);
        if (openLen < 3) {
            return text;
        }
        int firstNewline = text.indexOf('\n');
        if (firstNewline < 0) {
            return text;
        }
        int lastNewline = text.lastIndexOf('\n');
        if (lastNewline < firstNewline) {
            return text;
        }
        String lastLine = text.substring(lastNewline + 1).strip();
        if (!isClosingFenceLine(lastLine, fenceChar, openLen)) {
            return text;
        }
        if (lastNewline == firstNewline) {
            return "";
        }
        String inner = text.substring(firstNewline + 1, lastNewline);
        // Do not unwrap if an intermediate line closes the fence early (two separate code blocks).
        for (String line : inner.split("\n", -1)) {
            if (isClosingFenceLine(line.strip(), fenceChar, openLen)) {
                return text;
            }
        }
        return inner;
    }

    private static int countLeading(String text, char ch) {
        int i = 0;
        while (i < text.length() && text.charAt(i) == ch) {
            i++;
        }
        return i;
    }

    private static boolean isClosingFenceLine(String trimmedLine, char fenceChar, int minLen) {
        if (trimmedLine.length() < minLen) {
            return false;
        }
        for (int i = 0; i < trimmedLine.length(); i++) {
            if (trimmedLine.charAt(i) != fenceChar) {
                return false;
            }
        }
        return true;
    }

    private static List<String> parseNonBlankLines(String output) {
        return parseNonBlankLines(output, Integer.MAX_VALUE);
    }

    private static List<String> parseNonBlankLines(String output, int limit) {
        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.strip();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
                if (lines.size() >= limit) {
                    break;
                }
            }
        }
        return List.copyOf(lines);
    }
}
