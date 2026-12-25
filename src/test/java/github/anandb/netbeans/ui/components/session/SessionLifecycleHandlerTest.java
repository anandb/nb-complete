package github.anandb.netbeans.ui.components.session;




import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import com.fasterxml.jackson.databind.JsonNode;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.netbeans.api.project.Project;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.components.welcome.McpCardView;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.plan.PlanPanel;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.ProcessService;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Headless regression tests for {@link SessionLifecycleHandler#onSessionListUpdated}.
 * Verifies the session dropdown never renders blank after the show-archived (eye)
 * toggle when the current session is archived.
 */
class SessionLifecycleHandlerTest {

    private static final String SHOW_HIDDEN_KEY = "showHiddenSessions";

    private MockedStatic<PlatformBridge> platformBridgeMock;
    private MockedStatic<ThemeManager> themeManagerMock;
    private MockedStatic<PluginSettings> pluginSettingsMock;

    /** Original raw value of {@link #SHOW_HIDDEN_KEY}; null when unset. Restored in tearDown. */
    private String originalShowHidden;

    /** True once {@link #setUpMocks} has overridden the toggle, so tearDown restores it. */
    private boolean showHiddenPrefTouched;

    private SessionControl sessionControl;
    private ProjectContext projectContext;
    private ChatThreadPanel chatPanel;
    private StatusController statusController;
    private ConfigPanelController configPanelController;
    private PlaceholderTextArea inputArea;
    private UIUtils.WrappingComboBox<SessionItem> sessionDropdown;
    private JButton hideBtn;
    private JButton newSessionBtn;
    private JButton renameSessionBtn;
    private JButton toggleOptionsBtn;
    private PlanPanel planPanel;

    private void setUpMocks(boolean showHidden) {
        // PlanPanel.setEntries reads the current theme; install the headless-safe
        // UIManager so ThemeManager resolves one.
        TestUiUtils.setupTestUIManager();
        // Capture the developer's real value first, then set the toggle through the
        // REAL code path — before any static mock exists. The mock is thread-local,
        // so the EDT runnable in onSessionListUpdated always calls the real
        // PluginSettings.isShowHiddenSessions(), whose cached value is refreshed only
        // asynchronously by its preference listener. Writing the raw NbPreferences key
        // alone therefore raced the EDT read and intermittently filtered every
        // archived session out of the dropdown; setShowHiddenSessions() updates the
        // cache synchronously.
        originalShowHidden = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).get(SHOW_HIDDEN_KEY, null);
        showHiddenPrefTouched = true;
        PluginSettings.setShowHiddenSessions(showHidden);

        platformBridgeMock = mockStatic(PlatformBridge.class);
        themeManagerMock = mockStatic(ThemeManager.class);
        pluginSettingsMock = mockStatic(PluginSettings.class);

        sessionControl = mock(SessionControl.class);
        projectContext = mock(ProjectContext.class);
        chatPanel = mock(ChatThreadPanel.class);
        statusController = mock(StatusController.class);
        configPanelController = mock(ConfigPanelController.class);
        inputArea = mock(PlaceholderTextArea.class);
        sessionDropdown = new UIUtils.WrappingComboBox<>();
        hideBtn = new JButton();
        newSessionBtn = new JButton();
        renameSessionBtn = new JButton();
        toggleOptionsBtn = new JButton();

        when(projectContext.getAllOpenProjects()).thenReturn(new Project[0]);
        // The list auto-selects a session only when the harness can load one.
        when(sessionControl.canLoadSessions()).thenReturn(true);

        platformBridgeMock.when(PlatformBridge::sessionServiceSafe)
                .thenReturn((SessionService) () -> sessionControl);
        platformBridgeMock.when(PlatformBridge::projectContextSafe)
                .thenReturn(projectContext);
        // Unstubbed statics return null under the mock; keep the real fallbacks so
        // the preference store and UpdateDispatcher lookup still resolve.
        platformBridgeMock.when(PlatformBridge::prefStoreSafe).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::sessionControl).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::processControl).thenCallRealMethod();
        platformBridgeMock.when(() -> PlatformBridge.serviceSafe(any()))
                .thenCallRealMethod();
        themeManagerMock.when(() -> ThemeManager.getIcon(anyString(), anyInt()))
                .thenReturn(null);
        // PlanPanel.setEntries needs a real theme under the static mock.
        themeManagerMock.when(ThemeManager::getCurrentTheme).thenCallRealMethod();
        themeManagerMock.when(ThemeManager::getFont).thenCallRealMethod();
        // getCurrentTheme's one-time log line dereferences the monospace font too;
        // without this stub the static mock returns null and the log path NPEs.
        themeManagerMock.when(ThemeManager::getMonospaceFont).thenCallRealMethod();
        pluginSettingsMock.when(PluginSettings::getToolbarIconSize).thenReturn(16);
    }

    @AfterEach
    void tearDown() {
        if (platformBridgeMock != null) platformBridgeMock.close();
        if (themeManagerMock != null) themeManagerMock.close();
        if (pluginSettingsMock != null) pluginSettingsMock.close();
        restoreShowHiddenPref();
    }

    /**
     * Puts the show-archived preference back the way this machine had it.
     * {@code NbPreferences} writes hit the module's real userdir, so without
     * this the test run permanently flips the developer's own setting. Runs after
     * the static mocks are closed, so it goes through the real {@link PluginSettings}
     * and resets the cached value {@code isShowHiddenSessions()} serves.
     */
    private void restoreShowHiddenPref() {
        if (!showHiddenPrefTouched) {
            return;
        }
        PluginSettings.setShowHiddenSessions("true".equals(originalShowHidden));
        if (originalShowHidden == null) {
            NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).remove(SHOW_HIDDEN_KEY);
        }
        originalShowHidden = null;
        showHiddenPrefTouched = false;
    }

    private SessionLifecycleHandler newHandler() {
        Consumer<String> tabNameUpdater = s -> { };
        Consumer<String> cwdLabelUpdater = s -> { };
        Consumer<Boolean> sessionStateHandler = b -> { };
        Consumer<Boolean> optionsPanelToggler = b -> { };
        Runnable pendingUiCleanup = () -> { };
        planPanel = new PlanPanel();
        return new SessionLifecycleHandler(
                chatPanel, sessionDropdown, hideBtn, newSessionBtn, renameSessionBtn,
                configPanelController, inputArea, statusController,
                planPanel,
                c -> { }, tabNameUpdater, cwdLabelUpdater,
                sessionStateHandler, optionsPanelToggler, pendingUiCleanup);
    }

    private Session session(String id, boolean hidden) {
        when(sessionControl.isHidden(id)).thenReturn(hidden);
        return Session.builder().id(id).title("Session " + id).cwd("/tmp/" + id)
                .updatedAt("2026-01-01T00:00:00Z").build();
    }

    private List<Session> sessions(Session... s) {
        List<Session> list = new ArrayList<>();
        Collections.addAll(list, s);
        return list;
    }

    private void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    void anAuthoritativeSseTurnEndClearsTheSessionTurn() {
        setUpMocks(false);
        UpdateDispatcher dispatcher = (update, handler) -> { };
        PlatformBridge bridge = mock(PlatformBridge.class);
        when(bridge.service(UpdateDispatcher.class)).thenReturn(dispatcher);
        platformBridgeMock.when(PlatformBridge::get).thenReturn(bridge);
        SessionLifecycleHandler handler = newHandler();
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(MessageType.end_turn,
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);

        handler.onSessionUpdate(new SessionUpdate(SessionUpdate.JSONRPC_VERSION,
                SessionUpdate.METHOD, new SessionUpdate.Params("s1", data)));

        verify(sessionControl, timeout(2000)).onTurnEnded("s1");
    }

    @Test
    void passiveUpdateDoesNotEnableStopWithoutAnActiveTurn() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        UpdateDispatcher dispatcher = (update, ui) -> ui.displayMessage(ProcessedMessage.createInfo("notice"));
        PlatformBridge bridge = mock(PlatformBridge.class);
        when(bridge.service(UpdateDispatcher.class)).thenReturn(dispatcher);
        platformBridgeMock.when(PlatformBridge::get).thenReturn(bridge);
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionUpdate(new SessionUpdate(SessionUpdate.JSONRPC_VERSION,
                SessionUpdate.METHOD, new SessionUpdate.Params("s1", null)));
        flushEdt();

        verify(chatPanel).addMessage(any(ProcessedMessage.class));
        verify(statusController, never()).updateButtonState(true);
    }

    @Test
    void stopButtonFollowsTurnStateEvents() throws Exception {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();

        handler.onTurnStateChanged(TurnState.RUNNING);
        handler.onTurnStateChanged(TurnState.STOPPING);
        flushEdt();

        verify(statusController).updateButtonState(true);
        verify(statusController).updateButtonState(false);
    }

    @Test
    void anInternalMessageForAnotherSessionDoesNotEnableStop() throws Exception {
        setUpMocks(false);
        stubCurrent("s2");
        when(sessionControl.canStopMessage()).thenReturn(true);
        SessionLifecycleHandler handler = newHandler();

        handler.onInternalMessageSent("s1");
        flushEdt();

        verify(statusController, never()).updateButtonState(true);
    }

    @Test
    void anUntrackedInternalMessageDoesNotEnableStop() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();

        handler.onInternalMessageSent("s1");
        flushEdt();

        verify(statusController, never()).updateButtonState(true);
    }

    @Test
    void aStalePromptCompletionEndsOnlyItsOwnSession() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();
        handler.onUserPromptSent();
        verify(sessionControl).onTurnStarted("s1");

        stubCurrent("s2");
        handler.onTurnStateChanged(TurnState.IDLE);
        handler.onMessageDone();

        verify(sessionControl).onTurnEnded("s1");
        verify(sessionControl, never()).onTurnEnded("s2");
    }

    private void stubCurrent(String currentId) {
        when(sessionControl.getCurrentSessionId()).thenReturn(currentId);
    }

    @Test
    void aSystemNoticeWithoutASessionIdStillRendersOnTheActivePanel() throws Exception {
        // The whole point of a global notice: the update carries no session id, so the
        // render must key on the currently selected panel, not on the update's session.
        setUpMocks(false);
        stubCurrent("some-other-session");
        UpdateDispatcher dispatcher = (update, ui) ->
                ui.onSystemNotice("warning", "Retrying in 5 minutes.");
        PlatformBridge bridge = mock(PlatformBridge.class);
        when(bridge.service(UpdateDispatcher.class)).thenReturn(dispatcher);
        platformBridgeMock.when(PlatformBridge::get).thenReturn(bridge);
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionUpdate(SessionUpdate.syntheticSystemNotice(
                "warning", "Retrying in 5 minutes."));
        flushEdt();

        ArgumentCaptor<ProcessedMessage> bubble = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(chatPanel).addMessage(bubble.capture());
        assertEquals("Retrying in 5 minutes.", bubble.getValue().text());
        assertEquals(MessageType.info, bubble.getValue().messageType(),
                "a warning-level notice stays in the calm info style");
    }

    @Test
    void anErrorLevelSystemNoticeRendersTheErrorBubble() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        UpdateDispatcher dispatcher = (update, ui) -> ui.onSystemNotice("error", "Quota exhausted.");
        PlatformBridge bridge = mock(PlatformBridge.class);
        when(bridge.service(UpdateDispatcher.class)).thenReturn(dispatcher);
        platformBridgeMock.when(PlatformBridge::get).thenReturn(bridge);
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionUpdate(SessionUpdate.syntheticSystemNotice("error", "Quota exhausted."));
        flushEdt();

        ArgumentCaptor<ProcessedMessage> bubble = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(chatPanel).addMessage(bubble.capture());
        assertEquals("Quota exhausted.", bubble.getValue().text());
        assertEquals(MessageType.error_response, bubble.getValue().messageType(),
                "an error-level notice must not hide in the info style");
    }

    @Test
    void showArchivedKeepsArchivedCurrentSessionSelected() throws Exception {
        setUpMocks(true);
        stubCurrent("arch-1");
        List<Session> list = sessions(session("arch-1", true), session("arch-2", true));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals(2, sessionDropdown.getItemCount(), "All archived sessions must be listed");
        assertNotEquals(-1, sessionDropdown.getSelectedIndex(), "Dropdown must not render blank");
        assertNotNull(sessionDropdown.getSelectedItem());
        assertEquals("arch-1",
                ((SessionItem) sessionDropdown.getSelectedItem()).session().id(),
                "Archived current session must stay selected while show-archived is on");
    }

    @Test
    void showArchivedFallbackSelectsArchivedWhenCurrentGone() throws Exception {
        setUpMocks(true);
        stubCurrent(null);
        List<Session> list = sessions(session("arch-1", true), session("arch-2", true));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals(2, sessionDropdown.getItemCount());
        assertNotEquals(-1, sessionDropdown.getSelectedIndex(),
                "Fallback must select an archived session instead of blanking the dropdown");
        verify(sessionControl).loadSession(anyString());
    }

    @Test
    void hideArchivedFallsBackToVisibleSession() throws Exception {
        setUpMocks(false);
        stubCurrent("arch-1");
        List<Session> list = sessions(session("arch-1", true), session("vis-1", false));
        when(sessionControl.getCurrentSessionDirectory()).thenReturn("/tmp");
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals(1, sessionDropdown.getItemCount(), "Hidden sessions must be filtered out");
        assertNotNull(sessionDropdown.getSelectedItem());
        assertEquals("vis-1",
                ((SessionItem) sessionDropdown.getSelectedItem()).session().id(),
                "Hidden current session must fall back to a visible session");
        verify(sessionControl).loadSession("vis-1");
    }

    @Test
    void renameKeepsTheRenamedSessionSelectedAndShowsTheNewTitle() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        List<Session> list = sessions(session("s1", false), session("s2", false));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));
        when(sessionControl.getCustomTitle("s1", "Session s1")).thenReturn("Renamed s1");

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        handler.onSessionRenamed("s1");
        flushEdt();

        assertEquals(2, sessionDropdown.getItemCount(), "Rename must replace the item, not add one");
        assertEquals("Renamed s1", ((SessionItem) sessionDropdown.getSelectedItem()).title(),
                "Closed dropdown must render the new title");
        assertEquals("s1", ((SessionItem) sessionDropdown.getSelectedItem()).session().id(),
                "Rename must keep the renamed session selected");
    }

    @Test
    void failedLoadShowsTheHarnessReasonInTheThread() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionLoadFailed("s1", "Internal error: Could not restore model m1");
        flushEdt();

        ArgumentCaptor<ProcessedMessage> bubble =
                ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(chatPanel).addMessage(bubble.capture());
        assertTrue(bubble.getValue().text().contains("Could not restore model m1"),
                "the bubble must carry the harness's own cause: " + bubble.getValue().text());
        assertEquals(MessageType.info, bubble.getValue().messageType(),
                "a failed load is a calm notice, not the red error bubble");
        verify(chatPanel).setSessionLoading(false);
        verify(statusController).setStatus(eq("STATUS_Error"), anyString());
        // The load is not torn down: only onSessionError does that.
        verify(chatPanel, never()).stopStreaming();
    }

    @Test
    void failedLoadForAnotherSessionDoesNotTouchThisThread() throws Exception {
        setUpMocks(false);
        stubCurrent("s2");
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionLoadFailed("s1", "Internal error");
        flushEdt();

        verify(chatPanel, never()).addMessage(any());
    }

    @Test
    void hideArchivedAllHiddenShowsWelcomeScreen() throws Exception {
        setUpMocks(false);
        stubCurrent("arch-1");
        List<Session> list = sessions(session("arch-1", true));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals(0, sessionDropdown.getItemCount());
        assertEquals(-1, sessionDropdown.getSelectedIndex());
        verify(chatPanel).setSessionList(any(), any(), any(), any());
        // The archived current session must be dropped, not left as a stale id:
        // every later reload path (harness chooser dismiss, reconnect ready-handler,
        // doRestart) would otherwise re-open the archived session while the
        // dropdown — which filters it out — stays empty.
        verify(sessionControl).closeSession();
        verify(statusController).clearContextUsage();
    }

    @Test
    void archivedLastSessionClearsContextMeterWhenNoFallbackExists() throws Exception {
        setUpMocks(false);
        stubCurrent("gone-1");
        when(sessionControl.canLoadSessions()).thenReturn(false);
        List<Session> list = sessions(session("vis-1", false));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        // The current session is no longer listed and no fallback may be loaded,
        // so the handler closes the session and shows the WelcomeScreen.
        verify(sessionControl).closeSession();
        verify(statusController).clearContextUsage();
    }

    @Test
    void archivedCurrentSessionClearsPlanSlideout() throws Exception {
        setUpMocks(false);
        stubCurrent("arch-1");
        List<Session> list = sessions(session("arch-1", true));

        SessionLifecycleHandler handler = newHandler();
        // A plan from the archived session is showing when the archive happens.
        SwingUtilities.invokeAndWait(() -> planPanel.setEntries(List.of(
                new PlanEntry("high", "pending", "Verify extension functionality"))));
        assertTrue(planPanel.isVisible());

        handler.onSessionListUpdated(list);
        flushEdt();

        verify(sessionControl).closeSession();
        assertFalse(planPanel.isVisible(),
                "Plan slideout belongs to the archived session and must close with it");
    }

    @Test
    void internalPromptDoneDoesNotEndTurnWhileUserPromptInFlight() {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();
        handler.onUserPromptSent();
        assertEquals(false, handler.isTurnEnded());

        handler.onInternalMessageDone();
        assertEquals(false, handler.isTurnEnded(),
                "A harness cancels overlapping prompts; preamble done must not Ready the input");
    }

    @Test
    void internalPromptDoneEndsTurnWhenNoUserPrompt() {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();
        handler.onInternalMessageSent();
        handler.onInternalMessageDone();
        assertEquals(true, handler.isTurnEnded());
    }

    /** Builds the wire-faithful {@code SessionUpdate} shape the decoder emits for a type. */
    private SessionUpdate updateOf(MessageType type, String sessionId) {
        return SessionUpdate.syntheticTurnEnd(sessionId, type);
    }

    private static SessionUpdate v2StateUpdate(String sessionId, String state, String stopReason,
                                               JsonNode error) {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.state_update)
                .state(state)
                .stopReason(stopReason)
                .error(error)
                .build();
        return new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, data));
    }

    @Test
    void v2IdleEndsActiveTurnAndFiresCallbackOnce() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();
        AtomicInteger callbacks = new AtomicInteger();
        handler.setOnTurnEndedCallback(() -> {
            callbacks.incrementAndGet();
            return true;
        });
        handler.onUserPromptSent();
        assertFalse(handler.isTurnEnded());

        handler.onSessionUpdate(v2StateUpdate("s1", "idle", "end_turn", null));
        flushEdt();

        assertTrue(handler.isTurnEnded());
        assertEquals(1, callbacks.get());
        verify(sessionControl, times(1)).onTurnEnded("s1");
    }

    @Test
    void v2IdleWithoutActiveTurnIsIgnored() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();
        AtomicInteger callbacks = new AtomicInteger();
        handler.setOnTurnEndedCallback(() -> {
            callbacks.incrementAndGet();
            return true;
        });

        handler.onSessionUpdate(v2StateUpdate("s1", "idle", "end_turn", null));
        flushEdt();

        assertFalse(handler.isTurnEnded(), "an initial or repeated idle is not a turn end");
        assertEquals(0, callbacks.get());
        verify(sessionControl, never()).onTurnEnded(anyString());
        verify(chatPanel, never()).addMessage(any(ProcessedMessage.class));
    }

    @Test
    void v2IdleErrorShowsErrorBubbleAndEndsTurn() throws Exception {
        setUpMocks(false);
        stubCurrent("s1");
        SessionLifecycleHandler handler = newHandler();
        handler.onUserPromptSent();

        handler.onSessionUpdate(v2StateUpdate("s1", "idle", "error",
                toJsonNode(obj("message", "boom"))));
        flushEdt();

        ArgumentCaptor<ProcessedMessage> drawn = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(chatPanel).addMessage(drawn.capture());
        assertEquals(MessageType.error_response, drawn.getValue().messageType());
        assertTrue(drawn.getValue().text().contains("boom"),
                "error bubble must carry the v2 error message: " + drawn.getValue().text());
        assertTrue(handler.isTurnEnded());
    }

    @Test
    void availableCommandsUpdateDoesNotEndTurnWhileUserPromptInFlight() throws Exception {
        // The documented goose wedge: available_commands_update arrives at turn START;
        // flipping turnEnded here lets the next prompt bypass the queue guard, hits goose
        // with a second session/prompt while one is in flight, and wedges the session.
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();
        handler.onUserPromptSent();

        handler.onSessionUpdate(updateOf(MessageType.available_commands_update, "goose-sess-1"));
        flushEdt();

        assertEquals(false, handler.isTurnEnded(),
            "available_commands_update is turn-START, never turn-end");
    }

    @Test
    void syntheticRespondingFinishedEndsTurnAndFiresCallback() throws Exception {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();
        AtomicInteger callbacks = new AtomicInteger();
        handler.setOnTurnEndedCallback(() -> {
            callbacks.incrementAndGet();
            return true;
        });
        handler.onUserPromptSent();
        assertEquals(false, handler.isTurnEnded());

        // Synthetic textual turn-end, exactly as SessionUpdateDecoder produces it.
        handler.onSessionUpdate(updateOf(MessageType.responding_finished, "goose-sess-1"));
        flushEdt();

        assertEquals(true, handler.isTurnEnded(), "responding_finished is the authoritative SSE turn-end");
        assertEquals(1, callbacks.get(), "turn-end callback must fire once");
    }

    @Test
    void preambleStartedMarksStartupCardForCurrentSession() throws Exception {
        setUpMocks(false);
        stubCurrent("sess-1");
        StartupInfoBubble card = mock(StartupInfoBubble.class);
        when(chatPanel.startupCard()).thenReturn(card);
        SessionLifecycleHandler handler = newHandler();

        handler.onPreambleStarted("sess-1");
        flushEdt();

        verify(card).markPromptSent();
        verify(chatPanel, never()).addMessage(any(ProcessedMessage.class));
    }

    @Test
    void mcpStatusAndPreambleShareStartupCardAndSettleOnDone() throws Exception {
        setUpMocks(false);
        stubCurrent("sess-1");
        StartupInfoBubble card = mock(StartupInfoBubble.class);
        when(chatPanel.startupCard()).thenReturn(card);
        SessionLifecycleHandler handler = newHandler();

        handler.onMcpServersStatus(new McpSessionStatus("sess-1", List.of(), false, false, false, 0));
        handler.onPreambleStarted("sess-1");
        handler.onPreambleDone();
        flushEdt();

        verify(card).setMcp(any(McpCardView.class));
        verify(card).markPromptSent();
        verify(chatPanel).settleStartupCard();
        verify(chatPanel, never()).addMessage(any(ProcessedMessage.class));
    }

    @Test
    void preambleAndMcpStatusDroppedWhenUserSwitchedSessions() throws Exception {
        setUpMocks(false);
        stubCurrent("sess-2");
        SessionLifecycleHandler handler = newHandler();

        handler.onMcpServersStatus(new McpSessionStatus("sess-1", List.of(), false, false, false, 0));
        handler.onPreambleStarted("sess-1");
        flushEdt();

        verify(chatPanel, never()).startupCard();
        verify(chatPanel, never()).addMessage(any(ProcessedMessage.class));
    }

    @Test
    void startupRestoresLastViewedSessionEvenWhenNotFirstInDropdown() throws Exception {
        setUpMocks(false);
        stubCurrent(null);
        when(sessionControl.getLastViewedSessionId()).thenReturn("s2");
        List<Session> list = sessions(session("s1", false), session("s2", false), session("s3", false));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals("s2", ((SessionItem) sessionDropdown.getSelectedItem()).session().id(),
                "startup must restore the persisted last viewed session");
        verify(sessionControl).loadSession("s2");
    }

    @Test
    void startupFallsBackToFirstVisibleWhenLastViewedIsHiddenOrMissing() throws Exception {
        setUpMocks(false);
        stubCurrent(null);
        when(sessionControl.getLastViewedSessionId()).thenReturn("arch-last");
        List<Session> list = sessions(session("vis-1", false), session("arch-last", true));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();

        assertEquals("vis-1", ((SessionItem) sessionDropdown.getSelectedItem()).session().id(),
                "hidden last viewed session must fall back to the first visible session");
        verify(sessionControl).loadSession("vis-1");
    }

    @Test
    void startupDoesNotLoopOnFailedLastViewedSession() throws Exception {
        setUpMocks(false);
        stubCurrent(null);
        when(sessionControl.getLastViewedSessionId()).thenReturn("s2");
        List<Session> list = sessions(session("s1", false), session("s2", false));
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionListUpdated(list);
        flushEdt();
        verify(sessionControl).loadSession("s2");

        // Second refresh after s2 failed to load (currentId still null): must skip s2 and try s1.
        handler.onSessionListUpdated(list);
        flushEdt();
        verify(sessionControl).loadSession("s1");
    }

    @Test
    void switchToSessionCacheHitRestoresBubblesBeforeActivatingSession() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(3L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s2");
        when(chatPanel.hasCachedThread("s1", 3L)).thenReturn(true);
        when(chatPanel.restoreCachedThread("s1", 3L)).thenReturn(true);
        when(sessionControl.canActivateCachedSession("s1")).thenReturn(true);
        when(sessionControl.activateCachedSession("s1")).thenReturn(true);
        when(sessionControl.isTurnActive()).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertTrue(handler.switchToSession("s1"));

        var order = inOrder(chatPanel, sessionControl);
        order.verify(chatPanel).cacheCurrentThread(3L);
        order.verify(chatPanel).restoreCachedThread("s1", 3L);
        order.verify(sessionControl).activateCachedSession("s1");
        verify(sessionControl, never()).loadSession("s1");
    }

    @Test
    void switchToSessionDoesNotCacheOutgoingWhenTurnIsActive() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(1L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 1L)).thenReturn(false);
        when(sessionControl.isTurnActive()).thenReturn(true);
        when(sessionControl.loadSession("s2")).thenReturn(true);

        SessionLifecycleHandler handler = newHandler();
        assertTrue(handler.switchToSession("s2"));

        verify(chatPanel).evictCachedThread("s1");
        verify(chatPanel, never()).cacheCurrentThread(1L);
        verify(sessionControl).loadSession("s2");
    }

    @Test
    void switchToSessionCacheMissDoesNotStashOutgoingWhenLoadRejected() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(1L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 1L)).thenReturn(false);
        when(sessionControl.isTurnActive()).thenReturn(false);
        when(sessionControl.loadSession("s2")).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertFalse(handler.switchToSession("s2"));

        verify(chatPanel, never()).cacheCurrentThread(1L);
        verify(chatPanel, never()).evictCachedThread("s1");
    }

    @Test
    void switchToSessionRollsBackUiWhenCachedActivationAndFallbackLoadDecline() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(2L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 2L)).thenReturn(true);
        when(chatPanel.cacheCurrentThread(2L)).thenReturn(true);
        when(chatPanel.restoreCachedThread("s2", 2L)).thenReturn(true);
        when(chatPanel.restoreCachedThread("s1", 2L)).thenReturn(true);
        when(sessionControl.canActivateCachedSession("s2")).thenReturn(true);
        when(sessionControl.activateCachedSession("s2")).thenReturn(false);
        when(sessionControl.loadSession("s2")).thenReturn(false);
        when(sessionControl.isTurnActive()).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertFalse(handler.switchToSession("s2"));

        var order = inOrder(chatPanel, sessionControl);
        order.verify(chatPanel).cacheCurrentThread(2L);
        order.verify(chatPanel).restoreCachedThread("s2", 2L);
        order.verify(sessionControl).activateCachedSession("s2");
        order.verify(sessionControl).loadSession("s2");
        order.verify(chatPanel).restoreCachedThread("s1", 2L);
    }

    @Test
    void switchToSessionDoesNotDoubleStashWhenCachedRestoreExpires() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(2L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 2L)).thenReturn(true);
        when(chatPanel.cacheCurrentThread(2L)).thenReturn(true);
        when(chatPanel.restoreCachedThread("s2", 2L)).thenReturn(false);
        when(sessionControl.canActivateCachedSession("s2")).thenReturn(true);
        when(sessionControl.loadSession("s2")).thenReturn(true);
        when(sessionControl.isTurnActive()).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertTrue(handler.switchToSession("s2"));

        verify(chatPanel, times(1)).cacheCurrentThread(2L);
        verify(sessionControl).loadSession("s2");
    }

    @Test
    void onSessionLoadedClearsHandledOutgoingSessionIdForLaterDirectStart() throws Exception {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(1L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 1L)).thenReturn(false);
        when(sessionControl.loadSession("s2")).thenReturn(true);
        when(sessionControl.isTurnActive()).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertTrue(handler.switchToSession("s2"));
        // Simulate a resume that fires onSessionLoaded without onSessionStarted.
        handler.onSessionLoaded("s2", List.of(), false);
        flushEdt();

        // Later, an external onSessionStarted while viewing s1 must still stash s1.
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        handler.onSessionStarted("s3");
        flushEdt();

        verify(chatPanel, times(2)).cacheCurrentThread(1L);
    }

    @Test
    void onSessionStartedEvictsTargetAndDoesNotRecacheReloadedSameSession() throws Exception {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(1L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionStarted("s1");
        flushEdt();

        verify(chatPanel).evictCachedThread("s1");
        verify(chatPanel, never()).cacheCurrentThread(1L);
        verify(chatPanel).clearMessages();
    }

    @Test
    void onServerRestartedFlushesChatThreadCache() throws Exception {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();

        handler.onServerRestarted();
        flushEdt();

        verify(chatPanel).clearCachedThreads();
    }

    @Test
    void onSessionEvictedRemovesEntryFromChatThreadCache() throws Exception {
        setUpMocks(false);
        SessionLifecycleHandler handler = newHandler();

        handler.onSessionEvicted("s1");
        flushEdt();

        verify(chatPanel).evictCachedThread("s1");
    }

    @Test
    void onSessionStartedEvictsOutgoingWhenSessionControlTurnIsActive() throws Exception {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(1L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(sessionControl.isTurnActive()).thenReturn(true);

        SessionLifecycleHandler handler = newHandler();
        handler.onSessionStarted("s2");
        flushEdt();

        verify(chatPanel).evictCachedThread("s1");
        verify(chatPanel).evictCachedThread("s2");
        verify(chatPanel, never()).cacheCurrentThread(1L);
    }

    @Test
    void switchToSessionRollbackClearsPanelBeforeRelabellingWhenOutgoingNotStashed() {
        setUpMocks(false);
        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.serverGeneration()).thenReturn(2L);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        when(chatPanel.getCurrentSessionId()).thenReturn("s1");
        when(chatPanel.hasCachedThread("s2", 2L)).thenReturn(true);
        // Outgoing thread could not be stashed (e.g. empty or queued message).
        when(chatPanel.cacheCurrentThread(2L)).thenReturn(false);
        when(chatPanel.restoreCachedThread("s2", 2L)).thenReturn(true);
        when(sessionControl.canActivateCachedSession("s2")).thenReturn(true);
        when(sessionControl.activateCachedSession("s2")).thenReturn(false);
        when(sessionControl.loadSession("s2")).thenReturn(false);
        when(sessionControl.isTurnActive()).thenReturn(false);

        SessionLifecycleHandler handler = newHandler();
        assertFalse(handler.switchToSession("s2"));

        var order = inOrder(chatPanel);
        order.verify(chatPanel).restoreCachedThread("s2", 2L);
        order.verify(chatPanel).clearMessages();
        order.verify(chatPanel).setSessionId("s1");
    }

    @Test
    void cachedRestoreFailureHandlerFallsBackToFullLoadForActiveSession() {
        setUpMocks(false);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Consumer<String>> handlerCaptor =
                org.mockito.ArgumentCaptor.forClass(Consumer.class);

        newHandler();
        verify(chatPanel).setCachedRestoreFailureHandler(handlerCaptor.capture());

        when(chatPanel.getCurrentSessionId()).thenReturn("s2");
        handlerCaptor.getValue().accept("s2");
        verify(sessionControl).loadSession("s2");

        // Stale failure for another session must be ignored.
        handlerCaptor.getValue().accept("s1");
        verify(sessionControl, never()).loadSession("s1");
    }

}
