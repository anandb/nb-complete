package github.anandb.netbeans.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Set;
import java.util.prefs.Preferences;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.model.MigrationReport;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.support.PreferenceKeys;

/**
 * Branch tests for {@link PrefsMigration} over a mocked {@link PrefsMigration.Db} seam.
 * Legacy keys use the {@code pmtest} prefix and are removed after each test.
 */
class PrefsMigrationTest {

    private static final String GOOD_MODEL_JSON = "[{\"modelId\":\"m1\",\"name\":\"M\",\"description\":\"d\"}]";

    @AfterEach
    void cleanLegacyKeys() throws Exception {
        Preferences root = prefs();
        for (String key : root.keys()) {
            if (key.contains("pmtest") || key.equals("caveman.enabled")
                    || key.startsWith("session_title_pmtest") || key.startsWith("inputHistory.")) {
                root.remove(key);
            }
        }
        if (root.nodeExists("sessmeta_pmtest")) {
            root.node("sessmeta_pmtest").removeNode();
        }
        root.flush();
    }

    @Test
    void ensureDatabaseFalseReturnsNoneAndTouchesNothing() throws Exception {
        PrefsMigration.Db db = mock(PrefsMigration.Db.class);
        when(db.ensureDatabase()).thenReturn(false);

        MigrationReport report = new PrefsMigration().runPrefsMigration(db);

        assertEquals(MigrationReport.none(), report);
        verify(db, never()).connection();
        verify(db, never()).sessions();
        verify(db, never()).pins();
    }

    @Test
    void alreadyMigratedMarkersSkipEverything() throws Exception {
        FakeDb fake = fakeDb(true);
        prefs().put("pinnedMessages.pmtest1", "[\"m1\"]");

        MigrationReport report = new PrefsMigration().runPrefsMigration(fake.db());

        assertEquals(0, report.migrated());
        verify(fake.pins(), never()).replacePins(any(), anyString(), any());
        verify(fake.sessions(), never()).historyRowCount(any());
    }

    @Test
    void markerFailuresKeepLegacyKeys() throws Exception {
        FakeDb fake = fakeDb(false);
        when(fake.db().connection()).thenThrow(new SQLException("db gone"));
        Preferences root = prefs();
        root.put("caveman.enabled", "true");
        root.put("pinnedMessages.pmtest1", "[\"m1\"]");
        root.put("modelList.pmtest1", GOOD_MODEL_JSON);

        new PrefsMigration().runPrefsMigration(fake.db());

        assertEquals("true", root.get("caveman.enabled", null), "prefs marker failed: nothing may be deleted");
        assertEquals("[\"m1\"]", root.get("pinnedMessages.pmtest1", null), "pinned marker failed: key stays");
        assertEquals(GOOD_MODEL_JSON, root.get("modelList.pmtest1", null), "model marker failed: key stays");
    }

    @Test
    void unparsablePinnedAndModelValuesAreSkippedGoodOnesMigrated() throws Exception {
        FakeDb fake = fakeDb(false);
        Preferences root = prefs();
        root.put("pinnedMessages.pmtestbad", "not-json");
        root.put("pinnedMessages.pmtestgood", "[\"m1\", null]");
        root.put("modelList.pmtestbad", "{bad");
        root.put("modelList.pmtestgood", "[{\"modelId\":\"m1\",\"name\":\"M\",\"description\":\"d\"}, null]");

        MigrationReport report = new PrefsMigration().runPrefsMigration(fake.db());

        assertTrue(report.skipped() >= 2, report.toString());
        assertTrue(report.reasons().stream().anyMatch(r -> r.contains("pinned messages: pmtestbad")), report.reasons().toString());
        assertTrue(report.reasons().stream().anyMatch(r -> r.contains("model list: pmtestbad")), report.reasons().toString());
        assertEquals("not-json", root.get("pinnedMessages.pmtestbad", null), "unparsable pin key is kept");
        assertEquals("{bad", root.get("modelList.pmtestbad", null), "unparsable model key is kept");
        assertEquals(null, root.get("pinnedMessages.pmtestgood", null), "stored pin key is removed");
        assertEquals(null, root.get("modelList.pmtestgood", null), "stored model key is removed");
        verify(fake.pins()).replacePins(any(), eq("pmtestgood"), eq(Set.of("m1")));
        verify(fake.pins()).replaceModels(any(), eq("pmtestgood"), any());
    }

