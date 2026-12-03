package github.anandb.netbeans.mcp;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.fasterxml.jackson.databind.node.ObjectNode;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;

import org.netbeans.api.project.Project;

import github.anandb.netbeans.contract.FileCacheQuery;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.mcp.input.FindPhpTypeInput;
import github.anandb.netbeans.stereotype.McpToolProvider;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PhpSourceIndex;
import github.anandb.netbeans.support.PhpSourceParser;
import github.anandb.netbeans.support.ProjectPaths;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * MCP tool for finding PHP type and function declarations, mirroring {@code find_java_type}.
 *
 * <p>NetBeans' PHP symbol index lives in {@code php.editor} internals, so this tool builds its own
 * from the files the project's file cache holds — which item 2 already freed of {@code vendor/}.
 * The index is rebuilt when the file cache version changes and reused until then.</p>
 */
@McpToolProvider
final class FindPhpTypeToolProvider {

    private static final Logger LOG = Logger.from(FindPhpTypeToolProvider.class);

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;
    /** Regexp input cap: a nested-quantifier pattern must not freeze the request thread. */
    private static final int MAX_REGEXP_QUERY = 200;
    /** Snapshots kept at most, so closed projects do not accumulate. */
    private static final int MAX_SNAPSHOTS = 8;

    private enum NameKind {
        CAMEL, PREFIX, EXACT, REGEXP
    }

    private record Snapshot(long version, List<PhpSourceIndex.Type> types) {
    }

