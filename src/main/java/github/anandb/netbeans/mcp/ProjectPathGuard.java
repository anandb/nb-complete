package github.anandb.netbeans.mcp;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

import org.openide.util.Lookup;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ProjectPaths;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/**
 * Shared path-containment guard for MCP tools. Restricts filesystem-backed
 * tools (read/write/list/search/git) to paths inside the currently open
 * projects so a rogue MCP client cannot reach arbitrary user files.
 */
final class ProjectPathGuard {

    private static final Logger LOG = Logger.from(ProjectPathGuard.class);

    private ProjectPathGuard() {
    }

    /**
     * Returns true when {@code path} lies inside one of the currently open
     * projects. Both the requested path and the project roots are
     * canonicalized, so relative escapes ({@code ../}) and symlinks pointing
     * outside a project are rejected.
     */
    static boolean isInOpenProject(String path) {
        ProjectQuery pq = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = pq == null ? new Project[0] : pq.getAllOpenProjects();
        if (openProjects.length == 0) {
            return false;
        }
        try {
            String canonical = new File(path).getCanonicalPath();
            for (Project p : openProjects) {
                File projectDirFile = FileUtil.toFile(p.getProjectDirectory());
                if (projectDirFile == null) {
                    continue;
                }
                String projectRoot = projectDirFile.getCanonicalPath();
                if (isUnderRoot(canonical, projectRoot)) {
                    return true;
                }
            }
        } catch (IOException e) {
            LOG.warn("Path containment check failed for {0}: {1}", path, e.getMessage());
        }
        return false;
    }

    /**
     * Returns the canonical root of the first currently open project, or
     * {@code null} when no project is open. Used as the default working
     * directory for git-backed MCP tools (never {@code user.dir}, which
     * points at the IDE launcher directory).
     */
    static String firstOpenProjectRoot() {
        ProjectQuery pq = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = pq == null ? new Project[0] : pq.getAllOpenProjects();
        for (Project p : openProjects) {
            File projectDirFile = FileUtil.toFile(p.getProjectDirectory());
            if (projectDirFile == null) {
                continue;
            }
            try {
                return projectDirFile.getCanonicalPath();
            } catch (IOException e) {
                LOG.warn("Failed to canonicalize project root: {0}", e.getMessage());
            }
        }
        return null;
    }

    /**
     * Like {@link #isInOpenProject} but also accepts a project whose directory has no local
     * file: the comparison falls back to the project's virtual path. Used only by tools that
     * list editor tabs, never by file access.
     */
    static boolean isInOpenProjectOrVirtual(String path) {
        if (path == null) {
            return false;
        }
        ProjectQuery pq = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = pq == null ? new Project[0] : pq.getAllOpenProjects();
        return Arrays.stream(openProjects)
                .map(ProjectPaths::nativePath)
                .anyMatch(root -> root != null && isUnderRoot(path, root));
    }

    /**
     * Returns a single-element array for the open project whose directory is {@code projectPath},
     * or {@code null} when no open project matches it. Tools that accept a {@code projectPath}
     * argument share this so the canonical-path comparison cannot drift. The comparison is
     * case-insensitive on Windows and macOS, whose filesystems normally ignore case while
     * canonical paths preserve it.
     */
    static Project[] restrictToOpenProject(Project[] projects, String projectPath) {
        if (projects == null || projectPath == null || projectPath.isBlank()) {
            return null;
        }
        File requested = new File(projectPath);
        try {
            String canonical = requested.getCanonicalPath();
            for (Project project : projects) {
                if (project == null) {
                    continue;
                }
                FileObject dir = project.getProjectDirectory();
                File root = dir == null ? null : FileUtil.toFile(dir);
                if (root != null && pathsEqual(root.getCanonicalPath(), canonical)) {
                    return new Project[] {project};
                }
            }
        } catch (IOException e) {
            LOG.fine("Project path check failed for {0}: {1}", projectPath, e.getMessage());
        }
        return null;
    }

    /** Canonical-path equality, case-insensitive where the filesystem is. */
    private static boolean pathsEqual(String a, String b) {
        return a.equals(b) || (isCaseInsensitiveFs() && a.equalsIgnoreCase(b));
    }

    private static boolean isCaseInsensitiveFs() {
        String os = System.getProperty("os.name", "");
        return os.startsWith("Windows") || os.startsWith("Mac");
    }

    /** True when {@code path} is {@code root} itself or a path beneath it. */
    private static boolean isUnderRoot(String path, String root) {
        return path.equals(root) || path.startsWith(root + '/')
                || path.startsWith(root + File.separator);
    }

    /** Native absolute path of a local {@link FileObject}, or {@code null} for a non-local one. */
    static String absolutePath(FileObject fileObject) {
        File file = FileUtil.toFile(fileObject);
        return file == null ? null : file.getAbsolutePath();
    }

    /** Standard rejection response for paths outside the open projects. */
    static Map<String, Object> outsideProjectError(String path) {
        return ToolResults.error("Path is outside the open projects: " + path);
    }
}
