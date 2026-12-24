package github.anandb.netbeans.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.swing.JComponent;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;

/**
 * Test-only {@link RepaintManager} that detects Swing mutations performed off the Event Dispatch
 * Thread (modeled on Alexander Potochkin's {@code CheckThreadViolationRepaintManager} and
 * AssertJ Swing's {@code FailOnThreadViolationRepaintManager}).
 *
 * <p>Supports two modes:
 * <ul>
 *   <li><b>Background-guard mode</b> (installed automatically across the test suite): fails on any
 *       Swing component mutation from a background/worker thread (e.g. {@code RequestProcessor},
 *       {@code CompletableFuture}, or Jetty workers) and on any off-EDT mutation of a showing
 *       component, while permitting single-threaded headless component setup on the JUnit runner
 *       thread.</li>
 *   <li><b>Strict mode</b> (via {@link StrictEdtExtension} or {@link #installStrict()}): fails on
 *       every non-EDT Swing component mutation, including from the JUnit runner thread.</li>
 * </ul>
 *
 * <p>Thread-safe {@code repaint()} / {@code imageUpdate()} calls are permitted per Swing's
 * documented threading contract. Never install in production NetBeans.
 */
public final class EdtViolationRepaintManager extends RepaintManager {

    private static final Object LOCK = new Object();
    private static RepaintManager previousManager;
    private static EdtViolationRepaintManager activeManager;

    private final boolean strict;
    private final Thread allowedSetupThread;
    private final List<EdtViolationException> recordedViolations = new CopyOnWriteArrayList<>();

    private EdtViolationRepaintManager(boolean strict, Thread allowedSetupThread) {
        this.strict = strict;
        this.allowedSetupThread = allowedSetupThread;
    }

    /** Installs background-guard mode allowing only the current test runner thread for non-showing setup. */
    public static EdtViolationRepaintManager installBackgroundGuard() {
        return install(false, Thread.currentThread());
    }

    /** Installs strict EDT-only mode (every non-EDT Swing mutation throws). */
    public static EdtViolationRepaintManager installStrict() {
        return install(true, null);
    }

    private static EdtViolationRepaintManager install(boolean strict, Thread allowedSetupThread) {
        synchronized (LOCK) {
            if (activeManager == null) {
                previousManager = RepaintManager.currentManager(null);
            }
            EdtViolationRepaintManager manager = new EdtViolationRepaintManager(strict, allowedSetupThread);
            activeManager = manager;
            RepaintManager.setCurrentManager(manager);
            return manager;
        }
    }

    /** Restores the previously installed {@link RepaintManager}. */
    public static void uninstall() {
        synchronized (LOCK) {
            if (activeManager != null) {
                RepaintManager.setCurrentManager(previousManager);
                activeManager = null;
                previousManager = null;
            }
        }
    }

    /** Restores a specific manager (used by nested strict extensions). */
    static void restore(RepaintManager manager) {
        synchronized (LOCK) {
            RepaintManager.setCurrentManager(manager);
            if (manager instanceof EdtViolationRepaintManager edt) {
                activeManager = edt;
            } else {
                activeManager = null;
            }
        }
    }

    /** Returns the currently active instance, or {@code null} when not installed. */
    public static EdtViolationRepaintManager active() {
        synchronized (LOCK) {
            return activeManager;
        }
    }

    /** Returns and clears any recorded EDT violations. */
    public List<EdtViolationException> drainViolations() {
        List<EdtViolationException> copy = new ArrayList<>(recordedViolations);
        recordedViolations.clear();
        return copy;
    }

    @Override
    public synchronized void addInvalidComponent(JComponent component) {
        checkThreadViolations(component, false);
        super.addInvalidComponent(component);
    }

    @Override
    public void addDirtyRegion(JComponent component, int x, int y, int w, int h) {
        checkThreadViolations(component, true);
        super.addDirtyRegion(component, x, y, w, h);
    }

    private void checkThreadViolations(JComponent component, boolean allowRepaintCall) {
        if (SwingUtilities.isEventDispatchThread()) {
            return;
        }
        Thread current = Thread.currentThread();
        if (!strict && current == allowedSetupThread && (component == null || !component.isShowing())) {
            return;
        }
        if (allowRepaintCall && isThreadSafeRepaintCall()) {
            return;
        }
        String compName = component == null ? "null" : component.getClass().getName();
        EdtViolationException violation = new EdtViolationException(
                "Swing EDT violation on thread '" + current.getName() + "' mutating " + compName);
        recordedViolations.add(violation);
        throw violation;
    }

    private static boolean isThreadSafeRepaintCall() {
        boolean repaint = false;
        boolean fromSwing = false;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (repaint && frame.getClassName().startsWith("javax.swing.")) {
                fromSwing = true;
            }
            String method = frame.getMethodName();
            if ("repaint".equals(method) || "imageUpdate".equals(method)) {
                repaint = true;
            }
        }
        return repaint && !fromSwing;
    }

    /** Thrown when Swing state is mutated off the Event Dispatch Thread. */
    public static final class EdtViolationException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public EdtViolationException(String message) {
            super(message);
        }
    }
}
