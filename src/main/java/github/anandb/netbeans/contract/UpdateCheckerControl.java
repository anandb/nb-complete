package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import java.util.concurrent.CompletableFuture;

/**
 * Control interface for the background update checker.
 * Lower layers should depend on this interface rather than the concrete
 * manager/UpdateCheckerService.
 */
@HexagonalPort
public interface UpdateCheckerControl {

    /** Starts the background update-check loop. Safe to call multiple times. */
    void start();

    /** Called on install or upgrade to schedule the first check. */
    void onInstallOrUpgrade();

    /** Runs one update check immediately without changing the background schedule. */
    CompletableFuture<UpdateCheckResult> checkNow();

    /** Fetches release notes between the installed version and the latest published release. */
    CompletableFuture<ReleaseNotesResult> fetchMissingReleaseNotes();

    /** Outcome of one update check. */
    enum UpdateCheckResult {
        UPDATE_AVAILABLE,
        NO_UPDATE,
        UPDATE_SKIPPED,
        CHECK_FAILED
    }

    /** Status of a missing-release-notes lookup. */
    enum ReleaseNotesStatus {
        NOTES_AVAILABLE,
        UP_TO_DATE,
        NOTES_UNAVAILABLE,
        CHECK_FAILED
    }

    /** Result of fetching release notes for versions newer than the installed release. */
    record ReleaseNotesResult(
            ReleaseNotesStatus status,
            String currentVersion,
            String latestVersion,
            String markdown) {
    }
}
