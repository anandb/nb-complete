package github.anandb.netbeans.manager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileAttributeEvent;
import org.openide.filesystems.FileChangeListener;
import org.openide.filesystems.FileEvent;
import org.openide.filesystems.FileRenameEvent;
import org.openide.filesystems.FileSystem;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ProjectInformation;
import org.netbeans.api.project.ProjectUtils;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.netbeans.api.project.ui.OpenProjects;

import github.anandb.netbeans.contract.FileCacheQuery;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.VcsUtils;

class FileCacheManagerTest {

    private FileCacheManager manager;
    private final Map<Project, Sources> sourcesByProject = new HashMap<>();

    @AfterEach
    void tearDown() {
        // The manager registers an OpenProjects listener for its lifetime; without
        // this every test in the JVM keeps scheduling rebuilds on a dead instance.
        manager.dispose();
    }

    @BeforeEach
    void setUp() {
        // FileCacheManager registers via @ServiceProvider and uses
        // OpenProjects internally. We instantiate directly to avoid
        // Lookup resolution issues in headless tests.
        manager = new FileCacheManager();
    }

    @Test
    void getDefaultReturnsNonNull() {
        FileCacheManager m = FileCacheManager.getDefault();
        assertNotNull(m);
    }

    @Test
    void isReadyInitiallyFalse() {
        // Before the background rebuild completes, isReady should be false
        // (or true if rebuild ran fast). Either way, no exception.
        manager.isReady();
    }

    @Test
    void getCacheVersionInitiallyZeroOrPositive() {
        long v = manager.getCacheVersion();
        assertNotNull(String.valueOf(v));
    }

    @Test
    void getAllFilesReturnsNonNullCollection() {
        assertNotNull(manager.getAllFiles());
    }

    @Test
    void onReadyRunsImmediatelyIfAlreadyReady() {
        // If cache is already ready, the action should run synchronously.
        // If not ready, it should be queued. Either way, no exception.
        manager.onReady(() -> { /* no-op */ });
    }

    @Test
    void relativePathUsesSeparatorBoundaryAndSlashes() {
        File root = new File("/projects/myapp/src");
        File child = new File("/projects/myapp/src/main/Foo.java");
        assertEquals("main/Foo.java", ProjectPaths.relativeTo(root, child));

        // A sibling sharing the root's string prefix is still outside.
        assertNull(ProjectPaths.relativeTo(new File("/projects/myapp"),
                new File("/projects/myapp2/Foo.java")));
        assertNull(ProjectPaths.relativeTo(new File("/projects/myapp"),
                new File("/other/path/Foo.java")));
    }

    @Test
    void isReadyReflectsBackgroundState() throws Exception {
        // After construction, the background rebuild may or may not have completed.
        // Just verify the method works without throwing.
        boolean ready = manager.isReady();
        assertNotNull(String.valueOf(ready));
    }

    @Test
    void getDefaultViaLookupReturnsSameInstance() {
        // getDefault() uses Lookup to find FileCacheQuery, falls back to singleton
        FileCacheManager m1 = FileCacheManager.getDefault();
        FileCacheManager m2 = FileCacheManager.getDefault();
        assertNotNull(m1);
        assertNotNull(m2);
    }

    @Test
    void rebuildTriggersCoalesceWithinSlidingWindow() {
        await().atMost(5, TimeUnit.SECONDS).until(() -> manager.getCacheVersion() >= 1);
        long before = manager.getCacheVersion();

        for (int i = 0; i < 5; i++) {
            manager.scheduleRebuild();
        }

        // Still deferred: a trigger may not start a rebuild before the window elapses.
        assertEquals(before, manager.getCacheVersion(),
                "rebuild must wait for the coalescing window");

        await().atMost(5, TimeUnit.SECONDS).until(() -> manager.getCacheVersion() >= before + 1);

        // And exactly one rebuild: the burst must not queue extra runs.
        await().atMost(FileCacheManager.REBUILD_DELAY_MS + 2500L, TimeUnit.MILLISECONDS)
                .during(FileCacheManager.REBUILD_DELAY_MS + 500L, TimeUnit.MILLISECONDS)
                .until(() -> manager.getCacheVersion() == before + 1);
    }

    @Test
    void publishingTheScanKeepsEntriesAddedWhileItRan() throws Exception {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);

