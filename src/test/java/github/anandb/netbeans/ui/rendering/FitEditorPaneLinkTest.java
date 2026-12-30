package github.anandb.netbeans.ui.rendering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.event.MouseEvent;
import java.io.File;
import java.net.URI;
import java.net.URL;

import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;
import org.openide.cookies.EditorCookie;
import org.openide.cookies.LineCookie;
import org.openide.cookies.OpenCookie;
import org.openide.loaders.DataObject;
import org.openide.text.Line;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.rendering.FitEditorPane.LocalFileLink;

/** Tests for resolving local file hyperlinks and line targets in {@link FitEditorPane}. */
class FitEditorPaneLinkTest {

    private static final String SAMPLE_PATH = "/workspace/project/src/GoToFileDialog.java";

    @Test
    void parsesFileUriWithLineRangeFragment() throws Exception {
        String raw = "file://" + SAMPLE_PATH + "#L413-L497";
        URL url = URI.create(raw).toURL();

        LocalFileLink link = FitEditorPane.localFileForLink(raw, url);

        assertNotNull(link);
        assertEquals(new File(SAMPLE_PATH), link.file());
        assertEquals(413, link.line());
        assertNull(link.column());
    }

    @Test
    void parsesCommonFragmentLineAndColumnFormats() throws Exception {
        assertFragment("L413", 413, null);
        assertFragment("l413", 413, null);
        assertFragment("L413-L497", 413, null);
        assertFragment("l413-l497", 413, null);
        assertFragment("L413-497", 413, null);
        assertFragment("L413C5", 413, 5);
        assertFragment("L413C5-L497C10", 413, 5);
        assertFragment("L413:5", 413, 5);
        assertFragment("L413:5-L497:10", 413, 5);
        assertFragment("413", 413, null);
        assertFragment("413-497", 413, null);

        // Invalid or non-line fragments must not yield a line target.
        assertFragment("L0", null, null);
        assertFragment("L413-L0", null, null);
        assertFragment("L413-L999999999999999999", null, null);
        assertFragment("L413C0", null, null);
        assertFragment("section-heading", null, null);
        assertFragment("L12abc", null, null);
    }

    @Test
    void parsesColonLineColumnAndRangeSuffixesAndRejectsMalformedOnes() {
        LocalFileLink single = FitEditorPane.localFileForLink(SAMPLE_PATH + ":413", null);
        assertNotNull(single);
        assertEquals(new File(SAMPLE_PATH), single.file());
        assertEquals(413, single.line());
        assertNull(single.column());

        LocalFileLink range = FitEditorPane.localFileForLink(SAMPLE_PATH + ":413-497", null);
        assertNotNull(range);
        assertEquals(new File(SAMPLE_PATH), range.file());
        assertEquals(413, range.line());
        assertNull(range.column());

        LocalFileLink lRange = FitEditorPane.localFileForLink(SAMPLE_PATH + ":413-L497", null);
        assertNotNull(lRange);
        assertEquals(new File(SAMPLE_PATH), lRange.file());
        assertEquals(413, lRange.line());

        LocalFileLink withCol = FitEditorPane.localFileForLink(SAMPLE_PATH + ":413:12", null);
        assertNotNull(withCol);
        assertEquals(new File(SAMPLE_PATH), withCol.file());
        assertEquals(413, withCol.line());
        assertEquals(12, withCol.column());

        LocalFileLink withColRange = FitEditorPane.localFileForLink(SAMPLE_PATH + ":413:12-497:20", null);
        assertNotNull(withColRange);
        assertEquals(new File(SAMPLE_PATH), withColRange.file());
        assertEquals(413, withColRange.line());
        assertEquals(12, withColRange.column());

        // Malformed colon suffixes must leave the path untouched and line null.
        for (String bad : new String[] {
                SAMPLE_PATH + ":0",
                SAMPLE_PATH + ":413-0",
                SAMPLE_PATH + ":10:5:99",
                "/workspace/project/:123",
                SAMPLE_PATH + ":" + "0".repeat(70) + "1:5"
        }) {
            LocalFileLink parsed = FitEditorPane.localFileForLink(bad, null);
            assertNotNull(parsed, bad);
            assertEquals(new File(bad), parsed.file(), bad);
            assertNull(parsed.line(), bad);
        }
    }

