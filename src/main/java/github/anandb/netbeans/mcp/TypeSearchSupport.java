package github.anandb.netbeans.mcp;

import static org.apache.commons.lang3.StringUtils.isBlank;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.netbeans.api.project.Project;

import github.anandb.netbeans.contract.ProjectQuery;

/**
 * Shared scaffolding for the type-search tools ({@code find_java_type},
 * {@code find_php_type}): limit clamping, open-project resolution, and the
 * result envelope.
 */
final class TypeSearchSupport {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private TypeSearchSupport() {
    }

    /** Outcome of {@link #resolveOpenProjects}: the projects, or the error result to return. */
    record ProjectResolution(Project[] projects, Map<String, Object> error) {}

    static int clampLimit(Integer value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, value));
    }

    /**
     * Resolves the open projects to search from an already-resolved
     * {@code projectQuery}, optionally restricted to {@code projectPath}.
     * {@code emptyMessage} is the error reported when no project is open
     * (the two tools phrase it differently). Callers keep their own
     * service-availability checks and their order.
     */
    static ProjectResolution resolveOpenProjects(ProjectQuery projectQuery, String projectPath, String emptyMessage) {
        Project[] projects = projectQuery.getAllOpenProjects();
        if (projects == null || projects.length == 0) {
            return new ProjectResolution(null, ToolResults.error(emptyMessage));
        }
        if (!isBlank(projectPath)) {
            projects = ProjectPathGuard.restrictToOpenProject(projects, projectPath);
            if (projects == null) {
                return new ProjectResolution(null, ToolResults.error("Not an open project: " + projectPath));
            }
        }
        return new ProjectResolution(projects, null);
    }

    /**
     * The standard search-result envelope. {@code unindexedProjects} (PHP only) is
     * included when non-empty, between {@code matches} and {@code truncated}.
     */
    static Map<String, Object> envelope(String query, List<Map<String, Object>> matches,
                                        List<String> unindexedProjects, boolean truncated) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("query", query);
        result.put("count", matches.size());
        result.put("matches", matches);
        if (unindexedProjects != null && !unindexedProjects.isEmpty()) {
            result.put("unindexedProjects", unindexedProjects);
        }
        if (truncated) {
            result.put("truncated", true);
        }
        return result;
    }
}
