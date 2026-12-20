package github.anandb.netbeans.support;

/** How a change to an option reaches the running IDE. */
public enum Effect {
    /** Applies as soon as the value is stored. */
    IMMEDIATE,
    /** Applies to sessions created from now on. */
    NEW_SESSION,
    /** Applies to the current chat only after its history is reloaded. */
    SESSION_RELOAD,
    /** Applies only after NetBeans restarts. */
    IDE_RESTART
}
