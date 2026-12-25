package github.anandb.netbeans.ui.components.session;

import github.anandb.netbeans.support.Logger;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import github.anandb.netbeans.ui.common.CircularSpinner;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.stats.ContextUsageMeter;

/**
 * Manages status bar display, thinking animation, send/stop button states,
 * and input enablement. Shared by SessionLifecycleHandler and MessageSender.
 */
// DSL-CONTROLLER: not a view — thinkingTimer (500ms) + statusResetTimer (1.5s)
// drive status label/send-stop enablement. Stays imperative; the status label
// it drives is bound via the future StatusView spec.
public class StatusController {

    private static final Logger LOG = Logger.from(StatusController.class);
    private static final String[] SPINNER_FRAMES = {"-", "\\", "/"};

    /** Hard cap on the status label width in characters while the options panel
     *  is expanded. The label sits left of the model dropdown then and absorbs
     *  all spare width, so an unbounded message (error text, long file name)
     *  would resize the row on every update. */
    private static final int MAX_STATUS_LENGTH = 100;

    /** Wider cap used while the options panel is collapsed: the model dropdown
     *  and its copy button are hidden, so the row has spare width and long
     *  messages need not be truncated as early. Still bounded so a pathological
     *  message cannot squeeze the context meter out of the row. */
    private static final int MAX_STATUS_LENGTH_COLLAPSED = 120;
    private static final String ELLIPSIS = "...";

    /** Default lifetime of a transient status message (attachment, copy, …). */
    private static final int STATUS_RESET_MS = 1500;

    private final JLabel statusLabel;
    private final Timer thinkingTimer;
    private final Timer statusResetTimer;
    private final JButton sendBtn;
    private final JButton stopBtn;
    private final PlaceholderTextArea inputArea;
    private final JButton toggleOptionsBtn;

    /** Circular spinner shown on the send-button card while the harness starts. */
    private final CircularSpinner startupSpinner;

    /** True from process spawn until the initialize handshake completes. */
    private volatile boolean startupInProgress = false;

    /** True while the status label still shows this startup's StartingAgent text. */
    private volatile boolean startupOwnsStatus = false;

    /** Last processing state passed to {@link #updateButtonState(boolean)}. */
    private volatile boolean processing = false;

    /** Persistent context-window fill meter; separate component from the
     *  ephemeral status label so status updates and the thinking animation
     *  never overwrite usage state. */
    private final ContextUsageMeter usageMeter;

    private volatile Consumer<Boolean> processingListener;

    private volatile boolean animatedStatus = false;
    private int thinkingPhase = 0;
    private volatile boolean sessionActive = true;

    /** Base composer availability (a session is open); the config gate can still override it. */
    private volatile boolean inputEnabled = true;

    /** Set while the new-session config gate is open — the user must press Continue first. */
    private volatile boolean composerLocked = false;

    /** The unpadded, capped text the label shows when it is not animating. The
     *  animation composes frames from this rather than from the label's current
     *  text: recovering a base by stripping trailing dots and padding back off the
     *  rendered string would also strip a genuine ellipsis, shortening the message
     *  a little on every tick. */
    private volatile String statusBase = "";

    /** The message exactly as the caller supplied it, before the character cap.
     *  Kept so a cap change (options panel collapse/expand) can re-cut the shown
     *  text instead of re-cutting an already truncated string. */
    private volatile String statusRaw = "";

    /** Current character cap for the status label; larger while the options
     *  panel is collapsed (see {@link #setOptionsPanelCollapsed(boolean)}). */
    private volatile int maxStatusLength = MAX_STATUS_LENGTH;

    /** How long (ms) a run may be silent before the status flags a stall.
     *  A heads-up only: the connection is NOT closed, Stop stays enabled, and
     *  any resumed inbound data clears the stall (see {@link #touchRunActivity()}). */
    private static final int RUN_STALL_MS = 60_000;

    /** Stalls are detected on a 5s tick while the run is active. */
    private final Timer runWatchdogTimer;
    private volatile boolean runWatchdogArmed = false;
    private volatile boolean runWatchdogStalled = false;
    private volatile long lastRunActivityNanos = 0L;

