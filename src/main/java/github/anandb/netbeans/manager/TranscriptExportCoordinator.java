package github.anandb.netbeans.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.manager.strategy.MessageTypeRegistry;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ProjectPaths;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Owns background transcript export: admission, replay collection, quiet-drain
 * completion, and conversion through the shared update dispatcher.
 */
final class TranscriptExportCoordinator {

    @FunctionalInterface
    interface LoadRequestSender {
        CompletableFuture<LoadedSessionRegistry.LoadedOptions> send(
                String sessionId, String cwd, long start, boolean forceLoad,
                boolean readOnlyRetry, boolean allowClose, boolean forceResume);
    }

    private static final Logger LOG = Logger.from(TranscriptExportCoordinator.class);

    /** Replay conversion for a transcript export; a large drain must not delay timers. */
    private static final RequestProcessor TRANSCRIPT_RP =
            new RequestProcessor("ACP-TranscriptExport", 1);

    private final ProcessManager processManager;
    private final SessionStateMachine sessionStateMachine;
    private final TurnLifecycleController turnLifecycle;
    private final SessionRetryCoordinator retryCoordinator;
    private final SessionCacheManager cacheManager;
    private final RequestProcessor timerRp;
    private final Supplier<String> currentSessionId;
    private final Function<String, String> workingDirectoryResolver;
    private final LoadRequestSender loadRequestSender;
    private final Runnable beginExplicitOp;
    private final Runnable endExplicitOp;

    /**
     * Active background transcript capture, or null. While set, replayed
     * {@code session/update} notifications for its session are collected for
     * export and never routed to the display pipeline.
     */
    private final AtomicReference<TranscriptCapture> transcriptCapture = new AtomicReference<>();
    private volatile long transcriptCaptureMaxDrainMs = TranscriptCapture.DRAIN_MAX_MS;
    private volatile long transcriptCaptureTimeoutMs = TimeUnit.MINUTES.toMillis(2);

    TranscriptExportCoordinator(
            ProcessManager processManager,
            SessionStateMachine sessionStateMachine,
            TurnLifecycleController turnLifecycle,
            SessionRetryCoordinator retryCoordinator,
            SessionCacheManager cacheManager,
            RequestProcessor timerRp,
            Supplier<String> currentSessionId,
            Function<String, String> workingDirectoryResolver,
            LoadRequestSender loadRequestSender,
            Runnable beginExplicitOp,
            Runnable endExplicitOp) {
        this.processManager = processManager;
        this.sessionStateMachine = sessionStateMachine;
        this.turnLifecycle = turnLifecycle;
        this.retryCoordinator = retryCoordinator;
        this.cacheManager = cacheManager;
        this.timerRp = timerRp;
        this.currentSessionId = currentSessionId;
        this.workingDirectoryResolver = workingDirectoryResolver;
        this.loadRequestSender = loadRequestSender;
        this.beginExplicitOp = beginExplicitOp;
        this.endExplicitOp = endExplicitOp;
    }

    /** Test hook for exercising the capture drain deadline without waiting ten seconds. */
    void setMaxDrainMsForTest(long maxDrainMs) {
        transcriptCaptureMaxDrainMs = maxDrainMs;
    }

    /** Test hook for exercising the whole-capture timeout without waiting two minutes. */
    void setTimeoutMsForTest(long timeoutMs) {
        transcriptCaptureTimeoutMs = timeoutMs;
    }

    boolean isActive() {
        return transcriptCapture.get() != null;
    }

    boolean isActive(String sessionId) {
        TranscriptCapture capture = transcriptCapture.get();
        return capture != null && sessionId != null && sessionId.equals(capture.sessionId());
    }

    /**
     * Routes an incoming update to the active capture when it owns that stream.
     *
     * @return true when the update was collected for export and must not reach the display
     */
    boolean routeUpdate(SessionUpdate update, String updateSessionId) {
        TranscriptCapture capture = transcriptCapture.get();
        if (capture == null) {
            return false;
        }
        if (capture.serverGeneration() != processManager.serverGeneration()) {
            // A new server process owns the stream now: the captured replay
            // is dead, and its orphan load must not leak to the display.
            abort(new IllegalStateException("the server was restarted"));
        } else if (capture.accepts(updateSessionId)) {
            capture.collect(update);
            return true;
        }
        return false;
    }

