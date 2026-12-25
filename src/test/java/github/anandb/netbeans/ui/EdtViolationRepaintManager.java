package github.anandb.netbeans.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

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
 *       repaint-reaching Swing mutation from a background/worker thread (e.g.
 *       {@code RequestProcessor}, {@code CompletableFuture}, or Jetty workers), on any
 *       off-EDT mutation of a showing component, and on runner-thread mutations during the
 *       test body whose call stack enters production code through a non-constructor method.
 *       Setup/teardown and test-originated arrange/construction stay exempt.</li>
 *   <li><b>Strict mode</b> (via {@link StrictEdtExtension} or {@link #installStrict()}): fails on
 *       every non-EDT repaint-reaching Swing mutation, including from the JUnit runner thread.</li>
 * </ul>
 *
 * <p>Scope limit: detection happens in the {@link RepaintManager} hooks, so only mutations
 * that reach the repaint manager (dirty regions, invalid components, complete repaints)
 * are seen. Property-only setters that never repaint (e.g. {@code setToolTipText},
 * {@code putClientProperty}), model-only edits on non-showing components, and off-EDT
 * reads escape detection.</p>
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

    /** True during test setup/teardown; the runner-thread exemption applies there unconditionally. */
    private volatile boolean setupPhase = true;

    private final Queue<EdtViolationException> recordedViolations = new ConcurrentLinkedQueue<>();

    private EdtViolationRepaintManager(boolean strict, Thread allowedSetupThread) {
        this.strict = strict;
        this.allowedSetupThread = allowedSetupThread;
    }

    /** Installs background-guard mode allowing only the current test runner thread for non-showing setup. */
    public static EdtViolationRepaintManager installBackgroundGuard() {
        return install(false, Thread.currentThread());
    }

    /** Scopes the unconditional runner-thread exemption to setup/teardown phases. */
    void setSetupPhase(boolean setupPhase) {
        this.setupPhase = setupPhase;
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

    /**
     * Returns and clears any recorded EDT violations. Polling a concurrent queue
     * never loses a violation recorded concurrently with the drain: it either
     * lands in this drain or stays queued for the next one.
     */
    public List<EdtViolationException> drainViolations() {
        List<EdtViolationException> drained = new ArrayList<>();
        EdtViolationException violation;
        while ((violation = recordedViolations.poll()) != null) {
            drained.add(violation);
        }
        return drained;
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

    @Override
    public void markCompletelyDirty(JComponent component) {
        checkThreadViolations(component, true);
        super.markCompletelyDirty(component);
    }

    private void checkThreadViolations(JComponent component, boolean allowRepaintCall) {
        if (SwingUtilities.isEventDispatchThread()) {
            return;
        }
        Thread current = Thread.currentThread();
        if (!strict && current == allowedSetupThread
                && (component == null || !component.isShowing())
                && (setupPhase || isTestOriginatedMutation())) {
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

    private static final Map<String, Boolean> TEST_CLASS_CACHE = new ConcurrentHashMap<>();

    /**
     * True when this runner-thread mutation originates in test code: walking the stack
     * down to the first test-class frame, the production frame closest to it (if any) is
     * a constructor — the test is arranging/construction, not invoking production behavior.
     */
    private static boolean isTestOriginatedMutation() {
        String closestProdMethod = null;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String className = frame.getClassName();
            if (!className.startsWith("github.anandb.netbeans.")
                    || className.equals(EdtViolationRepaintManager.class.getName())) {
                continue;
            }
            if (isTestClass(className)) {
                return closestProdMethod == null
                        || "<init>".equals(closestProdMethod) || "<clinit>".equals(closestProdMethod);
            }
            closestProdMethod = frame.getMethodName();
        }
        return closestProdMethod == null
                || "<init>".equals(closestProdMethod) || "<clinit>".equals(closestProdMethod);
    }

    private static boolean isTestClass(String className) {
        return TEST_CLASS_CACHE.computeIfAbsent(className, name -> {
            String base = name;
            int lambda = base.indexOf("$$Lambda");
            if (lambda >= 0) {
                base = base.substring(0, lambda);
            }
            if (base.contains("MockitoMock")) {
                return false;
            }
            try {
                Class<?> clazz = Class.forName(base, false,
                        Thread.currentThread().getContextClassLoader());
                var source = clazz.getProtectionDomain().getCodeSource();
                if (source != null && source.getLocation().toString().contains("test-classes")) {
                    return true;
                }
            } catch (ClassNotFoundException | LinkageError e) {
                // Fall through to the naming convention below.
            }
            // Surefire's booter jar hides the test-classes code source, so also
            // accept the naming convention: *Test/*IT/Test*, inner classes via outer.
            String simple = base.substring(base.lastIndexOf('.') + 1);
            int inner = simple.indexOf('$');
            if (inner >= 0) {
                simple = simple.substring(0, inner);
            }
            return simple.endsWith("Test") || simple.endsWith("IT") || simple.startsWith("Test");
        });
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
