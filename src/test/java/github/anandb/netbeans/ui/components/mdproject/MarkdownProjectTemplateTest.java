package github.anandb.netbeans.ui.components.mdproject;





import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.beans.PropertyVetoException;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileSystem;
import org.openide.filesystems.FileUtil;
import org.openide.filesystems.MultiFileSystem;
import org.openide.filesystems.XMLFileSystem;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.platform.PrefStore;

/**
 * Verifies that the New Project wizard entry for Markdown Projects is served purely from the
 * dynamic {@link MarkdownProjectLayer}, toggles at runtime without writing to the writable config
 * layer, cleans up legacy userdir residue without {@code *_hidden} mask files, and vanishes
 * completely on plugin unload/uninstall.
 */
class MarkdownProjectTemplateTest {

    private boolean original;
    private FileSystem writableFs;
    private XMLFileSystem dynamicXmlFs;
    private MultiFileSystem configFs;
    private MarkdownProjectLayer layer;

    @BeforeEach
    void setUp() {
        original = PluginSettings.isMarkdownProjectEnabled();
        writableFs = FileUtil.createMemoryFileSystem();
        dynamicXmlFs = new XMLFileSystem();
        configFs = new MultiFileSystem(writableFs, dynamicXmlFs);
        layer = MarkdownProjectLayer.find();
        assertNotNull(layer, "MarkdownProjectLayer must be registered as a Repository.LayerProvider");
        MarkdownProjectLayer.setRefreshForTest(this::syncDynamicXml);
        MarkdownProjectTemplate.setConfigRootForTest(configFs::getRoot);
        MarkdownProjectTemplate.setCacheClearForTest(null);
        layer.setActive(false);
        syncDynamicXml();
    }

    @AfterEach
    void tearDown() {
        MarkdownProjectTemplate.registerListener(mock(PrefStore.class));
        PluginSettings.setMarkdownProjectEnabled(original);
        layer.setActive(false);
        MarkdownProjectLayer.setRefreshForTest(null);
        MarkdownProjectTemplate.setConfigRootForTest(null);
        MarkdownProjectTemplate.setCacheClearForTest(null);
    }

