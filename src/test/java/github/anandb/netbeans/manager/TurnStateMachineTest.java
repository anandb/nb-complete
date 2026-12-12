package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.TurnState;

class TurnStateMachineTest {

    @Test
    void transitionsFromRunningThroughStopToIdle() {
        TurnStateMachine machine = new TurnStateMachine();
        assertEquals(TurnState.IDLE, machine.getState());
        assertTrue(machine.transitionTo(TurnState.RUNNING));
        assertTrue(machine.transitionTo(TurnState.STOPPING));
        assertTrue(machine.transitionTo(TurnState.IDLE));
        assertEquals(TurnState.IDLE, machine.getState());
    }

    @Test
    void acceptsANewPromptWhileCancellationIsPending() {
        TurnStateMachine machine = new TurnStateMachine();
        machine.transitionTo(TurnState.RUNNING);
        machine.transitionTo(TurnState.STOPPING);

        assertTrue(machine.transitionTo(TurnState.RUNNING));
        assertEquals(TurnState.RUNNING, machine.getState());
    }

    @Test
    void rejectsStoppingAnIdleTurn() {
        TurnStateMachine machine = new TurnStateMachine();

        assertFalse(machine.transitionTo(TurnState.STOPPING));
        assertEquals(TurnState.IDLE, machine.getState());
    }

    @Test
    void reportsRunningAndStoppingAsActive() {
        assertFalse(TurnState.IDLE.isActive());
        assertTrue(TurnState.RUNNING.isActive());
        assertTrue(TurnState.STOPPING.isActive());
    }

    @Test
    void notifiesListenersAfterTransitions() {
        TurnStateMachine machine = new TurnStateMachine();
        List<TurnState> received = new ArrayList<>();
        machine.addListener(received::add);

        machine.transitionTo(TurnState.RUNNING);
        machine.transitionTo(TurnState.IDLE);

        assertEquals(List.of(TurnState.RUNNING, TurnState.IDLE), received);
    }

    @Test
    void transitionToIfRequiresTheExpectedState() {
        TurnStateMachine machine = new TurnStateMachine();
        machine.transitionTo(TurnState.RUNNING);

        assertFalse(machine.transitionToIf(TurnState.IDLE, TurnState.STOPPING));
        assertEquals(TurnState.RUNNING, machine.getState());
        assertTrue(machine.transitionToIf(TurnState.RUNNING, TurnState.STOPPING));
        assertEquals(TurnState.STOPPING, machine.getState());
    }

    @Test
    void removeListenerStopsNotifications() {
        TurnStateMachine machine = new TurnStateMachine();
        List<TurnState> received = new ArrayList<>();
        Consumer<TurnState> listener = received::add;
        machine.addListener(listener);
        machine.removeListener(listener);

        machine.transitionTo(TurnState.RUNNING);

        assertTrue(received.isEmpty());
    }

    @Test
    void aThrowingListenerDoesNotBreakTheTransition() {
        TurnStateMachine machine = new TurnStateMachine();
        machine.addListener(state -> {
            throw new IllegalStateException("listener error");
        });
        List<TurnState> received = new ArrayList<>();
        machine.addListener(received::add);

        assertTrue(machine.transitionTo(TurnState.RUNNING));

        assertEquals(List.of(TurnState.RUNNING), received);
    }
}
