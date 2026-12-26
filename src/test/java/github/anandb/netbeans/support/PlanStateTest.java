package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.ModelRecords.PlanEntry;

class PlanStateTest {

    private static PlanEntry e(String priority, String status, String content) {
        return new PlanEntry(priority, status, content);
    }

    private static PlanState items(String key, long order, PlanEntry... entries) {
        return PlanState.items(key, List.of(entries), order);
    }

    @Test
    void signatureIgnoresStatusAndKeysNonLegacyPlans() {
        PlanState pending = items("k1", 1, e("high", "pending", "step"));
        PlanState done = items("k1", 2, e("high", "completed", "step"));
        assertEquals(pending.signature(), done.signature(),
                "status-only updates keep the step signature");

        PlanState legacy = items(PlanState.LEGACY_KEY, 1, e("high", "pending", "step"));
        String steps = "high" + (char) 1 + "step" + (char) 2;
        assertEquals(steps, legacy.signature());
        assertEquals("k1" + (char) 3 + steps, pending.signature());
    }

    @Test
    void markdownSignatureCoversContentAndPath() {
        assertEquals("k" + (char) 3 + "md:# T" + (char) 1 + "/a/b.md",
                PlanState.markdown("k", "# T", "/a/b.md", 1).signature());
        assertEquals("k" + (char) 3 + "md:# T" + (char) 1,
                PlanState.markdown("k", "# T", null, 1).signature());
    }

    @Test
    void cancelledCompletedAndInProgress() {
        PlanState allCancelled = items("k", 1, e("low", "cancelled", "a"), e("low", "CANCELED", "b"));
        assertTrue(allCancelled.isCancelled());
        assertFalse(allCancelled.isCompleted());
        assertFalse(allCancelled.isInProgress());

        PlanState mixedDone = items("k", 1, e("low", "done", "a"), e("low", "cancelled", "b"));
        assertFalse(mixedDone.isCancelled());
        assertTrue(mixedDone.isCompleted(), "completed plus cancelled entries count as completed");
        assertEquals(1, mixedDone.completedCount());

        PlanState pending = items("k", 1, e("low", "completed", "a"), e("low", "in_progress", "b"));
        assertTrue(pending.isInProgress());
        assertFalse(pending.isCompleted());
        assertEquals(1, pending.completedCount());

        assertTrue(items("k", 1, e("low", "pending", "a")).markCancelled(2).isCancelled());
        assertFalse(PlanState.markdown("k", "# T", null, 1).isCancelled());
    }

    @Test
    void entryStatusHelpers() {
        assertTrue(PlanState.isCompleted(e("p", "Completed", "x")));
        assertTrue(PlanState.isCompleted(e("p", "done", "x")));
        assertFalse(PlanState.isCompleted(e("p", null, "x")));
        assertTrue(PlanState.isCancelledEntry(e("p", "cancelled", "x")));
        assertTrue(PlanState.isCancelledEntry(e("p", "Canceled", "x")));
        assertFalse(PlanState.isCancelledEntry(e("p", "failed", "x")));
    }

    @Test
    void markCancelledPreservesPlanAtNewOrder() {
        PlanState original = items("k", 3, e("high", "pending", "step"));
        PlanState cancelled = original.markCancelled(7);
        assertTrue(cancelled.cancelled());
        assertEquals(7, cancelled.order());
        assertEquals(original.entries(), cancelled.entries());
        assertEquals(original.signature(), cancelled.signature());
        assertEquals("k", cancelled.key());
    }

    @Test
    void displayLabelPrefersHeadingThenBasenameThenKey() {
        assertEquals("My Title",
                PlanState.markdown("k", "intro\n# My Title\nbody", "/a/b.md", 1).displayLabel(1, "Plan"));
        assertEquals("b.md",
                PlanState.markdown("k", "no heading", "/a/b.md", 1).displayLabel(1, "Plan"));
        assertEquals("b.md",
                PlanState.markdown("k", "no heading", "C:\\a\\b.md", 1).displayLabel(1, "Plan"));
        assertEquals("mykey", items("mykey", 1, e("p", "pending", "x")).displayLabel(1, "Plan"));
        assertEquals("Plan 2", items(PlanState.LEGACY_KEY, 1, e("p", "pending", "x")).displayLabel(2, "Plan"));
        assertEquals("Plan 3", PlanState.markdown("", "plain", null, 1).displayLabel(3, "Plan"));
    }

    @Test
    void markdownHeadingRules() {
        assertEquals("Title", PlanState.markdownHeading("  ## Title\n"));
        assertNull(PlanState.markdownHeading("#NoSpace"));
        assertNull(PlanState.markdownHeading("####### seven"));
        assertNull(PlanState.markdownHeading("plain text"));
        assertNull(PlanState.markdownHeading(null));
    }