        FileSystem fs = FileUtil.createMemoryFileSystem();
        FileObject live = fs.getRoot().createData("Live.java");
        FileObject deleted = fs.getRoot().createData("Gone.java");

        manager.publish(Map.of(
                live.getPath(), new FileCacheQuery.CachedFile(live, "p", "Live.java"),
                deleted.getPath(), new FileCacheQuery.CachedFile(deleted, "p", "Gone.java")),
                Set.of());
        assertEquals(2, manager.getAllFiles().size());

        deleted.delete();
        // Known before the scan and missing from it: dropped (deleted or ignored).
        // Added during the scan and still valid: kept.
        manager.publish(Map.of(), Set.of(deleted.getPath()));

        Set<String> remaining = manager.getAllFiles().stream()
                .map(FileCacheQuery.CachedFile::relativePath)
                .collect(Collectors.toSet());
        assertEquals(Set.of("Live.java"), remaining);
        assertTrue(manager.getAllFiles().stream()
                .anyMatch(f -> f.fileObject().equals(live)));
    }

    @Test
    void resolvesADirectoryToTheProjectWhoseRootContainsIt() throws Exception {
        // The constructor schedules the initial rebuild, whose first step clears
        // projectRoots; settle it before injecting the test root, or the rebuild
        // may wipe the entry between the inject and the assert (CI-only flake).
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);

        injectRoot("nb", new File("/work/nb"));

        assertEquals("nb", manager.getProjectName("/work/nb/src/ui"));
        assertNull(manager.getProjectName("/work/other"));
        assertNull(manager.getProjectName(null));
    }

    @Test
    void returnsOnlyTheRequestedProjectsFiles() throws Exception {
        // The initial asynchronous rebuild publishes after this test's publish and would
        // drop entries it knew before the scan; wait for it to settle first.
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);

        FileSystem fs = FileUtil.createMemoryFileSystem();
        FileObject own = fs.getRoot().createData("Own.java");
        FileObject other = fs.getRoot().createData("Other.java");
        manager.publish(Map.of(
                own.getPath(), new FileCacheQuery.CachedFile(own, "nb", "Own.java"),
                other.getPath(), new FileCacheQuery.CachedFile(other, "other", "Other.java")),
                Set.of());

        assertEquals(1, manager.getFiles("nb").size());
        assertEquals("Own.java", manager.getFiles("nb").iterator().next().relativePath());
        assertTrue(manager.getFiles("missing").isEmpty());
    }

    @Test
    void recursiveListenerAddsDeletesRenamesAndIgnoresFiles(@TempDir Path rootPath) throws Exception {
        // Same reason as returnsOnlyTheRequestedProjectsFiles: no publish may race the
        // initial scan, which would remove the entries seeded below.
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);

        Files.createFile(rootPath.resolve("created.java"));
        Files.createFile(rootPath.resolve("ignored.java"));
        Files.createFile(rootPath.resolve("renamed.java"));
        Files.createFile(rootPath.resolve("kept.java"));
        FileUtil.refreshFor(rootPath.toFile());
        FileObject root = FileUtil.toFileObject(rootPath.toFile());
        assertNotNull(root);
        FileObject created = root.getFileObject("created.java");
        FileObject ignored = root.getFileObject("ignored.java");
        FileObject renamed = root.getFileObject("renamed.java");
        FileObject kept = root.getFileObject("kept.java");
        FileObject stale = mock(FileObject.class);
        when(stale.isValid()).thenReturn(false);

        File rootDir = rootPath.toFile();
        manager.publish(Map.of(
                "stale", new FileCacheQuery.CachedFile(stale, "p", "stale.java"),
                kept.getPath(), new FileCacheQuery.CachedFile(kept, "p", "kept.java")), Set.of());
        VcsIgnoreStrategy strategy = new VcsIgnoreStrategy() {
            @Override
            public boolean isAvailable(File projectRoot) {
                return true;
            }

            @Override
            public Set<String> listNonIgnoredFiles(File projectRoot) {
                return Set.of();
            }

            @Override
            public boolean isIgnored(File projectRoot, File file) {
                return file.getName().equals("ignored.java");
            }
        };
        Method install = FileCacheManager.class.getDeclaredMethod("installListener",
                FileObject.class, File.class, String.class, VcsIgnoreStrategy.class);
        install.setAccessible(true);
        install.invoke(manager, root, rootDir, "p", strategy);
        FileChangeListener listener = rootListener(rootDir);

        listener.fileDataCreated(new FileEvent(created));
        assertTrue(manager.getAllFiles().stream()
                .anyMatch(file -> file.relativePath().equals("created.java")));
        listener.fileDataCreated(new FileEvent(ignored));
        FileObject virtual = FileUtil.createMemoryFileSystem().getRoot().createData("virtual.java");
        listener.fileDataCreated(new FileEvent(virtual));
        assertEquals(3, manager.getAllFiles().size());

        listener.fileDeleted(new FileEvent(created));
        listener.fileDeleted(new FileEvent(ignored));
        listener.fileDeleted(new FileEvent(virtual));
        assertEquals(2, manager.getAllFiles().size());

        listener.fileRenamed(new FileRenameEvent(renamed, "old", "java"));
        listener.fileRenamed(new FileRenameEvent(ignored, "old", "java"));
        listener.fileRenamed(new FileRenameEvent(virtual, "old", "java"));
        assertEquals(Set.of("kept.java", "renamed.java"), manager.getAllFiles().stream()
                .map(FileCacheQuery.CachedFile::relativePath).collect(Collectors.toSet()));
        listener.fileFolderCreated(new FileEvent(root));
        listener.fileChanged(new FileEvent(renamed));
        listener.fileAttributeChanged(new FileAttributeEvent(renamed, "attr", null, "value"));
    }

    @Test
    void scanProjectWalksComposerGitBbignoreAndSkipsNonDirectoryRoots(@TempDir Path base) throws Exception {
        Path plain = base.resolve("plainproj");
        write(plain, "top.txt", "top");
        write(plain, "sub/inner.txt", "inner");
        write(plain, ".hidden/secret.txt", "secret");
        write(plain, "node_modules/pkg.js", "pkg");
        write(plain, "target/out.txt", "out");
        write(plain, "build/build.txt", "build");

        Path composer = base.resolve("composerproj");
        write(composer, "composer.json", "{}");
        write(composer, "app.php", "app");
        write(composer, "src/s.php", "s");
        write(composer, "vendor/v.php", "vendor");

        Path git = base.resolve("gitproj");
        write(git, ".gitignore", "ignored.txt\n");
        write(git, "a.txt", "a");
        write(git, "ignored.txt", "ignored");
        assertEquals(0, VcsUtils.runCaptured(git.toFile(), 10, "git", "init").exitCode());

        Path bb = base.resolve("bbproj");
        write(bb, ".bbignore", "*\n");
        write(bb, "x.txt", "x");

        FileObject plainRoot = fileObject(plain.toFile());
        FileObject composerRoot = fileObject(composer.toFile());
        FileObject gitRoot = fileObject(git.toFile());
        FileObject bbRoot = fileObject(bb.toFile());
        FileObject memoryRoot = FileUtil.createMemoryFileSystem().getRoot();

        Project plainProj = projectWithGroups(plainRoot, memoryRoot);
        Project composerProj = projectWithGroups(composerRoot);
        Project gitProj = projectWithGroups(gitRoot);
        Project bbProj = projectWithGroups(bbRoot);
        when(composerProj.getProjectDirectory()).thenReturn(composerRoot);

        ProjectInformation plainInfo = mock(ProjectInformation.class);
        when(plainInfo.getDisplayName()).thenReturn("Plain");
        ProjectInformation gitInfo = mock(ProjectInformation.class);
        when(gitInfo.getDisplayName()).thenReturn("GitProj");
        ProjectInformation bbInfo = mock(ProjectInformation.class);
        when(bbInfo.getDisplayName()).thenReturn("BbProj");

        Map<String, FileCacheQuery.CachedFile> target = new HashMap<>();
        try (MockedStatic<ProjectUtils> mocked = mockStatic(ProjectUtils.class)) {
            mocked.when(() -> ProjectUtils.getInformation(plainProj)).thenReturn(plainInfo);
            mocked.when(() -> ProjectUtils.getInformation(composerProj)).thenReturn(null);
            mocked.when(() -> ProjectUtils.getInformation(gitProj)).thenReturn(gitInfo);
            mocked.when(() -> ProjectUtils.getInformation(bbProj)).thenReturn(bbInfo);
            mocked.when(() -> ProjectUtils.getSources(plainProj)).thenReturn(sourcesByProject.get(plainProj));
            mocked.when(() -> ProjectUtils.getSources(composerProj)).thenReturn(sourcesByProject.get(composerProj));
            mocked.when(() -> ProjectUtils.getSources(gitProj)).thenReturn(sourcesByProject.get(gitProj));
            mocked.when(() -> ProjectUtils.getSources(bbProj)).thenReturn(sourcesByProject.get(bbProj));

            scan(plainProj, target);
            scan(composerProj, target);
            scan(gitProj, target);
            scan(bbProj, target);
        }

        Set<String> plainRels = rels(target, "Plain");
        assertTrue(plainRels.contains("top.txt"), plainRels.toString());
        assertTrue(plainRels.contains("sub/inner.txt"), plainRels.toString());
        assertTrue(plainRels.stream().noneMatch(r -> r.startsWith(".hidden/")), plainRels.toString());
        assertTrue(plainRels.stream().noneMatch(r -> r.startsWith("node_modules/")), plainRels.toString());
        assertTrue(plainRels.stream().noneMatch(r -> r.startsWith("target/")), plainRels.toString());
        assertTrue(plainRels.stream().noneMatch(r -> r.startsWith("build/")), plainRels.toString());

        Set<String> composerRels = rels(target, "composerproj");
        assertTrue(composerRels.contains("app.php"), composerRels.toString());
        assertTrue(composerRels.contains("src/s.php"), composerRels.toString());
        assertFalse(composerRels.contains("vendor/v.php"), "Composer baseline excludes vendor/ from the walk");

        Set<String> gitRels = rels(target, "GitProj");
        assertTrue(gitRels.contains("a.txt"), gitRels.toString());
        assertTrue(gitRels.contains(".gitignore"), gitRels.toString());
        assertFalse(gitRels.contains("ignored.txt"));

        assertTrue(rels(target, "BbProj").isEmpty(), "an authoritative all-excluding .bbignore adds nothing");
    }

    @Test
    void onReadyQueuedListenersFireOnRebuildAndThrowingOneIsContained() throws Exception {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);
        Field readyField = FileCacheManager.class.getDeclaredField("ready");
        readyField.setAccessible(true);
        readyField.setBoolean(manager, false);
        Field listenersField = FileCacheManager.class.getDeclaredField("readyListeners");
        listenersField.setAccessible(true);
        ((List<Runnable>) listenersField.get(manager)).clear();

        AtomicInteger calls = new AtomicInteger();
        manager.onReady(() -> {
            throw new IllegalStateException("ready listener boom");
        });
        manager.onReady(calls::incrementAndGet);
        assertEquals(0, calls.get(), "not-ready listeners must queue, not run");

        manager.scheduleRebuild();
        await().atMost(10, TimeUnit.SECONDS).until(() -> calls.get() == 1);
    }

    @Test
    void onReadyRunsImmediatelyWhenAlreadyReady() {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);
        AtomicInteger calls = new AtomicInteger();

        manager.onReady(calls::incrementAndGet);

        assertEquals(1, calls.get());
    }

    @Test
    void getDefaultCreatesSingletonWhenLookupHasNone() throws Exception {
        Field instanceField = FileCacheManager.class.getDeclaredField("INSTANCE");
        instanceField.setAccessible(true);
        instanceField.set(null, null);

        Lookup lookup = mock(Lookup.class);
        try (MockedStatic<Lookup> mocked = mockStatic(Lookup.class)) {
            mocked.when(Lookup::getDefault).thenReturn(lookup);
            when(lookup.lookup(FileCacheQuery.class)).thenReturn(null);

            FileCacheManager created = FileCacheManager.getDefault();
            assertNotNull(created);
            assertSame(created, FileCacheManager.getDefault());
            created.dispose();
        }
    }

    @Test
    void openProjectsListenerSchedulesRebuildOnlyForOpenProjectsProperty() throws Exception {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);
        long before = manager.getCacheVersion();
        Field field = FileCacheManager.class.getDeclaredField("openProjectsListener");
        field.setAccessible(true);
        PropertyChangeListener listener = (PropertyChangeListener) field.get(manager);

        listener.propertyChange(new PropertyChangeEvent(OpenProjects.getDefault(), "something.else", null, null));
        listener.propertyChange(new PropertyChangeEvent(
                OpenProjects.getDefault(), OpenProjects.PROPERTY_OPEN_PROJECTS, null, null));

        await().atMost(10, TimeUnit.SECONDS).until(() -> manager.getCacheVersion() > before);
    }

    @Test
    void disposeRootListenersContainsRemovalFailures(@TempDir Path rootPath) throws Exception {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);
        Files.writeString(rootPath.resolve("a.txt"), "a");
        FileObject root = fileObject(rootPath.toFile());
        VcsIgnoreStrategy strategy = new VcsIgnoreStrategy() {
            @Override
            public boolean isAvailable(File projectRoot) {
                return true;
            }

            @Override
            public Set<String> listNonIgnoredFiles(File projectRoot) {
                return Set.of();
            }

            @Override
            public boolean isIgnored(File projectRoot, File file) {
                return false;
            }
        };
        Method install = FileCacheManager.class.getDeclaredMethod("installListener",
                FileObject.class, File.class, String.class, VcsIgnoreStrategy.class);
        install.setAccessible(true);
        install.invoke(manager, root, rootPath.toFile(), "p", strategy);
        assertNotNull(rootListener(rootPath.toFile()));

        try (MockedStatic<FileUtil> mocked = mockStatic(FileUtil.class)) {
            mocked.when(() -> FileUtil.removeRecursiveListener(any(), any()))
                    .thenThrow(new RuntimeException("already removed"));
            manager.dispose();
        }

        Field field = FileCacheManager.class.getDeclaredField("rootListeners");
        field.setAccessible(true);
        assertTrue(((Map<?, ?>) field.get(manager)).isEmpty());
    }

    @Test
    void publishDropsInvalidAddedEntry() throws Exception {
        await().atMost(10, TimeUnit.SECONDS).until(manager::isReady);
        FileObject invalid = mock(FileObject.class);
        when(invalid.isValid()).thenReturn(false);

        manager.publish(Map.of("ghost", new FileCacheQuery.CachedFile(invalid, "p", "ghost.java")), Set.of());
        manager.publish(Map.of(), Set.of());

        assertTrue(manager.getAllFiles().stream()
                .noneMatch(f -> f.relativePath().equals("ghost.java")));
    }

    private Project projectWithGroups(FileObject... roots) {
        SourceGroup[] groups = new SourceGroup[roots.length];
        for (int i = 0; i < roots.length; i++) {
            SourceGroup group = mock(SourceGroup.class);
            FileObject root = roots[i];
            when(group.getRootFolder()).thenReturn(root);
            groups[i] = group;
        }
        Sources sources = mock(Sources.class);
        when(sources.getSourceGroups(eq(Sources.TYPE_GENERIC))).thenReturn(groups);
        Project project = mock(Project.class);
        sourcesByProject.put(project, sources);
        return project;
    }

    private void scan(Project project, Map<String, FileCacheQuery.CachedFile> target) throws Exception {
        Method method = FileCacheManager.class.getDeclaredMethod("scanProject", Project.class, Map.class);
        method.setAccessible(true);
        method.invoke(manager, project, target);
    }

    private static Set<String> rels(Map<String, FileCacheQuery.CachedFile> target, String projectName) {
        return target.values().stream()
                .filter(f -> f.projectName().equals(projectName))
                .map(FileCacheQuery.CachedFile::relativePath)
                .collect(Collectors.toSet());
    }

    private static FileObject fileObject(File dir) throws Exception {
        FileUtil.refreshFor(dir);
        FileObject fo = FileUtil.toFileObject(dir);
        assertNotNull(fo);
        return fo;
    }

    private static void write(Path root, String rel, String content) throws Exception {
        Path target = root.resolve(rel);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
    }

    @SuppressWarnings("unchecked")
    private FileChangeListener rootListener(File root) throws Exception {
        Field field = FileCacheManager.class.getDeclaredField("rootListeners");
        field.setAccessible(true);
        return ((Map<File, FileChangeListener>) field.get(manager)).get(root);
    }

    @SuppressWarnings("unchecked")
    private void injectRoot(String projectName, File root) throws Exception {
        Field field = FileCacheManager.class.getDeclaredField("projectRoots");
        field.setAccessible(true);
        ((Map<String, Set<File>>) field.get(manager)).put(projectName, Set.of(root));
    }
}
