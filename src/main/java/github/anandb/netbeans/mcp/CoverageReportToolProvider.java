package github.anandb.netbeans.mcp;

import static org.apache.commons.lang3.StringUtils.isBlank;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import javax.swing.SwingUtilities;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ProjectUtils;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.mcp.input.ShowCoverageReportInput;
import github.anandb.netbeans.stereotype.McpToolProvider;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ProjectPaths;

/**
 * MCP tool that invokes NetBeans' {@code Code Coverage -> Show Report} action for an open
 * project. Uses NetBeans' system {@link ClassLoader} to reach {@code CoverageManager} and
 * {@code CoverageProvider} because {@code org.netbeans.modules.gsf.codecoverage} is a
 * friend-only module.
 */
@McpToolProvider
final class CoverageReportToolProvider {

    private static final Logger LOG = Logger.from(CoverageReportToolProvider.class);
    private static final String COVERAGE_MANAGER_CLASS =
            "org.netbeans.modules.gsf.codecoverage.api.CoverageManager";
    private static final String COVERAGE_PROVIDER_CLASS =
            "org.netbeans.modules.gsf.codecoverage.api.CoverageProvider";

    @FunctionalInterface
    interface CoverageReportOpener {
        OpenOutcome open(Project project);
    }

    record OpenOutcome(boolean ok, boolean fatal, String error) {
        static OpenOutcome success() {
            return new OpenOutcome(true, false, null);
        }

        static OpenOutcome error(String message) {
            return new OpenOutcome(false, false, message);
        }

        static OpenOutcome fatal(String message) {
            return new OpenOutcome(false, true, message);
        }
    }

    private final CoverageReportOpener opener;

    CoverageReportToolProvider() {
        this(CoverageReportToolProvider::openViaNetBeans);
    }

    CoverageReportToolProvider(CoverageReportOpener opener) {
        this.opener = opener;
    }

    public void registerTools(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("path", "Absolute path to an open project root (or a file inside it); "
                        + "omit to use the active session project or the single open project")
                .build();

        mcpTools.registerTool(
                "show_coverage_report",
                ToolDescriptions.get("show_coverage_report"),
                schema,
                new ToolExecutor<ShowCoverageReportInput, Map<String, Object>>(ShowCoverageReportInput.class) {
                    @Override
                    public Map<String, Object> execute(ShowCoverageReportInput args) {
                        return executeShowReport(args);
                    }
                });
    }

