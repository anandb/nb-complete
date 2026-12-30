package github.anandb.netbeans.manager;

import static org.openide.util.NbBundle.getMessage;

import org.apache.commons.lang3.exception.ExceptionUtils;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.StringReader;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.prefs.Preferences;
import java.util.function.Supplier;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;
import org.openide.util.lookup.ServiceProvider;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.contract.UpdateCheckerControl;
import github.anandb.netbeans.contract.UpdateCheckerControl.ReleaseNotesResult;
import github.anandb.netbeans.contract.UpdateCheckerControl.ReleaseNotesStatus;
import github.anandb.netbeans.contract.UpdateCheckerControl.UpdateCheckResult;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.AppLinks;
import github.anandb.netbeans.support.BrowserUtils;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.ReleaseNotesExtractor;
import github.anandb.netbeans.pattern.OfferableVersionPattern;
import github.anandb.netbeans.support.PreferenceKeys;

@ServiceProvider(service = UpdateCheckerControl.class)
public class UpdateCheckerService implements UpdateCheckerControl {
    private static final Logger LOG = Logger.from(UpdateCheckerService.class);

    interface UpdateUi {
        void whenReady(Runnable action);

        Object notify(NotifyDescriptor descriptor);

        void openUrl(String url);
    }

    private static final UpdateUi DEFAULT_UI = new UpdateUi() {
        @Override
        public void whenReady(Runnable action) {
            WindowManager.getDefault().invokeWhenUIReady(action);
        }

        @Override
        public Object notify(NotifyDescriptor descriptor) {
            return DialogDisplayer.getDefault().notify(descriptor);
        }

        @Override
        public void openUrl(String url) {
            BrowserUtils.openOrCopyUrl(url, null, null);
        }
    };

    // HTTP_CLIENT removed to prevent capturing ProxySelector at class load time

    /** Delay before the first update check after IDE startup. */
    private static final long FIRST_CHECK_DELAY_MS = 60_000L;

    /** Daemon request processor for the update-check loop. */
    private static final RequestProcessor RP =
            new RequestProcessor("ACP-UpdateChecker", 1, true);

    /**
     * Versions the update channel may offer: a numeric core with no qualifier, or the
     * same core with an explicit {@code -RELEASE} / {@code .RELEASE}. Milestones
     * ({@code -M1}), release candidates, snapshots and any other qualifier are skipped.
     */

    private volatile boolean running;

    /**
     * Single sliding task for the check loop. It is rescheduled, never re-created,
     * so {@link #cancel()} always cancels the one pending run and a repeated
     * {@code scheduleNext} coalesces instead of queueing extra cycles.
     */
    private final RequestProcessor.Task checkCycleTask = RP.create(this::runCheckCycle);
    private final Supplier<UpdateCheckResult> updateCheck;
    private final Supplier<String> currentVersion;
    private final UpdateUi updateUi;
    private final HttpClient httpClient;
    private CompletableFuture<UpdateCheckResult> manualCheckInFlight;

    public UpdateCheckerService() {
        this(null, DEFAULT_UI, null);
    }

    UpdateCheckerService(Supplier<UpdateCheckResult> updateCheck) {
        this(updateCheck, DEFAULT_UI, null);
    }

    UpdateCheckerService(Supplier<UpdateCheckResult> updateCheck, UpdateUi updateUi) {
        this(updateCheck, updateUi, null);
    }

    UpdateCheckerService(Supplier<UpdateCheckResult> updateCheck, UpdateUi updateUi,
            HttpClient httpClient) {
        this(updateCheck, updateUi, httpClient, AgentUtils::getVersion);
    }

    UpdateCheckerService(Supplier<UpdateCheckResult> updateCheck, UpdateUi updateUi,
            HttpClient httpClient, Supplier<String> currentVersion) {
        this.updateCheck = updateCheck == null ? this::checkForUpdates : updateCheck;
        this.updateUi = updateUi;
        this.httpClient = httpClient;
        this.currentVersion = currentVersion;
    }

