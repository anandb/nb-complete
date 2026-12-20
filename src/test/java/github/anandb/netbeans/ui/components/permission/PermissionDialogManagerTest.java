package github.anandb.netbeans.ui.components.permission;



import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import github.anandb.netbeans.support.PermissionAutoAllow;

import javax.swing.SwingUtilities;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.components.miniassistant.MiniAssistantDialog;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.platform.SessionService;

class PermissionDialogManagerTest {

    private static final JsonNode EMPTY_PARAMS = toJsonNode(obj());
    private static final String TEST_SESSION = "test-session";

    /** Test double that records showRequest calls instead of rendering UI. */
    private static final class PermissionPanelSpy {
        final List<ShowRequestCall> calls = new ArrayList<>();
        final List<ElicitationRequest> elicitations = new ArrayList<>();

        void showRequest(String prompt, JsonNode options,
                CompletableFuture<String> response, JsonNode toolCall) {
            calls.add(new ShowRequestCall(prompt, options, response, toolCall));
        }

        void showElicitation(ElicitationRequest request,
                CompletableFuture<ElicitationOutcome> response) {
            elicitations.add(request);
        }

        int showRequestCount() { return calls.size(); }

        int elicitationCount() { return elicitations.size(); }

        record ShowRequestCall(String prompt, JsonNode options,
                CompletableFuture<String> response, JsonNode toolCall) {}
    }

    /** Minimal ChatThreadPanel test double. */
    private static final class ChatPanelSpy {
        final List<String> results = new ArrayList<>();
        final List<Boolean> allowedList = new ArrayList<>();

        final List<String> optionIds = new ArrayList<>();

        void addPermissionResult(String statusText, boolean allowed) {
            addPermissionResult(statusText, allowed, null);
        }

        void addPermissionResult(String statusText, boolean allowed, String optionId) {
            results.add(statusText);
            allowedList.add(allowed);
            optionIds.add(optionId);
        }
    }

    private ChatPanelSpy chatPanel;
    private PermissionPanelSpy permissionPanel;
    private PermissionRequestPanel permissionPanelMock;
    private PermissionDialogManager manager;
    private Queue<PermissionDialogManager.PendingRequest> requestQueue;
    private Method processNextRequestMethod;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        chatPanel = new ChatPanelSpy();
        permissionPanel = new PermissionPanelSpy();

        // Create manager with mocked SessionControl
        SessionControl sessionControl = mock(SessionControl.class);
        when(sessionControl.getCurrentSessionId()).thenReturn(TEST_SESSION);
        when(sessionControl.isDescendantOfCurrent(anyString())).thenReturn(false);
        when(sessionControl.getCustomTitle(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));

        SessionService sessionService = () -> sessionControl;

        // Use reflection to create manager without calling the constructor
        // that initializes sessionService from PlatformBridge
        ChatThreadPanel chatPanelMock = mock(ChatThreadPanel.class);
        doAnswer(inv -> {
            chatPanel.addPermissionResult(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            return null;
        }).when(chatPanelMock).addPermissionResult(anyString(), anyBoolean(), any());

        manager = new PermissionDialogManager(chatPanelMock, createPanelMock(), () -> { });
        // Override the sessionService field
        Field svcField = PermissionDialogManager.class.getDeclaredField("sessionService");
        svcField.setAccessible(true);
        svcField.set(manager, sessionService);

        Field queueField = PermissionDialogManager.class.getDeclaredField("requestQueue");
        queueField.setAccessible(true);
        requestQueue = (Queue<PermissionDialogManager.PendingRequest>) queueField.get(manager);

        processNextRequestMethod = PermissionDialogManager.class
                .getDeclaredMethod("processNextRequest");
        processNextRequestMethod.setAccessible(true);
    }

    @AfterEach
    void disableBreakMode() {
        PermissionAutoAllow.setEnabled(false);
    }

    @Test
    void buzzPermissionPanelUsesInjectedActivateCallback() {
        AtomicBoolean activated = new AtomicBoolean(false);
        PermissionDialogManager withCallback = new PermissionDialogManager(
                mock(ChatThreadPanel.class), permissionPanelMock, () -> activated.set(true));

        withCallback.buzzPermissionPanel();

        assertTrue(activated.get());
    }

    // ===================================================================
    // Break mode (auto-allow)
    // ===================================================================

