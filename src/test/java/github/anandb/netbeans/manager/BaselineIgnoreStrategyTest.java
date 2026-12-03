package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import github.anandb.netbeans.support.ComposerManifest;
import github.anandb.netbeans.support.ProjectPaths;

/**
 * The baseline hides Composer's generated directories without taking over the user's own
 * ignore rules: it decorates the resolved strategy instead of competing with it in the chain.
 */
class BaselineIgnoreStrategyTest {

    @Test
    void filtersVendorAndFrameworkCachesFromTheListing() {
        StubStrategy delegate = new StubStrategy(Set.of(
                "vendor/autoload.php",
                "vendor/laravel/framework/src/Illuminate/Foo.php",
                ".phpunit.cache/test-results",
                "var/cache/prod/packages.php",
                "bootstrap/cache/config.php",
                "storage/framework/views/abc.php",
                "storage/framework/cache/data/ab/cd",
                "storage/framework/sessions/xyz",
                "storage/logs/laravel.log",
                "app/Http/Controllers/HomeController.php",
                "tests/Feature/HomeTest.php"));

        Set<String> visible = baseline(delegate).listNonIgnoredFiles(new File("/project"));

        assertEquals(Set.of(
                "storage/logs/laravel.log",
                "app/Http/Controllers/HomeController.php",
                "tests/Feature/HomeTest.php"), visible);
    }

    @Test
    void ignoresTheDirectoryItselfAndItsDescendants() {
        BaselineIgnoreStrategy strategy = baseline(new StubStrategy(Set.of(), Set.of()));

        assertTrue(strategy.isIgnored(root(), new File(root(), "vendor")),
                "the directory entry itself is excluded from the folder event stream");
        assertTrue(strategy.isIgnored(root(), new File(root(), "vendor/composer/installed.json")));
        assertTrue(strategy.isIgnored(root(), new File(root(), "storage/framework/views")));
        assertFalse(strategy.isIgnored(root(), new File(root(), "storage/framework/cache-notes.md")),
                "a sibling that only shares the string prefix is outside the pattern");
        assertFalse(strategy.isIgnored(root(), new File(root(), "app/Models/User.php")));
    }

    @Test
    void stillHonoursTheDelegatesOwnIgnores() {
        StubStrategy delegate = new StubStrategy(Set.of(), Set.of(".env"));

        BaselineIgnoreStrategy strategy = baseline(delegate);

        assertTrue(strategy.isIgnored(root(), new File(root(), ".env")));
        assertFalse(strategy.isIgnored(root(), new File(root(), "app/Models/User.php")));
    }

    @Test
    void wrapsAComposerProjectWithoutBbignore(@TempDir Path temp) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), "{}");

        VcsIgnoreStrategy applied = BaselineIgnoreStrategy.apply(temp.toFile(), new NoVcsIgnoreStrategy());

        assertTrue(applied instanceof BaselineIgnoreStrategy);
        assertTrue(applied.isIgnored(temp.toFile(), temp.resolve("vendor/autoload.php").toFile()));
    }

    @Test
    void leavesABbignoreProjectAlone(@TempDir Path temp) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), "{}");
        Files.writeString(temp.resolve(BbIgnoreStrategy.FILE_NAME), "");

        VcsIgnoreStrategy resolved = new BbIgnoreStrategy();

        assertSame(resolved, BaselineIgnoreStrategy.apply(temp.toFile(), resolved));
    }

    @Test
    void leavesANonComposerProjectAlone(@TempDir Path temp) throws IOException {
        VcsIgnoreStrategy resolved = new GitIgnoreStrategy();

        assertSame(resolved, BaselineIgnoreStrategy.apply(temp.toFile(), resolved));
    }

    @Test
    void applyIsIdempotent(@TempDir Path temp) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), "{}");
        VcsIgnoreStrategy once = BaselineIgnoreStrategy.apply(temp.toFile(), new NoVcsIgnoreStrategy());

        assertSame(once, BaselineIgnoreStrategy.apply(temp.toFile(), once));
    }

    @Test
    void fileCacheManagerSelectsTheDecoratorForComposerProjects(@TempDir Path temp) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), "{}");
        Path javaProject = temp.resolve("java");
        Files.createDirectories(javaProject);

        FileCacheManager cache = new FileCacheManager();

        assertTrue(cache.detectStrategy(temp.toFile()) instanceof BaselineIgnoreStrategy);
        assertFalse(cache.detectStrategy(javaProject.toFile()) instanceof BaselineIgnoreStrategy);
    }

    @Test
    void fileCacheManagerKeepsBbignoreAuthoritative(@TempDir Path temp) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), "{}");
        Files.writeString(temp.resolve(BbIgnoreStrategy.FILE_NAME), "");

        assertTrue(new FileCacheManager().detectStrategy(temp.toFile()) instanceof BbIgnoreStrategy);
    }

    private static BaselineIgnoreStrategy baseline(VcsIgnoreStrategy delegate) {
        return new BaselineIgnoreStrategy(delegate, BaselineIgnoreStrategy.PHP_BASELINE);
    }

    private static File root() {
        return new File(File.separator + "project");
    }

    /** Delegate with a fixed listing and a fixed set of additional ignored relative paths. */
    private static final class StubStrategy implements VcsIgnoreStrategy {

        private final Set<String> files;
        private final Set<String> ignored;

        StubStrategy(Set<String> files) {
            this(files, Set.of());
        }

        StubStrategy(Set<String> files, Set<String> ignored) {
            this.files = files;
            this.ignored = new LinkedHashSet<>(ignored);
        }

        @Override
        public boolean isAvailable(File projectRoot) {
            return true;
        }

        @Override
        public Set<String> listNonIgnoredFiles(File projectRoot) {
            return files;
        }

        @Override
        public boolean isIgnored(File projectRoot, File file) {
            String relativePath = ProjectPaths.relativeTo(projectRoot, file);
            return relativePath != null && ignored.contains(relativePath);
        }
    }
}
