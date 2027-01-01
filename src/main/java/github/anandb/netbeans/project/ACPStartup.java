package github.anandb.netbeans.project;

import static org.openide.util.NbBundle.getMessage;

import org.openide.modules.OnStart;
import org.openide.awt.NotificationDisplayer;
import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;
import org.openide.windows.Mode;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.contract.UpdateCheckerControl;
import github.anandb.netbeans.model.MigrationReport;
import github.anandb.netbeans.support.AdminPrefs;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.McpServersStore;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.PreambleTemplateException;
import github.anandb.netbeans.support.PreambleTemplateStore;
import github.anandb.netbeans.support.PreferencesMigrator;
import java.util.logging.Level;
import java.util.prefs.Preferences;
import javax.swing.SwingUtilities;
import org.openide.util.Lookup;
import org.openide.windows.TopComponent;

@OnStart
public class ACPStartup implements Runnable {
    private static final Logger LOG = Logger.from(ACPStartup.class);

    /** Startup work runs off the EDT, serialized on its own processor. */
    private static final RequestProcessor STARTUP_RP = new RequestProcessor("ACP-Startup", 1);

    @Override
    public void run() {
        // @OnStart Runnables execute on the EDT during install/startup. Defer all
        // heavy work (preference migration file I/O, OpenProjects access) to a
        // background thread so plugin installation and IDE startup never block on
        // the EDT (which manifests as a hang/deadlock while installing the plugin).
        STARTUP_RP.post(() -> {
            // Run before any plugin component reads/writes NbPreferences so data
            // left behind in a previous NetBeans user dir is copied over (the built-in
            // IDE migration skips plugin files because the plugin is imported later).
            PreferencesMigrator.migrateIfNeeded();

            // Load the enterprise admin prefs snapshot here, off the EDT, so the
            // first settings read on the EDT never blocks on cluster file I/O.
            AdminPrefs.current();

            // Probe the host's optional inline-image tools once, off the EDT, so the
            // startup card can read the snapshot on the EDT.
            ExternalToolAvailability.detect();

            // Snapshot the values this IDE process starts with, so the Options panel can
            // tell a changed-but-not-applied option from one that is already in effect.
            PluginSettings.refreshEffectiveSnapshot();

            // Runs on this background thread, never the EDT: it reads preferences,
            // writes the database, and leaves the store's data in memory so every
            // later read from the EDT is a memory read.
            migratePreferencesIntoStore();

            // Seed the preamble template in the NetBeans userdir when missing.
            // An existing (possibly customized) copy is always kept; users get a
            // newer bundled template only via Reset Templates in Options.
            try {
                PreambleTemplateStore.installBundledTemplates();
            } catch (PreambleTemplateException ex) {
                LOG.log(Level.WARNING, "Failed to install preamble templates", ex);
            }
            try {
                McpServersStore.preload();
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to load extra MCP servers", ex);
            }

            // The preamble itself is evaluated lazily on first use (the harness is
            // not known at startup until configured) and then cached for the
            // rest of this IDE run; see PreambleTemplateStore.evaluatedPreamble.

            LOG.info("ACP Plugin Startup: Initializing Project Manager...");
            ACPProjectManager.getInstance().start();
            checkVersionAndOpen();
            UpdateCheckerControl ucc = Lookup.getDefault().lookup(UpdateCheckerControl.class);
            if (ucc != null) {
                ucc.start();
            } else {
                LOG.warn("UpdateCheckerControl not found — update checks disabled");
            }
        });
    }

    /**
     * Moves the legacy preference data into the local store and loads it. Runs on
     * a background thread; the store's later reads are memory-only.
     *
     * <p>A migration that could not recover every entry tells the user what was
     * skipped. Nothing here is allowed to fail startup: a missing store or a
     * database that will not open leaves the plugin running with empty datasets.</p>
     */
    private static void migratePreferencesIntoStore() {
        SessionStore store = Lookup.getDefault().lookup(SessionStore.class);
        if (store == null) {
            LOG.warn("SessionStore not found — input history and session metadata will not persist");
            return;
        }
        MigrationReport report;
        try {
            report = store.migrateLegacyPrefs();
        } catch (RuntimeException ex) {
            LOG.log(Level.WARNING, "Preference migration failed; continuing with an empty store", ex);
            return;
        }
        if (report != null && report.hasSkips()) {
            notifySkippedPreferences(report);
        }
    }

    /**
     * One non-modal notification naming what the migration could not recover.
     *
     * <p>Deliberately not a dialog: this is an automatic, non-actionable startup
     * event, and a modal would block the IDE over something the user cannot act
     * on. The skipped entries stay in the preferences for inspection.</p>
     */
    private static void notifySkippedPreferences(MigrationReport report) {
        String message = getMessage(ACPStartup.class, "MSG_PrefsMigrationSkipped",
                report.skipped(), report.total());
        String title = getMessage(ACPStartup.class, "LBL_PrefsMigrationTitle");
        SwingUtilities.invokeLater(() -> NotificationDisplayer.getDefault().notify(
                title, NotificationDisplayer.Priority.LOW.getIcon(), message, null,
                NotificationDisplayer.Priority.LOW));
    }

    /**
     * Records a newly installed or upgraded plugin version and arms the help-button
     * flash only on a first install (no previously recorded version).
     *
     * @return {@code true} when the version changed (install or upgrade), {@code false}
     *         when the same version is already recorded
     */
    static boolean recordVersionChange(Preferences versionPrefs, Preferences flashPrefs, String currentVersion) {
        String lastVersion = versionPrefs.get("lastVersion", "");
        if (currentVersion.equals(lastVersion)) {
            return false;
        }
        boolean firstInstall = lastVersion.isBlank();
        LOG.info("New version detected ({0}), opening Assistant sidebar (docked left)...", currentVersion);
        versionPrefs.put("lastVersion", currentVersion);
        if (firstInstall) {
            flashPrefs.put(PreferenceKeys.HELP_FLASH_PENDING, "true");
        } else {
            flashPrefs.put(PreferenceKeys.HELP_FLASH_PENDING, "false");
        }
        return true;
    }

    private void checkVersionAndOpen() {
        String currentVersion = AgentUtils.getVersion();
        if (recordVersionChange(NbPreferences.forModule(ACPStartup.class),
                NbPreferences.forModule(PreferenceKeys.class), currentVersion)) {
            UpdateCheckerControl ucc = Lookup.getDefault().lookup(UpdateCheckerControl.class);
            if (ucc != null) {
                ucc.onInstallOrUpgrade();
            } else {
                LOG.warn("UpdateCheckerControl not found — install/upgrade schedule skipped");
            }
        }

        // Always open the sidebar on startup
        WindowManager.getDefault().invokeWhenUIReady(() -> {
            // CHECKSTYLE:SUPPRESS: NoFindTopComponent — startup opens BeanBot's own sidebar on EDT
            TopComponent sidebar = WindowManager.getDefault().findTopComponent("AssistantTopComponent");
            if (sidebar != null && !sidebar.isOpened()) {
                Mode explorer = WindowManager.getDefault().findMode("explorer");
                if (explorer != null) {
                    explorer.dockInto(sidebar);
                }
                sidebar.open();
                sidebar.requestActive();
            }
        });
    }
}

