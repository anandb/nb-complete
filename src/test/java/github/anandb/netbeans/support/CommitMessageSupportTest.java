package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import github.anandb.netbeans.support.CommitMessageSupport.CommitDiffContext;
import github.anandb.netbeans.support.CommitMessageSupport.DiffScope;

class CommitMessageSupportTest {

    @TempDir
    Path tempDir;

    private static void git(File dir, String... args) throws Exception {
        String[] cmd = new String[args.length + 5];
        cmd[0] = "git";
        cmd[1] = "-c";
        cmd[2] = "user.name=Test User";
        cmd[3] = "-c";
        cmd[4] = "user.email=test@example.com";
        System.arraycopy(args, 0, cmd, 5, args.length);
        VcsUtils.CapturedCommand res = VcsUtils.runCaptured(dir, 10, cmd);
        assertFalse(res.timedOut(), "git timed out: " + String.join(" ", args));
        assertEquals(0, res.exitCode(), "git failed: " + res.output());
    }

    private File initGitRepoWithCommits(int count) throws Exception {
        File repo = tempDir.toFile();
        git(repo, "init");
        Path readme = tempDir.resolve("README.md");
        for (int i = 1; i <= count; i++) {
            Files.writeString(readme, "commit " + i + "\n", StandardCharsets.UTF_8);
            git(repo, "add", "README.md");
            git(repo, "commit", "-m", "feat(core): subject " + i);
        }
        return repo;
    }

