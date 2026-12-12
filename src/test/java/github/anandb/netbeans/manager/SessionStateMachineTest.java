package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.SessionState;

/** P0-002: Session lifecycle state transitions. */
@Tag("P0")
@Tag("StateMachine")
class SessionStateMachineTest {

    private SessionStateMachine stateMachine;

    @BeforeEach
    void setUp() {
        stateMachine = new SessionStateMachine();
    }

    @Test
    void initialStateIsIdle() {
        assertEquals(SessionState.IDLE, stateMachine.getState());
    }

    @Test
    void idleToLoading() {
        assertTrue(stateMachine.transitionTo(SessionState.LOADING));
        assertEquals(SessionState.LOADING, stateMachine.getState());
    }

    @Test
    void loadingToStreaming() {
        stateMachine.transitionTo(SessionState.LOADING);
        assertTrue(stateMachine.transitionTo(SessionState.STREAMING));
        assertEquals(SessionState.STREAMING, stateMachine.getState());
    }

    @Test
    void loadingToIdleOnFailure() {
        stateMachine.transitionTo(SessionState.LOADING);
        assertTrue(stateMachine.transitionTo(SessionState.IDLE));
        assertEquals(SessionState.IDLE, stateMachine.getState());
    }

    @Test
    void streamingToIdleOnDisconnect() {
        stateMachine.transitionTo(SessionState.LOADING);
        stateMachine.transitionTo(SessionState.STREAMING);
        assertTrue(stateMachine.transitionTo(SessionState.IDLE));
        assertEquals(SessionState.IDLE, stateMachine.getState());
    }

    @Test
    void streamingToLoadingOnReload() {
        stateMachine.transitionTo(SessionState.LOADING);
        stateMachine.transitionTo(SessionState.STREAMING);
        assertTrue(stateMachine.transitionTo(SessionState.LOADING));
        assertEquals(SessionState.LOADING, stateMachine.getState());
    }

    @Test
    void fullLifecycleReturnsToIdle() {
        assertTrue(stateMachine.transitionTo(SessionState.LOADING));
        assertTrue(stateMachine.transitionTo(SessionState.STREAMING));
        assertTrue(stateMachine.transitionTo(SessionState.IDLE));
        assertEquals(SessionState.IDLE, stateMachine.getState());
    }

    @Test
    void invalidTransitionIdleToStreaming() {
        assertFalse(stateMachine.transitionTo(SessionState.STREAMING));
        assertEquals(SessionState.IDLE, stateMachine.getState());
    }

    @Test
    void transitionToIfRequiresExpectedState() {
        stateMachine.transitionTo(SessionState.LOADING);
        assertFalse(stateMachine.transitionToIf(SessionState.IDLE, SessionState.STREAMING));
        assertEquals(SessionState.LOADING, stateMachine.getState());
        assertTrue(stateMachine.transitionToIf(SessionState.LOADING, SessionState.STREAMING));
        assertEquals(SessionState.STREAMING, stateMachine.getState());
    }

    @Test
    void listenerNotifiedOnTransition() {
        List<SessionState> received = new ArrayList<>();
        stateMachine.addListener(received::add);
        stateMachine.transitionTo(SessionState.LOADING);
        stateMachine.transitionTo(SessionState.STREAMING);
        assertEquals(List.of(SessionState.LOADING, SessionState.STREAMING), received);
    }

    @Test
    void listenerNotCalledOnInvalidTransition() {
        List<SessionState> received = new ArrayList<>();
        stateMachine.addListener(received::add);
        stateMachine.transitionTo(SessionState.STREAMING);
        assertTrue(received.isEmpty());
    }

    @Test
    void canSendMessageOnlyWhenStreaming() {
        assertFalse(stateMachine.canSendMessage());
        stateMachine.transitionTo(SessionState.LOADING);
        assertFalse(stateMachine.canSendMessage());
        stateMachine.transitionTo(SessionState.STREAMING);
        assertTrue(stateMachine.canSendMessage());
    }

    @Test
    void canLoadSessionWhenIdleOrStreaming() {
        assertTrue(stateMachine.canLoadSession());
        stateMachine.transitionTo(SessionState.LOADING);
        assertFalse(stateMachine.canLoadSession());
        stateMachine.transitionTo(SessionState.STREAMING);
        assertTrue(stateMachine.canLoadSession());
    }

    @Test
    void listenerExceptionDoesNotBreakTransition() {
        stateMachine.addListener(state -> { throw new RuntimeException("Listener error"); });
        List<SessionState> received = new ArrayList<>();
        stateMachine.addListener(received::add);
        assertTrue(stateMachine.transitionTo(SessionState.LOADING));
        assertEquals(List.of(SessionState.LOADING), received);
    }

    @Test
    void concurrentTransitionsAreThreadSafe() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(10);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int i = 0; i < 10; i++) {
            new Thread(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    stateMachine.transitionTo(SessionState.LOADING);
                    stateMachine.transitionTo(SessionState.STREAMING);
                    stateMachine.transitionTo(SessionState.IDLE);
                } catch (Exception e) {
                    failure.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNull(failure.get(), () -> "worker thread failed: " + failure.get());
        assertEquals(SessionState.IDLE, stateMachine.getState(),
                "every worker finishes the IDLE-based cycle");
    }
}