    public StatusController(
            JLabel statusLabel,
            JButton sendBtn,
            JButton stopBtn,
            PlaceholderTextArea inputArea,
            JButton toggleOptionsBtn,
            ContextUsageMeter usageMeter) {
        this(statusLabel, sendBtn, stopBtn, inputArea, toggleOptionsBtn, usageMeter, null);
    }

    public StatusController(
            JLabel statusLabel,
            JButton sendBtn,
            JButton stopBtn,
            PlaceholderTextArea inputArea,
            JButton toggleOptionsBtn,
            ContextUsageMeter usageMeter,
            CircularSpinner startupSpinner) {
        this.statusLabel = statusLabel;
        this.sendBtn = sendBtn;
        this.stopBtn = stopBtn;
        this.inputArea = inputArea;
        this.toggleOptionsBtn = toggleOptionsBtn;
        this.usageMeter = usageMeter;
        this.startupSpinner = startupSpinner;

        this.thinkingTimer = new Timer(500, e -> animateThinkingTick());
        this.statusResetTimer = new Timer(STATUS_RESET_MS, e -> {
            if (statusLabel != null) {
                show(UIUtils.msg("STATUS_Ready"));
            }
        });
        this.statusResetTimer.setRepeats(false);

        this.runWatchdogTimer = new Timer(5000, e -> checkRunWatchdog());
        this.runWatchdogTimer.setRepeats(true);
    }

    public JButton getSendBtn() {
        return sendBtn;
    }

    public JButton getStopBtn() {
        return stopBtn;
    }

    public Timer getStatusResetTimer() {
        return statusResetTimer;
    }

    // -- Context usage meter --

    /** Forwards context-window usage to the status-row meter. Tooltip and fill
     *  live on the meter, not on the status label: the label is ephemeral and
     *  gets overwritten by every status update, while usage is persistent state. */
    public void setContextUsage(long used, long size) {
        if (usageMeter != null) {
            usageMeter.setUsage(used, size);
        }
    }

    /** Resets the meter to its empty/unknown state (session restored without
     *  stored usage, or no active session). */
    public void clearContextUsage() {
        if (usageMeter != null) {
            usageMeter.clear();
        }
    }

    // -- Status text --

    public void setStatus(String key, Object... args) {
        show(UIUtils.msg(key, args));
    }

    public void setStatusText(String text) {
        show(text);
    }

    /**
     * Shows a live harness notice (goose {@code status_message}). The Ready reset is
     * scheduled only while nothing is processing: during a turn the animation owns
     * the label and would be clobbered by a premature "Ready".
     */
    public void showStatusNotice(String text, int delayMs) {
        show(text);
        if (!animatedStatus) {
            scheduleReset(delayMs);
        }
    }

    /** Sets the label text and remembers it as the base the animation composes
     *  from. Every write to {@code statusLabel} goes through here. The raw text is
     *  kept so a later cap change can re-cut it without losing characters, and a
     *  message the cap shortens keeps its full text in the tooltip. */
    private void show(String text) {
        statusRaw = text;
        statusBase = cap(text);
        statusLabel.setPreferredSize(null);
        statusLabel.setText(statusBase);
        statusLabel.setToolTipText(statusBase == null || statusBase.equals(text)
                ? null : UIUtils.wrapTooltip(text));
        if (animatedStatus) {
            normalizeStatusWidth();
        }
    }

    /** Widens or narrows the status cap with the options panel. Collapsed hides
     *  the model dropdown and its copy button, leaving spare width in the row, so
     *  a long message fits and does not need truncating at the expanded cap.
     *  Re-cuts the current message from {@link #statusRaw}. */
    public void setOptionsPanelCollapsed(boolean collapsed) {
        int newMax = collapsed ? MAX_STATUS_LENGTH_COLLAPSED : MAX_STATUS_LENGTH;
        Runnable apply = () -> {
            if (maxStatusLength == newMax) {
                return;
            }
            maxStatusLength = newMax;
            if (statusRaw != null) {
                show(statusRaw);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            apply.run();
        } else {
            SwingUtilities.invokeLater(apply);
        }
    }

    /** Truncates an over-long status message to {@link #maxStatusLength}
     *  characters, ending it with an ellipsis. Shorter text is returned as-is;
     *  null is passed through so {@code JLabel.setText} keeps its blank semantics. */
    private String cap(String text) {
        return cap(text, maxStatusLength);
    }

    private static String cap(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max - ELLIPSIS.length()) + ELLIPSIS;
    }