    /**
     * Called when the plugin is installed or upgraded.
     * If a future check is already scheduled, keeps it. Otherwise reschedules
     * with a random 16-24h window and triggers an immediate update check.
     */
    @Override
    public void onInstallOrUpgrade() {
        long stored = prefs().getLong(PreferenceKeys.NEXT_UPDATE_CHECK_TIME, 0L);
        if (stored > System.currentTimeMillis()) {
            LOG.info("Plugin installed/upgraded. Next update check already scheduled for: {0}", new Date(stored));
            return;
        }
        // Past-due or first install — check immediately; next time will be randomized
        prefs().putLong(PreferenceKeys.NEXT_UPDATE_CHECK_TIME, System.currentTimeMillis());
        LOG.info("Plugin installed/upgraded. Scheduling immediate update check.");
    }

    /**
     * Starts the background daemon task on the {@link RequestProcessor}.
     * Safe to call multiple times — subsequent calls are no-ops.
     * Does NOT run an immediate check — respects the stored schedule
     * from the previous cycle (or from {@link #onInstallOrUpgrade()}).
     */
    @Override
    public synchronized void start() {
        if (running && !checkCycleTask.isFinished()) {
            return;
        }
        running = true;
        checkCycleTask.schedule(0);
        LOG.info("UpdateCheckerService daemon task submitted.");
    }

    /** Cancels the running update-check loop, if any. */
    public synchronized void cancel() {
        running = false;
        checkCycleTask.cancel();
    }

    @Override
    public CompletableFuture<ReleaseNotesResult> fetchMissingReleaseNotes() {
        return CompletableFuture.supplyAsync(this::fetchMissingReleaseNotesSync, RP);
    }

    ReleaseNotesResult fetchMissingReleaseNotesSync() {
        String installed = currentVersion.get();
        if (isUpdateFetchBlocked()) {
            return new ReleaseNotesResult(ReleaseNotesStatus.CHECK_FAILED, installed, null, "");
        }
        String updateUrl = AppLinks.updateUrl();
        String latestVersion;
        try {
            HttpResponse<String> response = httpGet(updateUrl);
            if (response.statusCode() != 200) {
                LOG.fine("No update manifest at {0} (HTTP {1})", updateUrl, response.statusCode());
                return new ReleaseNotesResult(ReleaseNotesStatus.CHECK_FAILED, installed, null, "");
            }
            latestVersion = parseLatestVersion(response.body());
            if (latestVersion == null) {
                LOG.fine("Update metadata at {0} carries no release or latest version", updateUrl);
                return new ReleaseNotesResult(ReleaseNotesStatus.CHECK_FAILED, installed, null, "");
            }
        } catch (Exception e) {
            LOG.fine("Latest release lookup skipped: {0}", ExceptionUtils.getMessage(e));
            return new ReleaseNotesResult(ReleaseNotesStatus.CHECK_FAILED, installed, null, "");
        }

        if (!isNewerVersion(latestVersion, installed)) {
            return new ReleaseNotesResult(ReleaseNotesStatus.UP_TO_DATE, installed, latestVersion, "");
        }

        String changelogUrl = AppLinks.rawChangelogUrl();
        try {
            HttpResponse<String> response = httpGet(changelogUrl);
            if (response.statusCode() != 200) {
                LOG.fine("No changelog at {0} (HTTP {1})", changelogUrl, response.statusCode());
                return new ReleaseNotesResult(ReleaseNotesStatus.NOTES_UNAVAILABLE, installed, latestVersion, "");
            }
            String notes = ReleaseNotesExtractor.extractBetween(response.body(), installed, latestVersion);
            if (notes.isBlank()) {
                LOG.fine("No changelog sections found between {0} and {1}", installed, latestVersion);
                return new ReleaseNotesResult(ReleaseNotesStatus.NOTES_UNAVAILABLE, installed, latestVersion, "");
            }
            return new ReleaseNotesResult(ReleaseNotesStatus.NOTES_AVAILABLE, installed, latestVersion, notes);
        } catch (Exception e) {
            LOG.fine("Release notes fetch skipped: {0}", ExceptionUtils.getMessage(e));
            return new ReleaseNotesResult(ReleaseNotesStatus.NOTES_UNAVAILABLE, installed, latestVersion, "");
        }
    }

