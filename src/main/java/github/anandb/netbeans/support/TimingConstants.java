package github.anandb.netbeans.support;

/**
 * Shared time intervals used across the UI and manager layers.
 * Centralized to avoid magic numbers and keep timing changes in one place.
 */
public final class TimingConstants {

    private TimingConstants() {}

    /** Cooldown/flush delay for streaming content updates (milliseconds).
     *  Lower values produce smoother streaming but more EDT layout passes. */
    public static final int STREAM_FLUSH_MS = 80;

    /** Quiet period before a newly created streaming bubble converts to HTML.
     *  Longer than the flush cadence so a slow tail of deltas still lands in the
     *  streaming text area instead of forcing an early rebuild. */
    public static final int STREAM_BUBBLE_FINALIZE_MS = 200;

    /** Maximum characters inserted per streaming flush tick. Large deltas
     *  arriving between ticks are drip-fed across multiple ticks for a smooth
     *  typewriter effect instead of a single blocky dump. */
    public static final int STREAM_DRIP_MAX_CHARS = 120;

    /** Startup help button flash toggle interval (milliseconds). */
    public static final int HELP_FLASH_INTERVAL_MS = 700;

    /** Startup help button flash initial delay (milliseconds). */
    public static final int HELP_FLASH_INITIAL_DELAY_MS = 800;

    /** Number of flash toggle ticks for the help button. */
    public static final int HELP_FLASH_TICKS = 96;

    /** Delay before the first session is loaded at startup (milliseconds).
     *  Lets the IDE and any running installer wizard finish settling before the
     *  initial session/load is issued, so startup never races the install flow. */
    public static final int SESSION_LOAD_STARTUP_GRACE_MS = 5000;

    /** Delay after spawning an ACP server before the first write (milliseconds).
     *  Every harness gets it: a runtime that boots its own CLI (Node-based agents
     *  such as Dirac take a few seconds) may not have attached its stdio yet. The
     *  reader starts immediately, so responses are never missed. */
    public static final int PROCESS_STARTUP_GRACE_MS = 5000;

    /** How long a switched-away session's rendered chat panel stays cached in memory
     *  (milliseconds). Returning within this window restores bubbles from cache without
     *  issuing a full {@code session/load} replay. */
    public static final long SESSION_PANEL_CACHE_TTL_MS = 4 * 60 * 1000L;
}
