package github.anandb.netbeans.ui.rendering;

import org.apache.commons.lang3.exception.ExceptionUtils;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.StringReader;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.HyperlinkEvent;
import javax.swing.plaf.TextUI;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.StyledDocument;
import javax.swing.text.View;

import org.openide.cookies.EditorCookie;
import org.openide.cookies.OpenCookie;
import org.openide.cookies.LineCookie;
import org.openide.loaders.DataObject;
import org.openide.text.Line;
import org.openide.text.NbDocument;
import org.openide.util.RequestProcessor;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.awt.HtmlBrowser;
import org.netbeans.api.project.Project;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;

// DSL-LEAF: keep imperative, wrap via UI.of(...) — HTML Document reuse via
// doc.remove()+kit.read(); non-declarative layout-tree-avoidance logic.
// Not ported to withStyle.
public class FitEditorPane extends JTextPane {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.from(FitEditorPane.class);
    private static final Color TRANSPARENT = new Color(0, 0, 0, 0);
    private static final RequestProcessor LINK_RP = new RequestProcessor("chat-file-link", 1, true);
    private static final int MAX_LINE_SPEC_LENGTH = 64;

    /** Matches fragment line specs: L413, L413-L497, L413-497, L413C5-L497C10, L413:5, 413, 413-497. */
    private static final Pattern FRAGMENT_LINE_PATTERN = Pattern.compile(
            "^([Ll])?(\\d+)(?:[Cc:](\\d+))?(?:-[Ll]?(\\d+)(?:[Cc:](\\d+))?)?$");

    /** Matches trailing :line, :line:col, :line-endLine, :line-LendLine, or :line:col-endLine:endCol. */
    private static final Pattern PATH_LINE_SUFFIX_PATTERN = Pattern.compile(
            "^:(\\d+)(?::(\\d+))?(?:-[Ll]?(\\d+)(?::(\\d+))?)?$");

    private volatile int lastComputedHeight = 0;
    private volatile int lastComputedWidth = 0;
    private String lastText = null;
    private volatile Dimension cachedSize = null;    
    private volatile boolean suppressRevalidate = false;

    /**
     * Cached width from the parent tree walk in getPreferredSize(). 
     * Avoids re-walking the component hierarchy on every layout pass when the component
     * has not yet been assigned a real width ({@code getWidth() <= 0}).
     */
    private int cachedParentWidth = -1;
    private int cachedParentWidthFor = -1; // the getWidth() value when cached

    @Override
    public void revalidate() {
        if (suppressRevalidate) {
            return;
        }
        super.revalidate();
    }

    @Override
    public void setText(String t) {
        if (t != null && t.equals(lastText)) {
            return;
        }
        lastText = t;

        // Reuse the existing Document so the HTML view tree is updated
        // in-place rather than torn down and rebuilt from scratch.
        // JTextComponent.setText always obtains the EditorKit again,
        // opens a new StringReader, and dispatches separate remove +
        // insert DocumentEvents.  This path collapses those steps into
        // a single bulk operation on the existing document.
        Document doc = getDocument();
        if (doc == null) {
            super.setText(t);
        } else {
            try {
                if (doc.getLength() > 0) {
                    doc.remove(0, doc.getLength());
                }
                if (t != null && !t.isEmpty()) {
                    getEditorKit().read(new StringReader(t), doc, 0);
                }
            } catch (BadLocationException | IOException ex) {
                super.setText(t);
            }
        }

        lastComputedHeight = 0;
        cachedSize = null;
    }