    /**
     * Per-project index, invalidated by the file cache version and bounded: only the most recently
     * used {@value #MAX_SNAPSHOTS} projects keep a snapshot, and a rebuild re-parses only the
     * changed files anyway.
     */
    private final Map<String, Snapshot> index = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Snapshot> eldest) {
                    return size() > MAX_SNAPSHOTS;
                }
            });

    public void registerTools(McpTools mcpTools) {
        ObjectNode schema = ToolSchema.object()
                .str("query", "Type or function name; camel-case initials by default, e.g. HC finds HomeController")
                .str("kind", "camel (default), prefix, exact (simple or fully qualified name) or regexp on the FQN")
                .str("type", "all (default), class, interface, trait, enum or function")
                .str("projectPath", "Absolute root of one open project to search; defaults to all open projects")
                .integer("limit", "Maximum matches returned (1-200)", DEFAULT_LIMIT)
                .require("query")
                .build();

        mcpTools.registerTool(
                "find_php_type",
                ToolDescriptions.get("find_php_type"),
                schema,
                new ToolExecutor<FindPhpTypeInput, Map<String, Object>>(FindPhpTypeInput.class) {
                    @Override
                    public Map<String, Object> execute(FindPhpTypeInput args) {
                        return executeFind(args);
                    }
                });
    }

    private Map<String, Object> executeFind(FindPhpTypeInput args) {
        String query = args.query();
        if (isBlank(query)) {
            return ToolResults.required("query");
        }
        query = query.trim();
        NameKind kind = parseKind(args.kind());
        if (kind == null) {
            return ToolResults.error("kind must be one of: camel, prefix, exact, regexp");
        }
        PhpSourceParser.Kind typeFilter = parseType(args.type());
        if (typeFilter == null && !isAll(args.type())) {
            return ToolResults.error("type must be one of: all, class, interface, trait, enum, function");
        }
        Pattern regexp = null;
        if (kind == NameKind.REGEXP) {
            if (query.length() > MAX_REGEXP_QUERY) {
                return ToolResults.error("query is too long for kind=regexp (" + MAX_REGEXP_QUERY
                        + " characters max); use kind=exact or prefix");
            }
            try {
                regexp = Pattern.compile(query, Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                return ToolResults.error("query is not a valid regular expression: " + e.getDescription());
            }
        }

        ProjectQuery projectQuery = Lookup.getDefault().lookup(ProjectQuery.class);
        if (projectQuery == null) {
            return ToolResults.unavailable("ProjectQuery");
        }
        FileCacheQuery cache = Lookup.getDefault().lookup(FileCacheQuery.class);
        if (cache == null) {
            return ToolResults.unavailable("FileCacheQuery");
        }
        Project[] projects = projectQuery.getAllOpenProjects();
        if (projects == null || projects.length == 0) {
            return ToolResults.error("No open projects");
        }
        if (!isBlank(args.projectPath())) {
            projects = restrictToProject(projects, args.projectPath());
            if (projects == null) {
                return ToolResults.error("Not an open project: " + args.projectPath());
            }
        }

        if (!cache.isReady()) {
            return ToolResults.error("File index is still building; try again shortly");
        }

        int limit = clampLimit(args.limit());
        List<PhpSourceIndex.Type> matches = new ArrayList<>();
        List<String> unindexed = new ArrayList<>();
        int unresolvable = 0;
        for (Project project : projects) {
            String root = ProjectPaths.nativePath(project);
            if (root == null) {
                unresolvable++;
                continue;
            }
            String projectName = cache.getProjectName(root);
            if (projectName == null) {
                unindexed.add(root);
                continue;
            }
            for (PhpSourceIndex.Type type : typesOf(projectName, cache, root)) {
                if (typeFilter != null && type.kind() != typeFilter) {
                    continue;
                }
                if (matches(query, type, kind, regexp)) {
                    matches.add(type);
                }
            }
        }
        if (matches.isEmpty() && unindexed.size() + unresolvable == projects.length) {
            return ToolResults.error("File index does not know the requested project(s) yet; try again shortly");
        }
        matches.sort((left, right) -> {
            int byName = left.name().compareToIgnoreCase(right.name());
            return byName != 0 ? byName : left.path().compareTo(right.path());
        });

        boolean truncated = matches.size() > limit;
        List<Map<String, Object>> list = new ArrayList<>();
        for (PhpSourceIndex.Type type : truncated ? matches.subList(0, limit) : matches) {
            list.add(toEntry(type));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("query", query);
        result.put("count", list.size());
        result.put("matches", list);
        if (!unindexed.isEmpty()) {
            result.put("unindexedProjects", unindexed);
        }
        if (truncated) {
            result.put("truncated", true);
        }
        return result;
    }

    /** The project's index, rebuilt when the file cache version moved; only changed files are re-read. */
    private List<PhpSourceIndex.Type> typesOf(String projectName, FileCacheQuery cache, String projectRoot) {
        long version = cache.getCacheVersion();
        Snapshot snapshot = index.get(projectName);
        if (snapshot != null && snapshot.version() == version) {
            return snapshot.types();
        }
        List<File> files = new ArrayList<>();
        for (FileCacheQuery.CachedFile cached : cache.getFiles(projectName)) {
            File file = cached.fileObject() == null ? null : FileUtil.toFile(cached.fileObject());
            if (file != null) {
                files.add(file);
            }
        }
        List<PhpSourceIndex.Type> types = PhpSourceIndex.build(projectRoot, files);
        index.put(projectName, new Snapshot(version, types));
        LOG.fine("Indexed {0} PHP declarations in {1}", types.size(), projectName);
        return types;
    }

    private static boolean matches(String query, PhpSourceIndex.Type type, NameKind kind, Pattern regexp) {
        String simple = simpleName(type.name());
        return switch (kind) {
            case CAMEL -> camelMatches(query, simple) || simple.regionMatches(true, 0, query, 0, query.length());
            case PREFIX -> simple.regionMatches(true, 0, query, 0, query.length())
                    || type.name().regionMatches(true, 0, query, 0, query.length());
            case EXACT -> simple.equalsIgnoreCase(query) || type.name().equalsIgnoreCase(query);
            case REGEXP -> regexp.matcher(type.name()).find();
        };
    }

    /** Matches the query against the name's camel-case humps, so HC finds HomeController. */
    static boolean camelMatches(String query, String name) {
        int matched = 0;
        for (int i = 0; i < name.length() && matched < query.length(); i++) {
            if (isHumpStart(name, i)
                    && Character.toLowerCase(name.charAt(i)) == Character.toLowerCase(query.charAt(matched))) {
                matched++;
            }
        }
        return matched == query.length();
    }

    private static boolean isHumpStart(String name, int index) {
        return index == 0 || Character.isUpperCase(name.charAt(index));
    }

    private static String simpleName(String fqn) {
        int separator = fqn.lastIndexOf('\\');
        return separator < 0 ? fqn : fqn.substring(separator + 1);
    }

    private static NameKind parseKind(String value) {
        if (isBlank(value)) {
            return NameKind.CAMEL;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "camel" -> NameKind.CAMEL;
            case "prefix" -> NameKind.PREFIX;
            case "exact" -> NameKind.EXACT;
            case "regexp" -> NameKind.REGEXP;
            default -> null;
        };
    }

    private static boolean isAll(String value) {
        return isBlank(value) || "all".equalsIgnoreCase(value.trim());
    }

    private static PhpSourceParser.Kind parseType(String value) {
        if (isAll(value)) {
            return null;
        }
        try {
            return PhpSourceParser.Kind.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int clampLimit(Integer value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, value));
    }

    private static Map<String, Object> toEntry(PhpSourceIndex.Type type) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", type.name());
        entry.put("type", type.kind().name().toLowerCase(Locale.ROOT));
        entry.put("path", type.path());
        entry.put("line", type.line());
        entry.put("project", type.project());
        return entry;
    }

    /** Returns a single-element array for the matching open project, or null. */
    private static Project[] restrictToProject(Project[] projects, String projectPath) {
        File requested = new File(projectPath);
        try {
            String canonical = requested.getCanonicalPath();
            for (Project project : projects) {
                FileObject dir = project.getProjectDirectory();
                File root = dir == null ? null : FileUtil.toFile(dir);
                if (root != null && root.getCanonicalPath().equals(canonical)) {
                    return new Project[] {project};
                }
            }
        } catch (IOException e) {
            LOG.fine("Project path check failed for {0}: {1}", projectPath, e.getMessage());
        }
        return null;
    }
}
