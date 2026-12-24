package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.openide.modules.SpecificationVersion;

import github.anandb.netbeans.pattern.ReleaseSuffixPattern;

/**
 * Extracts release-note sections between two plugin versions from {@code CHANGELOG.md}.
 *
 * <p>Sections are delimited by level-2 markdown headings ({@code ## ...}). Each heading may carry
 * one or more version tokens before any parenthetical subtitle (for example
 * {@code ## v1.37.0 (Changes since v1.36.1)}, {@code ## v1.35.1 / v1.35.0 (Changes since v1.34.0)},
 * or {@code ## 1.4.1 (2026-04-27)}). A section is included when at least one of its heading
 * versions is strictly newer than {@code fromVersion} and at most {@code toVersion}.
 */
public final class ReleaseNotesExtractor {

    private static final int MAX_HEADING_PREFIX_LENGTH = 256;
    private static final Pattern VERSION_TOKEN =
            Pattern.compile("\\bv?(\\d+(?:\\.\\d+)+)\\b", Pattern.CASE_INSENSITIVE);

    private ReleaseNotesExtractor() {}

    /**
     * Returns the markdown sections from {@code changelogMarkdown} for versions strictly newer
     * than {@code fromVersion} and up to {@code toVersion} (inclusive), preserving document order.
     *
     * @param changelogMarkdown full {@code CHANGELOG.md} markdown text
     * @param fromVersion       currently installed version (exclusive lower bound)
     * @param toVersion         target/latest version (inclusive upper bound)
     * @return matching markdown sections joined by blank lines, or {@code ""} when none match
     */
    public static String extractBetween(String changelogMarkdown, String fromVersion, String toVersion) {
        if (changelogMarkdown == null || changelogMarkdown.isBlank()
                || !isParseableVersion(fromVersion) || !isParseableVersion(toVersion)) {
            return "";
        }

        List<String> matchedSections = new ArrayList<>();
        StringBuilder currentSection = null;
        boolean inCodeFence = false;
        String[] lines = changelogMarkdown.split("\\R", -1);

        for (String line : lines) {
            String trimmedStart = line.stripLeading();
            if (trimmedStart.startsWith("```") || trimmedStart.startsWith("~~~")) {
                inCodeFence = !inCodeFence;
                if (currentSection != null) {
                    currentSection.append(line).append('\n');
                }
                continue;
            }

            if (!inCodeFence && isLevel2Heading(line)) {
                flushSection(currentSection, matchedSections);
                currentSection = null;

                String heading = line.substring(2).trim();
                if (sectionInRange(heading, fromVersion, toVersion)) {
                    currentSection = new StringBuilder();
                    currentSection.append(line).append('\n');
                }
                continue;
            }

            if (currentSection != null) {
                currentSection.append(line).append('\n');
            }
        }
        flushSection(currentSection, matchedSections);

        return String.join("\n\n", matchedSections);
    }

    /** True when {@code latestVersion} is strictly newer than {@code currentVersion}. */
    public static boolean isNewerVersion(String latestVersion, String currentVersion) {
        if (latestVersion == null || currentVersion == null) {
            return false;
        }
        try {
            return compareVersions(latestVersion, currentVersion) > 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Compares two versions by numeric core. A leading {@code v}/{@code V} is ignored and a
     * qualifier other than {@code -RELEASE}/{@code .RELEASE} makes a version older than the same
     * numeric core without one (so {@code 1.29.0} is newer than {@code 1.29.0-SNAPSHOT} or
     * {@code 1.29.0-M1}).
     */
    public static int compareVersions(String left, String right) {
        String leftNorm = normalizeLeadingV(left);
        String rightNorm = normalizeLeadingV(right);
        String leftCore = numericCore(leftNorm);
        String rightCore = numericCore(rightNorm);
        int byCore = new SpecificationVersion(leftCore).compareTo(new SpecificationVersion(rightCore));
        if (byCore != 0) {
            return byCore;
        }
        boolean leftPre = isPreRelease(leftNorm);
        boolean rightPre = isPreRelease(rightNorm);
        if (leftPre == rightPre) {
            return 0;
        }
        return leftPre ? -1 : 1;
    }

    private static boolean isParseableVersion(String version) {
        if (version == null || version.isBlank()) {
            return false;
        }
        try {
            new SpecificationVersion(numericCore(normalizeLeadingV(version)));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isLevel2Heading(String line) {
        return line.startsWith("## ") || line.startsWith("##\t");
    }

    private static boolean sectionInRange(String heading, String fromVersion, String toVersion) {
        List<String> versions = extractHeadingVersions(heading);
        for (String version : versions) {
            try {
                if (compareVersions(version, fromVersion) > 0
                        && compareVersions(version, toVersion) <= 0) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
                // Unparseable version token in a heading is skipped.
            }
        }
        return false;
    }

    static List<String> extractHeadingVersions(String heading) {
        List<String> versions = new ArrayList<>();
        if (heading == null || heading.isBlank()) {
            return versions;
        }
        int paren = heading.indexOf('(');
        String prefix = paren >= 0 ? heading.substring(0, paren) : heading;
        if (prefix.length() > MAX_HEADING_PREFIX_LENGTH) {
            prefix = prefix.substring(0, MAX_HEADING_PREFIX_LENGTH);
        }
        Matcher matcher = VERSION_TOKEN.matcher(prefix);
        while (matcher.find()) {
            versions.add(matcher.group(1));
        }
        return versions;
    }

    private static void flushSection(StringBuilder section, List<String> target) {
        if (section == null) {
            return;
        }
        String trimmed = section.toString().trim();
        if (!trimmed.isEmpty()) {
            target.add(trimmed);
        }
    }

    private static String normalizeLeadingV(String version) {
        if (version == null) {
            return "";
        }
        String trimmed = version.trim();
        if (trimmed.length() > 1
                && (trimmed.charAt(0) == 'v' || trimmed.charAt(0) == 'V')
                && Character.isDigit(trimmed.charAt(1))) {
            return trimmed.substring(1);
        }
        return trimmed;
    }

    private static String numericCore(String version) {
        String unqualified = ReleaseSuffixPattern.stripFrom(version);
        int qualifier = unqualified.indexOf('-');
        return qualifier > 0 ? unqualified.substring(0, qualifier) : unqualified;
    }

    private static boolean isPreRelease(String version) {
        return ReleaseSuffixPattern.stripFrom(version).indexOf('-') > 0;
    }
}
