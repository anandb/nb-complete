package github.anandb.netbeans.support;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.util.Utilities;

/**
 * Resolves local file links from chat/HTML hyperlink descriptions and URLs,
 * including optional line/column fragments ({@code #L413C5-L497C10}) and
 * trailing {@code :413:5} path suffixes. No Swing or UI state.
 */
public final class LocalFileLinkParser {

    private static final Logger LOG = Logger.from(LocalFileLinkParser.class);
    private static final int MAX_LINE_SPEC_LENGTH = 64;

    /** Matches fragment line specs: L413, L413-L497, L413-497, L413C5-L497C10, L413:5, 413, 413-497. */
    private static final Pattern FRAGMENT_LINE_PATTERN = Pattern.compile(
            "^([Ll])?(\\d+)(?:[Cc:](\\d+))?(?:-[Ll]?(\\d+)(?:[Cc:](\\d+))?)?$");

    /** Matches trailing :line, :line:col, :line-endLine, :line-LendLine, or :line:col-endLine:endCol. */
    private static final Pattern PATH_LINE_SUFFIX_PATTERN = Pattern.compile(
            "^:(\\d+)(?::(\\d+))?(?:-[Ll]?(\\d+)(?::(\\d+))?)?$");

    public record LocalFileLink(File file, Integer line, Integer column) {
    }

    private record LinkPath(String path, Integer line, Integer column) {
    }

    private record LineTarget(int line, Integer column) {
    }

    private LocalFileLinkParser() {
    }

    /** Resolves a local file link from a hyperlink description and/or URL, or null when it is not local. */
    public static LocalFileLink localFileForLink(String description, URL url) {
        try {
            if (url != null && "file".equalsIgnoreCase(url.getProtocol())) {
                try {
                    return localFileFromUri(url.toURI());
                } catch (URISyntaxException ex) {
                    return localFileFromUrlFallback(url);
                }
            }
            if (description == null || description.isEmpty()) {
                return null;
            }
            if (description.regionMatches(true, 0, "file:", 0, 5)) {
                try {
                    return localFileFromUri(URI.create(description));
                } catch (IllegalArgumentException | URISyntaxException ex) {
                    @SuppressWarnings("deprecation")
                    URL fallbackUrl = new URL(description);
                    return localFileFromUrlFallback(fallbackUrl);
                }
            }
            if (description.startsWith("/")) {
                try {
                    URI uri = URI.create(description);
                    return localFileFromPath(uri.getPath(), uri.getFragment());
                } catch (IllegalArgumentException ex) {
                    return localFileFromPath(description, null);
                }
            }
            File path = new File(description);
            if (path.isAbsolute()) {
                return localFileFromPath(description, null);
            }
            return null;
        } catch (Exception ex) {
            LOG.fine("Unable to resolve chat hyperlink: {0}", ExceptionUtils.getMessage(ex));
            return null;
        }
    }

    private static LocalFileLink localFileFromUri(URI uri) throws URISyntaxException {
        String rawPath = uri.getPath();
        if (rawPath == null || rawPath.isEmpty()) {
            return null;
        }
        String authority = uri.getAuthority();
        if ("localhost".equalsIgnoreCase(authority)) {
            authority = null;
        }
        LinkPath linkPath = stripLineSuffix(rawPath, uri.getFragment());
        if (linkPath.path() == null || linkPath.path().isEmpty()) {
            return null;
        }
        if (authority != null && !authority.isEmpty()) {
            // UNC path: resolved here, but FitEditorPane.openLocalFile only opens
            // files inside an open project (canonical gate, background thread).
            return new LocalFileLink(new File("//" + authority + linkPath.path()),
                    linkPath.line(), linkPath.column());
        }
        URI fileUri = new URI(uri.getScheme(), null, linkPath.path(), null, null);
        return new LocalFileLink(Utilities.toFile(fileUri), linkPath.line(), linkPath.column());
    }

    private static LocalFileLink localFileFromUrlFallback(URL url) {
        String rawPath = url.getPath();
        if (rawPath == null || rawPath.isEmpty()) {
            return null;
        }
        String decoded = decodePercentEncoded(rawPath);
        String host = url.getHost();
        if (host != null && !host.isEmpty() && !"localhost".equalsIgnoreCase(host)) {
            decoded = "//" + host + decoded;
        } else {
            decoded = stripLeadingSlashBeforeWindowsDrive(decoded);
        }
        return localFileFromPath(decoded, url.getRef());
    }

    public static String stripLeadingSlashBeforeWindowsDrive(String path) {
        if (path != null && path.length() >= 3
                && path.charAt(0) == '/'
                && Character.isLetter(path.charAt(1))
                && path.charAt(2) == ':') {
            return path.substring(1);
        }
        return path;
    }