    @Test
    void simulatedUninstallLeavesZeroWritableLayerResidue() throws Exception {
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();

        assertNotNull(entry(), "wizard entry must be mounted while enabled");
        FileObject writableRoot = writableFs.getRoot();
        assertNull(writableRoot.getFileObject(MarkdownProjectTemplate.CATEGORY),
                "dynamic layer must never create files in the writable user config layer");
        assertNoHiddenMasks(writableRoot);

        // Simulate plugin disable/uninstall: unload the LayerProvider without toggling the setting.
        layer.setActive(false);

        assertTrue(PluginSettings.isMarkdownProjectEnabled(),
                "uninstall leaves the user preference untouched");
        assertNull(entry(), "wizard entry must disappear when LayerProvider unloads");
        assertNull(configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY),
                "category folder must disappear when LayerProvider unloads");
        assertNull(writableRoot.getFileObject(MarkdownProjectTemplate.CATEGORY),
                "no residue may exist in the writable config layer");
        assertNoHiddenMasks(writableRoot);
    }

    @Test
    void entryIsRemovedWhileTheTypeIsDisabled() {
        PluginSettings.setMarkdownProjectEnabled(false);
        MarkdownProjectTemplate.apply();

        assertNull(entry(), "a disabled project type must not offer a wizard entry");
        FileObject category = configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY);
        assertTrue(category == null || category.getChildren().length == 0,
                "an empty category must not linger in the wizard");
    }

    @Test
    void entryIsRestoredWithTheAttributesTheWizardNeeds() {
        PluginSettings.setMarkdownProjectEnabled(false);
        MarkdownProjectTemplate.apply();
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();

        FileObject category = configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY);
        assertNotNull(category, "the category folder must be mounted");
        assertEquals(NbBundle.getMessage(UIBundle.class, "LBL_ProjectCategory"),
                category.getAttribute("displayName"));
        assertEquals(9900, category.getAttribute("position"));

        FileObject entry = entry();
        assertNotNull(entry, "the wizard entry must be back");
        assertTrue(entry.getAttribute("instantiatingIterator") instanceof MdProjectWizardIterator,
                "the wizard needs a live iterator instance");
        assertEquals(Boolean.TRUE, entry.getAttribute("template"));
        assertEquals(NbBundle.getMessage(MdProjectWizardIterator.class, "LBL_WizardName"),
                entry.getAttribute("displayName"));
        assertEquals("github/anandb/netbeans/ui/icons/mdproject.svg",
                entry.getAttribute("iconBase"));
        assertTrue(entry.getAttribute("templateWizardURL") instanceof URL);
    }

    @Test
    void legacyWritableLayerEntryWithoutIteratorIsDeletedAndReplacedByDynamicLayer() throws Exception {
        // Simulate an upgraded userdir with a legacy (even half-written) writable-layer entry.
        FileObject legacyFolder = FileUtil.createFolder(
                writableFs.getRoot(), MarkdownProjectTemplate.CATEGORY);
        legacyFolder.setAttribute("displayName", "Legacy Category");
        FileObject legacyEntry = legacyFolder.createData(MarkdownProjectTemplate.ENTRY);
        legacyEntry.setAttribute("legacyMarker", Boolean.TRUE);

        FileObject writableRoot = writableFs.getRoot();
        assertNotNull(writableRoot.getFileObject(
                MarkdownProjectTemplate.CATEGORY + "/" + MarkdownProjectTemplate.ENTRY));

        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();

        assertNull(writableRoot.getFileObject(MarkdownProjectTemplate.CATEGORY),
                "legacy writable-layer folder and entry must be physically deleted");
        assertNoHiddenMasks(writableRoot);

        FileObject mounted = entry();
        assertNotNull(mounted, "dynamic layer entry must be active after cleanup");
        assertTrue(mounted.getAttribute("instantiatingIterator") instanceof MdProjectWizardIterator);
        assertNull(mounted.getAttribute("legacyMarker"),
                "legacy writable attributes must not shadow the dynamic layer");

        // Unloading the dynamic layer afterwards proves nothing lingers in config/.
        layer.setActive(false);
        assertNull(configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY));
    }

    @Test
    void legacyCleanupPreservesOtherUserFilesInCategory() throws Exception {
        FileObject legacyFolder = FileUtil.createFolder(
                writableFs.getRoot(), MarkdownProjectTemplate.CATEGORY);
        legacyFolder.createData(MarkdownProjectTemplate.ENTRY);
        legacyFolder.createData("other-template.instance");

        PluginSettings.setMarkdownProjectEnabled(false);
        MarkdownProjectTemplate.apply();

        FileObject writableRoot = writableFs.getRoot();
        assertNull(writableRoot.getFileObject(
                MarkdownProjectTemplate.CATEGORY + "/" + MarkdownProjectTemplate.ENTRY),
                "our legacy .instance file must be deleted");
        assertNotNull(writableRoot.getFileObject(
                MarkdownProjectTemplate.CATEGORY + "/other-template.instance"),
                "other files in the category folder must be preserved");
        assertNoHiddenMasks(writableRoot);
    }

    @Test
    void theNonProjectCacheIsClearedOnEachTransition() {
        AtomicInteger clears = new AtomicInteger();
        MarkdownProjectTemplate.setCacheClearForTest(clears::incrementAndGet);

        PluginSettings.setMarkdownProjectEnabled(false);
        MarkdownProjectTemplate.apply();
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();

        assertTrue(clears.get() >= 2, "both toggle directions must invalidate the cache");
    }

    @Test
    void refreshFailureLogsWarningAndRecoversOnNextApply() {
        MarkdownProjectLayer.setRefreshForTest(() -> {
            throw new IllegalStateException("simulated refresh failure");
        });
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();

        assertFalse(layer.isActive(), "failed refresh must roll back active state so retry works");

        MarkdownProjectLayer.setRefreshForTest(this::syncDynamicXml);
        MarkdownProjectTemplate.apply();

        assertTrue(layer.isActive());
        assertNotNull(entry());
    }

    @Test
    void listenerRegistrationIsIdempotentForSamePrefStore() {
        PrefStore mockStore = mock(PrefStore.class);
        MarkdownProjectTemplate.registerListener(mockStore);
        MarkdownProjectTemplate.registerListener(mockStore);

        verify(mockStore, times(1)).addChangeListener(any());
    }

    @Test
    void applyFromEdtDispatchesOffEdt() throws Exception {
        AtomicBoolean ranOffEdt = new AtomicBoolean();
        MarkdownProjectTemplate.setCacheClearForTest(
                () -> ranOffEdt.set(!SwingUtilities.isEventDispatchThread()));

        PluginSettings.setMarkdownProjectEnabled(true);
        SwingUtilities.invokeAndWait(MarkdownProjectTemplate::apply);
        MarkdownProjectTemplate.LAYER_EDITS.post(() -> {
            // Drain single-thread queue after EDT-posted applyNow.
        }).waitFinished();

        assertTrue(ranOffEdt.get(), "applyNow must execute on LAYER_EDITS off the EDT");
        assertNotNull(entry());
    }

    private void syncDynamicXml() {
        List<URL> urls = new ArrayList<>();
        layer.registerLayers(urls);
        try {
            dynamicXmlFs.setXmlUrls(urls.toArray(URL[]::new));
        } catch (IOException | PropertyVetoException ex) {
            throw new IllegalStateException("Failed to sync XMLFileSystem for test", ex);
        }
    }

    private FileObject entry() {
        return configFs.getRoot().getFileObject(
                MarkdownProjectTemplate.CATEGORY + "/" + MarkdownProjectTemplate.ENTRY);
    }

    private static void assertNoHiddenMasks(FileObject writableRoot) {
        assertNull(writableRoot.getFileObject("Templates_hidden"));
        assertNull(writableRoot.getFileObject("Templates/Project_hidden"));
        FileObject projectFolder = writableRoot.getFileObject("Templates/Project");
        if (projectFolder != null) {
            for (FileObject child : projectFolder.getChildren()) {
                assertFalse(child.getNameExt().endsWith("_hidden"),
                        "unexpected _hidden mask in Templates/Project: " + child.getPath());
            }
        }
    }

    @Test
    void stoppingTheModuleRemovesTheTemplateFromTheUserLayer() {
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();
        assertNotNull(entry(), "the enabled type must register the wizard entry");

        new MarkdownProjectTemplateCleanup().run();

        assertNull(entry(), "a stopped module must not leave a template the wizard tries to load");
        assertNull(configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY),
                "the category folder must not linger once the module stops");
    }

    @Test
    void stoppingTheModuleIsSafeWithoutATemplate() {
        PluginSettings.setMarkdownProjectEnabled(false);
        MarkdownProjectTemplate.apply();
        assertNull(entry());

        new MarkdownProjectTemplateCleanup().run();

        assertNull(entry());
    }

    @Test
    void stoppingTheModuleKeepsAnotherTemplateInTheCategory() throws Exception {
        PluginSettings.setMarkdownProjectEnabled(true);
        MarkdownProjectTemplate.apply();
        FileObject folder = configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY);
        assertNotNull(folder);
        FileObject other = folder.createData("someone-else.instance");
        try {
            new MarkdownProjectTemplateCleanup().run();

            assertNull(entry(), "our entry must be gone");
            assertNotNull(configFs.getRoot().getFileObject(MarkdownProjectTemplate.CATEGORY + "/someone-else.instance"),
                    "another template in the category must stay");
        } finally {
            other.delete();
        }
    }
}
