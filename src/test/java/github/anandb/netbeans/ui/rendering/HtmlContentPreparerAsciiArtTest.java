package github.anandb.netbeans.ui.rendering;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import github.anandb.netbeans.ui.TestUiUtils;

class HtmlContentPreparerAsciiArtTest {

    @BeforeAll
    static void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    @Test
    void asciiArtCssIsInsideStyleBlock() {
        ColorTheme theme = ThemeManager.getCurrentTheme();

        // Markdown with a separator row containing 6 dashes triggers ASCII art detection.
        String markdown = "| a | b |\n| --- | ------ |\n| 1 | 2 |";
        String html = HtmlContentPreparer.prepareHtml(markdown, theme, "assistant", false);

        // The .ascii-art rule must be between <style> and </style>, not after </style>.
        int styleOpen = html.indexOf("<style>");
        int styleClose = html.indexOf("</style>");
        int asciiRule = html.indexOf(".ascii-art");

        assertTrue(styleOpen >= 0, "<style> tag should be present");
        assertTrue(styleClose > styleOpen, "</style> tag should be present after <style>");
        assertTrue(asciiRule >= 0, ".ascii-art rule should be present");
        assertTrue(asciiRule > styleOpen && asciiRule < styleClose,
                ".ascii-art rule should be inside <style> block, but was at index " + asciiRule
                        + " with <style> at " + styleOpen + " and </style> at " + styleClose
                        + "\nHTML:\n" + html);

        // The rule text must NOT appear as visible body content.
        String afterStyle = html.substring(styleClose);
        assertFalse(afterStyle.contains(".ascii-art"),
                ".ascii-art rule should not appear after </style>\nAfter </style>:" + afterStyle);
    }

    @Test
    void wrapHtmlUsesCallerCssAndPreservesBody() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        String css = "body{color:#123456;font-size:13px;}";
        String body = "<table><tr><td>Tokens</td></tr></table>";

        String html = HtmlContentPreparer.wrapHtml(body, css, theme);

        assertTrue(html.startsWith("<html><head><style>" + css + "</style></head><body>"), html);
        assertTrue(html.endsWith(body + "</body></html>"), html);
        assertEquals(1, html.split("<html>", -1).length - 1, "wrapper must appear once");
    }

    @Test
    void wrapHtmlServesEachCallersCss() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        String first = HtmlContentPreparer.wrapHtml("one", "body{color:#111111;}", theme);
        String second = HtmlContentPreparer.wrapHtml("two", "body{color:#222222;}", theme);

        assertTrue(first.contains("<style>body{color:#111111;}</style>"), first);
        assertFalse(first.contains("#222222"), first);
        assertTrue(second.contains("<style>body{color:#222222;}</style>"), second);
        assertFalse(second.contains("#111111"), second);
    }

    @Test
    void rowStyleAlternatesOnlyOddRows() {
        assertEquals("", HtmlContentPreparer.rowStyle(0, "#eeeeee"));
        assertEquals(" style='background-color: #eeeeee;'", HtmlContentPreparer.rowStyle(1, "#eeeeee"));
        assertEquals("", HtmlContentPreparer.rowStyle(2, "#eeeeee"));
        assertEquals(" style='background-color: #eeeeee;'", HtmlContentPreparer.rowStyle(3, "#eeeeee"));
    }

    @Test
    void newlinesToBrOutsidePre_convertsPlainNewlines() {
        assertEquals("a<br/>b<br/>c", HtmlContentPreparer.newlinesToBrOutsidePre("a\nb\nc"));
    }

    @Test
    void newlinesToBrOutsidePre_preservesPreNewlines() {
        String input = "intro\n<pre>line1\nline2</pre>\noutro";
        assertEquals("intro<br/><pre>line1\nline2</pre><br/>outro",
                HtmlContentPreparer.newlinesToBrOutsidePre(input));
    }
}