    /**
     * Replays the current session's full transcript through a background
     * {@code session/load} and returns it as {@link ProcessedMessage}s. The
     * replay never reaches the display: {@link #routeUpdate} routes it to the
     * capture's collector for the drain window, and the collected updates
     * are dispatched through the {@link UpdateDispatcher} with a collecting
     * {@link UIHandler} once the replay goes quiet. No session events are
     * fired, so the thread keeps its trimmed state, scroll position and pins.
     * <p>
     * The load cancels/closes the session on the server first, so a turn in
     * flight would be killed: the caller gates on turn-idle, the send pipeline
     * refuses prompts while a capture is active, and a turn that starts anyway
     * aborts it in {@link TurnLifecycleController#onTurnStarted()}.
     */
    CompletableFuture<List<ProcessedMessage>> capture(String sessionId) {
        if (isBlank(sessionId) || !sessionId.equals(currentSessionId.get())) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "only the current session can be exported in the background"));
        }
        if (processManager.isSessionLoadUnsupported()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the harness does not implement session/load"));
        }
        if (!sessionStateMachine.canLoadSession()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the session is busy (state " + sessionStateMachine.getState() + ")"));
        }
        if (turnLifecycle.isTurnInFlight() || turnLifecycle.isTurnActive()) {
            return CompletableFuture.failedFuture(new IllegalStateException("a prompt is still active"));
        }
        TranscriptCapture existing = transcriptCapture.get();
        if (existing != null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "a transcript export is already running"));
        }

        String workingCwd = workingDirectoryResolver.apply(sessionId);
        if (isBlank(workingCwd)) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "no working directory known for the session"));
        }

        final String targetCwd = ProjectPaths.nativeForm(workingCwd);
        final long start = System.nanoTime();
        // Replay tool calls reuse the live session's message ids; without this
        // the tool-call cache would drop them as already completed.
        TranscriptCapture capture = new TranscriptCapture(sessionId, processManager.serverGeneration(),
                sid -> cacheManager.isDescendantOfCurrent(sid, sessionId), transcriptCaptureMaxDrainMs);
        synchronized (turnLifecycle.admissionLock()) {
            if (turnLifecycle.isTurnInFlight() || turnLifecycle.isTurnActive()) {
                return CompletableFuture.failedFuture(new IllegalStateException("a prompt is still active"));
            }
            if (!transcriptCapture.compareAndSet(null, capture)) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "a transcript export is already running"));
            }
            // Replay tool calls reuse live message ids, so invalidate only after
            // this capture has won admission.
            MessageTypeRegistry.invalidateSession(sessionId);
        }

        beginExplicitOp.run();
        CompletableFuture<LoadedSessionRegistry.LoadedOptions> loadFuture = retryCoordinator.withMcpFallback(
                "session/load (export)",
                () -> retryCoordinator.withStartupRetry("session/load (export)",
                        () -> sendExportLoad(capture, sessionId, targetCwd, start, false), 0), start, false)
                .handle((res, ex) -> {
                    if (ex != null && SessionErrors.isLostTurn(ex)) {
                        // Same recovery as a display load: re-attach read-only so
                        // the transcript still loads (Hermes unknown_execution).
                        LOG.info("session/load (export): lost turn blocks the attach for {0}, "
                                + "retrying without editor MCP servers", sessionId);
                        return retryCoordinator.withMcpFallback("session/load (export retry)",
                                () -> retryCoordinator.withStartupRetry("session/load (export retry)",
                                        () -> sendExportLoad(capture, sessionId, targetCwd, start, true), 0), start,
                                false);
                    }
                    return ex == null ? CompletableFuture.completedFuture(res)
                            : CompletableFuture.<LoadedSessionRegistry.LoadedOptions>failedFuture(ex);
                })
                .thenCompose(f -> f);
        loadFuture.whenComplete((res, ex) -> {
            if (ex != null && SessionErrors.isMethodNotFound(ex)) {
                processManager.markSessionLoadUnsupported();
            }
            if (ex != null) {
                LOG.warn("session/load (export) failed: {0}", SessionErrors.rootMessage(ex));
                abort(ex);
                return;
            }
            if (processManager.isSessionLoadUnsupported()) {
                abort(new IllegalStateException(
                        "the harness does not implement session/load"));
                return;
            }
            capture.markResponseReceived();
            waitForQuietDrain(capture);
        });

        // Arm the deadline only after the load has been issued and registered,
        // or a very short timeout can abort before the raw future exists to cancel.
        timerRp.post(() -> {
            // Cancel the load too: a deadline that only fails the future leaves
            // the server replaying into the display pipeline and the usage DB.
            if (transcriptCapture.get() == capture) {
                abort(new TimeoutException(
                        "transcript export exceeded capture deadline"));
            }
        }, AgentUtils.clampMillis(transcriptCaptureTimeoutMs));

        return capture.result().whenComplete((messages, ex) -> endExplicitOp.run());
    }

    /**
     * Issues the export load and registers the raw RPC future so an abort can cancel it.
     * A retry wrapper re-invokes this supplier, so it is also the abort and retry
     * boundary: an aborted capture never issues another load, and every attempt
     * starts with an empty collector — a retry replays the whole transcript, so
     * updates collected by the failed attempt must not survive into the next.
     */
    private CompletableFuture<LoadedSessionRegistry.LoadedOptions> sendExportLoad(
            TranscriptCapture capture, String sessionId, String cwd, long start, boolean readOnlyRetry) {
        if (capture.isAborted()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the transcript export was cancelled"));
        }
        capture.resetForRetry();
        CompletableFuture<LoadedSessionRegistry.LoadedOptions> raw =
                loadRequestSender.send(sessionId, cwd, start, true, readOnlyRetry, true, false);
        capture.setLoadFuture(raw);
        return raw;
    }

    /**
     * Polls until the replay has been quiet for {@link TranscriptCapture#DRAIN_QUIET_MS}
     * (harnesses stream replay notifications around and after the load response),
     * then converts the collected updates to messages and completes the capture.
     */
    private void waitForQuietDrain(TranscriptCapture capture) {
        timerRp.post(() -> {
            if (transcriptCapture.get() != capture) {
                // Aborted elsewhere (session switch, load failure); the
                // aborting side already failed the future.
                return;
            }
            if (capture.isExhausted()) {
                // Aborting, not just failing: the in-flight load must be
                // cancelled or its replay leaks into the display pipeline.
                if (transcriptCapture.get() == capture) {
                    abort(new TimeoutException(
                            "session replay exceeded export drain deadline"));
                }
                return;
            }
            if (!capture.isQuiet()) {
                waitForQuietDrain(capture);
                return;
            }
            // Unregister before draining: an update landing between the snapshot
            // and the unregistration would be swallowed by a spent collector.
            // After the CAS a straggler falls through to the display path
            // instead of being silently lost from the export.
            if (!transcriptCapture.compareAndSet(capture, null)) {
                return;
            }
            // Convert off the timer processor: a large replay must not postpone retries
            // or the export capture deadline that share this executor.
            TRANSCRIPT_RP.post(() -> {
                try {
                    capture.succeed(dispatchCaptured(capture.drain()));
                } catch (RuntimeException e) {
                    LOG.warn("Transcript capture dispatch failed: {0}",
                            ExceptionUtils.getMessage(e), e);
                    capture.fail(e);
                }
            });
        }, AgentUtils.clampMillis(TranscriptCapture.DRAIN_POLL_MS));
    }

    /**
     * Replays the captured updates through the shared dispatch logic (noise
     * filtering, tool-call accumulation, steer-echo suppression) with a
     * collecting handler, so the export sees exactly what the display would.
     */
    private List<ProcessedMessage> dispatchCaptured(List<SessionUpdate> updates) {
        UpdateDispatcher dispatcher = Lookup.getDefault().lookup(UpdateDispatcher.class);
        if (dispatcher == null) {
            throw new IllegalStateException("UpdateDispatcher not found in Lookup");
        }
        List<ProcessedMessage> collected = new ArrayList<>(updates.size());
        UIHandler collector = new UIHandler() {
            @Override
            public void displayMessage(ProcessedMessage pm) {
                collected.add(pm);
            }

            @Override
            public void updateConfig(List<SessionConfigOption> options) {
            }

            @Override
            public void refreshSessions() {
            }

            @Override
            public void updateUsage(long used, long size) {
            }

            @Override
            public void updatePlan(List<PlanEntry> entries) {
            }
        };
        for (SessionUpdate update : updates) {
            dispatcher.handle(update, collector);
        }
        return collected;
    }

    /** Fails and unregisters the active capture, if any. */
    void abort(Throwable cause) {
        TranscriptCapture capture = transcriptCapture.getAndSet(null);
        if (capture != null) {
            capture.cancelLoad();
            capture.fail(cause);
        }
    }
}
