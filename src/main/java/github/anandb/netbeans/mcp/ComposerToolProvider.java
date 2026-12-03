package github.anandb.netbeans.mcp;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.node.ObjectNode;

import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.mcp.input.ComposerInfoInput;
import github.anandb.netbeans.stereotype.McpToolProvider;
import github.anandb.netbeans.support.ComposerManifest;
import github.anandb.netbeans.support.ProjectPaths;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * MCP tool for reading a PHP project's Composer manifest. It answers the questions the agent
 * otherwise answers by reading two large JSON files by hand: which packages and versions are
 * installed, which PHP version the project needs, where a namespace maps on disk, and which
 * tools live in {@code vendor/bin}.
 */
@McpToolProvider
final class ComposerToolProvider {

    public void registerTools(McpTools mcpTools) {
        ObjectNode schema = ToolSchema.object()
                .str("path", "Absolute project root holding composer.json; omit when exactly one project is open")
                .build();

        mcpTools.registerTool(
                "composer_info",
                ToolDescriptions.get("composer_info"),
                schema,
                new ToolExecutor<ComposerInfoInput, Map<String, Object>>(ComposerInfoInput.class) {
                    @Override
                    public Map<String, Object> execute(ComposerInfoInput args) {
                        return executeInfo(args);
                    }
                });
    }

    private Map<String, Object> executeInfo(ComposerInfoInput args) {
        RootResolution resolution = resolveRoot(args == null ? null : args.path());
        if (resolution.error() != null) {
            return ToolResults.error(resolution.error());
        }
        File root = resolution.root();
        Optional<ComposerManifest> manifest = ComposerManifest.read(root);
        if (manifest.isEmpty()) {
            return ToolResults.error("No readable composer.json at " + root.getAbsolutePath());
        }
        return toResult(root, manifest.get());
    }

    private static Map<String, Object> toResult(File root, ComposerManifest manifest) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("project", root.getAbsolutePath());
        if (!manifest.name().isEmpty()) {
            result.put("name", manifest.name());
        }
        if (!manifest.phpConstraint().isEmpty()) {
            result.put("php", manifest.phpConstraint());
        }
        result.put("lock", manifest.lockPresent());

        List<Map<String, Object>> packages = new ArrayList<>();
        for (ComposerManifest.Package pkg : manifest.packages()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", pkg.name());
            entry.put("constraint", pkg.constraint());
            if (pkg.installed() != null && !pkg.installed().isEmpty()) {
                entry.put("installed", pkg.installed());
            }
            entry.put("dev", pkg.dev());
            packages.add(entry);
        }
        result.put("packages", packages);
        if (!manifest.psr4().isEmpty()) {
            result.put("psr4", manifest.psr4());
        }
        if (!manifest.psr4Dev().isEmpty()) {
            result.put("psr4Dev", manifest.psr4Dev());
        }
        result.put("vendorBin", manifest.vendorBin());
        return result;
    }

    /**
     * Resolves the project root: the given path when present, otherwise the single open
     * project. Several open projects are ambiguous, so the caller must choose.
     */
    private static RootResolution resolveRoot(String path) {
        if (!isBlank(path)) {
            String trimmed = path.trim();
            File dir = new File(trimmed).getAbsoluteFile();
            if (!dir.isDirectory()) {
                return new RootResolution(null, "Not a directory: " + trimmed);
            }
            if (!ProjectPathGuard.isInOpenProject(dir.getAbsolutePath())) {
                return new RootResolution(null, "Path is outside the open projects: " + trimmed);
            }
            return new RootResolution(dir, null);
        }
        ProjectQuery query = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] projects = query == null ? null : query.getAllOpenProjects();
        if (projects == null || projects.length == 0) {
            return new RootResolution(null, "No project is open; pass path");
        }
        if (projects.length > 1) {
            List<String> roots = new ArrayList<>();
            for (Project project : projects) {
                String root = ProjectPaths.nativePath(project);
                if (root != null) {
                    roots.add(root);
                }
            }
            return new RootResolution(null, "Several projects are open; pass path, one of: "
                    + String.join(", ", roots));
        }
        FileObject projectDir = projects[0] == null ? null : projects[0].getProjectDirectory();
        File dir = projectDir == null ? null : FileUtil.toFile(projectDir);
        return dir == null
                ? new RootResolution(null, "Project directory is not a local folder; pass path")
                : new RootResolution(dir, null);
    }

    private record RootResolution(File root, String error) {
    }
}