    @Test
    void testBreakModeAutoAllowsWithoutShowingPanel() throws Exception {
        PermissionAutoAllow.setEnabled(true);
        JsonNode params = toJsonNode(obj("options", arr(
                obj("optionId", "allow_always").put("name", "Always").put("kind", "allow_always"),
                obj("optionId", "allow_once").put("name", "Allow once").put("kind", "allow_once"))));

        CompletableFuture<String> response = new CompletableFuture<>();
        onEDT(() -> manager.handlePermissionRequest(TEST_SESSION, params, response, () -> {}));

        assertEquals("allow_once", response.get(5, TimeUnit.SECONDS));
        assertEquals(0, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
        assertEquals(List.of("Allow once"), chatPanel.results);
        assertEquals(List.of(true), chatPanel.allowedList);
        assertEquals(List.of("allow_once"), chatPanel.optionIds);
    }

    @Test
    void testBreakModeRejectsWhenNoAllowOptionExists() throws Exception {
        PermissionAutoAllow.setEnabled(true);
        JsonNode params = toJsonNode(obj("options", arr(
                obj("optionId", "reject").put("name", "Reject").put("kind", "reject"))));

        CompletableFuture<String> response = new CompletableFuture<>();
        onEDT(() -> manager.handlePermissionRequest(TEST_SESSION, params, response, () -> {}));

        assertEquals("reject", response.get(5, TimeUnit.SECONDS));
        assertEquals(0, permissionPanel.showRequestCount());
        assertTrue(requestQueue.isEmpty());
        assertTrue(chatPanel.results.isEmpty());
    }

    /** Options row with a narrow allow-once option and a wider always option. */
    private static JsonNode allowOnceOptions() {
        return toJsonNode(arr(
                obj("optionId", "allow_always").put("name", "Always").put("kind", "allow_always"),
                obj("optionId", "allow_once").put("name", "Allow once").put("kind", "allow_once")));
    }

    @Test
    void testArmedBreakModeAnswersQueuedRequestWithoutShowingIt() throws Exception {
        JsonNode options = allowOnceOptions();
        CompletableFuture<String> queued = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("queued", queued, options, () -> {}));

        // Armed after the request was queued but before it was surfaced.
        PermissionAutoAllow.setEnabled(true);
        processNextOnEDT();

        assertEquals("allow_once", queued.get(5, TimeUnit.SECONDS));
        assertEquals(0, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
        assertEquals(List.of("Allow once"), chatPanel.results);
        assertEquals(List.of(true), chatPanel.allowedList);
        assertEquals(List.of("allow_once"), chatPanel.optionIds);
    }

    @Test
    void testArmedBreakModeDrainsWholeQueueInsteadOfPromptingEach() throws Exception {
        JsonNode options = allowOnceOptions();
        CompletableFuture<String> r1 = new CompletableFuture<>();
        CompletableFuture<String> r2 = new CompletableFuture<>();
        CompletableFuture<String> r3 = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", r1, options, () -> {}));
        requestQueue.offer(buildShowTask("r2", r2, options, () -> {}));
        requestQueue.offer(buildShowTask("r3", r3, options, () -> {}));

        PermissionAutoAllow.setEnabled(true);
        processNextOnEDT();

        assertEquals("allow_once", r1.get(5, TimeUnit.SECONDS));
        assertEquals("allow_once", r2.get(5, TimeUnit.SECONDS));
        assertEquals("allow_once", r3.get(5, TimeUnit.SECONDS));
        assertEquals(0, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
        assertEquals(List.of("Allow once", "Allow once", "Allow once"), chatPanel.results);
    }

    @Test
    void testArmingBreakModeAnswersShownRequestAndQueuedOnes() throws Exception {
        JsonNode options = allowOnceOptions();
        CompletableFuture<String> showing = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", showing, options, () -> {}));
        processNextOnEDT();
        assertEquals(1, permissionPanel.showRequestCount());

        CompletableFuture<String> queued = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r2", queued, options, () -> {}));

        // The real panel completes the future from answerActive(); mirror that here.
        doAnswer(inv -> {
            if (!showing.isDone()) {
                showing.complete(inv.getArgument(0));
            }
            return null;
        }).when(permissionPanelMock).answerActive(anyString());

        PermissionAutoAllow.setEnabled(true);
        onEDT(() -> manager.autoAllowPendingRequests());
        onEDT(() -> {}); // Flush the invokeLater that drains the queue

        assertEquals("allow_once", showing.get(5, TimeUnit.SECONDS));
        assertEquals("allow_once", queued.get(5, TimeUnit.SECONDS));
        assertEquals(1, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
        assertEquals(List.of("Allow once", "Allow once"), chatPanel.results);
    }

    /** Creates a PermissionRequestPanel mock that delegates to our spy. */
    @SuppressWarnings("unchecked")
    private PermissionRequestPanel createPanelMock() {
        PermissionRequestPanel panel = mock(PermissionRequestPanel.class);
        doAnswer(inv -> {
            permissionPanel.showRequest(
                    inv.getArgument(0), inv.getArgument(1),
                    inv.getArgument(2), inv.getArgument(3));
            return null;
        }).when(panel).showRequest(anyString(), any(), any(), any());
        doAnswer(inv -> {
            permissionPanel.showElicitation(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(panel).showElicitation(any(), any());
        permissionPanelMock = panel;
        return panel;
    }

    // ===================================================================
    // Elicitation
    // ===================================================================

    private static ElicitationRequest elicitationRequest(String sessionId) {
        ElicitationProperty choice = new ElicitationProperty("choice",
                PropertyType.SINGLE_SELECT, "Choice", null, true, null,
                List.of(new EnumOption("v0", "Option 0", null)),
                null, null, null, null, null, null, null, null);
        Map<String, ElicitationProperty> properties = new LinkedHashMap<>();
        properties.put("choice", choice);
        return new ElicitationRequest("form", sessionId, null, null, "Pick one",
                new ElicitationSchema("Title", null, List.of("choice"), properties));
    }

    private static ElicitationRequest urlElicitationRequest() {
        return ElicitationRequest.url(TEST_SESSION, null, "12", "github-oauth-001",
                "https://agent.example.com/connect", "Please authorize access");
    }

    @Test
    void testBreakModeDoesNotAutoAnswerUrlElicitation() throws Exception {
        PermissionAutoAllow.setEnabled(true);
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEDT(() -> manager.handleElicitationRequest(
                urlElicitationRequest(), response, () -> {}));

        assertEquals(1, permissionPanel.elicitationCount(),
                "opening a link is the user's decision; break mode must never take it");
        assertFalse(response.isDone());
    }

    @Test
    void testBreakModeDoesNotAutoAnswerElicitation() throws Exception {
        PermissionAutoAllow.setEnabled(true);
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEDT(() -> manager.handleElicitationRequest(
                elicitationRequest(TEST_SESSION), response, () -> {}));

        assertEquals(1, permissionPanel.elicitationCount(),
                "a form asks for information; break mode must never answer it");
        assertFalse(response.isDone());
    }

    @Test
    void testOpenMiniAssistantShowsTheFormWithoutStealingFocus() throws Exception {
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();
        onEDT(() -> {
            try (MockedStatic<MiniAssistantDialog> miniStatic = mockStatic(MiniAssistantDialog.class)) {
                MiniAssistantDialog mini = mock(MiniAssistantDialog.class);
                when(mini.isShowing()).thenReturn(true);
                miniStatic.when(MiniAssistantDialog::getInstanceIfCreated).thenReturn(mini);

                AtomicBoolean activated = new AtomicBoolean(false);
                manager.handleElicitationRequest(elicitationRequest(TEST_SESSION), response,
                        () -> activated.set(true));

                verify(mini).showElicitation(any(), same(response));
                assertEquals(1, permissionPanel.elicitationCount(),
                        "the sidebar panel is populated as well, so both surfaces stay in sync");
                assertFalse(activated.get(), "the form is already in front, in the mini window");
            }
        });
    }

    @Test
    void testHiddenMiniAssistantStillActivatesTheSidebar() throws Exception {
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();
        onEDT(() -> {
            try (MockedStatic<MiniAssistantDialog> miniStatic = mockStatic(MiniAssistantDialog.class)) {
                MiniAssistantDialog mini = mock(MiniAssistantDialog.class);
                when(mini.isShowing()).thenReturn(false);
                miniStatic.when(MiniAssistantDialog::getInstanceIfCreated).thenReturn(mini);

                AtomicBoolean activated = new AtomicBoolean(false);
                manager.handleElicitationRequest(elicitationRequest(TEST_SESSION), response,
                        () -> activated.set(true));

                assertTrue(activated.get(), "a hidden mini window must not swallow the request");
            }
        });
    }

    @Test
    void testElicitationForUnrelatedSessionIsCancelled() {
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        manager.handleElicitationRequest(elicitationRequest("other-session"), response, () -> {});

        assertTrue(response.isDone());
        assertEquals(Action.CANCEL, response.join().action());
        assertEquals(0, permissionPanel.elicitationCount());
    }

    @Test
    void testElicitationWaitsBehindAnActivePermission() throws Exception {
        CompletableFuture<String> permission = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", permission, allowOnceOptions(), () -> {}));
        processNextOnEDT();
        assertEquals(1, permissionPanel.showRequestCount());
        assertTrue(isRequestShowing(), "the permission should be on screen");
        assertFalse(PermissionAutoAllow.isEnabled(), "break mode must be off here");

        CompletableFuture<ElicitationOutcome> elicitation = new CompletableFuture<>();
        onEDT(() -> manager.handleElicitationRequest(
                elicitationRequest(TEST_SESSION), elicitation, () -> {}));

        assertTrue(isRequestShowing(), "the permission should still be on screen");
        assertEquals(1, requestQueue.size(), "the elicitation should be queued");
        assertEquals(0, permissionPanel.elicitationCount(),
                "only one interactive request may be on screen at a time");
        assertEquals(1, requestQueue.size());

        onEDT(() -> permission.complete("allow"));
        onEDT(() -> { });

        assertEquals(1, permissionPanel.elicitationCount());
        assertTrue(isRequestShowing());
    }

    @Test
    void testAnsweredElicitationClearsPendingState() throws Exception {
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();
        onEDT(() -> manager.handleElicitationRequest(
                elicitationRequest(TEST_SESSION), response, () -> {}));
        assertTrue(isRequestShowing());

        onEDT(() -> response.complete(ElicitationOutcome.accept(Map.of("choice", "v0"))));
        onEDT(() -> { });

        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
    }

    private boolean isRequestShowing() throws Exception {
        Field f = PermissionDialogManager.class.getDeclaredField("isRequestShowing");
        f.setAccessible(true);
        return f.getBoolean(manager);
    }

    private static void onEDT(Runnable task) throws Exception {
        SwingUtilities.invokeAndWait(task);
    }

    private void processNextOnEDT() throws Exception {
        onEDT(() -> {
            try {
                processNextRequestMethod.invoke(manager);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private PermissionDialogManager.PendingRequest buildShowTask(String prompt, CompletableFuture<String> response,
            Runnable activateCallback) {
        return buildShowTask(prompt, response, null, activateCallback);
    }

    private PermissionDialogManager.PendingRequest buildShowTask(String prompt, CompletableFuture<String> response,
            JsonNode options, Runnable activateCallback) {
        Runnable task = () -> {
            try {
                permissionPanel.showRequest(prompt, EMPTY_PARAMS, response, null);
                activateCallback.run();
                response.whenComplete((res, err) -> {
                    SwingUtilities.invokeLater(() -> {
                        try {
                            processNextRequestMethod.invoke(manager);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
                });
            } catch (Exception e) {
                if (!response.isDone()) {
                    response.complete("reject");
                }
                try {
                    processNextRequestMethod.invoke(manager);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        };
        return new PermissionDialogManager.PendingRequest(task, response, options, TEST_SESSION);
    }

    // ===================================================================
    // handlePermissionRequest session filtering (synchronous, no EDT)
    // ===================================================================



    @Test
    void testRejectsUnrelatedSession() {
        CompletableFuture<String> response = new CompletableFuture<>();
        manager.handlePermissionRequest("other-session", EMPTY_PARAMS, response, () -> {});
        assertTrue(response.isDone());
        assertEquals("reject", response.join());
    }

    // ===================================================================
    // processNextRequest
    // ===================================================================

    @Test
    void testProcessNextRequestShowsTask() throws Exception {
        requestQueue.offer(buildShowTask("prompt", new CompletableFuture<>(), () -> {}));
        processNextOnEDT();
        assertEquals(1, permissionPanel.showRequestCount());
        assertTrue(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
    }

    @Test
    void testCancelledQueuedRequestIsNotShown() throws Exception {
        CompletableFuture<String> cancelled = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", cancelled, () -> {}));
        cancelled.completeExceptionally(new RuntimeException("cancelled by the agent"));

        processNextOnEDT();

        assertEquals(0, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
        assertTrue(requestQueue.isEmpty());
    }

    @Test
    void testProcessNextRequestDoesNothingWhenQueueEmpty() throws Exception {
        processNextOnEDT();
        assertEquals(0, permissionPanel.showRequestCount());
        assertFalse(isRequestShowing());
    }

    // ===================================================================
    // Queue: sequential processing
    // ===================================================================

    @Test
    void testSecondTaskQueuedWhileFirstShows() throws Exception {
        requestQueue.offer(buildShowTask("r1", new CompletableFuture<>(), () -> {}));
        processNextOnEDT();
        requestQueue.offer(buildShowTask("r2", new CompletableFuture<>(), () -> {}));
        assertEquals(1, permissionPanel.showRequestCount());
        assertEquals(1, requestQueue.size());
        assertTrue(isRequestShowing());
    }

    @Test
    void testQueuedTaskShowsAfterFirstCompletes() throws Exception {
        CompletableFuture<String> f1 = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", f1, () -> {}));
        processNextOnEDT();
        requestQueue.offer(buildShowTask("r2", new CompletableFuture<>(), () -> {}));
        assertEquals(1, permissionPanel.showRequestCount());

        onEDT(() -> {
            manager.addResultToChat("r1 done", true, null);
            f1.complete("allow");
        });
        onEDT(() -> {}); // Flush EDT to wait for response.whenComplete's invokeLater
        assertEquals(2, permissionPanel.showRequestCount());
        assertEquals(0, requestQueue.size());
    }

    @Test
    void testThreeTasksProcessSequentially() throws Exception {
        CompletableFuture<String> f1 = new CompletableFuture<>();
        CompletableFuture<String> f2 = new CompletableFuture<>();
        CompletableFuture<String> f3 = new CompletableFuture<>();

        requestQueue.offer(buildShowTask("r1", f1, () -> {}));
        processNextOnEDT();
        requestQueue.offer(buildShowTask("r2", f2, () -> {}));
        requestQueue.offer(buildShowTask("r3", f3, () -> {}));
        assertEquals(1, permissionPanel.showRequestCount());
        assertEquals(2, requestQueue.size());

        onEDT(() -> {
            manager.addResultToChat("r1", true, null);
            f1.complete("allow");
        });
        onEDT(() -> {});
        assertEquals(2, permissionPanel.showRequestCount());
        assertEquals(1, requestQueue.size());

        onEDT(() -> {
            manager.addResultToChat("r2", true, null);
            f2.complete("allow");
        });
        onEDT(() -> {});
        assertEquals(3, permissionPanel.showRequestCount());
        assertEquals(0, requestQueue.size());
    }

    @Test
    void testIsRequestShowingClearedAfterQueueDrains() throws Exception {
        CompletableFuture<String> f1 = new CompletableFuture<>();
        requestQueue.offer(buildShowTask("r1", f1, () -> {}));
        processNextOnEDT();
        assertTrue(isRequestShowing());
        onEDT(() -> {
            manager.addResultToChat("done", true, null);
            f1.complete("allow");
        });
        onEDT(() -> {});
        assertFalse(isRequestShowing());
    }

    // ===================================================================
    // addResultToChat forwarding
    // ===================================================================

    @Test
    void testAddResultToChatForwardsAllowed() throws Exception {
        onEDT(() -> manager.addResultToChat("allowed", true, null));
        assertEquals(1, chatPanel.results.size());
        assertEquals("allowed", chatPanel.results.get(0));
        assertTrue(chatPanel.allowedList.get(0));
    }

    @Test
    void testAddResultToChatForwardsRejected() throws Exception {
        onEDT(() -> manager.addResultToChat("rejected", false, null));
        assertEquals(1, chatPanel.results.size());
        assertEquals("rejected", chatPanel.results.get(0));
        assertFalse(chatPanel.allowedList.get(0));
    }

    // ===================================================================
    // Error handling
    // ===================================================================

    @Test
    void testExceptionInShowTaskRejectedByInternalCatch() throws Exception {
        // The showTask created by handlePermissionRequest has an internal
        // catch block. Verify by using handlePermissionRequest with a
        // panel mock that throws.
        CompletableFuture<String> response = new CompletableFuture<>();

        // Replace the panel with one that throws
        PermissionRequestPanel throwingPanel = mock(PermissionRequestPanel.class);
        doAnswer(inv -> { throw new RuntimeException("simulated error"); })
                .when(throwingPanel).showRequest(anyString(), any(), any(), any());
        Field panelField = PermissionDialogManager.class.getDeclaredField("permissionPanel");
        panelField.setAccessible(true);
        panelField.set(manager, throwingPanel);

        manager.handlePermissionRequest(TEST_SESSION, EMPTY_PARAMS, response, () -> {});
        CountDownLatch latch = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> latch.countDown());
        latch.await(5, TimeUnit.SECONDS);

        assertTrue(response.isDone());
        assertEquals("reject", response.get());
    }


}
