package github.anandb.netbeans.ui.components.permission;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openide.awt.Notification;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.platform.SessionService;

class PermissionNotifierTest {

    private static final String TEST_SESSION = "test-session";

    private record RecordedNotification(
            String title, String details, ActionListener onClick, AtomicBoolean cleared) {}

    private static final class FakeSink implements PermissionNotifier.NotificationSink {
        final List<RecordedNotification> shown = new ArrayList<>();

        @Override
        public Notification show(String title, String details, ActionListener onClick) {
            AtomicBoolean cleared = new AtomicBoolean(false);
            shown.add(new RecordedNotification(title, details, onClick, cleared));
            return new Notification() {
                @Override
                public void clear() {
                    cleared.set(true);
                }
            };
        }
    }

    @AfterEach
    void resetBreakMode() {
        PermissionAutoAllow.setEnabled(false);
    }

    @Test
    void doesNotNotifyWhenSidebarIsVisible() {
        FakeSink sink = new FakeSink();
        PermissionNotifier notifier = new PermissionNotifier(() -> false, () -> { }, sink);

        assertFalse(notifier.notifyPermission());
        assertFalse(notifier.notifyElicitation());
        assertTrue(sink.shown.isEmpty());
    }

    @Test
    void reportsNotNotifiedWhenSinkProducesNoNotification() {
        PermissionNotifier notifier = new PermissionNotifier(() -> true, () -> { },
                (title, details, onClick) -> null);

        assertFalse(notifier.notifyPermission(),
                "a null notification must fall back to activation instead of suppressing it");
        assertFalse(notifier.notifyElicitation());
    }

