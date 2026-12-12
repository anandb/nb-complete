package github.anandb.netbeans.manager;

import org.apache.commons.lang3.exception.ExceptionUtils;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.Logger;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Thread-safe state machine for the active prompt, independent of session lifecycle. */
public final class TurnStateMachine {
    private static final Logger LOG = Logger.from(TurnStateMachine.class);

    private final List<Consumer<TurnState>> listeners = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();
    private volatile TurnState state = TurnState.IDLE;

    public TurnState getState() {
        return state;
    }

    public void addListener(Consumer<TurnState> listener) {
        listeners.add(listener);
    }

    public void removeListener(Consumer<TurnState> listener) {
        listeners.remove(listener);
    }

    public boolean transitionTo(TurnState newState) {
        return doTransition(null, newState);
    }

    public boolean transitionToIf(TurnState expectedCurrent, TurnState newState) {
        return doTransition(expectedCurrent, newState);
    }

    private boolean doTransition(TurnState expectedCurrent, TurnState newState) {
        TurnState current;
        synchronized (lock) {
            current = state;
            if (expectedCurrent != null && current != expectedCurrent) {
                return false;
            }
            if (!current.canTransitionTo(newState)) {
                LOG.fine("Skipping invalid turn transition: {0} -> {1}",
                        new Object[]{current, newState});
                return false;
            }
            state = newState;
            // Notified under the lock so concurrent transitions cannot deliver events out
            // of order (a late RUNNING after IDLE would re-show Stop on a cleared turn).
            notifyListeners(newState);
        }
        return true;
    }

    private void notifyListeners(TurnState newState) {
        for (Consumer<TurnState> listener : listeners) {
            try {
                listener.accept(newState);
            } catch (Exception e) {
                LOG.warn("Turn-state listener threw exception: {0}", ExceptionUtils.getMessage(e), e);
            }
        }
    }
}
