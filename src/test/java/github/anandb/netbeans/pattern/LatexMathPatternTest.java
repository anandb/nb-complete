package github.anandb.netbeans.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;

import org.junit.jupiter.api.Test;

class LatexMathPatternTest {

    @Test
    void displayMathSpansLines() {
        Matcher matcher = LatexMathPattern.matcher("before\n$$\n\\frac{1}{2}\n$$\nafter");

        assertTrue(matcher.find());
        assertEquals("\n\\frac{1}{2}\n", matcher.group(1));
        assertNull(matcher.group(2));
    }

    @Test
    void inlineMathOnOneLine() {
        Matcher matcher = LatexMathPattern.matcher("energy $E = mc^2$ stays inline");

        assertTrue(matcher.find());
        assertEquals("E = mc^2", matcher.group(2));
        assertNull(matcher.group(1));
    }

    @Test
    void inlineMathDoesNotCrossALineBreak() {
        assertFalse(LatexMathPattern.matcher("a $x\n+ y$ b").find());
    }

    @Test
    void pricesAndSpacedDollarsStayText() {
        assertFalse(LatexMathPattern.matcher("costs $5 and $10 today").find());
        assertFalse(LatexMathPattern.matcher("a $ b $ c").find());
        assertFalse(LatexMathPattern.matcher("a $x $ c").find());
    }

    @Test
    void escapedDollarNeverOpensMath() {
        assertFalse(LatexMathPattern.matcher("price \\$5 and \\$10").find());
        assertFalse(LatexMathPattern.matcher("\\$x + y\\$").find());
    }

    @Test
    void escapedDollarInsideMathIsAllowed() {
        Matcher matcher = LatexMathPattern.matcher("$\\$x$");

        assertTrue(matcher.find());
        assertEquals("\\$x", matcher.group(2));
    }

    @Test
    void twoInlineFormulasMatchSeparately() {
        Matcher matcher = LatexMathPattern.matcher("$a$ and $b$");

        assertTrue(matcher.find());
        assertEquals("a", matcher.group(2));
        assertTrue(matcher.find());
        assertEquals("b", matcher.group(2));
        assertFalse(matcher.find());
    }
}