    @Test
    void preservesColonAndHashInFilenamesWhenAppropriate() throws Exception {
        // Explicit fragment line must not be overwritten by a :digits filename suffix.
        String colonFile = "/workspace/logs/run-12:30";
        String raw = "file://" + colonFile + "#L42";
        LocalFileLink colonLink = FitEditorPane.localFileForLink(raw, URI.create(raw).toURL());
        assertNotNull(colonLink);
        assertEquals(new File(colonFile), colonLink.file());
        assertEquals(42, colonLink.line());

        // Raw path ending in #<digits> without L prefix must stay intact.
        String hashFile = "/workspace/my files/report#2";
        LocalFileLink hashLink = FitEditorPane.localFileForLink(hashFile, null);
        assertNotNull(hashLink);
        assertEquals(new File(hashFile), hashLink.file());
        assertNull(hashLink.line());
    }

    @Test
    @SuppressWarnings("deprecation")
    void parsesSpacesLocalhostUncQueryWindowsAndEmptyFileUrls() throws Exception {
        String pathWithSpaces = "/workspace/my project/GoToFileDialog.java";

        LocalFileLink fromDesc = FitEditorPane.localFileForLink(pathWithSpaces + "#L413-L497", null);
        assertNotNull(fromDesc);
        assertEquals(new File(pathWithSpaces), fromDesc.file());
        assertEquals(413, fromDesc.line());

        String unencodedFileUri = "file://" + pathWithSpaces + "#L413-L497";
        LocalFileLink fromFileDescOnly = FitEditorPane.localFileForLink(unencodedFileUri, null);
        assertNotNull(fromFileDescOnly);
        assertEquals(new File(pathWithSpaces), fromFileDescOnly.file());
        assertEquals(413, fromFileDescOnly.line());

        URL unencodedUrl = new URL(unencodedFileUri);
        LocalFileLink fromUrl = FitEditorPane.localFileForLink(unencodedUrl.toString(), unencodedUrl);
        assertNotNull(fromUrl);
        assertEquals(new File(pathWithSpaces), fromUrl.file());
        assertEquals(413, fromUrl.line());

        // Mixed percent-encoding + illegal URI chars + literal '+' in filename.
        URL mixedUrl = new URL("file:///workspace/my%20app/c++/pages/[id].tsx#L10");
        LocalFileLink mixed = FitEditorPane.localFileForLink(mixedUrl.toString(), mixedUrl);
        assertNotNull(mixed);
        assertEquals(new File("/workspace/my app/c++/pages/[id].tsx"), mixed.file());
        assertEquals(10, mixed.line());

        // file://localhost/... and query parameters must resolve cleanly.
        String localhostRaw = "file://localhost" + SAMPLE_PATH + "?v=1#L12";
        LocalFileLink localhost = FitEditorPane.localFileForLink(localhostRaw, URI.create(localhostRaw).toURL());
        assertNotNull(localhost);
        assertEquals(new File(SAMPLE_PATH), localhost.file());
        assertEquals(12, localhost.line());

        // UNC paths (both encoded URI and unencoded URL fallback).
        URL uncUrl = new URL("file://server/share/my file.java#L15");
        LocalFileLink unc = FitEditorPane.localFileForLink(uncUrl.toString(), uncUrl);
        assertNotNull(unc);
        assertEquals(new File("//server/share/my file.java"), unc.file());
        assertEquals(15, unc.line());

        // Windows drive-letter leading slash stripping on URL fallback.
        assertEquals("C:/Users/me/my file.java",
                FitEditorPane.stripLeadingSlashBeforeWindowsDrive("/C:/Users/me/my file.java"));
        URL winUrl = new URL("file:///C:/Users/me/my file.java#L10");
        LocalFileLink win = FitEditorPane.localFileForLink(winUrl.toString(), winUrl);
        assertNotNull(win);
        assertEquals(10, win.line());
        assertEquals(new File("C:/Users/me/my file.java"), win.file());

        // Windows drive-letter leading slash stripping on the description-only form.
        LocalFileLink winDesc = FitEditorPane.localFileForLink("/C:/Users/me/App.java:413", null);
        assertNotNull(winDesc);
        assertEquals(new File("C:/Users/me/App.java"), winDesc.file());
        assertEquals(413, winDesc.line());

        // Empty-path file URLs must return null rather than CWD.
        assertNull(FitEditorPane.localFileForLink("file:#L10", new URL("file:#L10")));
        assertNull(FitEditorPane.localFileForLink("file://host#L10", new URL("file://host#L10")));
    }

