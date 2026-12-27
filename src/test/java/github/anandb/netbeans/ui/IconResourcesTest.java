package github.anandb.netbeans.ui;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

/**
 * Icons referenced from Java constants, not from layer.xml, must still ship in both
 * theme variants: a typo otherwise renders a blank button and only logs at runtime.
 */
class IconResourcesTest {

    @Test
    void toolbarMarksExistInBothThemes() {
        for (String name : new String[]{
                "jump-to-file.svg", "jump-to-file_dark.svg",
                "stash_clean.svg", "stash_clean_dark.svg"}) {
            assertNotNull(IconResourcesTest.class.getResource(
                    "/github/anandb/netbeans/ui/icons/" + name), name);
        }
    }
}
