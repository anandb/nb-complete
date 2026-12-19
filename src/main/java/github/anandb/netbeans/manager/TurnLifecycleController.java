package github.anandb.netbeans.manager;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.Logger;

/**
 * Tracks prompt/turn admission and deferred Stop requests. A turn epoch keeps a
 * deferred Stop from cancelling a newer turn; the admission marker blocks
 * transcript export while a prompt is still live.
 */
final class TurnLifecycleController {

    private static final Logger LOG = Logger.from(TurnLifecycleController.class);

    /** Stop-recovery timer; a named processor keeps it off the shared default pool. */
    private static final RequestProcessor STOP_RECOVERY_RP =
            new RequestProcessor("ACP-StopRecovery", 1);
    private static final RequestProcessor STOP_REQUEST_RP =
            new RequestProcessor("ACP-StopRequest", 1);

    /** The turn a Stop request belongs to; a newer turn must not inherit its deferred cancel. */
    record StopRequest(String sessionId, long epoch, long serverGeneration) {
    }

    private final Supplier<SessionState> sessionState;
    private final Supplier<String> currentSessionId;
    private final LongSupplier serverGeneration;
    private final Consumer<String> stopSender;
    private final Runnable onUserTurnStarted;
    private final TurnStateMachine turnStateMachine = new TurnStateMachine();

    private volatile String turnSessionId;

    /** Turn identity for deferred Stop work; guarded by {@link #turnAdmissionLock}. */
    private long turnEpoch;
    private volatile boolean turnInFlight;
    private final Object turnAdmissionLock = new Object();

    TurnLifecycleController(Supplier<SessionState> sessionState,
                            Supplier<String> currentSessionId,
                            LongSupplier serverGeneration,
                            Consumer<String> stopSender,
                            Runnable onUserTurnStarted,
                            Consumer<TurnState> stateListener) {
        this.sessionState = sessionState;
        this.currentSessionId = currentSessionId;
        this.serverGeneration = serverGeneration;
        this.stopSender = stopSender;
        this.onUserTurnStarted = onUserTurnStarted;
        this.turnStateMachine.addListener(stateListener);
    }

    TurnState getTurnState() {
        return turnStateMachine.getState();
    }

    boolean isTurnActive() {
        String sid = turnSessionId;
        return sessionState.get() == SessionState.STREAMING && sid != null
                && sid.equals(currentSessionId.get()) && turnStateMachine.getState().isActive();
    }

    boolean canStopMessage() {
        String sid = turnSessionId;
        return sessionState.get() == SessionState.STREAMING && sid != null
                && sid.equals(currentSessionId.get()) && turnStateMachine.getState() == TurnState.RUNNING;
    }

    boolean isTurnInFlight() {
        return turnInFlight;
    }

    Object admissionLock() {
        return turnAdmissionLock;
    }

    void stopCurrentMessage() {
        StopRequest stop = markTurnStopping();
        if (stop == null) {
            return;
        }
        LOG.info("stopCurrentMessage: transitioning turn to STOPPING, scheduling 5s recovery");
        scheduleStopRecovery(stop);
        STOP_REQUEST_RP.post(() -> dispatchStop(stop));
    }

    /** Validates the request and dispatches the cancel off the EDT; package-private for tests. */
    void dispatchStop(StopRequest stop) {
        synchronized (turnAdmissionLock) {
            if (stop.epoch() != turnEpoch
                    || !stop.sessionId().equals(turnSessionId)
                    || turnStateMachine.getState() != TurnState.STOPPING
                    || serverGeneration.getAsLong() != stop.serverGeneration()) {
                return;
            }
            try {
                // Queued under the lock so a prompt cannot start between the epoch check
                // and the session-scoped cancel. ProcessManager only enqueues the write.
                stopSender.accept(stop.sessionId());
            } catch (Exception e) {
                LOG.warn("Failed to send cancel for {0}: {1}",
                        stop.sessionId(), ExceptionUtils.getMessage(e), e);
            }
        }
    }

    /** Package-private for the stale-request test. */
    StopRequest markTurnStopping() {
        synchronized (turnAdmissionLock) {
            String sessionId = turnSessionId;
            if (sessionId == null || !sessionId.equals(currentSessionId.get())
                    || sessionState.get() != SessionState.STREAMING
                    || !turnStateMachine.transitionToIf(TurnState.RUNNING, TurnState.STOPPING)) {
                return null;
            }
            return new StopRequest(sessionId, turnEpoch, serverGeneration.getAsLong());
        }
    }

    private void scheduleStopRecovery(StopRequest stop) {
        STOP_RECOVERY_RP.post(() -> expireStop(stop), 5000);
    }

    /**
     * Clears only the turn being stopped. The capture admission marker stays: an unanswered
     * prompt is still live, and a transcript capture would cancel it server-side.
     */
    void expireStop(StopRequest stop) {
        synchronized (turnAdmissionLock) {
            if (stop.epoch() != turnEpoch
                    || !stop.sessionId().equals(turnSessionId)
                    || !turnStateMachine.transitionToIf(TurnState.STOPPING, TurnState.IDLE)) {
                return;
            }
            turnSessionId = null;
            LOG.info("Stop safety timeout fired: cleared turn for {0}", stop.sessionId());
        }
    }

    void clearTurnState() {
        synchronized (turnAdmissionLock) {
            turnInFlight = false;
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
    }

    void onTurnStarted() {
        onTurnStarted(currentSessionId.get());
    }

    void onTurnStarted(String sessionId) {
        String sid = sessionId != null ? sessionId : currentSessionId.get();
        if (sid == null) {
            return;
        }
        synchronized (turnAdmissionLock) {
            onUserTurnStarted.run();
            turnInFlight = true;
            startTurnLocked(sid);
        }
    }

    private void startTurnLocked(String sessionId) {
        TurnState state = turnStateMachine.getState();
        if (state != TurnState.IDLE && !sessionId.equals(turnSessionId)) {
            turnSessionId = null;
            turnStateMachine.transitionTo(TurnState.IDLE);
            state = TurnState.IDLE;
        }
        if (state == TurnState.IDLE) {
            turnEpoch++;
            turnSessionId = sessionId;
            turnStateMachine.transitionTo(TurnState.RUNNING);
        } else if (state == TurnState.STOPPING) {
            turnEpoch++;
            turnStateMachine.transitionTo(TurnState.RUNNING);
        }
    }

    boolean startInternalTurn(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (sessionId == null) {
                return false;
            }
            TurnState state = turnStateMachine.getState();
            if (state != TurnState.IDLE && !sessionId.equals(turnSessionId)) {
                turnSessionId = null;
                turnStateMachine.transitionTo(TurnState.IDLE);
                state = TurnState.IDLE;
            }
            if (state != TurnState.IDLE) {
                return false;
            }
            turnEpoch++;
            turnSessionId = sessionId;
            return turnStateMachine.transitionTo(TurnState.RUNNING);
        }
    }

    void endInternalTurn(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (turnInFlight || !Objects.equals(turnSessionId, sessionId)) {
                return;
            }
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
    }

    void onTurnEnded() {
        onTurnEnded(turnSessionId != null ? turnSessionId : currentSessionId.get());
    }

    void onTurnEnded(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (turnSessionId == null) {
                turnInFlight = false;
                return;
            }
            if (sessionId != null && !sessionId.equals(turnSessionId)) {
                return;
            }
            turnInFlight = false;
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
    }
}