    /** Composes one thinking-animation frame: {@code base}, a space and the
     *  current spinner glyph. All three glyphs are one character, so the text
     *  length never changes; {@link #normalizeStatusWidth()} reserves the widest
     *  glyph in pixels for the duration of the cycle, because a proportional font
     *  draws {@code -}, {@code \} and {@code /} at different widths.
     *  The glyph budget is reserved before the cap, so an over-long base is
     *  truncated once and then stays put. */
    static String thinkingFrame(String base, int phase) {
        return thinkingFrame(base, phase, MAX_STATUS_LENGTH);
    }

    /** Frame composition with an explicit cap, so the live label can follow the
     *  wider cap used while the options panel is collapsed. */
    static String thinkingFrame(String base, int phase, int maxLength) {
        if (base == null) {
            return null;
        }
        int glyphBudget = 1 + SPINNER_FRAMES[0].length();
        String stem = base.length() <= maxLength - glyphBudget
                ? base
                : cap(base, maxLength - glyphBudget);
        return stem + " " + SPINNER_FRAMES[Math.floorMod(phase, SPINNER_FRAMES.length)];
    }

    public String getStatusText() {
        String t = statusLabel.getText();
        return t != null ? t : "";
    }

    // -- Thinking animation --

    public void startThinking() {
        animatedStatus = true;
        thinkingPhase = 0;
        normalizeStatusWidth();
        thinkingTimer.start();
    }

    /** Pins the label's preferred width to the widest spinner frame, so the
     *  proportional glyphs and the timer ticks cannot resize the status row.
     *  The width is released by {@link #show(String)} once the animation ends. */
    private void normalizeStatusWidth() {
        Runnable pad = () -> {
            if (!animatedStatus || statusLabel == null) {
                // A reset (stopThinking) landed between the off-EDT
                // startThinking() and this hop; padding now would re-pad "Ready".
                return;
            }
            String base = statusBase;
            if (base == null) {
                return;
            }
            FontMetrics fm = statusLabel.getFontMetrics(statusLabel.getFont());
            int width = 0;
            for (int i = 0; i < SPINNER_FRAMES.length; i++) {
                width = Math.max(width, fm.stringWidth(thinkingFrame(base, i, maxStatusLength)));
            }
            int height = statusLabel.getPreferredSize().height;
            statusLabel.setPreferredSize(new Dimension(width, height));
            statusLabel.setText(thinkingFrame(base, 0, maxStatusLength));
        };
        if (SwingUtilities.isEventDispatchThread()) {
            pad.run();
        } else {
            SwingUtilities.invokeLater(pad);
        }
    }

    public void stopThinking() {
        boolean wasAnimated = animatedStatus;
        animatedStatus = false;
        thinkingTimer.stop();
        if (!wasAnimated || statusLabel == null) {
            return;
        }
        String base = statusBase;
        if (base == null) {
            return;
        }
        String finalText = base.isEmpty() || ".!?".indexOf(base.charAt(base.length() - 1)) < 0
                ? base + "."
                : base;
        Runnable finish = () -> {
            if (animatedStatus) {
                // A new run started before this hop; its spinner owns the label.
                return;
            }
            statusLabel.setPreferredSize(null);
            statusLabel.setText(finalText);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            finish.run();
        } else {
            SwingUtilities.invokeLater(finish);
        }
    }

    public void scheduleReset() {
        scheduleReset(STATUS_RESET_MS);
    }

    /** Schedules the transient status to return to Ready after {@code delayMs}.
     *  No-arg callers always reapply the default, so a custom delay affects only
     *  the reset it schedules (the timer is one-shot). */
    public void scheduleReset(int delayMs) {
        statusResetTimer.setInitialDelay(delayMs);
        statusResetTimer.setDelay(delayMs);
        statusResetTimer.restart();
    }

    // -- Run-stall watchdog --