    @Test
    void markdownRendererPreservesLineRangeHref() {
        String md = "[ToggleSelectList](file://" + SAMPLE_PATH + "#L413-L497)";
        String html = HtmlContentPreparer.htmlFor(md);
        assertTrue(html.contains("href=\"file://" + SAMPLE_PATH + "#L413-L497\""), html);
    }

    @Test
    void resolveLineUsesCurrentLinesClampsToDocumentAndHandlesNullAndBounds() throws Exception {
        StyledDocument doc = new DefaultStyledDocument();
        doc.insertString(0, "line1\nline2\nline3", null);

        Line.Set lineSet = mock(Line.Set.class);
        Line first = mock(Line.class);
        Line last = mock(Line.class);
        when(lineSet.getCurrent(0)).thenReturn(first);
        when(lineSet.getCurrent(2)).thenReturn(last);

        assertSame(first, FitEditorPane.resolveLine(lineSet, doc, 1));
        assertSame(last, FitEditorPane.resolveLine(lineSet, doc, 1000));
        assertNull(FitEditorPane.resolveLine(null, doc, 1));
        assertNull(FitEditorPane.resolveLine(lineSet, doc, 0));
        assertNull(FitEditorPane.resolveLine(lineSet, doc, -5));

        Line.Set throwing = mock(Line.Set.class);
        when(throwing.getCurrent(9)).thenThrow(new IndexOutOfBoundsException("oob"));
        assertNull(FitEditorPane.resolveLine(throwing, null, 10));
    }

    @Test
    void openDataObjectShowsFrontWithColumnAndFallsBackToOpenCookie() throws Exception {
        Line line = mock(Line.class);
        Line.Set lineSet = mock(Line.Set.class);
        when(lineSet.getCurrent(412)).thenReturn(line);
        LineCookie lineCookie = mock(LineCookie.class);
        when(lineCookie.getLineSet()).thenReturn(lineSet);
        EditorCookie editorCookie = mock(EditorCookie.class);
        when(editorCookie.getDocument()).thenReturn(null);
        OpenCookie openCookie = mock(OpenCookie.class);

        DataObject withLine = mock(DataObject.class);
        when(withLine.getLookup()).thenReturn(Lookups.fixed(lineCookie, editorCookie, openCookie));

        SwingUtilities.invokeAndWait(() -> FitEditorPane.openDataObject(
                withLine, new LocalFileLink(new File(SAMPLE_PATH), 413, 5)));
        verify(line).show(Line.ShowOpenType.OPEN, Line.ShowVisibilityType.FRONT, 4);

        // Null Line.Set falls back cleanly to OpenCookie.open().
        LineCookie nullLineSetCookie = mock(LineCookie.class);
        when(nullLineSetCookie.getLineSet()).thenReturn(null);
        OpenCookie fallbackOpen = mock(OpenCookie.class);
        DataObject fallbackObj = mock(DataObject.class);
        when(fallbackObj.getLookup()).thenReturn(Lookups.fixed(nullLineSetCookie, fallbackOpen));

        SwingUtilities.invokeAndWait(() -> FitEditorPane.openDataObject(
                fallbackObj, new LocalFileLink(new File(SAMPLE_PATH), 10, null)));
        verify(fallbackOpen).open();

        // Missing cookies do not throw.
        DataObject emptyObj = mock(DataObject.class);
        when(emptyObj.getLookup()).thenReturn(Lookup.EMPTY);
        SwingUtilities.invokeAndWait(() -> FitEditorPane.openDataObject(
                emptyObj, new LocalFileLink(new File(SAMPLE_PATH), 10, null)));
    }

