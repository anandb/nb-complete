package github.anandb.netbeans.ui.components.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.Preferences;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.netbeans.api.project.Project;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.rendering.ThemeManager;

class CoverageFilterTest {

    /** Stand-in for the friend-only {@code CoverageProvider} interface. */
    interface FakeProvider {
        List<?> getResults();

        boolean isEnabled();
    }

    private static final class FakeFileObject {

        private final String path;

        private FakeFileObject(String path) {
            this.path = path;
        }

        public String getPath() {
            return path;
        }
    }

    private static final class FakeSummary {

        private final String displayName;
        private final FakeFileObject file;

        private FakeSummary(String displayName) {
            this(displayName, null);
        }

        private FakeSummary(String displayName, String filePath) {
            this.displayName = displayName;
            this.file = filePath == null ? null : new FakeFileObject(filePath);
        }

        public String getDisplayName() {
            return displayName;
        }

        public FakeFileObject getFile() {
            return file;
        }
    }

    private static final class FakeDelegate implements FakeProvider {

        private final List<?> results;

        private FakeDelegate(List<?> results) {
            this.results = results;
        }

        @Override
        public List<?> getResults() {
            return results;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }
    }

    @AfterEach
    void clearFilter() {
        PluginSettings.setCoverageFilterText("");
        PluginSettings.setCoverageFilterEnabled(true);
    }

    private static List<String> names(List<?> summaries) {
        return summaries.stream()
                .map(s -> ((FakeSummary) s).getDisplayName())
                .toList();
    }

    @Test
    void filterResultsIsCaseSensitiveContainsOnDisplayName() {
        List<FakeSummary> results = List.of(
                new FakeSummary("github.a.Foo"),
                new FakeSummary("github.a.FooBar"),
                new FakeSummary("github.b.Bar"),
                new FakeSummary(null));

        assertEquals(List.of("github.a.Foo", "github.a.FooBar"),
                names(FilteringCoverageProvider.filterResults(results, "github.a.F")));
        assertEquals(List.of(), FilteringCoverageProvider.filterResults(results, "GITHUB.A.F"),
                "filtering is case sensitive");
        assertEquals(4, FilteringCoverageProvider.filterResults(results, "").size());
        assertEquals(4, FilteringCoverageProvider.filterResults(results, null).size());
        assertNull(FilteringCoverageProvider.filterResults(null, "x"));
    }

    @Test
    void filterResultsUsesRegexFindOnNameOrFilePath() {
        List<FakeSummary> results = List.of(
                new FakeSummary("github.a.Foo", "src/github/a/Foo.java"),
                new FakeSummary("github.b.Bar", "src/github/b/Bar.java"),
                new FakeSummary("PhpController.php", "src/Controller/PhpController.php"),
                new FakeSummary("weird.[x", null));

        assertEquals(List.of("github.a.Foo"),
                names(FilteringCoverageProvider.filterResults(results, "github\\.a\\.F.*")));
        assertEquals(List.of("github.a.Foo"),
                names(FilteringCoverageProvider.filterResults(results, "^github\\.a\\.Foo$")));
        assertEquals(List.of("PhpController.php"),
                names(FilteringCoverageProvider.filterResults(results, "src/Controller")),
                "the file path is matched when the display name is only a basename");
        assertEquals(List.of("weird.[x"),
                names(FilteringCoverageProvider.filterResults(results, "[")),
                "an invalid regex falls back to a literal match");
    }

    @Test
    void proxyDelegatesEverythingExceptFilteredResults() {
        FakeDelegate delegate = new FakeDelegate(List.of(
                new FakeSummary("github.a.Foo"), new FakeSummary("github.b.Bar")));
        FakeProvider provider = (FakeProvider) FilteringCoverageProvider.wrap(
                delegate, FakeProvider.class, () -> "github.a.F");

        assertEquals(List.of("github.a.Foo"), names(provider.getResults()));
        assertTrue(provider.isEnabled());
    }