    /** Arms the run-stall watchdog. Call when a message/task send begins. Safe
     *  from any thread (timer ops are marshalled to the EDT). */
    public void armRunWatchdog() {
        lastRunActivityNanos = System.nanoTime();
        runWatchdogArmed = true;
        runWatchdogStalled = false;
        SwingUtilities.invokeLater(() -> {
            // A stale "No response" message from a previous run must not be left
            // on the label when a new run begins: it persists because re-arming
            // cleared the flag touchRunActivity checks. Any fresh send therefore
            // resets the status to the running baseline.
            if (statusLabel != null
                    && statusLabel.getText() != null
                    && statusLabel.getText().startsWith(
                            UIUtils.msg("STATUS_Stalled"))) {
                LOG.info("Clearing Stalled Status during arm");
                setStatus("STATUS_Thinking");
            }
            if (!runWatchdogTimer.isRunning()) {
                runWatchdogTimer.start();
            }
        });
    }

    /** Reports inbound activity from the agent (any processed message), resetting
     *  the stall clock. If a stall had been flagged, restores the Running UI. */
    public void touchRunActivity() {
        if (!runWatchdogArmed) {
            return;
        }

        lastRunActivityNanos = System.nanoTime();
        if (runWatchdogStalled) {
            runWatchdogStalled = false;
            SwingUtilities.invokeLater(() -> {
                setStatus("STATUS_Thinking");
                startThinking();
            });
        }
    }

    /** Disarms the run-stall watchdog. Call on turn end, error, or stop. */
    public void disarmRunWatchdog() {
        runWatchdogArmed = false;
        runWatchdogStalled = false;
        SwingUtilities.invokeLater(() -> {
            if (runWatchdogTimer.isRunning()) {
                runWatchdogTimer.stop();
            }
        });
    }

    public boolean isRunWatchdogArmed() {
        return runWatchdogArmed;
    }

    private void checkRunWatchdog() {
        if (!runWatchdogArmed || !animatedStatus) {
            // Not armed, or the run UI is not in an active state (Stopping/
            // Stopped/terminal) — never override those statuses with a stall.
            return;
        }
        long idleMs = (System.nanoTime() - lastRunActivityNanos) / 1_000_000;
        if (idleMs >= RUN_STALL_MS && !runWatchdogStalled) {
            runWatchdogStalled = true;
            // Agent has produced no data for RUN_STALL_MS. Surface it so the
            // user knows the run stalled instead of silently hanging. Stop stays
            // enabled (processing is still true) so they can recover. The stall
            // clears automatically on the next touchRunActivity().
            setStatus("STATUS_Stalled");
        }
    }

    // -- Button state --

    public void setProcessingListener(Consumer<Boolean> listener) {
        this.processingListener = listener;
    }

    /** Record whether a session is currently active. Distinct from the
     *  per-message processing flag: an active session exists for the Go button
     *  even when idle; processing reflects an in-flight message. The actual
     *  Go/Stop disable-on-inactive is applied in the sessionActiveCallback. */
    public void setSessionActive(boolean active) {
        sessionActive = active;
    }

    /**
     * Locks the composer and the Go button while the new-session config gate is open. The
     * preamble is only posted after Continue, so a prompt sent before it would arrive first
     * and make the preamble a second {@code session/prompt} during an active run (rejected).
     *
     * <p>Applied synchronously on the EDT so the release can never queue up behind the lock:
     * Continue must reopen the composer in the same event that clicked it.
     */
    public void setComposerLocked(boolean locked) {
        if (SwingUtilities.isEventDispatchThread()) {
            composerLocked = locked;
            applyInputState();
        } else {
            SwingUtilities.invokeLater(() -> {
                composerLocked = locked;
                applyInputState();
            });
        }
    }

    /** Whether the new-session config gate currently holds the composer closed. */
    public boolean isComposerLocked() {
        return composerLocked;
    }

    /** MUST be called on EDT. */
    public void updateButtonState(boolean isProcessing) {
        processing = isProcessing;
        applyButtonEnablement();
        showButtonCard(isProcessing);
        if (isProcessing) {
            thinkingTimer.start();
        } else {
            thinkingTimer.stop();
        }
        Consumer<Boolean> pl = processingListener;
        if (pl != null) {
            pl.accept(isProcessing);
        }
    }

