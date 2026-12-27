package github.anandb.netbeans.manager;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.Logger;

/**
 * Retry and fallback policies for session RPC calls. Holds the startup retry
 * window, OMP model-restore retry schedule, and the per-session MCP rejection
 * receipt flag.
 */
final class SessionRetryCoordinator {

    private static final Logger LOG = Logger.from(SessionRetryCoordinator.class);

    /** How long after a fresh handshake a session call may still be retried. */
    private static final long HARNESS_STARTUP_WINDOW_MS = 60_000;

    /** OMP harness id, resolved once: the retry chain must not pay a catalog lookup per attempt. */
    private static final String OMP_HARNESS_ID = "omp";

    private final ProcessManager processManager;
    private final RequestProcessor timerRp;
    private final Supplier<String> harnessId;

    /**
     * True between a fresh server process finishing its {@code initialize}
     * handshake and the first session it actually opens. Only while this holds
     * do {@code session/list} and {@code session/load} retry a failed call: a
     * harness that has just been started (or switched to) answers them with a
     * generic internal error until its own CLI/SDK, plugin and skill activation
     * has finished (opencode#57204, claude-agent-acp bootstrap). Once the
     * harness has opened a session it is warm, so later failures are real and
     * must surface at once instead of being retried.
     */
    private volatile boolean harnessStartupPending;

    /** Wall-clock end of the startup window opened by the ready handler. */
    private volatile long harnessStartupDeadlineNanos;

    /**
     * Delays before each startup retry. Startup activation can take tens of
     * seconds on a large skill/plugin set, so the attempts are spread out rather
     * than fired rapidly; nothing here runs on the EDT.
     */
    private volatile long[] startupRetryDelaysMs = {2_000, 4_000, 8_000};

    /**
     * Model-restore retries for OMP. Its model catalogue can arrive a few seconds after
     * {@code initialize}; a session whose saved model is not there yet can be restored
     * once the catalogue settles. The three waits cover ~10 s, then the real failure is
     * reported. No other harness retries this answer — theirs is permanent.
     */
    private volatile long[] modelRestoreRetryDelaysMs = {2_000, 3_000, 5_000};

    /**
     * Wall-clock cap for one model-restore retry chain. The per-attempt {@code orTimeout}
     * bounds a single RPC; this bounds their sum, so a hanging server cannot turn the
     * ~10 s window into attempts × 2 min. Only binds when attempts themselves stall.
     */
    private volatile long modelRestoreRetryBudgetMs = 60_000;

    /**
     * True when the {@code session/new} or load currently in flight was rejected for its MCP
     * config and retried without servers. Resets per request: the {@code ToolExecutor} latch
     * persists for the process, this does not.
     */
    private volatile boolean lastSessionRejectedMcp;

    SessionRetryCoordinator(ProcessManager processManager, RequestProcessor timerRp,
                            Supplier<String> harnessId) {
        this.processManager = processManager;
        this.timerRp = timerRp;
        this.harnessId = harnessId;
    }

    void beginHarnessStartupWindow() {
        harnessStartupPending = true;
        harnessStartupDeadlineNanos = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(HARNESS_STARTUP_WINDOW_MS);
    }

    void markHarnessWarm() {
        harnessStartupPending = false;
    }

    void resetMcpRejection() {
        lastSessionRejectedMcp = false;
    }

    boolean wasMcpRejected() {
        return lastSessionRejectedMcp;
    }

    /** Test hook: shrinks the model-restore retry delays so tests need not wait. */
    void setModelRestoreRetryDelaysForTest(long[] delaysMs) {
        modelRestoreRetryDelaysMs = delaysMs;
    }

