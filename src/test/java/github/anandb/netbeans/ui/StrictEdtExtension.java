package github.anandb.netbeans.ui;

import javax.swing.RepaintManager;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Opt-in JUnit 5 extension ({@code @ExtendWith(StrictEdtExtension.class)}) that enforces strict
 * EDT-only Swing access, rejecting non-EDT mutations even from the JUnit test runner thread.
 */
public final class StrictEdtExtension implements BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NS =
            ExtensionContext.Namespace.create(StrictEdtExtension.class);
    private static final String PREV_KEY = "previousRepaintManager";

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getStore(NS).put(PREV_KEY, RepaintManager.currentManager(null));
        EdtViolationRepaintManager.installStrict();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        RepaintManager prev = context.getStore(NS).remove(PREV_KEY, RepaintManager.class);
        EdtViolationRepaintManager.restore(prev);
    }
}