    @Test
    void bestKeyPrefersLatestInProgressThenNonCancelledThenLatest() {
        Map<String, PlanState> plans = new LinkedHashMap<>();
        plans.put("older-active", items("older-active", 1, e("p", "in_progress", "x")));
        plans.put("newer-active", items("newer-active", 5, e("p", "pending", "x")));
        plans.put("newest-done", items("newest-done", 9, e("p", "completed", "x")));
        assertEquals("newer-active", PlanState.bestKey(plans));

        plans.put("newer-active", items("newer-active", 5, e("p", "completed", "x")));
        assertEquals("older-active", PlanState.bestKey(plans),
                "the older plan is still in progress, so it still wins");

        plans.put("older-active", items("older-active", 1, e("p", "completed", "x")));
        assertEquals("newest-done", PlanState.bestKey(plans));

        plans.put("newest-done", items("newest-done", 9, e("p", "cancelled", "x")).markCancelled(10));
        assertEquals("newer-active", PlanState.bestKey(plans),
                "a cancelled newest plan falls back to the latest non-cancelled one");

        Map<String, PlanState> allCancelled = new LinkedHashMap<>();
        allCancelled.put("a", items("a", 1, e("p", "cancelled", "x")));
        allCancelled.put("b", items("b", 2, e("p", "cancelled", "x")));
        assertEquals("b", PlanState.bestKey(allCancelled));
        assertNull(PlanState.bestKey(Map.of()));
    }

    @Test
    void latestKeyLookupsHonorExcludeKey() {
        Map<String, PlanState> plans = new LinkedHashMap<>();
        plans.put("a", items("a", 1, e("p", "pending", "x")));
        plans.put("b", items("b", 3, e("p", "pending", "x")));
        assertEquals("b", PlanState.latestInProgressKey(plans, null));
        assertEquals("a", PlanState.latestInProgressKey(plans, "b"));
        assertEquals("a", PlanState.latestNonCancelledKey(plans, "b"));
    }

    @Test
    void visibleKeyAfterUpdateSelectionRules() {
        PlanState pending = items("upd", 2, e("p", "pending", "x"));
        PlanState completed = items("upd", 2, e("p", "completed", "x"));

        Map<String, PlanState> plans = new LinkedHashMap<>();
        plans.put("upd", pending);
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, null, false, "upd", pending));
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "gone", false, "upd", pending),
                "a visible key no longer held falls back to the updated plan");
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "upd", true, "upd", completed),
                "a user-pinned selection always wins");

        PlanState otherActive = items("other", 3, e("p", "pending", "y"));
        plans.put("other", otherActive);
        assertEquals("other", PlanState.visibleKeyAfterUpdate(plans, "upd", false, "upd", completed),
                "when the visible plan stops progressing, switch to the other active plan");
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "upd", false, "upd", pending));

        plans.put("upd", completed);
        PlanState otherDone = items("other", 3, e("p", "completed", "y"));
        plans.put("other", otherDone);
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "upd", false, "other", otherDone),
                "stay on the current plan while a completed update does not supersede it");
    }

    @Test
    void visibleKeyAfterUpdateSwitchesFromFinishedOrCancelledVisiblePlan() {
        PlanState updPending = items("upd", 5, e("p", "pending", "x"));
        PlanState updDone = items("upd", 5, e("p", "completed", "x"));

        Map<String, PlanState> plans = new LinkedHashMap<>();
        plans.put("upd", updPending);
        plans.put("cur", items("cur", 1, e("p", "completed", "y")));
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "cur", false, "upd", updPending),
                "an in-progress update supersedes a completed visible plan");
        assertEquals("cur", PlanState.visibleKeyAfterUpdate(plans, "cur", false, "upd", updDone),
                "a completed update does not supersede a completed visible plan");

        plans.put("cur", items("cur", 1, e("p", "pending", "y")).markCancelled(2));
        assertEquals("upd", PlanState.visibleKeyAfterUpdate(plans, "cur", false, "upd", updDone),
                "a non-cancelled update supersedes a cancelled visible plan");
    }

    @Test
    void canonicalConstructorRejectsNullKeyAndEntries() {
        assertThrows(NullPointerException.class,
                () -> new PlanState(null, false, false, List.of(), null, null, "sig", 1));
        assertThrows(NullPointerException.class,
                () -> new PlanState("k", false, false, null, null, null, "sig", 1));
    }

    @Test
    void canonicalConstructorCopiesEntries() {
        List<PlanEntry> mutable = new ArrayList<>(List.of(e("p", "pending", "step")));
        PlanState state = new PlanState("k", false, false, mutable, null, null, "sig", 1);
        mutable.clear();

        assertEquals(1, state.entries().size(), "later mutation of the source list must not leak in");
        assertThrows(UnsupportedOperationException.class,
                () -> state.entries().add(e("p", "pending", "other")));
    }
}
