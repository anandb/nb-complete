package github.anandb.netbeans.pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Verifies matching and ref extraction for {@code git stash list --format="%gd: %s"} lines. */
class BeanbotStashLinePatternTest {

    @Test
    void extractsRefForBeanbotPrefixedStash() {
        assertEquals("stash@{0}", BeanbotStashLinePattern.extractRef("stash@{0}: beanbot: Foo.java"));
        assertEquals("stash@{12}", BeanbotStashLinePattern.extractRef("stash@{12}: beanbot-backup"));
        assertEquals("stash@{3}", BeanbotStashLinePattern.extractRef("stash@{3}: beanbot"));
    }

    @Test
    void ignoresNonBeanbotAndMalformedLines() {
        assertNull(BeanbotStashLinePattern.extractRef("stash@{1}: WIP on main: abc123"));
        assertNull(BeanbotStashLinePattern.extractRef("stash@{2}: On main: beanbot: Foo.java"));
        assertNull(BeanbotStashLinePattern.extractRef("  stash@{3}: beanbot: indented"));
        assertNull(BeanbotStashLinePattern.extractRef("stash@{}: beanbot: missing index"));
        assertNull(BeanbotStashLinePattern.extractRef(""));
        assertNull(BeanbotStashLinePattern.extractRef(null));
    }
}