    @Test
    void applyToProjectsSkipsNullAndFailingProviders() {
        Project withProvider = mock(Project.class);
        Project withoutProvider = mock(Project.class);
        Project failing = mock(Project.class);
        FakeDelegate delegate = new FakeDelegate(List.of(
                new FakeSummary("github.a.Foo"), new FakeSummary("github.b.Bar")));
        AtomicReference<Object> refreshedProvider = new AtomicReference<>();
        PluginSettings.setCoverageFilterText("github.a");

        int applied = CoverageFilterAction.applyToProjects(
                Arrays.asList(withProvider, withoutProvider, failing, null),
                project -> {
                    if (project == withProvider) {
                        return delegate;
                    }
                    if (project == failing) {
                        throw new IllegalStateException("lookup boom");
                    }
                    return null;
                },
                FakeProvider.class,
                (project, provider) -> refreshedProvider.set(provider));

        assertEquals(1, applied);
        FakeProvider captured = (FakeProvider) refreshedProvider.get();
        assertEquals(List.of("github.a.Foo"), names(captured.getResults()),
                "the refresher receives a provider whose results are already filtered");
    }

    @Test
    void toolbarButtonIconReflectsPersistedFilter() throws Exception {
        CoverageFilterAction action = new CoverageFilterAction();
        int size = PluginSettings.getToolbarIconSize();
        Icon inactive = ThemeManager.getIcon(CoverageFilterAction.INACTIVE_ICON, size);
        Icon active = ThemeManager.getIcon(CoverageFilterAction.ACTIVE_ICON, size);

        CoverageFilterAction.ToolbarButton button = new CoverageFilterAction.ToolbarButton(action);
        assertSame(inactive, button.getIcon());
        assertTrue(button.isVisible());

        PluginSettings.setCoverageFilterText("github.a");
        fireFilterPreferenceChanged(button);
        assertSame(active, button.getIcon());
        assertNotSame(inactive, button.getIcon());
        assertSame(active, action.getValue(Action.SMALL_ICON));

        PluginSettings.setCoverageFilterText("");
        fireFilterPreferenceChanged(button);
        assertSame(inactive, button.getIcon());
    }

    private static void fireFilterPreferenceChanged(CoverageFilterAction.ToolbarButton button) throws Exception {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        button.preferenceChanged(new PreferenceChangeEvent(prefs, PreferenceKeys.COVERAGE_FILTER_TEXT, null));
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    void toolbarButtonHidesWhenFeatureIsDisabled() throws Exception {
        PluginSettings.setCoverageFilterEnabled(false);
        CoverageFilterAction action = new CoverageFilterAction();
        CoverageFilterAction.ToolbarButton button = new CoverageFilterAction.ToolbarButton(action);

        assertFalse(button.isVisible(), "the toolbar button must hide while the feature is off");
        assertFalse(button.isEnabled());

        PluginSettings.setCoverageFilterEnabled(true);
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        button.preferenceChanged(new PreferenceChangeEvent(prefs, PreferenceKeys.ACTIONS_COVERAGE_FILTER, null));
        SwingUtilities.invokeAndWait(() -> { });
        assertTrue(button.isVisible());
        assertTrue(button.isEnabled());
    }

    @Test
    void applyToProjectsIgnoresSavedFilterWhenFeatureIsDisabled() {
        Project withProvider = mock(Project.class);
        FakeDelegate delegate = new FakeDelegate(List.of(
                new FakeSummary("github.a.Foo"), new FakeSummary("github.b.Bar")));
        AtomicReference<Object> refreshedProvider = new AtomicReference<>();
        PluginSettings.setCoverageFilterText("github.a");
        PluginSettings.setCoverageFilterEnabled(false);

        int applied = CoverageFilterAction.applyToProjects(
                List.of(withProvider), project -> delegate, FakeProvider.class,
                (project, provider) -> refreshedProvider.set(provider));

        assertEquals(1, applied);
        assertEquals(2, names(((FakeProvider) refreshedProvider.get()).getResults()).size(),
                "a disabled coverage filter must not filter the report");
    }

    @Test
    void persistedFilterRoundTripsThroughPluginSettings() {
        PluginSettings.setCoverageFilterText("github.a.Foo");
        assertEquals("github.a.Foo", PluginSettings.getCoverageFilterText());
        PluginSettings.setCoverageFilterText(null);
        assertEquals("", PluginSettings.getCoverageFilterText());
    }
}