    @Test
    void pinnedAndModelWriteFailuresKeepKeys() throws Exception {
        FakeDb fake = fakeDb(false);
        doThrow(new SQLException("readonly")).when(fake.pins()).replacePins(any(), anyString(), any());
        doThrow(new SQLException("readonly")).when(fake.pins()).replaceModels(any(), anyString(), any());
        Preferences root = prefs();
        root.put("pinnedMessages.pmtest1", "[\"m1\"]");
        root.put("modelList.pmtest1", GOOD_MODEL_JSON);

        MigrationReport report = new PrefsMigration().runPrefsMigration(fake.db());

        assertEquals("[\"m1\"]", root.get("pinnedMessages.pmtest1", null));
        assertEquals(GOOD_MODEL_JSON, root.get("modelList.pmtest1", null));
        assertTrue(report.reasons().stream().anyMatch(r -> r.contains("pmtest1")), report.reasons().toString());
    }

    @Test
    void legacyMetadataBadJsonKeepsBucketAndFoldAppliesToGoodRow() throws Exception {
        FakeDb fake = fakeDb(false);
        Preferences root = prefs();
        Preferences node = root.node("sessmeta_pmtest");
        node.put("good1", "{\"title\":null,\"usage\":null,\"hidden\":false,\"cwd\":null}");
        node.put("bad1", "{bad");
        node.flush();
        root.put("session_title_good1", "Folded");
        root.flush();

        MigrationReport report = new PrefsMigration().runPrefsMigration(fake.db());

        assertTrue(root.nodeExists("sessmeta_pmtest"), "a bucket with an unparsable entry must be kept");
        assertTrue(report.reasons().stream().anyMatch(r -> r.contains("sessmeta_pmtest/bad1")), report.reasons().toString());
        ArgumentCaptor<SessionMetadata> captor = ArgumentCaptor.forClass(SessionMetadata.class);
        verify(fake.sessions()).upsertSessionMeta(any(), eq("pmtest"), eq("good1"), captor.capture(), eq(1L));
        assertEquals("Folded", captor.getValue().title());
    }

    @Test
    void historyImportSkippedWhenRowsAlreadyPresent() throws Exception {
        FakeDb fake = fakeDb(false);
        when(fake.sessions().historyRowCount(any())).thenReturn(5L);
        prefs().put("inputHistory.0", "old");

        new PrefsMigration().runPrefsMigration(fake.db());

        assertEquals("old", prefs().get("inputHistory.0", null),
                "existing rows mean a previous import ran; the key must stay");
    }

    @Test
    void historyUnreadablePositionSkippedAndOldestDroppedOverCap() throws Exception {
        FakeDb fake = fakeDb(false);
        Preferences root = prefs();
        root.put("inputHistory.abc", "x");
        int total = SessionStore.INPUT_HISTORY_CAP + 4;
        for (int i = 0; i < total; i++) {
            root.put("inputHistory." + i, "v" + i);
        }
        root.put(PreferenceKeys.INPUT_HISTORY_COUNT, String.valueOf(total));
        root.flush();

        MigrationReport report = new PrefsMigration().runPrefsMigration(fake.db());

        assertEquals("x", root.get("inputHistory.abc", null), "unreadable position key stays");
        assertTrue(report.reasons().stream().anyMatch(r -> r.contains("unreadable position")), report.reasons().toString());
        assertEquals(null, root.get("inputHistory.0", null), "oldest over-cap entries are dropped");
        assertEquals(null, root.get("inputHistory." + (total - 1), null), "newest entry is migrated and removed");
        assertEquals(String.valueOf(total), root.get(PreferenceKeys.INPUT_HISTORY_COUNT, null),
                "count key stays while the unreadable entry is not dropped");
        assertFalse(root.get("inputHistory.abc", null) == null);
    }

    private static Preferences prefs() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
    }

    private record FakeDb(PrefsMigration.Db db, SessionDatasets sessions, PinModelDatasets pins) { }

    private static FakeDb fakeDb(boolean markersMigrated) throws Exception {
        PrefsMigration.Db db = mock(PrefsMigration.Db.class);
        SessionDatasets sessions = mock(SessionDatasets.class);
        PinModelDatasets pins = mock(PinModelDatasets.class);
        when(db.ensureDatabase()).thenReturn(true);
        when(db.sessions()).thenReturn(sessions);
        when(db.sessionDb()).thenReturn(mock(SessionDatasets.Db.class));
        when(db.pins()).thenReturn(pins);
        when(db.pinDb()).thenReturn(mock(PinModelDatasets.Db.class));
        when(sessions.historyRowCount(any())).thenReturn(0L);

        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet results = mock(ResultSet.class);
        when(db.connection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(results);
        when(results.next()).thenReturn(markersMigrated);
        when(results.getString(1)).thenReturn("true");
        return new FakeDb(db, sessions, pins);
    }
}