    @Test
    void tooltipForLinkFormatsFullPathAndOptionalLineColumnOnlyForLocalFiles() throws Exception {
        String plain = "file://" + SAMPLE_PATH;
        assertEquals(new File(SAMPLE_PATH).getPath(),
                FitEditorPane.tooltipForLink(plain, URI.create(plain).toURL()));

        String withLine = plain + "#L413-L497";
        assertEquals(new File(SAMPLE_PATH).getPath() + ":413",
                FitEditorPane.tooltipForLink(withLine, URI.create(withLine).toURL()));

        String withCol = plain + "#L413C5";
        assertEquals(new File(SAMPLE_PATH).getPath() + ":413:5",
                FitEditorPane.tooltipForLink(withCol, URI.create(withCol).toURL()));

        String web = "https://example.com/docs";
        assertNull(FitEditorPane.tooltipForLink(web, URI.create(web).toURL()));
    }

    @Test
    void hoveringFileLinkShowsFullPathTooltipAndClearsOnExitAndTextUpdate() throws Exception {
        String raw = "file://" + SAMPLE_PATH + "#L42";
        URL url = URI.create(raw).toURL();
        String expected = new File(SAMPLE_PATH).getPath() + ":42";

        SwingUtilities.invokeAndWait(() -> {
            TestUiUtils.setupTestUIManager();
            FitEditorPane pane = FitEditorPane.createHtmlPane(
                    "<html><body><a href=\"" + raw + "\">GoToFileDialog.java</a></body></html>",
                    null, "assistant", false);
            MouseEvent move = new MouseEvent(pane, MouseEvent.MOUSE_MOVED, 0L, 0, 5, 5, 0, false);

            assertNull(pane.getToolTipText());
            assertNull(pane.getToolTipText(move));

            pane.fireHyperlinkUpdate(new HyperlinkEvent(pane, HyperlinkEvent.EventType.ENTERED, url, raw));
            assertEquals(expected, pane.getToolTipText());
            assertEquals(expected, pane.getToolTipText(move));

            pane.fireHyperlinkUpdate(new HyperlinkEvent(pane, HyperlinkEvent.EventType.EXITED, url, raw));
            assertNull(pane.getToolTipText());
            assertNull(pane.getToolTipText(move));

            // Leaving the pane directly from a link clears the tooltip too.
            pane.fireHyperlinkUpdate(new HyperlinkEvent(pane, HyperlinkEvent.EventType.ENTERED, url, raw));
            assertEquals(expected, pane.getToolTipText());
            pane.dispatchEvent(new MouseEvent(pane, MouseEvent.MOUSE_EXITED, 0L, 0, 0, 0, 0, false));
            assertNull(pane.getToolTipText());

            // Re-rendering HTML content clears any active hover tooltip.
            pane.fireHyperlinkUpdate(new HyperlinkEvent(pane, HyperlinkEvent.EventType.ENTERED, url, raw));
            assertEquals(expected, pane.getToolTipText());
            pane.setText("<html><body>updated</body></html>");
            assertNull(pane.getToolTipText());
        });
    }

    private static void assertFragment(String fragment, Integer expectedLine, Integer expectedCol) throws Exception {
        String raw = "file://" + SAMPLE_PATH + "#" + fragment;
        URL url = URI.create(raw).toURL();
        LocalFileLink link = FitEditorPane.localFileForLink(raw, url);
        assertNotNull(link);
        assertEquals(new File(SAMPLE_PATH), link.file());
        assertEquals(expectedLine, link.line(), "Unexpected line for fragment #" + fragment);
        assertEquals(expectedCol, link.column(), "Unexpected column for fragment #" + fragment);
    }
}
