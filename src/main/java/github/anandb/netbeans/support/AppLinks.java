package github.anandb.netbeans.support;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves the outbound links whose target can be overridden with a system
 * property or locked by the enterprise admin prefs file, so a fork or a
 * self-hosted deployment can serve its own update manifest and user guide.
 * Both values are read on each call — neither site is on a hot path.
 */
public final class AppLinks {

    /** Maven Central directory for the published artifact. */
    private static final String DEFAULT_NBM_BASE =
            "https://repo1.maven.org/maven2/io/github/anandb/beanbot";

    /** Changelog on the main branch — kept up to date without cutting a release. */
    private static final String DEFAULT_CHANGELOG_URL =
            "https://github.com/anandb/nb-complete/blob/main/CHANGELOG.md";

    /** Funding link — shown in Help and the empty-state screen, never as a popup. */
    private static final String DEFAULT_SUPPORT_URL = "https://buymeacoffee.com/anandb";

    /** Issue tracker behind Help ▸ Report an Issue. */
    private static final String DEFAULT_ISSUES_URL = "https://github.com/anandb/nb-complete/issues/";

    /** Project home behind Help ▸ Star on GitHub. */
    private static final String DEFAULT_PROJECT_URL = "https://github.com/anandb/nb-complete";

    /** Release-tag pages behind the version label; the checker appends {@code /v<version>}. */
    private static final String DEFAULT_RELEASES_BASE =
            "https://github.com/anandb/nb-complete/releases/tag";

    private static final int MAX_URL_LENGTH = 2048;
    private static final Pattern GITHUB_BLOB_URL =
            Pattern.compile("^https://github\\.com/([^/]+/[^/]+)/blob/(.+)$");

    private AppLinks() {}

    /**
     * @return the update metadata URL, overridable with {@code -Dbeanbot.update.url}.
     *         An enterprise admin prefs entry wins over the system property.
     */
    public static String updateUrl() {
        return lockedOrProperty(PreferenceKeys.UPDATE_URL_PROP, PreferenceKeys.DEFAULT_UPDATE_URL);
    }

    private static String lockedOrProperty(String key, String fallback) {
        String locked = AdminPrefs.current().lockedValue(key);
        if (locked != null) {
            return locked;
        }
        return System.getProperty(key, fallback);
    }

    /**
     * @param version published version, e.g. {@code 1.25.0}
     * @return the published {@code .nbm} for that version. Overridable with
     *         {@code -Dbeanbot.nbm.base} when a fork publishes under another coordinate.
     */
    public static String nbmDownloadUrl(String version) {
        if (AdminPrefs.current().isFailClosed()) {
            return "";
        }
        String base = lockedOrProperty(PreferenceKeys.UPDATE_NBM_BASE_PROP, DEFAULT_NBM_BASE);
        return trimSlash(base) + "/" + version + "/beanbot-" + version + ".nbm";
    }

    /**
     * @param version published version, e.g. {@code 1.25.0}
     * @return the release-notes page for that version. Overridable with
     *         {@code -Dbeanbot.releases.base} so a self-hosted deployment can
     *         serve its own release pages; the checker appends {@code /v<version>}.
     */
    public static String releasesUrl(String version) {
        if (AdminPrefs.current().isFailClosed()) {
            return "";
        }
        String base = lockedOrProperty(PreferenceKeys.RELEASES_BASE_PROP, DEFAULT_RELEASES_BASE);
        return trimSlash(base) + "/v" + version;
    }

    /**
     * @return the changelog on the main branch, so the notes link works for a version that
     *         has not been tagged or released yet. Overridable with
     *         {@code -Dbeanbot.changelog.url}.
     */
    public static String changelogUrl() {
        return lockedOrProperty(PreferenceKeys.CHANGELOG_URL_PROP, DEFAULT_CHANGELOG_URL);
    }

    /**
     * @return the raw markdown changelog URL for fetching release notes. Overridable with
     *         {@code -Dbeanbot.changelog.raw.url}; otherwise rewrites a GitHub {@code /blob/}
     *         changelog URL to {@code raw.githubusercontent.com} or uses {@link #changelogUrl()}
     *         directly.
     */
    public static String rawChangelogUrl() {
        String lockedRaw = AdminPrefs.current().lockedValue(PreferenceKeys.RAW_CHANGELOG_URL_PROP);
        if (lockedRaw != null) {
            return lockedRaw;
        }
        String override = System.getProperty(PreferenceKeys.RAW_CHANGELOG_URL_PROP);
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        String url = changelogUrl();
        if (url != null && url.length() <= MAX_URL_LENGTH) {
            Matcher matcher = GITHUB_BLOB_URL.matcher(url);
            if (matcher.matches()) {
                return "https://raw.githubusercontent.com/" + matcher.group(1) + "/" + matcher.group(2);
            }
        }
        return url;
    }

    private static String trimSlash(String base) {
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    /**
     * @return the project's funding link, overridable with {@code -Dbeanbot.support.url} so a fork
     *         can point at its own page.
     */
    public static String supportUrl() {
        return lockedOrProperty(PreferenceKeys.SUPPORT_URL_PROP, DEFAULT_SUPPORT_URL);
    }

    /** @return the issue tracker, overridable with {@code -Dbeanbot.issues.url}. */
    public static String issuesUrl() {
        return lockedOrProperty(PreferenceKeys.ISSUES_URL_PROP, DEFAULT_ISSUES_URL);
    }

    /** @return the project home page (GitHub repository), overridable with
     *  {@code -Dbeanbot.project.url} so a fork can point at its own home. */
    public static String projectUrl() {
        return lockedOrProperty(PreferenceKeys.PROJECT_URL_PROP, DEFAULT_PROJECT_URL);
    }

    /** @return the custom user-guide URL, or {@code null} when none is configured. */
    public static String userGuideUrl() {
        return lockedOrProperty(PreferenceKeys.USER_GUIDE_URL_PROP, null);
    }
}