    @Override
    public Dimension getPreferredSize() {
        suppressRevalidate = true;
        try {
            Insets insets = getInsets();

            int w = getWidth();
            if (w <= 0) {
                // Cache the parent tree walk result to avoid re-walking on
                // every layout pass while the component is still unsized.
                int currentW = getWidth();
                if (currentW == cachedParentWidthFor && cachedParentWidth > 0) {
                    w = cachedParentWidth;
                } else {
                    Component p = getParent();
                    while (p != null) {
                        if (p.getWidth() > 0) {
                            w = p.getWidth();
                            break;
                        }
                        p = p.getParent();
                    }
                    cachedParentWidth = w;
                    cachedParentWidthFor = currentW;
                }
            }

            if (w <= 0) {
                w = 500;
            }

            if (w == lastComputedWidth && lastComputedHeight > 0 && cachedSize != null) {
                return cachedSize;
            }

            try {
                View root = getUI().getRootView(this);
                if (root != null) {
                    int contentWidth = Math.max(1, w - insets.left - insets.right);
                    root.setSize(contentWidth, Integer.MAX_VALUE);

                    float h = root.getPreferredSpan(View.Y_AXIS);
                    if (h > 0) {
                        lastComputedHeight = (int) Math.ceil(h);
                        lastComputedWidth = w;
                        // +10 fudge prevents last text line from being clipped
                        // (macOS font descenders can be larger; +5 was insufficient)
                        cachedSize = new Dimension(w, lastComputedHeight + insets.top + insets.bottom + 10);
                        return cachedSize;
                    }
                }
            } catch (Exception ex) {
                LOG.fine("View sizing failed, using fallback: {0}", ExceptionUtils.getMessage(ex));
            }

            if (lastComputedHeight > 0) {
                // +10 fudge prevents last text line from being clipped
                // (macOS font descenders can be larger; +5 was insufficient)
                cachedSize = new Dimension(w, Math.max(30, lastComputedHeight + insets.top + insets.bottom + 10));
                return cachedSize;
            }
            Dimension superSize = super.getPreferredSize();
            cachedSize = new Dimension(w, Math.max(30, superSize.height + insets.top + insets.bottom + 2));
            return cachedSize;
        } finally {
            suppressRevalidate = false;
        }
    }

    @Override
    public void doLayout() {
        try {
            super.doLayout();
        } catch (ArrayIndexOutOfBoundsException e) {
            // JDK bug: BoxView.getOffset() assumes non-empty view children
            // during HTML layout when the view tree hasn't been built yet.
            // Safe to ignore — layout will succeed on the next pass.
        }
    }

    @Override
    public float getAlignmentX() {
        return Component.LEFT_ALIGNMENT;
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        boolean widthChanged = width > 0 && width != lastComputedWidth;
        super.setBounds(x, y, width, height);
        if (widthChanged) {
            lastComputedWidth = width;
            cachedSize = null;
            // Force the HTML view to reformat at the new width without re-queuing revalidate on EDT.
            suppressRevalidate = true;
            try {
                TextUI ui = (TextUI) getUI();
                if (ui != null) {
                    View root = ui.getRootView(this);
                    if (root != null) {
                        Insets ins = getInsets();
                        int cw = Math.max(1, width - ins.left - ins.right);
                        root.setSize(cw, Integer.MAX_VALUE);
                    }
                }
            } catch (Exception ex) {
                LOG.fine("Failed to format HTML view in setBounds: {0}", ExceptionUtils.getMessage(ex));
            } finally {
                suppressRevalidate = false;
            }
        }
    }

    private volatile Dimension cachedMaxSize;

    @Override
    public Dimension getMaximumSize() {
        // No artificial width cap: BoxLayout(Y_AXIS) may stretch the pane to the width of
        // the chat panel. A monitor-derived column width used to clip wide content (a table
        // cannot shrink its columns past their minimum) and made sidebar resizes do nothing.
        // Height still follows the preferred size, so the assigned width and the height
        // computed for it stay in agreement.
        Dimension pref = getPreferredSize();
        if (cachedMaxSize == null) {
            cachedMaxSize = new Dimension(Integer.MAX_VALUE, pref.height);
        } else {
            cachedMaxSize.height = pref.height;
        }
        return cachedMaxSize;
    }

    public static FitEditorPane createHtmlPane(String styledHtml, Color bg, String role, boolean opaqueUser) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        FitEditorPane pane = new FitEditorPane();
        pane.putClientProperty(JTextPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        pane.setEditable(false);
        pane.setContentType("text/html");
        // Let long tokens wrap instead of pushing the bubble past the sidebar.
        pane.setEditorKit(new WrappingHtmlEditorKit());
        if (opaqueUser && "user".equals(role) && bg != null && bg.getAlpha() > 0) {
            pane.setOpaque(true);
            pane.setBackground(bg);
        } else {
            pane.setOpaque(false);
            pane.setBackground(TRANSPARENT);
        }
        pane.setMargin(new Insets(0, 0, 0, 0));
        pane.setForeground(theme.foreground());
        pane.setDoubleBuffered(true);

        // Bottom padding extra generous to prevent last line from being clipped
        pane.setBorder(new EmptyBorder(4, 20, 8, 6));
        pane.setAlignmentX(Component.LEFT_ALIGNMENT);
        pane.setAlignmentY(Component.CENTER_ALIGNMENT);
        pane.addHyperlinkListener(event -> {
            if (event.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
                return;
            }
            URL url = event.getURL();
            LocalFileLink link = localFileForLink(event.getDescription(), url);
            if (link != null) {
                LINK_RP.post(() -> openLocalFile(link));
            } else if (url != null && isWebUrl(url)) {
                HtmlBrowser.URLDisplayer.getDefault().showURL(url);
            }
        });
        pane.setText(styledHtml);
        return pane;
    }

