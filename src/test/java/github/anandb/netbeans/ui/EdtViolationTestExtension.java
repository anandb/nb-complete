package github.anandb.netbeans.ui;

import java.util.List;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Auto-registered JUnit 5 extension that keeps {@link EdtViolationRepaintManager} installed in
 * background-guard mode for the test JVM and fails any test where a background thread mutates
 * Swing state off the EDT (even if the background thread catches exceptions).
 */
public final class EdtViolationTestExtension
        implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeAll(ExtensionContext context) {
        if (EdtViolationRepaintManager.active() == null) {
            EdtViolationRepaintManager.installBackgroundGuard();
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active != null) {
            active.drainViolations();
        }
    }

    @Override
    public void afterEach(ExtensionContext context) {
        EdtViolationRepaintManager active = EdtViolationRepaintManager.active();
        if (active == null) {
            return;
        }
        List<EdtViolationRepaintManager.EdtViolationException> violations = active.drainViolations();
        if (!violations.isEmpty() && context.getExecutionException().isEmpty()) {
            throw violations.get(0);
        }
    }
}
