package github.anandb.netbeans.pattern;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Case-insensitive matching and ranking over the file index, shared by "Navigate &gt; Jump
 * to File" and the {@code find_file} MCP tool.
 *
 * <p>A plain query must appear as a contiguous substring of the file name or the
 * project-relative path; occurrences are scored with {@link FuzzyMatcher} and filename
 * matches outrank path-only matches. A query containing glob characters ({@code *}, {@code ?},
 * {@code [}, <code>{</code>) keeps the previous matching rules: bash-style glob against the
 * file name and relative path with an implicit trailing {@code *}, plus name prefix and path
 * substring. A plain query shorter than {@link #MIN_PLAIN_LENGTH} is not usable.</p>
 *
 * <p>Compile once per search and reuse: a scan over the whole index calls {@link Query#score}
 * for every entry and must not allocate.</p>
 */
public final class FileNameMatcher {

    /** Shortest plain-text query worth searching for. */
    public static final int MIN_PLAIN_LENGTH = 3;

    /** Returned by {@link Query#score} when an entry does not match. */
    public static final int NO_MATCH = Integer.MIN_VALUE;

    /** Filename matches always rank ahead of path-only matches. */
    private static final int NAME_MATCH_BOOST = 1_000_000;

    /** Binary score for a glob path-only match. */
    private static final int GLOB_PATH_SCORE = 1;

    /** Detects glob metacharacters: * ? [ { */
    private static final Pattern GLOB_CHARS = Pattern.compile("[*?\\[{]");

    private FileNameMatcher() {
    }

    /** Compiles {@code rawQuery} into a reusable matcher. */
    public static Query compile(String rawQuery) {
        String text = rawQuery == null ? "" : rawQuery.trim();
        if (text.isEmpty()) {
            return new Query(text, "", null);
        }
        PathMatcher glob = compileGlob(text);
        return new Query(text, text.toLowerCase(Locale.ROOT), glob);
    }

    /** Returns null when the query is not a parseable glob. */
    private static PathMatcher compileGlob(String text) {
        if (!GLOB_CHARS.matcher(text).find()) {
            return null;
        }
        String pattern = text.toLowerCase(Locale.ROOT);
        char last = pattern.charAt(pattern.length() - 1);
        if (last != '*' && last != '?') {
            pattern += "*";
        }
        try {
            return FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        } catch (RuntimeException ex) {
            // An invalid glob is not an error: the plain-text rules still apply.
            return null;
        }
    }

    /** One compiled query, applied to every entry of the index. Immutable. */
    public static final class Query {

        private final String text;
        private final String patternLower;
        private final PathMatcher glob;
        private final boolean usable;

        private Query(String text, String patternLower, PathMatcher glob) {
            this.text = text;
            this.patternLower = patternLower;
            this.glob = glob;
            this.usable = !text.isEmpty() && (glob != null || text.length() >= MIN_PLAIN_LENGTH);
        }

        /** False for a blank query, or a plain one shorter than {@link #MIN_PLAIN_LENGTH}. */
        public boolean usable() {
            return usable;
        }

        /** True when the query is a glob pattern and uses the previous glob rules. */
        public boolean isGlob() {
            return glob != null;
        }

        /** True when the file name itself starts with the query — a stronger hit than a path match. */
        public boolean namePrefix(String fileName) {
            return !text.isEmpty() && fileName.regionMatches(true, 0, text, 0, text.length());
        }

        /** Convenience scorer for callers without cached lower-case text. */
        public int score(String fileName, String relativePath) {
            return score(fileName, relativePath,
                    fileName.toLowerCase(Locale.ROOT), relativePath.toLowerCase(Locale.ROOT));
        }

        /** Combined score, preferring a file-name match over a path-only match. */
        public int score(String fileName, String relativePath,
                String lowerFileName, String lowerRelativePath) {
            int nameScore = scoreName(fileName, lowerFileName);
            if (nameScore != NO_MATCH) {
                return nameScore;
            }
            return scorePath(relativePath, lowerRelativePath);
        }

        /** Score against the file name only, with the filename-match boost applied. */
        public int scoreName(String fileName, String lowerFileName) {
            if (!usable) {
                return NO_MATCH;
            }
            if (glob != null) {
                if (namePrefix(fileName) || glob.matches(Path.of(lowerFileName))) {
                    return NAME_MATCH_BOOST;
                }
                return NO_MATCH;
            }
            int score = FuzzyMatcher.score(fileName, lowerFileName, patternLower);
            return score == NO_MATCH ? NO_MATCH : NAME_MATCH_BOOST + score;
        }

        /** Score against the relative path only. */
        public int scorePath(String relativePath, String lowerRelativePath) {
            if (!usable) {
                return NO_MATCH;
            }
            if (glob != null) {
                if (containsIgnoreCase(relativePath, text)
                        || glob.matches(Path.of(lowerRelativePath))) {
                    return GLOB_PATH_SCORE;
                }
                return NO_MATCH;
            }
            return FuzzyMatcher.score(relativePath, lowerRelativePath, patternLower);
        }

        /** True when the entry matches; plain queries require the whole query as substring. */
        public boolean matches(String fileName, String relativePath) {
            return score(fileName, relativePath) != NO_MATCH;
        }
    }

    /** Case-insensitive {@code contains}, allocation-free. */
    private static boolean containsIgnoreCase(String haystack, String needle) {
        int last = haystack.length() - needle.length();
        for (int i = 0; i <= last; i++) {
            if (haystack.regionMatches(true, i, needle, 0, needle.length())) {
                return true;
            }
        }
        return false;
    }
}
