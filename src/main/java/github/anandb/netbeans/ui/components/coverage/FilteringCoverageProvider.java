package github.anandb.netbeans.ui.components.coverage;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import github.anandb.netbeans.support.Logger;

/**
 * Reflective {@code CoverageProvider} wrapper: {@code org.netbeans.modules.gsf.codecoverage}
 * is a friend-only module, so BeanBot cannot compile against it (the same reason
 * {@code CoverageReportToolProvider} reaches it reflectively). The wrapper is a dynamic
 * proxy over the loaded {@code CoverageProvider} interface; every call delegates except
 * {@code getResults()}, which keeps only summaries whose fully qualified display name or
 * file path matches the current filter text as a case-sensitive regular expression
 * (an invalid pattern falls back to a literal contains match).
 */
final class FilteringCoverageProvider {

    private static final Logger LOG = Logger.from(FilteringCoverageProvider.class);

    private FilteringCoverageProvider() {
    }

    static Object wrap(Object delegate, Class<?> providerApi, Supplier<String> filterSupplier) {
        Objects.requireNonNull(delegate);
        Objects.requireNonNull(providerApi);
        Objects.requireNonNull(filterSupplier);
        return Proxy.newProxyInstance(providerApi.getClassLoader(), new Class<?>[] {providerApi},
                new Handler(delegate, filterSupplier));
    }

    static List<?> filterResults(List<?> results, String filter) {
        if (results == null || filter == null || filter.isEmpty()) {
            return results;
        }
        Pattern pattern = compileFilter(filter);
        List<Object> filtered = new ArrayList<>();
        for (Object summary : results) {
            if (matches(summary, pattern)) {
                filtered.add(summary);
            }
        }
        return filtered;
    }

    private static Pattern compileFilter(String filter) {
        try {
            return Pattern.compile(filter);
        } catch (PatternSyntaxException ex) {
            LOG.log(Level.WARNING, "Coverage filter is not a valid regular expression; matching it literally: {0}", filter, ex);
            return Pattern.compile(Pattern.quote(filter));
        }
    }

    private static boolean matches(Object summary, Pattern pattern) {
        return matchesText(displayNameOf(summary), pattern) || matchesText(filePathOf(summary), pattern);
    }

    private static boolean matchesText(String text, Pattern pattern) {
        return text != null && pattern.matcher(text).find();
    }

    private static String displayNameOf(Object summary) {
        return reflectiveString(summary, "getDisplayName");
    }

    private static String filePathOf(Object summary) {
        Object file = reflectiveValue(summary, "getFile");
        return reflectiveString(file, "getPath");
    }

    private static String reflectiveString(Object target, String methodName) {
        Object value = reflectiveValue(target, methodName);
        return value instanceof String text ? text : null;
    }

    private static Object reflectiveValue(Object target, String methodName) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            LOG.log(Level.FINE, "Could not read coverage summary {0}", methodName, ex);
            return null;
        }
    }

    private static final class Handler implements InvocationHandler {

        private final Object delegate;
        private final Supplier<String> filterSupplier;

        private Handler(Object delegate, Supplier<String> filterSupplier) {
            this.delegate = delegate;
            this.filterSupplier = filterSupplier;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            boolean isGetResults = "getResults".equals(method.getName()) && method.getParameterCount() == 0;
            try {
                Object result = method.invoke(delegate, args);
                if (isGetResults) {
                    return filterResults(result instanceof List<?> list ? list : null, filterSupplier.get());
                }
                return result;
            } catch (InvocationTargetException ex) {
                throw ex.getCause();
            }
        }
    }
}