    private Map<String, Object> executeShowReport(ShowCoverageReportInput args) {
        ProjectResolution resolved = resolveProject(args == null ? null : args.path());
        if (resolved.error() != null) {
            return ToolResults.error(resolved.error());
        }
        Project project = resolved.project();
        refreshProjectDir(project);

        OpenOutcome outcome = opener.open(project);
        if (!outcome.ok()) {
            return outcome.fatal()
                    ? ToolResults.fatal(outcome.error())
                    : ToolResults.error(outcome.error());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("project", projectDisplayName(project));
        String projectPath = ProjectPaths.nativePath(project);
        if (projectPath != null) {
            result.put("path", projectPath);
        }
        return result;
    }

    private static void refreshProjectDir(Project project) {
        FileObject dir = project.getProjectDirectory();
        File local = dir != null ? FileUtil.toFile(dir) : null;
        if (local != null) {
            FileUtil.refreshFor(local);
        }
    }

    private static String projectDisplayName(Project project) {
        try {
            String name = ProjectUtils.getInformation(project).getDisplayName();
            if (!isBlank(name)) {
                return name;
            }
        } catch (RuntimeException ignored) {
            // Fall through to folder name when project information is absent in mocks/headless runs.
        }
        FileObject dir = project.getProjectDirectory();
        return dir != null ? dir.getNameExt() : "project";
    }

    /**
     * Invokes {@code CoverageManagerImpl.resultsUpdated(project, provider)} followed by
     * {@code CoverageManagerImpl.showReport(project)} on the EDT, matching NetBeans'
     * {@code Code Coverage -> Show Report} menu item while also refreshing any already-open
     * report window.
     */
    private static OpenOutcome openViaNetBeans(Project project) {
        ClassLoader cl = Lookup.getDefault().lookup(ClassLoader.class);
        if (cl == null) {
            cl = CoverageReportToolProvider.class.getClassLoader();
        }
        Class<?> managerApi;
        Class<?> providerApi;
        try {
            managerApi = Class.forName(COVERAGE_MANAGER_CLASS, true, cl);
            providerApi = Class.forName(COVERAGE_PROVIDER_CLASS, true, cl);
        } catch (ClassNotFoundException ex) {
            LOG.log(Level.FINE, "NetBeans Code Coverage module not available", ex);
            return OpenOutcome.error("NetBeans Code Coverage module is not installed or enabled");
        }

        Object provider = project.getLookup().lookup(providerApi);
        if (provider == null) {
            return OpenOutcome.error("Project does not have a NetBeans Code Coverage provider: "
                    + projectDisplayName(project));
        }

        try {
            Object manager = managerApi.getField("INSTANCE").get(null);
            if (manager == null) {
                return OpenOutcome.fatal("NetBeans CoverageManager instance is unavailable");
            }
            Method resultsUpdated = manager.getClass().getMethod("resultsUpdated", Project.class, providerApi);
            Method showReport = manager.getClass().getMethod("showReport", Project.class);

            Runnable showOnEdt = () -> {
                try {
                    resultsUpdated.invoke(manager, project, provider);
                    showReport.invoke(manager, project);
                } catch (IllegalAccessException | InvocationTargetException ex) {
                    throw new IllegalStateException(ex);
                }
            };
            if (SwingUtilities.isEventDispatchThread()) {
                showOnEdt.run();
            } else {
                SwingUtilities.invokeAndWait(showOnEdt);
            }
            return OpenOutcome.success();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return OpenOutcome.fatal("Interrupted while opening Code Coverage report");
        } catch (ReflectiveOperationException | RuntimeException ex) {
            LOG.log(Level.WARNING, "Failed to open NetBeans Code Coverage report", ex);
            return OpenOutcome.fatal("Failed to open Code Coverage report: "
                    + ExceptionUtils.getRootCauseMessage(ex));
        }
    }

    private static ProjectResolution resolveProject(String path) {
        ProjectQuery query = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = query == null ? null : query.getAllOpenProjects();
        if (openProjects == null || openProjects.length == 0) {
            return new ProjectResolution(null, "No project is open in NetBeans");
        }

        if (!isBlank(path)) {
            String trimmed = path.trim();
            Project match = matchOpenProject(new File(trimmed), openProjects);
            if (match == null) {
                return new ProjectResolution(null, "Path is outside the open projects: " + trimmed);
            }
            return new ProjectResolution(match, null);
        }

        if (openProjects.length == 1 && openProjects[0] != null) {
            return new ProjectResolution(openProjects[0], null);
        }

        SessionQuery session = Lookup.getDefault().lookup(SessionQuery.class);
        String sessionDir = session != null ? session.getCurrentSessionDirectory() : null;
        if (!isBlank(sessionDir)) {
            Project match = matchOpenProject(new File(sessionDir.trim()), openProjects);
            if (match != null) {
                return new ProjectResolution(match, null);
            }
        }

        List<String> roots = new ArrayList<>();
        for (Project project : openProjects) {
            String root = project == null ? null : ProjectPaths.nativePath(project);
            if (root != null) {
                roots.add(root);
            }
        }
        return new ProjectResolution(null, "Several projects are open; pass path, one of: "
                + String.join(", ", roots));
    }

    /** Finds the most specific open project whose canonical directory contains {@code candidate}. */
    static Project matchOpenProject(File candidate, Project[] openProjects) {
        if (candidate == null || openProjects == null) {
            return null;
        }
        String target;
        try {
            target = candidate.getCanonicalPath();
        } catch (IOException ex) {
            return null;
        }
        Project best = null;
        int bestLength = -1;
        for (Project project : openProjects) {
            if (project == null) {
                continue;
            }
            FileObject projectDir = project.getProjectDirectory();
            File dir = projectDir != null ? FileUtil.toFile(projectDir) : null;
            if (dir == null) {
                continue;
            }
            try {
                String root = dir.getCanonicalPath();
                if ((target.equals(root) || target.startsWith(root + File.separator))
                        && root.length() > bestLength) {
                    best = project;
                    bestLength = root.length();
                }
            } catch (IOException ignored) {
                // Skip unreadable project roots.
            }
        }
        return best;
    }

    private record ProjectResolution(Project project, String error) {
    }
}
