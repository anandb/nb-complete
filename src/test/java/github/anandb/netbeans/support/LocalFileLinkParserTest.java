package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.net.URL;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.LocalFileLinkParser.LocalFileLink;

class LocalFileLinkParserTest {

    @Test
    void resolvesAbsolutePathWithTrailingLineAndColumn() {
        LocalFileLink link = LocalFileLinkParser.localFileForLink("/tmp/App.java:413:12", null);
        assertEquals(new File("/tmp/App.java"), link.file());
        assertEquals(413, link.line());
        assertEquals(12, link.column());
    }

    @Test
    void resolvesFileUrlWithFragmentRange() throws Exception {
        URL url = new URL("file:///tmp/App.java#L413C5-L497C10");
        LocalFileLink link = LocalFileLinkParser.localFileForLink(null, url);
        assertEquals(new File("/tmp/App.java"), link.file());
        assertEquals(413, link.line());
        assertEquals(5, link.column());
    }

    @Test
    void rejectsWebUrlsAndBrokenLineSpecs() throws Exception {
        assertNull(LocalFileLinkParser.localFileForLink(null, new URL("https://example.com/App.java:413")));
        assertNull(LocalFileLinkParser.localFileForLink("file:#L10", new URL("file:#L10")));
        assertTrue(LocalFileLinkParser.isWebUrl(new URL("https://example.com")));
        assertTrue(LocalFileLinkParser.isWebUrl(new URL("http://example.com")));
    }

    @Test
    void stripsLeadingSlashBeforeWindowsDriveOnlyForDrivePaths() {
        assertEquals("C:/Users/me/App.java",
                LocalFileLinkParser.stripLeadingSlashBeforeWindowsDrive("/C:/Users/me/App.java"));
        assertEquals("/tmp/App.java",
                LocalFileLinkParser.stripLeadingSlashBeforeWindowsDrive("/tmp/App.java"));
        assertNull(LocalFileLinkParser.stripLeadingSlashBeforeWindowsDrive(null));
    }
}
