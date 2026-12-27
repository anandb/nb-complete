package github.anandb.netbeans.support;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests for {@link BeanbotStashCleaner}. */
class BeanbotStashCleanerTest {

    private static final String INTERLEAVED_LIST = String.join("\n",
            "stash@{0}: beanbot: a",
            "stash@{1}: WIP on main: user work",
            "stash@{2}: beanbot: b",
            "stash@{3}: beanbot: c",
            "stash@{4}: On feat: user work 2",
            "stash@{5}: beanbot: d");

    @Test
    void parseRetainCountAcceptsNonNegativeIntegersAndRejectsInvalid() {
        assertEquals(OptionalInt.of(10), BeanbotStashCleaner.parseRetainCount("10"));
        assertEquals(OptionalInt.of(0), BeanbotStashCleaner.parseRetainCount(" 0 "));
        assertEquals(OptionalInt.of(25), BeanbotStashCleaner.parseRetainCount("25"));

        assertTrue(BeanbotStashCleaner.parseRetainCount(null).isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("").isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("   ").isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("-1").isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("abc").isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("10.5").isEmpty());
        assertTrue(BeanbotStashCleaner.parseRetainCount("999999999999").isEmpty());
    }

    @Test
    void selectRefsToDropSkipsUserStashesAndReversesOrder() {
        List<String> refs = BeanbotStashCleaner.selectRefsToDrop(INTERLEAVED_LIST, 1);
        assertEquals(List.of("stash@{5}", "stash@{3}", "stash@{2}"), refs);
    }

    @Test
    void selectRefsToDropWithZeroDropsAllMatchingInReverseOrder() {
        List<String> refs = BeanbotStashCleaner.selectRefsToDrop(INTERLEAVED_LIST, 0);
        assertEquals(List.of("stash@{5}", "stash@{3}", "stash@{2}", "stash@{0}"), refs);
    }

    @Test
    void selectRefsToDropWhenCountWithinRetainReturnsEmpty() {
        assertEquals(List.of(), BeanbotStashCleaner.selectRefsToDrop(INTERLEAVED_LIST, 4));
        assertEquals(List.of(), BeanbotStashCleaner.selectRefsToDrop(INTERLEAVED_LIST, 10));
        assertEquals(List.of(), BeanbotStashCleaner.selectRefsToDrop("", 0));
    }

    @Test
    void selectRefsToDropRejectsNegativeRetainCount() {
        assertThrows(IllegalArgumentException.class,
                () -> BeanbotStashCleaner.selectRefsToDrop(INTERLEAVED_LIST, -1));
    }

    @Test
    void cleanRunsGitListAndDropsInDescendingOrder(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        List<List<String>> calls = new ArrayList<>();
        String listOut = String.join("\n",
                "stash@{0}: beanbot: newest",
                "stash@{1}: WIP on main: keep",
                "stash@{2}: beanbot: mid",
                "stash@{3}: beanbot: oldest");
        BeanbotStashCleaner.GitRunner runner = (cwd, timeout, cmd) -> {
            assertEquals(repo, cwd);
            calls.add(Arrays.asList(cmd));
            if (cmd.length >= 3 && "list".equals(cmd[2])) {
                return new VcsUtils.CapturedCommand(false, 0, listOut, false);
            }
            return new VcsUtils.CapturedCommand(false, 0, "Dropped " + cmd[3], false);
        };

        BeanbotStashCleaner.CleanResult result = BeanbotStashCleaner.clean(repo, 1, runner);

        assertTrue(result.ok());
        assertEquals(3, result.totalMatching());
        assertEquals(2, result.dropped());
        assertEquals(1, result.retained());
        assertNull(result.errorMessage());
        assertEquals(List.of(
                List.of("git", "stash", "list", "--format=%gd: %s"),
                List.of("git", "stash", "drop", "stash@{3}"),
                List.of("git", "stash", "drop", "stash@{2}")), calls);
    }

    @Test
    void cleanDoesNotRunDropWhenNothingExceedsRetain(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        List<List<String>> calls = new ArrayList<>();
        String listOut = "stash@{0}: beanbot: one\nstash@{1}: beanbot: two\n";
        BeanbotStashCleaner.GitRunner runner = (cwd, timeout, cmd) -> {
            calls.add(Arrays.asList(cmd));
            return new VcsUtils.CapturedCommand(false, 0, listOut, false);
        };

        BeanbotStashCleaner.CleanResult result = BeanbotStashCleaner.clean(repo, 10, runner);

        assertTrue(result.ok());
        assertEquals(2, result.totalMatching());
        assertEquals(0, result.dropped());
        assertEquals(2, result.retained());
        assertEquals(1, calls.size());
    }

    @Test
    void cleanStopsOnFirstDropFailureAndReportsPartialCount(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        List<List<String>> calls = new ArrayList<>();
        BeanbotStashCleaner.GitRunner runner = (cwd, timeout, cmd) -> {
            calls.add(Arrays.asList(cmd));
            if ("list".equals(cmd[2])) {
                return new VcsUtils.CapturedCommand(false, 0, INTERLEAVED_LIST, false);
            }
            if ("stash@{3}".equals(cmd[3])) {
                return new VcsUtils.CapturedCommand(false, 1, "fatal: reflog error", false);
            }
            return new VcsUtils.CapturedCommand(false, 0, "Dropped", false);
        };

        BeanbotStashCleaner.CleanResult result = BeanbotStashCleaner.clean(repo, 1, runner);

        assertFalse(result.ok());
        assertEquals(4, result.totalMatching());
        assertEquals(1, result.dropped());
        assertEquals(3, result.retained());
        assertTrue(result.errorMessage().contains("stash@{3}"));
        assertEquals(3, calls.size(), "must stop after stash@{3} failure without dropping stash@{2}");
    }

    @Test
    void cleanReportsListFailureTimeoutOrTruncation(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        BeanbotStashCleaner.CleanResult nonZero = BeanbotStashCleaner.clean(repo, 10,
                (cwd, timeout, cmd) -> new VcsUtils.CapturedCommand(false, 128, "fatal: not a git repo", false));
        assertFalse(nonZero.ok());
        assertEquals(0, nonZero.dropped());

        BeanbotStashCleaner.CleanResult timedOut = BeanbotStashCleaner.clean(repo, 10,
                (cwd, timeout, cmd) -> new VcsUtils.CapturedCommand(true, -1, "", false));
        assertFalse(timedOut.ok());
        assertEquals(0, timedOut.dropped());

        BeanbotStashCleaner.CleanResult truncated = BeanbotStashCleaner.clean(repo, 10,
                (cwd, timeout, cmd) -> new VcsUtils.CapturedCommand(false, 0, "", true));
        assertFalse(truncated.ok());
        assertEquals(0, truncated.dropped());
    }
}