    /**
     * Shows a startup indicator on the composer while the harness process is
     * spawning and waiting for its initialize handshake. The composer is locked
     * and the Go button is replaced by a circular spinner so the wait is visible
     * even before a session exists.
     */
    public void setStartupInProgress(boolean starting) {
        if (!starting) {
            finishStartup(true);
            return;
        }
        Runnable apply = () -> {
            if (startupInProgress) {
                return;
            }
            startupInProgress = true;
            startupOwnsStatus = true;
            if (startupSpinner != null) {
                startupSpinner.setSpinning(true);
            }
            setStatus("STATUS_StartingAgent");
            applyButtonEnablement();
            showButtonCard(processing);
            applyInputState();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            apply.run();
        } else {
            SwingUtilities.invokeLater(apply);
        }
    }

    /** Ends startup after a failure: clears ownership without claiming Ready. */
    public void failStartup() {
        finishStartup(false);
    }

    private void finishStartup(boolean success) {
        Runnable apply = () -> {
            if (!startupInProgress) {
                return;
            }
            startupInProgress = false;
            if (startupSpinner != null) {
                startupSpinner.setSpinning(false);
            }
            if (startupOwnsStatus) {
                startupOwnsStatus = false;
                setStatus(success ? "STATUS_Ready" : "STATUS_StartupFailed");
            }
            applyButtonEnablement();
            showButtonCard(processing);
            applyInputState();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            apply.run();
        } else {
            SwingUtilities.invokeLater(apply);
        }
    }

    /** Updates Go/Stop enablement from session, config-gate and startup state. MUST run on EDT. */
    private void applyButtonEnablement() {
        sendBtn.setEnabled(sessionActive && !composerLocked && !startupInProgress);
        stopBtn.setEnabled(processing && sessionActive && !startupInProgress);
    }

    /** Shows the right card of the send/stop/startup button stack. MUST run on EDT. */
    private void showButtonCard(boolean isProcessing) {
        if (sendBtn.getParent() != null && sendBtn.getParent().getLayout() instanceof CardLayout cl) {
            if (startupInProgress) {
                cl.show(sendBtn.getParent(), "STARTING");
            } else {
                cl.show(sendBtn.getParent(), isProcessing ? "STOP" : "SEND");
            }
        }
    }

    // -- Compound actions --

    public void setInputEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            inputEnabled = enabled;
            applyInputState();
        });
    }

    /** Applies the base availability and the config gate; MUST run on the EDT. */
    private void applyInputState() {
        boolean effective = inputEnabled && !composerLocked && !startupInProgress;
        toggleOptionsBtn.setVisible(inputEnabled);
        inputArea.setEnabled(effective);
        applyButtonEnablement();
        for (Consumer<Boolean> listener : inputEnabledListeners) {
            listener.accept(effective);
        }
    }

    /** Listeners notified (on the EDT) whenever the input-enabled state changes. */
    private final List<Consumer<Boolean>> inputEnabledListeners = new CopyOnWriteArrayList<>();

    /** Registers a listener that follows the input text area's enabled state. */
    public void addInputEnabledListener(Consumer<Boolean> listener) {
        inputEnabledListeners.add(listener);
    }

    // -- Cleanup --

    public void stopAllTimers() {
        if (thinkingTimer != null && thinkingTimer.isRunning()) {
            thinkingTimer.stop();
        }
        if (statusResetTimer != null && statusResetTimer.isRunning()) {
            statusResetTimer.stop();
        }
        if (runWatchdogTimer != null && runWatchdogTimer.isRunning()) {
            runWatchdogTimer.stop();
        }
        runWatchdogArmed = false;
        runWatchdogStalled = false;
    }

    private void animateThinkingTick() {
        if (animatedStatus && statusLabel != null) {
            String base = statusBase;
            if (base != null) {
                thinkingPhase = (thinkingPhase + 1) % SPINNER_FRAMES.length;
                statusLabel.setText(thinkingFrame(base, thinkingPhase, maxStatusLength));
            }
        }
    }
}