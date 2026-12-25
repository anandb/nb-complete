package github.anandb.netbeans.ui;

import java.util.List;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Auto-registered JUnit 5 extension that keeps {@link EdtViolationRepaintManager} installed in
 * background-guard mode for the test JVM and fails any test where a background thread mutates
 * Swing state off the EDT (even if the background thread catches exceptions).
 */
public final class EdtViolationTestExtension
        implements BeforeAllCallback, BeforeEachCallback, BeforeTestExecutionCallback,
        AfterTestExecutionCallback, AfterEachCallback {

    @Override
    public void beforeAll(ExtensionContext context) {
        if (EdtViolationRepaintManager.active() == null) {
            EdtViolationRepaintManager.installBackgroundGuard();
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active == null) {
            return;
        }
        List<EdtViolationRepaintManager.EdtViolationException> leftover = active.drainViolations();
        if (!leftover.isEmpty()) {
            AssertionError error = new AssertionError(
                    "EDT violations from earlier async work were still pending at test start ("
                            + leftover.size() + "): a previous test's worker mutated Swing off the EDT");
            leftover.forEach(error::addSuppressed);
            throw error;
        }
    }

    /** The test body is not setup: only stack-originated arrange stays exempt there. */
    @Override
    public void beforeTestExecution(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active != null) {
            active.setSetupPhase(false);
        }
    }

    /** Teardown runs with the setup exemption restored. */
    @Override
    public void afterTestExecution(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active != null) {
            active.setSetupPhase(true);
        }
    }

    @Override
    public void afterEach(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active == null) {
            return;
        }
        List<EdtViolationRepaintManager.EdtViolationException> violations = active.drainViolations();
        if (violations.isEmpty()) {
            return;
        }
        if (context.getExecutionException().isPresent()) {
            Throwable failure = context.getExecutionException().get();
            violations.forEach(failure::addSuppressed);
        } else {
            throw violations.get(0);
        }
    }
}