    @Test
    void notifiesWithGenericTextClearsPreviousAndRevealsOnClick() throws Exception {
        FakeSink sink = new FakeSink();
        AtomicInteger reveals = new AtomicInteger();
        PermissionNotifier notifier = new PermissionNotifier(
                () -> true, reveals::incrementAndGet, sink);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(notifier.notifyPermission());
            assertTrue(notifier.notifyElicitation());
        });

        assertEquals(2, sink.shown.size());
        RecordedNotification first = sink.shown.get(0);
        assertEquals("BeanBot: Permission required", first.title());
        assertEquals("Waiting for permission", first.details());
        assertTrue(first.cleared().get(), "second notification must clear the first");

        RecordedNotification second = sink.shown.get(1);
        assertEquals("BeanBot: Input required", second.title());
        assertEquals("Waiting for input", second.details());
        assertFalse(second.cleared().get());

        SwingUtilities.invokeAndWait(() ->
                second.onClick().actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "click")));
        assertTrue(second.cleared().get());
        assertEquals(1, reveals.get());
    }

    @Test
    void managerNotifiesWhenHiddenAndClearsWhenPermissionAnswered() throws Exception {
        FakeSink sink = new FakeSink();
        AtomicBoolean hidden = new AtomicBoolean(true);
        AtomicInteger activations = new AtomicInteger();
        PermissionNotifier notifier = new PermissionNotifier(hidden::get, () -> { }, sink);
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        JsonNode params = toJsonNode(obj("toolCall", obj("title", "Write App.java")));
        CompletableFuture<String> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handlePermissionRequest(TEST_SESSION, params, response, activations::incrementAndGet));

        assertEquals(1, sink.shown.size());
        assertEquals("BeanBot: Permission required", sink.shown.get(0).title());
        assertEquals("Waiting for permission", sink.shown.get(0).details());
        assertEquals(0, activations.get(), "should not steal focus when notifying");
        assertFalse(sink.shown.get(0).cleared().get());

        response.complete("allow_once");
        flushEdt();
        assertTrue(sink.shown.get(0).cleared().get());
    }

    @Test
    void managerActivatesWithoutNotificationWhenVisible() throws Exception {
        FakeSink sink = new FakeSink();
        AtomicInteger activations = new AtomicInteger();
        PermissionNotifier notifier = new PermissionNotifier(() -> false, () -> { }, sink);
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        JsonNode params = toJsonNode(obj("message", "Run tests?"));
        CompletableFuture<String> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handlePermissionRequest(TEST_SESSION, params, response, activations::incrementAndGet));

        assertTrue(sink.shown.isEmpty());
        assertEquals(1, activations.get());
        response.complete("allow_once");
        flushEdt();
    }

    @Test
    void managerNotifiesForElicitationWhenHiddenAndClearsOnRejectAll() throws Exception {
        FakeSink sink = new FakeSink();
        AtomicInteger activations = new AtomicInteger();
        PermissionNotifier notifier = new PermissionNotifier(() -> true, () -> { }, sink);
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        ElicitationRequest request = new ElicitationRequest(
                "form", TEST_SESSION, "tc-1", "req-1", "Confirm deployment target",
                new ElicitationSchema("Deploy", null, List.of(), Map.of()));
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handleElicitationRequest(request, response, activations::incrementAndGet));

        assertEquals(1, sink.shown.size());
        assertEquals("BeanBot: Input required", sink.shown.get(0).title());
        assertEquals("Waiting for input", sink.shown.get(0).details());
        assertEquals(0, activations.get());
        assertNotNull(sink.shown.get(0).onClick());

        SwingUtilities.invokeAndWait(manager::rejectAllRequests);
        flushEdt();
        assertTrue(sink.shown.get(0).cleared().get());
    }

    @Test
    void notificationFailureActivatesInsteadOfRejectingPermission() throws Exception {
        PermissionNotifier notifier = new PermissionNotifier(() -> true, () -> { },
                (title, details, onClick) -> {
                    throw new IllegalStateException("displayer unavailable");
                });
        AtomicInteger activations = new AtomicInteger();
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        JsonNode params = toJsonNode(obj("message", "Run tests?"));
        CompletableFuture<String> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handlePermissionRequest(TEST_SESSION, params, response, activations::incrementAndGet));

        assertFalse(response.isDone(), "a cosmetic notification failure must not reject the request");
        assertEquals(1, activations.get(), "activation is the fallback when notification fails");
        response.complete("allow_once");
        flushEdt();
    }

    @Test
    void notificationFailureActivatesInsteadOfCancellingElicitation() throws Exception {
        PermissionNotifier notifier = new PermissionNotifier(() -> true, () -> { },
                (title, details, onClick) -> {
                    throw new IllegalStateException("displayer unavailable");
                });
        AtomicInteger activations = new AtomicInteger();
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        ElicitationRequest request = new ElicitationRequest(
                "form", TEST_SESSION, "tc-1", "req-1", "Confirm deployment target",
                new ElicitationSchema("Deploy", null, List.of(), Map.of()));
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handleElicitationRequest(request, response, activations::incrementAndGet));

        assertFalse(response.isDone(), "a cosmetic notification failure must not cancel the elicitation");
        assertEquals(1, activations.get(), "activation is the fallback when notification fails");
        response.complete(ElicitationOutcome.cancel());
        flushEdt();
    }

    @Test
    void collapseAfterPromptShownRechecksNotification() throws Exception {
        FakeSink sink = new FakeSink();
        AtomicBoolean hidden = new AtomicBoolean(false);
        AtomicInteger activations = new AtomicInteger();
        PermissionNotifier notifier = new PermissionNotifier(hidden::get, () -> { }, sink);
        PermissionDialogManager manager = createManager(notifier, activations::incrementAndGet);

        JsonNode params = toJsonNode(obj("message", "Run tests?"));
        CompletableFuture<String> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handlePermissionRequest(TEST_SESSION, params, response, activations::incrementAndGet));
        assertTrue(sink.shown.isEmpty(), "visible at arrival: no notification");
        assertEquals(1, activations.get());

        hidden.set(true);
        SwingUtilities.invokeAndWait(manager::notifyPendingIfCollapsed);
        assertEquals(1, sink.shown.size(), "collapsing while pending must notify");
        assertEquals(1, activations.get(), "recheck must not steal focus again");

        response.complete("allow_once");
        flushEdt();
        assertTrue(sink.shown.get(0).cleared().get());
    }

    @Test
    void breakModeDoesNotNotifyWhenHidden() throws Exception {
        PermissionAutoAllow.setEnabled(true);
        FakeSink sink = new FakeSink();
        PermissionNotifier notifier = new PermissionNotifier(() -> true, () -> { }, sink);
        PermissionDialogManager manager = createManager(notifier, () -> { });

        JsonNode params = toJsonNode(obj("options", arr(
                obj("optionId", "allow_once").put("name", "Allow once").put("kind", "allow_once"))));
        CompletableFuture<String> response = new CompletableFuture<>();
        SwingUtilities.invokeAndWait(() ->
                manager.handlePermissionRequest(TEST_SESSION, params, response, () -> { }));

        assertTrue(response.isDone());
        assertTrue(sink.shown.isEmpty());
    }

    private static PermissionDialogManager createManager(
            PermissionNotifier notifier, Runnable activateAssistant) throws Exception {
        SessionControl sessionControl = mock(SessionControl.class);
        when(sessionControl.getCurrentSessionId()).thenReturn(TEST_SESSION);
        when(sessionControl.isDescendantOfCurrent(anyString())).thenReturn(false);
        SessionService sessionService = () -> sessionControl;

        PermissionDialogManager manager = new PermissionDialogManager(
                mock(ChatThreadPanel.class), mock(PermissionRequestPanel.class),
                activateAssistant, notifier);
        Field svcField = PermissionDialogManager.class.getDeclaredField("sessionService");
        svcField.setAccessible(true);
        svcField.set(manager, sessionService);
        return manager;
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }
}