    private HttpResponse<String> httpGet(String url) throws Exception {
        String ua = String.format(
            "Mozilla/5.0 (compatible; %s %s; NetBeans %s; Java %s) BeanBot/%s",
            System.getProperty("os.name", "unknown"),
            System.getProperty("os.arch", "unknown"),
            System.getProperty("netbeans.version", "unknown"),
            System.getProperty("java.version", "unknown"),
            currentVersion.get()
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", ua)
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();

        HttpClient client = httpClient == null ? HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .proxy(ProxySelector.getDefault())
                .build() : httpClient;

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /**
     * True when an admin lock forces update checks off. A purely user-disabled
     * preference does not block manual checks; an admin-locked one does.
     */
    private static boolean isUpdateFetchBlocked() {
        return PluginSettings.isLocked(PreferenceKeys.CHECK_FOR_UPDATES)
                && !PluginSettings.isCheckForUpdates();
    }

    /** Runs a manual check independently of the background schedule and setting. */
    @Override
    public synchronized CompletableFuture<UpdateCheckResult> checkNow() {
        if (isUpdateFetchBlocked()) {
            return CompletableFuture.completedFuture(UpdateCheckResult.CHECK_FAILED);
        }
        if (manualCheckInFlight != null && !manualCheckInFlight.isDone()) {
            return manualCheckInFlight;
        }
        CompletableFuture<UpdateCheckResult> future = new CompletableFuture<>();
        manualCheckInFlight = future;
        RP.post(() -> {
            try {
                future.complete(updateCheck.get());
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    // -----------------------------------------------------------------------
    // Internal
    // -----------------------------------------------------------------------

    private static Preferences prefs() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
    }

    private void runCheckCycle() {
        if (!running) return;
        try {
            Preferences prefs = prefs();
            long now = System.currentTimeMillis();
            long timeOfExecution = prefs.getLong(PreferenceKeys.NEXT_UPDATE_CHECK_TIME, 0L);

            // If not initialized, set first check 1 minute from now.
            if (timeOfExecution == 0L) {
                timeOfExecution = now + FIRST_CHECK_DELAY_MS;
                prefs.putLong(PreferenceKeys.NEXT_UPDATE_CHECK_TIME, timeOfExecution);
            }

            if (now >= timeOfExecution) {
                long interval = getRandomIntervalMillis();
                // Compute next time of execution BEFORE the update check
                long nextTime = System.currentTimeMillis() + interval;
                prefs.putLong(PreferenceKeys.NEXT_UPDATE_CHECK_TIME, nextTime);

                boolean checkEnabled = PluginSettings.isCheckForUpdates();

                if (checkEnabled) {
                    try {
                        LOG.info("Checking for updates...");
                        updateCheck.get();
                    } catch (Exception e) {
                        LOG.log(Level.WARNING, "Error checking for updates: {0}", ExceptionUtils.getMessage(e), e);
                    }
                } else {
                    LOG.fine("Update check is disabled in settings. Skipping update check.");
                }

                scheduleNext(interval);
            } else {
                long delay = timeOfExecution - now;
                scheduleNext(delay > 0 ? delay : 1000L);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Unexpected error in update checker cycle: {0}", e);
            scheduleNext(60000L);
        }
    }

    private synchronized void scheduleNext(long delayMillis) {
        if (running) {
            checkCycleTask.schedule((int) Math.min(delayMillis, (long) Integer.MAX_VALUE));
        }
    }

    UpdateCheckResult checkForUpdates() {
        String updateUrl = AppLinks.updateUrl();
        LOG.fine("Checking for updates from {0}", updateUrl);

        try {
            HttpResponse<String> response = httpGet(updateUrl);
            if (response.statusCode() != 200) {
                // A missing manifest is not an error — a fork or a self-hosted
                // deployment may not publish one at all. Stay silent.
                LOG.fine("No update manifest at {0} (HTTP {1})", updateUrl, response.statusCode());
                return UpdateCheckResult.CHECK_FAILED;
            }

            String body = response.body();
            String latestVersion = parseLatestVersion(body);
            if (latestVersion == null) {
                LOG.fine("Update metadata at {0} carries no release or latest version", updateUrl);
                return UpdateCheckResult.CHECK_FAILED;
            }

            String currentVersionStr = currentVersion.get();

            if (isNewerVersion(latestVersion, currentVersionStr)) {
                String skipped = prefs().get(PreferenceKeys.SKIPPED_UPDATE_VERSION, "");
                if (latestVersion.equals(skipped)) {
                    LOG.info("Update v{0} skipped by user preference, not prompting.", latestVersion);
                    return UpdateCheckResult.UPDATE_SKIPPED;
                } else {
                    LOG.info("New update found: {0} (current: {1}).",
                            new Object[]{latestVersion, currentVersionStr});

                    showNotification(latestVersion,
                            AppLinks.nbmDownloadUrl(latestVersion),
                            AppLinks.changelogUrl());
                    return UpdateCheckResult.UPDATE_AVAILABLE;
                }
            } else {
                LOG.info("Already on the latest version: {0}", currentVersionStr);
                return UpdateCheckResult.NO_UPDATE;
            }
        } catch (Exception e) {
            // Best effort: an offline machine, an unreachable host or a malformed
            // manifest must not surface anywhere.
            LOG.fine("Update check skipped: {0}", ExceptionUtils.getMessage(e));
            return UpdateCheckResult.CHECK_FAILED;
        }
    }

    /**
     * Extracts the newest offerable version from a Maven {@code maven-metadata.xml}. A
     * non-empty offerable {@code <release>} wins; otherwise the highest offerable
     * {@code <version>} entry, and {@code <latest>} only as a last resort. Only a plain
     * numeric version or one qualified with {@code -RELEASE} is offered: milestones
     * ({@code -M1}, {@code -M12}), release candidates, snapshots and anything else with
     * a suffix are skipped, because the release channel publishes them ahead of the
     * version they are cutting.
     * DTDs and external entities are disabled, so a malformed or hostile document
     * can neither expand entities nor make the parser fetch anything.
     *
     * @param xml metadata document
     * @return the version, or {@code null} when the document is blank, malformed,
     *         or carries no offerable version
     */
    static String parseLatestVersion(String xml) {
        if (xml == null || xml.isBlank()) {
            return null;
        }
        try {
            XMLInputFactory factory = XMLInputFactory.newFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
            try {
                String release = null;
                String latest = null;
                List<String> versions = new ArrayList<>();
                String element = null;
                StringBuilder text = new StringBuilder();
                while (reader.hasNext()) {
                    switch (reader.next()) {
                        case XMLStreamConstants.START_ELEMENT -> {
                            element = reader.getLocalName();
                            text.setLength(0);
                        }
                        case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA ->
                                text.append(reader.getText());
                        case XMLStreamConstants.END_ELEMENT -> {
                            String value = text.toString().trim();
                            if ("release".equals(element)) {
                                release = value;
                            } else if ("latest".equals(element)) {
                                latest = value;
                            } else if ("version".equals(element) && !value.isEmpty()) {
                                versions.add(value);
                            }
                            element = null;
                        }
                        default -> {
                            // comments, processing instructions, whitespace — ignored
                        }
                    }
                }
                if (isOfferableVersion(release)) {
                    return release.trim();
                }
                String newest = newestOfferableVersion(versions);
                if (newest != null) {
                    return newest;
                }
                return isOfferableVersion(latest) ? latest.trim() : null;
            } finally {
                reader.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * True when {@code version} is a plain numeric version or carries an explicit
     * {@code -RELEASE} qualifier, i.e. something the update channel may offer.
     */
    static boolean isOfferableVersion(String version) {
        return OfferableVersionPattern.matches(version);
    }

    /** Highest offerable version in {@code versions}, or {@code null} when there is none. */
    static String newestOfferableVersion(List<String> versions) {
        String best = null;
        for (String version : versions) {
            if (!isOfferableVersion(version)) {
                continue;
            }
            String candidate = version.trim();
            if (best == null) {
                best = candidate;
                continue;
            }
            try {
                if (compareVersions(candidate, best) > 0) {
                    best = candidate;
                }
            } catch (IllegalArgumentException e) {
                LOG.fine("Skipping unparseable version in metadata: {0}", candidate);
            }
        }
        return best;
    }

    static boolean isNewerVersion(String latestVersionStr, String currentVersionStr) {
        return ReleaseNotesExtractor.isNewerVersion(latestVersionStr, currentVersionStr);
    }

    private static int compareVersions(String left, String right) {
        return ReleaseNotesExtractor.compareVersions(left, right);
    }

    private void showNotification(String latestVersion, String downloadUrl, String notesUrl) {
        // Only show the message box once the IDE is fully loaded — showing it
        // during startup would cancel/close the dialog. The scheduling of the
        // check cycle can happen anytime; it's the dialog that must wait.
        updateUi.whenReady(() -> {
            String remindBtn = msg("BTN_RemindMeLater");
            String skipBtn = msg("BTN_SkipThisVersion");
            String notesBtn = msg("BTN_ViewReleaseNotes");

            String body = getMessage(UpdateCheckerService.class,
                    "MSG_UpdateAvailableBody", latestVersion, currentVersion.get());

            JPanel panel = buildNotificationPanel(body, downloadUrl);

            List<String> options = new ArrayList<>(List.of(notesBtn, remindBtn, skipBtn));
            NotifyDescriptor nd = new NotifyDescriptor(
                    panel,
                    msg("TITLE_UpdateAvailable"),
                    NotifyDescriptor.DEFAULT_OPTION,
                    NotifyDescriptor.INFORMATION_MESSAGE,
                    options.toArray(Object[]::new),
                    remindBtn
            );
            Object result = updateUi.notify(nd);
            if (skipBtn.equals(result)) {
                prefs().put(PreferenceKeys.SKIPPED_UPDATE_VERSION, latestVersion);
            } else if (notesBtn.equals(result)) {
                updateUi.openUrl(notesUrl);
            }
            // Remind me later — just dismiss, the next cycle prompts again
        });
    }

    private JPanel buildNotificationPanel(String body, String downloadUrl) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);

        String htmlBody = "<html>" + escapeHtml(body).replace("\n", "<br>") + "</html>";
        JLabel bodyLabel = new JLabel(htmlBody);
        bodyLabel.setAlignmentX(JLabel.LEFT_ALIGNMENT);
        panel.add(bodyLabel);

        panel.add(Box.createVerticalStrut(10));

        String escapedUrl = escapeHtml(downloadUrl);
        JLabel linkLabel = new JLabel(
                "<html>" + escapeHtml(msg("LNK_DownloadPrompt"))
                        + "<br><a href=\"" + escapedUrl + "\">" + escapedUrl + "</a></html>");
        linkLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        linkLabel.setAlignmentX(JLabel.LEFT_ALIGNMENT);
        linkLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                updateUi.openUrl(downloadUrl);
            }
        });
        panel.add(linkLabel);

        panel.add(Box.createVerticalStrut(10));

        JLabel installLabel = new JLabel(
                "<html><body style='width: 490px'>"
                        + escapeHtml(msg("MSG_UpdateAvailableInstall")) + "</body></html>");
        installLabel.setAlignmentX(JLabel.LEFT_ALIGNMENT);
        panel.add(installLabel);

        return panel;
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String msg(String key) {
        return getMessage(UpdateCheckerService.class, key);
    }

    long getRandomIntervalMillis() {
        long min = 16L * 60 * 60 * 1000;
        long max = 24L * 60 * 60 * 1000;
        return ThreadLocalRandom.current().nextLong(min, max + 1);
    }
}
