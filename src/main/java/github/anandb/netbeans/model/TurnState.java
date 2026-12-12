package github.anandb.netbeans.model;

import java.util.EnumSet;
import java.util.Set;

/** Prompt activity, independent of whether a session is loaded. */
public enum TurnState {
    IDLE,
    RUNNING,
    STOPPING;

    private static final Set<TurnState> FROM_IDLE = EnumSet.of(RUNNING);
    private static final Set<TurnState> FROM_RUNNING = EnumSet.of(STOPPING, IDLE);
    private static final Set<TurnState> FROM_STOPPING = EnumSet.of(RUNNING, IDLE);

    public boolean canTransitionTo(TurnState target) {
        return switch (this) {
            case IDLE -> FROM_IDLE.contains(target);
            case RUNNING -> FROM_RUNNING.contains(target);
            case STOPPING -> FROM_STOPPING.contains(target);
        };
    }

    /** True while a prompt is running or its cancellation is pending. */
    public boolean isActive() {
        return this != IDLE;
    }
}
