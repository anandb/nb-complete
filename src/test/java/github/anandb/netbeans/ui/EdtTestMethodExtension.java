package github.anandb.netbeans.ui;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

/**
 * Runs each test method on the EDT. For test classes whose bodies drive production
 * Swing code synchronously: the EDT guard then sees those calls as on-EDT (correct),
 * while background-thread violations remain caught. Do not combine with tests that
 * call {@code SwingUtilities.invokeAndWait} from the test body (that would deadlock).
 */
public final class EdtTestMethodExtension implements InvocationInterceptor {

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext)
            throws Throwable {
        if (SwingUtilities.isEventDispatchThread()) {
            invocation.proceed();
            return;
        }
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                invocation.proceed();
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        Throwable failure = thrown.get();
        if (failure != null) {
            throw failure;
        }
    }
}