    /** Test hook: marks the startup window without going through a handshake. */
    void setHarnessStartupPendingForTest(boolean pending) {
        harnessStartupPending = pending;
        harnessStartupDeadlineNanos = pending
                ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HARNESS_STARTUP_WINDOW_MS) : 0L;
    }

    /** Test hook: shrinks the startup retry delays so tests need not wait. */
    void setStartupRetryDelaysForTest(long[] delaysMs) {
        startupRetryDelaysMs = delaysMs;
    }

    /** Test hook: shrinks the model-restore retry budget so tests need not stall. */
    void setModelRestoreRetryBudgetForTest(long budgetMs) {
        modelRestoreRetryBudgetMs = budgetMs;
    }

    /**
     * Executes a request function with automatic retry on InvalidParams errors
     * by disabling MCP server support and retrying once.
     *
     * @param reportRejection when true, a rejection arms the session-start receipt flag;
     *                        only session/new passes true. Load paths must not touch it:
     *                        a background export retry would otherwise stamp the flag for
     *                        an unrelated later session.
     */
    <T> CompletableFuture<T> withMcpFallback(
            String operationName,
            Supplier<CompletableFuture<T>> requestFn,
            long startNanos,
            boolean reportRejection) {
        return requestFn.get().handle((res, ex) -> {
            if (ex == null) return CompletableFuture.completedFuture(res);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            if (ex instanceof TimeoutException) {
                LOG.warn("{0} timed out after {1}ms", operationName, durationMs);
            } else {
                LOG.warn("{0} failed after {1}ms: {2}", operationName, durationMs, ExceptionUtils.getMessage(ex));
            }
            Throwable cause = (ex instanceof CompletionException) ? ex.getCause() : ex;
            if (SessionErrors.isInvalidParamsError(cause) && !processManager.getToolExecutor().isDisabled()) {
                LOG.warn("{0} failed with Invalid Params, retrying without MCP", operationName);
                if (reportRejection) {
                    lastSessionRejectedMcp = true;
                }
                processManager.getToolExecutor().disable();
                return requestFn.get();
            }
            return CompletableFuture.<T>failedFuture(ex);
        }).thenCompose(f -> f);
    }

    /**
     * Retries {@code session/load} when OMP reports that its model catalogue has not
     * caught up with a stored session yet ({@code Could not restore model <id>}). The
     * catalogue is populated asynchronously after {@code initialize}, so the same load
     * succeeds seconds later; other harnesses never get this retry. Bounded by
     * {@link #modelRestoreRetryDelaysMs} (~10 s) so a genuinely deleted model still
     * reaches {@code onSessionLoadFailed} promptly. Nothing here runs on the EDT.
     */
    <T> CompletableFuture<T> withModelRestoreRetry(
            String operationName, IntFunction<CompletableFuture<T>> requestFn, int attempt,
            long startNanos) {
        return withModelRestoreRetry(operationName, requestFn, attempt, startNanos,
                modelRestoreRetryDelaysMs, modelRestoreRetryBudgetMs);
    }

    private <T> CompletableFuture<T> withModelRestoreRetry(
            String operationName, IntFunction<CompletableFuture<T>> requestFn, int attempt,
            long startNanos, long[] delaysMs, long budgetMs) {
        return requestFn.apply(attempt).handle((res, ex) -> {
            if (ex == null) {
                return CompletableFuture.completedFuture(res);
            }
            if (SessionErrors.modelRestoreFailure(ex) == null
                    || !OMP_HARNESS_ID.equals(harnessId.get())
                    || attempt >= delaysMs.length) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            long delayMs = delaysMs[attempt];
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            if (elapsedMs + delayMs > budgetMs) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            LOG.fine("{0} failed because OMP''s model catalogue was still loading, "
                    + "retrying in {1}ms (retry {2} of {3}): {4}",
                    operationName, delayMs, attempt + 1, delaysMs.length,
                    ExceptionUtils.getMessage(ex));
            return retryAfter(delayMs,
                    () -> withModelRestoreRetry(operationName, requestFn, attempt + 1,
                            startNanos, delaysMs, budgetMs));
        }).thenCompose(f -> f);
    }

    /**
     * Retries a session call that failed while the harness was still starting.
     * A freshly started agent answers {@code session/list} and
     * {@code session/load} with a generic internal error until its own CLI/SDK,
     * plugin and skill activation has finished (opencode#57204); the identical
     * request succeeds seconds later. Only the startup window retries — once the
     * harness has opened a session, a failure is real and propagates unchanged.
     * The retry itself is bounded by {@link #startupRetryDelaysMs} and by the
     * {@link #HARNESS_STARTUP_WINDOW_MS} window opened at the handshake.
     */
    <T> CompletableFuture<T> withStartupRetry(
            String operationName,
            Supplier<CompletableFuture<T>> requestFn,
            int attempt) {
        return requestFn.get().handle((res, ex) -> {
            if (ex == null) {
                return CompletableFuture.completedFuture(res);
            }
            if (!harnessStartupPending
                    || System.nanoTime() > harnessStartupDeadlineNanos
                    || attempt >= startupRetryDelaysMs.length
                    || !SessionErrors.isStartupRetryable(ex)) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            long delayMs = startupRetryDelaysMs[attempt];
            LOG.log(Level.INFO, "{0} failed while the harness was still starting, "
                    + "retrying in {1}ms (attempt {2}): {3}",
                    operationName, delayMs, attempt + 2, ExceptionUtils.getMessage(ex));
            return retryAfter(delayMs,
                    () -> withStartupRetry(operationName, requestFn, attempt + 1));
        }).thenCompose(f -> f);
    }

    /** Runs {@code next} on the timer processor after {@code delayMs}, off the shared default pool. */
    private <T> CompletableFuture<T> retryAfter(long delayMs, Supplier<CompletableFuture<T>> next) {
        CompletableFuture<T> result = new CompletableFuture<>();
        timerRp.post(() -> {
            try {
                next.get().whenComplete((value, ex) -> {
                    if (ex != null) {
                        result.completeExceptionally(ex);
                    } else {
                        result.complete(value);
                    }
                });
            // CHECKSTYLE:SUPPRESS: IllegalCatch — must complete returned future even on Error/LinkageError
            } catch (Throwable ex) {
                result.completeExceptionally(ex);
            }
        }, AgentUtils.clampMillis(delayMs));
        return result;
    }
}