    record LocalFileLink(File file, Integer line, Integer column) {
    }

    private record LinkPath(String path, Integer line, Integer column) {
    }

    private record LineTarget(int line, Integer column) {
    }

    static LocalFileLink localFileForLink(String description, URL url) {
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
            return new LocalFileLink(new File("//" + authority + linkPath.path()),
                    linkPath.line(), linkPath.column());
        }
        URI fileUri = new URI(uri.getScheme(), null, linkPath.path(), null, null);
        return new LocalFileLink(new File(fileUri), linkPath.line(), linkPath.column());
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

    static String stripLeadingSlashBeforeWindowsDrive(String path) {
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
        return new LocalFileLink(Path.of(linkPath.path()).toFile(), linkPath.line(), linkPath.column());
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

    private static boolean isWebUrl(URL url) {
        return "http".equalsIgnoreCase(url.getProtocol()) || "https".equalsIgnoreCase(url.getProtocol());
    }

    private static void openLocalFile(LocalFileLink link) {
        try {
            File canonical = link.file().getCanonicalFile();
            if (!isInOpenProject(canonical)) {
                LOG.fine("Chat file link is outside the open projects: {0}", canonical);
                return;
            }
            Path normalized = FileUtil.normalizeFile(canonical).toPath();
            FileObject fileObject = FileUtil.toFileObject(normalized.toFile());
            if (fileObject == null || fileObject.isFolder()) {
                LOG.fine("Chat file link does not resolve to a file: {0}", normalized);
                return;
            }
            openDataObject(DataObject.find(fileObject), link);
        } catch (Exception ex) {
            LOG.warn("Failed to open chat file link: {0}", ExceptionUtils.getMessage(ex));
        }
    }

    static void openDataObject(DataObject dataObject, LocalFileLink link) {
        if (link.line() != null) {
            LineCookie lineCookie = dataObject.getLookup().lookup(LineCookie.class);
            if (lineCookie != null) {
                EditorCookie editorCookie = dataObject.getLookup().lookup(EditorCookie.class);
                StyledDocument doc = editorCookie != null ? editorCookie.getDocument() : null;
                Line line = resolveLine(lineCookie.getLineSet(), doc, link.line());
                if (line != null) {
                    int column = link.column() != null ? Math.max(0, link.column() - 1) : 0;
                    runOnEdt(() -> {
                        try {
                            line.show(Line.ShowOpenType.OPEN, Line.ShowVisibilityType.FRONT, column);
                        } catch (Exception ex) {
                            LOG.warn("Failed to navigate to chat file link line: {0}",
                                    ExceptionUtils.getMessage(ex));
                        }
                    });
                    return;
                }
            }
        }
        OpenCookie openCookie = dataObject.getLookup().lookup(OpenCookie.class);
        if (openCookie == null) {
            LOG.fine("No editor opener is registered for chat file link: {0}", link.file());
            return;
        }
        runOnEdt(openCookie::open);
    }

    private static void runOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    static Line resolveLine(Line.Set lineSet, StyledDocument doc, int oneBasedLine) {
        if (lineSet == null || oneBasedLine <= 0) {
            return null;
        }
        int index = oneBasedLine - 1;
        if (doc != null) {
            int lastLine = Math.max(0, NbDocument.findLineNumber(doc, doc.getLength()));
            index = Math.min(index, lastLine);
        }
        try {
            return lineSet.getCurrent(index);
        } catch (IndexOutOfBoundsException ex) {
            return null;
        }
    }

    private static boolean isInOpenProject(File file) throws IOException {
        ProjectQuery projectQuery = PlatformBridge.serviceSafe(ProjectQuery.class);
        Project[] projects = projectQuery == null ? new Project[0] : projectQuery.getAllOpenProjects();
        String target = file.getCanonicalPath();
        for (Project project : projects) {
            File projectDirectory = FileUtil.toFile(project.getProjectDirectory());
            if (projectDirectory == null) {
                continue;
            }
            String root = projectDirectory.getCanonicalPath();
            if (target.equals(root) || target.startsWith(root + File.separator)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public JPopupMenu getComponentPopupMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copyItem = UIUtils.createMenuItem("LBL_Copy", (ActionEvent e) -> {
            String text = getSelectedText();
            if (text != null && !text.isEmpty()) {
                UIUtils.copyToClipboard(text);
            }
        });
        copyItem.setEnabled(getSelectedText() != null);
        menu.add(copyItem);
        return menu;
    }
}
