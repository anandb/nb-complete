package github.anandb.netbeans.ui.components.gotofile;


import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Headless checks for the jump-to-file search metrics text. */
class GoToFileDialogTest {

    @Test
    void formatSearchMetricsShowsDisplayedHitsAndElapsedMillis() {
        assertEquals("12 hits in 3.4 ms",
                GoToFileDialog.formatSearchMetrics(12, 3_400_000L));
    }

    @Test
    void formatSearchMetricsUsesSingularForOneHit() {
        assertEquals("1 hit in 0.8 ms",
                GoToFileDialog.formatSearchMetrics(1, 800_000L));
    }

    @Test
    void formatSearchMetricsShowsZeroHitsWithSubMillisecondTime() {
        assertEquals("0 hits in 0.2 ms",
                GoToFileDialog.formatSearchMetrics(0, 200_000L));
    }
}
