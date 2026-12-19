package github.anandb.netbeans.manager;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import github.anandb.netbeans.support.ComposerManifest;
import github.anandb.netbeans.support.ProjectPaths;

/**
 * Excludes the generated directories of a Composer project from the file index, on top of
 * whatever the VCS ignore chain resolved.
 *
 * <p>A decorator rather than a chain entry: chain entries compete (the first available one
 * wins), while the user's own ignore file must keep applying. It is only used for a Composer
 * project without a {@code .bbignore}, because that file is display policy and replaces the
 * VCS ignores entirely.</p>
 */
public final class BaselineIgnoreStrategy implements VcsIgnoreStrategy {

    /** Directories excluded in every Composer project, relative to the project root. */
    public static final Set<String> PHP_BASELINE = Set.of(
            "vendor/",
            ".phpunit.cache/",
            "var/cache/",
            "bootstrap/cache/",
            "storage/framework/cache/",
            "storage/framework/views/",
            "storage/framework/sessions/");

    private final VcsIgnoreStrategy delegate;

    /** Slash-terminated, root-relative directory paths; an entry matches itself and its descendants. */
    private final List<String> prefixes;

    public BaselineIgnoreStrategy(VcsIgnoreStrategy delegate, Set<String> patterns) {
        this.delegate = delegate;
        this.prefixes = new ArrayList<>(patterns.size());
        for (String pattern : patterns) {
            prefixes.add(normalize(pattern));
        }
    }

    /**
     * Wraps {@code resolved} when {@code root} is a Composer project without a {@code .bbignore};
     * otherwise returns it unchanged.
     */
    public static VcsIgnoreStrategy apply(File root, VcsIgnoreStrategy resolved) {
        if (resolved instanceof BaselineIgnoreStrategy || root == null) {
            return resolved;
        }
        if (new File(root, BbIgnoreStrategy.FILE_NAME).isFile() || !ComposerManifest.isComposerProject(root)) {
            return resolved;
        }
        return new BaselineIgnoreStrategy(resolved, PHP_BASELINE);
    }

    @Override
    public boolean isAvailable(File projectRoot) {
        return delegate.isAvailable(projectRoot);
    }

    @Override
    public Set<String> listNonIgnoredFiles(File projectRoot) {
        Set<String> result = new LinkedHashSet<>();
        for (String relativePath : delegate.listNonIgnoredFiles(projectRoot)) {
            if (!matches(relativePath)) {
                result.add(relativePath);
            }
        }
        return result;
    }

    @Override
    public boolean isIgnored(File projectRoot, File file) {
        return excludesByBaseline(projectRoot, file) || delegate.isIgnored(projectRoot, file);
    }

    /** True when the baseline alone excludes {@code file}; never consults the delegate. */
    boolean excludesByBaseline(File projectRoot, File file) {
        String relativePath = ProjectPaths.relativeTo(projectRoot, file);
        return relativePath != null && matches(relativePath);
    }

    private boolean matches(String relativePath) {
        for (String prefix : prefixes) {
            if (relativePath.startsWith(prefix)
                    || relativePath.equals(prefix.substring(0, prefix.length() - 1))) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String pattern) {
        String normalized = pattern.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized.endsWith("/") ? normalized : normalized + "/";
    }
}