    @Test
    void stagedOnlyCollectsOnlyStagedIncludedFilesAndLastFiveSubjects() throws Exception {
        File repo = initGitRepoWithCommits(7);
        Files.writeString(tempDir.resolve("a.txt"), "staged-a\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("b.txt"), "staged-b\n", StandardCharsets.UTF_8);
        git(repo, "add", "a.txt", "b.txt");
        // Modify README in working tree only (unstaged)
        Files.writeString(tempDir.resolve("README.md"), "unstaged change\n", StandardCharsets.UTF_8);

        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                info, List.of(tempDir.resolve("a.txt").toFile()), DiffScope.STAGED_ONLY);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("staged-a"));
        assertFalse(ctx.diff().contains("staged-b"));
        assertFalse(ctx.diff().contains("unstaged change"));
        assertTrue(ctx.stat().contains("a.txt"));
        assertEquals(5, ctx.recentSubjects().size());
        assertEquals("feat(core): subject 7", ctx.recentSubjects().get(0));
        assertEquals("feat(core): subject 3", ctx.recentSubjects().get(4));
    }

    @Test
    void workingTreeCollectsTrackedDiffAndUntrackedFileContent() throws Exception {
        File repo = initGitRepoWithCommits(1);
        Files.writeString(tempDir.resolve("README.md"), "updated readme\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("new_file.txt"), "hello untracked\nline two\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("ignored_unselected.txt"), "do not include\n", StandardCharsets.UTF_8);

        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                info,
                List.of(tempDir.resolve("README.md").toFile(), tempDir.resolve("new_file.txt").toFile()),
                DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("updated readme"));
        assertTrue(ctx.diff().contains("+hello untracked"));
        assertTrue(ctx.diff().contains("+line two"));
        assertFalse(ctx.diff().contains("do not include"));
        assertTrue(ctx.stat().contains("new_file.txt"));
    }

    @Test
    void binaryUntrackedFileDoesNotDumpBinaryBytes() throws Exception {
        File repo = initGitRepoWithCommits(1);
        byte[] bin = new byte[] {0x00, 0x01, 0x02, (byte) 0xFF};
        Files.write(tempDir.resolve("blob.bin"), bin);

        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                info, List.of(tempDir.resolve("blob.bin").toFile()), DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("Binary file blob.bin added"));
    }

    @Test
    void reflectionFallbackPrefersStagedElseFallsBackToHead() throws Exception {
        File repo = initGitRepoWithCommits(1);
        Files.writeString(tempDir.resolve("README.md"), "working edit\n", StandardCharsets.UTF_8);
        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);

        // Nothing staged yet -> falls back to git diff HEAD
        CommitDiffContext headCtx = CommitMessageSupport.collectDiff(info, null, DiffScope.AUTO);
        assertFalse(headCtx.hasError());
        assertTrue(headCtx.hasChanges());
        assertTrue(headCtx.diff().contains("working edit"));

        // Stage another file -> staged diff wins
        Files.writeString(tempDir.resolve("staged.txt"), "only staged\n", StandardCharsets.UTF_8);
        git(repo, "add", "staged.txt");
        CommitDiffContext stagedCtx = CommitMessageSupport.collectDiff(info, null, DiffScope.AUTO);
        assertFalse(stagedCtx.hasError());
        assertTrue(stagedCtx.hasChanges());
        assertTrue(stagedCtx.diff().contains("only staged"));
        assertFalse(stagedCtx.diff().contains("working edit"));
    }

    @Test
    void cleanRepoReturnsEmptyContext() throws Exception {
        File repo = initGitRepoWithCommits(1);
        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(info, null, DiffScope.AUTO);
        assertFalse(ctx.hasError());
        assertFalse(ctx.hasChanges());
    }

    @Test
    void emptyIncludedListReturnsEmptyContext() throws Exception {
        File repo = initGitRepoWithCommits(1);
        Files.writeString(tempDir.resolve("README.md"), "dirty\n", StandardCharsets.UTF_8);
        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(info, List.of(), DiffScope.WORKING_TREE);
        assertFalse(ctx.hasError());
        assertFalse(ctx.hasChanges());
    }

    @Test
    void largeDiffIsCappedAt24KbWithStatPreserved() throws Exception {
        File repo = initGitRepoWithCommits(1);
        String line = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\n";
        Files.writeString(tempDir.resolve("big.txt"), line.repeat(600), StandardCharsets.UTF_8);
        git(repo, "add", "big.txt");

        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                info, List.of(tempDir.resolve("big.txt").toFile()), DiffScope.STAGED_ONLY);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.truncated());
        assertTrue(ctx.stat().contains("big.txt"));
        assertTrue(ctx.diff().contains("diff truncated at 24 KB"));
        assertTrue(ctx.diff().length() <= CommitMessageSupport.MAX_DIFF_CHARS + 128);
    }

    @Test
    void buildPromptForbidsToolsAndIncludesSections() {
        CommitDiffContext ctx = new CommitDiffContext(
                " src/App.java | 2 +-",
                "diff --git a/src/App.java b/src/App.java\n-old\n+new\n",
                List.of("fix(app): guard null input"),
                false,
                null);

        String prompt = CommitMessageSupport.buildPrompt(ctx);

        assertTrue(prompt.contains("Do NOT call any tools"));
        assertTrue(prompt.contains("fix(app): guard null input"));
        assertTrue(prompt.contains("src/App.java | 2 +-"));
        assertTrue(prompt.contains("+new"));
        assertThrows(IllegalArgumentException.class,
                () -> CommitMessageSupport.buildPrompt(CommitDiffContext.empty()));
    }

    @Test
    void sanitizeReplyStripsSurroundingMarkdownFencesAndTrims() {
        assertEquals("", CommitMessageSupport.sanitizeReply(null));
        assertEquals("", CommitMessageSupport.sanitizeReply("   \n\t  "));
        assertEquals("feat(ui): add button",
                CommitMessageSupport.sanitizeReply("  feat(ui): add button  \n"));
        assertEquals("feat(ui): add button\n\nAdds generate button.",
                CommitMessageSupport.sanitizeReply("```text\nfeat(ui): add button\n\nAdds generate button.\n```\n"));
        assertEquals("fix: handle empty diff",
                CommitMessageSupport.sanitizeReply("~~~\r\nfix: handle empty diff\r\n~~~"));
        assertEquals("", CommitMessageSupport.sanitizeReply("```\n   \n```"));
        assertEquals("", CommitMessageSupport.sanitizeReply("```\n```"));
        assertEquals("", CommitMessageSupport.sanitizeReply("```text\n```"));
        assertEquals("", CommitMessageSupport.sanitizeReply("~~~\n~~~"));
    }

    @Test
    void untrackedFileOver8KbIncludesInlineTruncationMarker() throws Exception {
        File repo = initGitRepoWithCommits(1);
        String line = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\n";
        Files.writeString(tempDir.resolve("large_untracked.txt"), line.repeat(160), StandardCharsets.UTF_8);

        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                info, List.of(tempDir.resolve("large_untracked.txt").toFile()), DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.truncated());
        assertTrue(ctx.diff().contains("... [file truncated at 8 KB]"));
        assertFalse(ctx.diff().contains("diff truncated at 24 KB"));
    }

    @Test
    void firstErrorTreatsTruncatedOutputAsSuccessAndBoundsRealErrors() {
        VcsUtils.CapturedCommand truncatedCap = new VcsUtils.CapturedCommand(
                false, 137, "diff --git a/a b/a\n+lots of lines", true);
        assertNull(CommitMessageSupport.firstError(truncatedCap));

        VcsUtils.CapturedCommand multilineErr = new VcsUtils.CapturedCommand(
                false, 128, "fatal: bad object\nline two\n" + "x".repeat(300), false);
        String summary = CommitMessageSupport.firstError(multilineErr);
        assertNotNull(summary);
        assertFalse(summary.contains("\n"));
        assertTrue(summary.length() <= CommitMessageSupport.MAX_ERROR_CHARS);
        assertTrue(summary.endsWith("\u2026"));
    }

    @Test
    void sanitizeReplyPreservesInternalCodeBlocksWhenNotSingleOuterFence() {
        String twoBlocks = "```\nfirst\n```\n\n```\nsecond\n```";
        assertEquals(twoBlocks, CommitMessageSupport.sanitizeReply(twoBlocks));

        String withBodyFence = "docs: add example\n\n```java\nint x = 1;\n```";
        assertEquals(withBodyFence, CommitMessageSupport.sanitizeReply(withBodyFence));
    }

    @Test
    void contextRecordNormalizesNullsAndErrorFactoryDefaults() {
        CommitDiffContext nulls = new CommitDiffContext(null, null, null, false, null);
        assertEquals("", nulls.stat());
        assertEquals("", nulls.diff());
        assertEquals(List.of(), nulls.recentSubjects());
        assertFalse(nulls.hasChanges());
        assertFalse(nulls.hasError());

        assertEquals("VCS command failed", CommitDiffContext.error(null).errorMessage());
        assertEquals("VCS command failed", CommitDiffContext.error("   ").errorMessage());
        assertEquals("boom", CommitDiffContext.error("  boom  ").errorMessage());
        assertTrue(CommitDiffContext.error("boom").hasError());
        assertFalse(new CommitDiffContext("", "", List.of(), false, "  ").hasError());
        assertFalse(CommitDiffContext.empty().hasChanges());
    }

    @Test
    void collectDiffRejectsUnresolvedRoots() throws Exception {
        File notDir = tempDir.resolve("plain.txt").toFile();
        Files.writeString(notDir.toPath(), "x", StandardCharsets.UTF_8);

        assertTrue(CommitMessageSupport.collectDiff(null, null, DiffScope.AUTO).hasError());
        assertTrue(CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(null, VcsUtils.VcsType.GIT), null, DiffScope.AUTO).hasError());
        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(notDir, VcsUtils.VcsType.GIT), null, DiffScope.AUTO);
        assertTrue(ctx.hasError());
        assertEquals("Repository root could not be resolved", ctx.errorMessage());
    }

    @Test
    void includedFilesAllOutsideRootReturnEmpty() throws Exception {
        File repo = initGitRepoWithCommits(1);
        File outside = tempDir.getParent().resolve("outside-pm.txt").toFile();

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT),
                Arrays.asList(outside, null), DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertFalse(ctx.hasChanges());
    }

    @Test
    void relativizePathsDropsNullOutsideRootItselfAndDuplicates() throws Exception {
        Files.writeString(tempDir.resolve("a.txt"), "a", StandardCharsets.UTF_8);
        Path nested = tempDir.resolve("b/c.txt");
        Files.createDirectories(nested.getParent());
        Files.writeString(nested, "c", StandardCharsets.UTF_8);
        File missingInside = tempDir.resolve("missing.txt").toFile();

        List<String> rel = CommitMessageSupport.relativizePaths(tempDir.toFile(), Arrays.asList(
                tempDir.resolve("a.txt").toFile(), null, tempDir.resolve("a.txt").toFile(),
                tempDir.getParent().resolve("outside.txt").toFile(), tempDir.toFile(),
                nested.toFile(), missingInside));

        assertEquals(List.of("a.txt", "b/c.txt", "missing.txt"), rel);
    }

    @Test
    void workingTreeWithoutHeadUsesStagedDiff() throws Exception {
        File repo = tempDir.toFile();
        git(repo, "init");
        Files.writeString(tempDir.resolve("staged.txt"), "no-head staged\n", StandardCharsets.UTF_8);
        git(repo, "add", "staged.txt");

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT),
                List.of(tempDir.resolve("staged.txt").toFile()), DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("no-head staged"));
        assertEquals(List.of(), ctx.recentSubjects(), "git log without HEAD yields no subjects");
    }

    @Test
    void nonGitDirectoryReportsErrorForIncludedAndFallbackPaths() throws Exception {
        Path plain = tempDir.resolve("plain");
        Files.createDirectories(plain);
        Files.writeString(plain.resolve("a.txt"), "a\n", StandardCharsets.UTF_8);
        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(plain.toFile(), VcsUtils.VcsType.GIT);

        assertTrue(CommitMessageSupport.collectDiff(
                info, List.of(plain.resolve("a.txt").toFile()), DiffScope.WORKING_TREE).hasError());
        assertTrue(CommitMessageSupport.collectDiff(info, null, DiffScope.AUTO).hasError());
    }

    @Test
    void reflectionFallbackStagedOnlyAndNoHeadReturnEmpty() throws Exception {
        File repo = initGitRepoWithCommits(1);
        VcsUtils.VcsInfo info = new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT);
        CommitDiffContext stagedOnly = CommitMessageSupport.collectDiff(info, null, DiffScope.STAGED_ONLY);
        assertFalse(stagedOnly.hasError());
        assertFalse(stagedOnly.hasChanges());

        Path freshDir = tempDir.resolve("fresh");
        Files.createDirectories(freshDir);
        git(freshDir.toFile(), "init");
        CommitDiffContext noHead = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(freshDir.toFile(), VcsUtils.VcsType.GIT), null, DiffScope.AUTO);
        assertFalse(noHead.hasError());
        assertFalse(noHead.hasChanges());
    }

    @Test
    void untrackedCrLfAndEmptyFilesAreNormalizedAndHeadered() throws Exception {
        File repo = initGitRepoWithCommits(1);
        Files.write(tempDir.resolve("crlf.txt"), "one\r\ntwo\rthree".getBytes(StandardCharsets.UTF_8));
        Files.writeString(tempDir.resolve("empty.txt"), "", StandardCharsets.UTF_8);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT),
                List.of(tempDir.resolve("crlf.txt").toFile(), tempDir.resolve("empty.txt").toFile()),
                DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("+one\n+two\n+three"));
        assertFalse(ctx.diff().contains("\r"));
        assertTrue(ctx.stat().contains("empty.txt"));
        assertTrue(ctx.diff().contains("+++ b/empty.txt"));
    }

    @Test
    void largeTrackedDiffSkipsUntrackedContentButKeepsStatLine() throws Exception {
        File repo = initGitRepoWithCommits(1);
        String line = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\n";
        Files.writeString(tempDir.resolve("README.md"), line.repeat(600), StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("new.txt"), "untracked-content-must-not-appear\n", StandardCharsets.UTF_8);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.GIT),
                List.of(tempDir.resolve("README.md").toFile(), tempDir.resolve("new.txt").toFile()),
                DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.truncated());
        assertTrue(ctx.stat().contains("new.txt"), "stat line is kept even when content is skipped");
        assertFalse(ctx.diff().contains("untracked-content-must-not-appear"));
    }

    @Test
    void truncateDiffTableDriven() {
        assertEquals("", CommitMessageSupport.truncateDiff(null, 10).text());
        assertFalse(CommitMessageSupport.truncateDiff(null, 10).truncated());
        assertEquals("", CommitMessageSupport.truncateDiff("", 10).text());
        assertEquals("short", CommitMessageSupport.truncateDiff("short", 10).text());
        assertFalse(CommitMessageSupport.truncateDiff("short", 10).truncated());

        String newlineCut = "x".repeat(8) + "\n" + "y".repeat(20);
        var cut = CommitMessageSupport.truncateDiff(newlineCut, 10);
        assertTrue(cut.truncated());
        assertEquals("x".repeat(8) + CommitMessageSupportTestNotice(), cut.text());

        String hardCut = "x".repeat(30);
        var hard = CommitMessageSupport.truncateDiff(hardCut, 10);
        assertTrue(hard.truncated());
        assertEquals("x".repeat(10) + CommitMessageSupportTestNotice(), hard.text());
    }

    private static String CommitMessageSupportTestNotice() {
        return "\n... [diff truncated at 24 KB; see diff summary above for full file list]";
    }

    @Test
    void buildPromptMinimalContextOmitsOptionalSectionsAndRejectsNull() {
        CommitDiffContext ctx = new CommitDiffContext("", "diff\n+x\n", List.of(), false, null);
        String prompt = CommitMessageSupport.buildPrompt(ctx);

        assertFalse(prompt.contains("Recent commit subjects"));
        assertFalse(prompt.contains("Diff summary"));
        assertTrue(prompt.contains("+x"));
        assertThrows(IllegalArgumentException.class, () -> CommitMessageSupport.buildPrompt(null));
    }

    @Test
    void sanitizeReplyEdgeBranches() {
        assertEquals("```text", CommitMessageSupport.sanitizeReply("```text"), "no newline: not a fence");
        assertEquals("msg", CommitMessageSupport.sanitizeReply("```\nmsg\n````"), "longer closing fence unwraps");
        String badClose = "```\nmsg\n``x`";
        assertEquals(badClose, CommitMessageSupport.sanitizeReply(badClose), "mixed closing line is not a fence");
        assertEquals("``\nmsg\n``", CommitMessageSupport.sanitizeReply("``\nmsg\n``"), "two-char fence is not a fence");
        assertEquals("msg", CommitMessageSupport.sanitizeReply("````\n```\nmsg\n```\n````"),
                "nested fences unwrap over two passes");
        assertEquals("x", CommitMessageSupport.sanitizeReply("~~~~\nx\n~~~~~"));
    }

    @Test
    void firstErrorTimeoutAndExitCodeBranches() {
        assertEquals("VCS command timed out",
                CommitMessageSupport.firstError(new VcsUtils.CapturedCommand(true, 0, "", false)));
        assertEquals("exit code 3",
                CommitMessageSupport.firstError(new VcsUtils.CapturedCommand(false, 3, "  ", false)));
        assertNull(CommitMessageSupport.firstError(new VcsUtils.CapturedCommand(false, 0, "ok", false)));
    }

    @Test
    void hgNonRepoDirectoryReportsError() throws Exception {
        Path plain = tempDir.resolve("plainhg");
        Files.createDirectories(plain);
        Files.writeString(plain.resolve("a.txt"), "a\n", StandardCharsets.UTF_8);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(plain.toFile(), VcsUtils.VcsType.HG),
                List.of(plain.resolve("a.txt").toFile()), DiffScope.WORKING_TREE);

        assertTrue(ctx.hasError());
    }

    @Test
    void hgWorkingTreeCollectsDiffUntrackedAndSubjects() throws Exception {
        Assumptions.assumeTrue(hgAvailable(), "hg not available");
        File repo = tempDir.toFile();
        hg(repo, "init");
        Files.writeString(tempDir.resolve("README.md"), "hg one\n", StandardCharsets.UTF_8);
        hg(repo, "add", "README.md");
        hg(repo, "commit", "-m", "feat(core): hg subject 1");
        Files.writeString(tempDir.resolve("README.md"), "hg edited\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("hgnew.txt"), "hg untracked\n", StandardCharsets.UTF_8);

        CommitDiffContext ctx = CommitMessageSupport.collectDiff(
                new VcsUtils.VcsInfo(repo, VcsUtils.VcsType.HG),
                List.of(tempDir.resolve("README.md").toFile(), tempDir.resolve("hgnew.txt").toFile()),
                DiffScope.WORKING_TREE);

        assertFalse(ctx.hasError(), ctx.errorMessage());
        assertTrue(ctx.hasChanges());
        assertTrue(ctx.diff().contains("hg edited"));
        assertTrue(ctx.diff().contains("+hg untracked"));
        assertEquals(List.of("feat(core): hg subject 1"), ctx.recentSubjects());
    }

    private static boolean hgAvailable() {
        try {
            return VcsUtils.runCaptured(null, 10, "hg", "--version").exitCode() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static void hg(File dir, String... args) throws Exception {
        List<String> parts = new ArrayList<>(List.of("hg"));
        parts.add(args[0]);
        if ("commit".equals(args[0])) {
            parts.add("--config");
            parts.add("ui.username=Test User");
        }
        parts.addAll(Arrays.asList(args).subList(1, args.length));
        String[] cmd = parts.toArray(String[]::new);
        VcsUtils.CapturedCommand res = VcsUtils.runCaptured(dir, 15, cmd);
        assertFalse(res.timedOut(), "hg timed out: " + String.join(" ", args));
        assertEquals(0, res.exitCode(), "hg failed: " + res.output());
    }
}
