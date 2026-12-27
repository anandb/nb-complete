package github.anandb.netbeans.support;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.pattern.BeanbotStashLinePattern;

/**
 * Selects and drops older {@code beanbot}-prefixed git stashes while retaining the
 * {@code N} most recent matching entries. Drops run in descending {@code stash@{N}}
 * index order so lower indices do not shift mid-cleanup.
 */
public final class BeanbotStashCleaner {

    private static final int CMD_TIMEOUT_SECONDS = 60;
    private static final int MAX_ERROR_CHARS = 200;

    private BeanbotStashCleaner() {
    }

    /** Subprocess seam for headless unit tests. */
    @FunctionalInterface
    interface GitRunner {
        VcsUtils.CapturedCommand run(File cwd, int timeoutSeconds, String... command) throws Exception;
    }

    /** Outcome of a clean-stashes run. */
    public record CleanResult(int totalMatching, int dropped, int retained, String errorMessage) {
        /** True when no git error occurred. */
        public boolean ok() {
            return errorMessage == null;
        }
    }

    /**
     * Parses a non-negative integer retain count from user input.
     *
     * @param raw text entered by the user
     * @return parsed count (&gt;= 0), or empty when blank, negative, or non-numeric
     */
    public static OptionalInt parseRetainCount(String raw) {
        if (raw == null) {
            return OptionalInt.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return OptionalInt.empty();
        }
        try {
            int value = Integer.parseInt(trimmed);
            return value >= 0 ? OptionalInt.of(value) : OptionalInt.empty();
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
        }
    }

    /**
     * Extracts {@code beanbot}-prefixed stash refs beyond the {@code retainCount} most recent,
     * reversed to descending index order (equivalent to {@code tail -n +(retain+1) | tac}).
     */
    public static List<String> selectRefsToDrop(String stashListOutput, int retainCount) {
        if (retainCount < 0) {
            throw new IllegalArgumentException("retainCount must be >= 0: " + retainCount);
        }
        List<String> matching = extractMatchingRefs(stashListOutput);
        if (matching.size() <= retainCount) {
            return List.of();
        }
        List<String> toDrop = new ArrayList<>(matching.subList(retainCount, matching.size()));
        Collections.reverse(toDrop);
        return List.copyOf(toDrop);
    }

    /**
     * Lists and drops old {@code beanbot}-prefixed stashes in {@code repoDir}, keeping
     * the {@code retainCount} most recent matching entries. Must be called off the EDT.
     */
    public static CleanResult clean(File repoDir, int retainCount) {
        return clean(repoDir, retainCount, VcsUtils::runCaptured);
    }

    static CleanResult clean(File repoDir, int retainCount, GitRunner runner) {
        if (repoDir == null || !repoDir.isDirectory()) {
            return new CleanResult(0, 0, 0, "Repository directory not found.");
        }
        if (retainCount < 0) {
            return new CleanResult(0, 0, 0, "Retain count must be 0 or greater.");
        }
        VcsUtils.CapturedCommand listRes;
        try {
            listRes = runner.run(repoDir, CMD_TIMEOUT_SECONDS,
                    "git", "stash", "list", "--format=%gd: %s");
        } catch (Exception ex) {
            return new CleanResult(0, 0, 0, "git stash list failed: " + summarizeError(ex));
        }
        String listFailure = commandError("git stash list", listRes);
        if (listFailure != null) {
            return new CleanResult(0, 0, 0, listFailure);
        }

        List<String> matching = extractMatchingRefs(listRes.output());
        int totalMatching = matching.size();
        if (totalMatching <= retainCount) {
            return new CleanResult(totalMatching, 0, totalMatching, null);
        }

        List<String> toDrop = new ArrayList<>(matching.subList(retainCount, totalMatching));
        Collections.reverse(toDrop);
        int dropped = 0;
        for (String ref : toDrop) {
            VcsUtils.CapturedCommand dropRes;
            try {
                dropRes = runner.run(repoDir, CMD_TIMEOUT_SECONDS, "git", "stash", "drop", ref);
            } catch (Exception ex) {
                return new CleanResult(totalMatching, dropped, totalMatching - dropped,
                        "git stash drop " + ref + " failed: " + summarizeError(ex));
            }
            String dropFailure = commandError("git stash drop " + ref, dropRes);
            if (dropFailure != null) {
                return new CleanResult(totalMatching, dropped, totalMatching - dropped, dropFailure);
            }
            dropped++;
        }
        return new CleanResult(totalMatching, dropped, totalMatching - dropped, null);
    }

    private static List<String> extractMatchingRefs(String stashListOutput) {
        if (stashListOutput == null || stashListOutput.isEmpty()) {
            return List.of();
        }
        List<String> matching = new ArrayList<>();
        for (String line : stashListOutput.split("\\r?\\n")) {
            String ref = BeanbotStashLinePattern.extractRef(line);
            if (ref != null) {
                matching.add(ref);
            }
        }
        return matching;
    }

    private static String commandError(String commandLabel, VcsUtils.CapturedCommand result) {
        if (result == null) {
            return commandLabel + " returned no result.";
        }
        if (result.timedOut()) {
            return commandLabel + " timed out after " + CMD_TIMEOUT_SECONDS + "s.";
        }
        if (result.truncated()) {
            return commandLabel + " output exceeded the capture limit.";
        }
        if (result.exitCode() != 0) {
            String detail = summarizeOutput(result.output());
            return detail.isEmpty()
                    ? commandLabel + " exited with code " + result.exitCode() + "."
                    : commandLabel + " failed: " + detail;
        }
        return null;
    }

    private static String summarizeError(Throwable ex) {
        String msg = ExceptionUtils.getMessage(ex);
        return msg == null || msg.isBlank() ? ex.getClass().getSimpleName() : summarizeOutput(msg);
    }

    private static String summarizeOutput(String raw) {
        if (raw == null) {
            return "";
        }
        String singleLine = raw.replace('\r', ' ').replace('\n', ' ').trim();
        if (singleLine.length() <= MAX_ERROR_CHARS) {
            return singleLine;
        }
        return singleLine.substring(0, MAX_ERROR_CHARS - 3) + "...";
    }
}