    private static String decodePercentEncoded(String value) {
        if (value == null || value.indexOf('%') < 0) {
            return value;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length());
        int len = value.length();
        for (int i = 0; i < len; ) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < len) {
                int hi = Character.digit(value.charAt(i + 1), 16);
                int lo = Character.digit(value.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 3;
                    continue;
                }
            }
            int cp = value.codePointAt(i);
            byte[] utf8 = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
            out.write(utf8, 0, utf8.length);
            i += Character.charCount(cp);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static LocalFileLink localFileFromPath(String path, String fragment) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        String effectivePath = path;
        String effectiveFragment = fragment;
        if (effectiveFragment == null) {
            int hash = effectivePath.lastIndexOf('#');
            if (hash > 0 && hash < effectivePath.length() - 1) {
                String candidateFragment = effectivePath.substring(hash + 1);
                if (parseFragmentTarget(candidateFragment, true) != null) {
                    effectivePath = effectivePath.substring(0, hash);
                    effectiveFragment = candidateFragment;
                }
            }
        }
        LinkPath linkPath = stripLineSuffix(effectivePath, effectiveFragment);
        if (linkPath.path() == null || linkPath.path().isEmpty()) {
            return null;
        }
        String normalized = stripLeadingSlashBeforeWindowsDrive(linkPath.path());
        return new LocalFileLink(Path.of(normalized).toFile(), linkPath.line(), linkPath.column());
    }

    private static LinkPath stripLineSuffix(String path, String fragment) {
        LineTarget target = parseFragmentTarget(fragment, false);
        String filePath = path;
        if (target == null && filePath != null && !filePath.isEmpty()) {
            int lastSep = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));
            int colonIndex = findTrailingLineSpecColon(filePath, lastSep);
            if (colonIndex > lastSep + 1) {
                LineTarget suffixTarget = parsePathLineSuffix(filePath.substring(colonIndex));
                if (suffixTarget != null) {
                    target = suffixTarget;
                    filePath = filePath.substring(0, colonIndex);
                }
            }
        }
        return new LinkPath(filePath, target != null ? target.line() : null,
                target != null ? target.column() : null);
    }

    private static int findTrailingLineSpecColon(String filePath, int lastSep) {
        int end = filePath.length();
        int minIndex = lastSep + 1;
        int limit = Math.max(minIndex, end - MAX_LINE_SPEC_LENGTH);
        int leftmostColon = -1;
        int i = end - 1;
        while (i >= limit && isLineSpecChar(filePath.charAt(i))) {
            if (filePath.charAt(i) == ':') {
                leftmostColon = i;
            }
            i--;
        }
        if (i >= minIndex && isLineSpecChar(filePath.charAt(i))) {
            return -1;
        }
        return leftmostColon;
    }

    private static boolean isLineSpecChar(char c) {
        return (c >= '0' && c <= '9') || c == ':' || c == '-' || c == 'L' || c == 'l';
    }

    private static LineTarget parseFragmentTarget(String fragment, boolean requirePrefix) {
        if (fragment == null || fragment.isEmpty() || fragment.length() > MAX_LINE_SPEC_LENGTH) {
            return null;
        }
        Matcher matcher = FRAGMENT_LINE_PATTERN.matcher(fragment);
        if (!matcher.matches()) {
            return null;
        }
        if (requirePrefix && matcher.group(1) == null) {
            return null;
        }
        return validatedLineTarget(matcher.group(2), matcher.group(3), matcher.group(4), matcher.group(5));
    }

    private static LineTarget parsePathLineSuffix(String suffix) {
        if (suffix.length() > MAX_LINE_SPEC_LENGTH) {
            return null;
        }
        Matcher matcher = PATH_LINE_SUFFIX_PATTERN.matcher(suffix);
        if (!matcher.matches()) {
            return null;
        }
        return validatedLineTarget(matcher.group(1), matcher.group(2), matcher.group(3), matcher.group(4));
    }

    private static LineTarget validatedLineTarget(String startLineStr, String startColStr,
            String endLineStr, String endColStr) {
        Integer startLine = positiveLine(startLineStr);
        if (startLine == null) {
            return null;
        }
        Integer startCol = null;
        if (startColStr != null) {
            startCol = positiveLine(startColStr);
            if (startCol == null) {
                return null;
            }
        }
        if (endLineStr != null && positiveLine(endLineStr) == null) {
            return null;
        }
        if (endColStr != null && positiveLine(endColStr) == null) {
            return null;
        }
        return new LineTarget(startLine, startCol);
    }

    private static Integer positiveLine(String digits) {
        try {
            int line = Integer.parseInt(digits);
            return line > 0 ? line : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** True when the URL uses http or https, i.e. should be opened in a browser. */
    public static boolean isWebUrl(URL url) {
        return url != null && ("http".equalsIgnoreCase(url.getProtocol())
                || "https".equalsIgnoreCase(url.getProtocol()));
    }
}
