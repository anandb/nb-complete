package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.SessionFallbackSelection.Descriptor;

class SessionFallbackSelectionTest {

    private static Descriptor d(String id, String directory, boolean hidden) {
        return new Descriptor(id, directory, hidden);
    }

    private static int select(List<Descriptor> sessions, boolean canLoad, boolean eligible,
                              String lastViewed, String prevDir, String lastAuto, boolean showHidden) {
        return SessionFallbackSelection.selectFallbackIndex(
                sessions, canLoad, eligible, lastViewed, prevDir, lastAuto, showHidden);
    }

    @Test
    void nothingPickedWhenHarnessCannotLoadSessions() {
        List<Descriptor> sessions = List.of(d("a", "/p", false));
        assertEquals(-1, select(sessions, false, true, "a", "/p", null, true));
    }

    @Test
    void lastViewedWinsOverSameProjectAndFirst() {
        List<Descriptor> sessions = List.of(
                d("first", "/p", false), d("same-dir", "/p", false), d("viewed", "/other", false));
        assertEquals(2, select(sessions, true, true, "viewed", "/p", null, false));
    }

    @Test
    void lastViewedSkippedWhenIneligibleAutoLoadedOrHidden() {
        List<Descriptor> sessions = List.of(
                d("viewed", "/other", false), d("same-dir", "/p", false));
        assertEquals(1, select(sessions, true, false, "viewed", "/p", null, false),
                "ineligible last-viewed falls through to same project");
        assertEquals(1, select(sessions, true, true, "viewed", "/p", "viewed", false),
                "the last auto-loaded session is never re-picked as last-viewed");

        List<Descriptor> hiddenViewed = List.of(
                d("viewed", "/other", true), d("same-dir", "/p", false));
        assertEquals(1, select(hiddenViewed, true, true, "viewed", "/p", null, false));
        assertEquals(0, select(hiddenViewed, true, true, "viewed", "/p", null, true),
                "show-hidden makes the archived last-viewed eligible");
    }

    @Test
    void sameProjectSkipsAutoLoadedAndHidden() {
        List<Descriptor> sessions = List.of(
                d("auto", "/p", false), d("hidden-same", "/p", true),
                d("same", "/p", false), d("other", "/q", false));
        assertEquals(2, select(sessions, true, false, null, "/p", "auto", false));
        assertEquals(1, select(sessions, true, false, null, "/p", "auto", true));
    }

    @Test
    void fallsBackToFirstVisibleNotAutoLoaded() {
        List<Descriptor> sessions = List.of(
                d("auto", "/x", false), d("hidden", "/y", true), d("next", "/z", false));
        assertEquals(2, select(sessions, true, false, null, "/nowhere", "auto", false));
    }

    @Test
    void noEligibleSessionReturnsMinusOne() {
        assertEquals(-1, select(List.of(), true, true, "a", "/p", null, true));
        assertEquals(-1, select(List.of(d("only", "/p", true)), true, false, null, null, null, false));
        assertEquals(-1, select(List.of(d("only", "/p", false)), true, false, null, null, "only", false),
                "the only session being the auto-loaded one leaves nothing to pick");
    }

    @Test
    void nullIdDescriptorsAreSkippedWithoutShiftingIndices() {
        List<Descriptor> sessions = List.of(d(null, "/p", false), d("b", "/p", false));
        assertEquals(1, select(sessions, true, false, null, "/p", null, false));
    }
}
