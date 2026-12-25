package github.anandb.netbeans.ui.components.statusbar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.Component;
import java.awt.Cursor;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.TurnState;

class AssistantStatusElementTest {

    @Test
    void showsDefaultNameWhileOfflineWithUnknownHarness() throws Exception {
        SessionControl sessions = mock(SessionControl.class);
        ProcessControl process = mock(ProcessControl.class);
        when(process.getCapabilities()).thenReturn(HarnessCatalog.UNKNOWN);

        AssistantStatusElement element = new AssistantStatusElement(() -> sessions, () -> process);
        JLabel label = getLabelOnEdt(element);

        assertEquals("BeanBot · offline", label.getText());
        assertEquals("BeanBot: offline", label.getToolTipText());
        assertEquals(Cursor.DEFAULT_CURSOR, label.getCursor().getType());
        assertEquals(0, Arrays.stream(label.getMouseListeners())
                .filter(l -> !(l instanceof ToolTipManager))
                .count());
    }

    @Test
    void updatesTextAndTooltipAcrossLifecycleAndTurnStates() throws Exception {
        SessionControl sessions = mock(SessionControl.class);
        ProcessControl process = mock(ProcessControl.class);
        when(process.getCapabilities()).thenReturn(HarnessCatalog.CLAUDE);

        AssistantStatusElement element = new AssistantStatusElement(() -> sessions, () -> process);
        JLabel label = getLabelOnEdt(element);

        ArgumentCaptor<SessionListener> captor = ArgumentCaptor.forClass(SessionListener.class);
        verify(sessions).addSessionListener(captor.capture());
        SessionListener listener = captor.getValue();

        listener.onSessionLoading(true);
        flushEdt();
        assertEquals("Claude Code · loading", label.getText());

        listener.onSessionLoaded("s1", List.of(), false);
        flushEdt();
        assertEquals("Claude Code · ready", label.getText());

        listener.onTurnStateChanged(TurnState.RUNNING);
        flushEdt();
        assertEquals("Claude Code · working", label.getText());

        listener.onTurnStateChanged(TurnState.STOPPING);
        flushEdt();
        assertEquals("Claude Code · stopping", label.getText());

        listener.onTurnStateChanged(TurnState.IDLE);
        flushEdt();
        assertEquals("Claude Code · ready", label.getText());

        listener.onSessionError("timeout");
        flushEdt();
        assertEquals("Claude Code · error", label.getText());
        assertEquals("Claude Code: error — timeout", label.getToolTipText());

        listener.onServerRestarted();
        flushEdt();
        assertEquals("Claude Code · offline", label.getText());
        assertEquals("Claude Code: offline", label.getToolTipText());
    }

    @Test
    void startsReadyWhenSessionAlreadyActive() throws Exception {
        SessionControl sessions = mock(SessionControl.class);
        ProcessControl process = mock(ProcessControl.class);
        when(sessions.getCurrentSessionId()).thenReturn("s1");
        when(process.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);

        AssistantStatusElement element = new AssistantStatusElement(() -> sessions, () -> process);
        JLabel label = getLabelOnEdt(element);

        assertEquals("OpenCode · ready", label.getText());
    }

    @Test
    void attachRetriesUntilSessionControlIsAvailable() throws Exception {
        AtomicReference<SessionControl> sessionsRef = new AtomicReference<>();
        ProcessControl process = mock(ProcessControl.class);
        when(process.getCapabilities()).thenReturn(HarnessCatalog.CLAUDE);

        AssistantStatusElement element = new AssistantStatusElement(sessionsRef::get, () -> process);
        JLabel label = getLabelOnEdt(element);
        assertEquals("Claude Code · offline", label.getText());

        SessionControl sessions = mock(SessionControl.class);
        sessionsRef.set(sessions);
        getLabelOnEdt(element);

        ArgumentCaptor<SessionListener> captor = ArgumentCaptor.forClass(SessionListener.class);
        verify(sessions).addSessionListener(captor.capture());
        captor.getValue().onSessionLoaded("s1", List.of(), false);
        flushEdt();
        assertEquals("Claude Code · ready", label.getText());
    }

    @Test
    void restartFollowedByNonEmptySessionListReturnsToReady() throws Exception {
        SessionControl sessions = mock(SessionControl.class);
        ProcessControl process = mock(ProcessControl.class);
        when(process.getCapabilities()).thenReturn(HarnessCatalog.CLAUDE);

        AssistantStatusElement element = new AssistantStatusElement(() -> sessions, () -> process);
        JLabel label = getLabelOnEdt(element);
        ArgumentCaptor<SessionListener> captor = ArgumentCaptor.forClass(SessionListener.class);
        verify(sessions).addSessionListener(captor.capture());
        SessionListener listener = captor.getValue();

        listener.onServerRestarted();
        flushEdt();
        assertEquals("Claude Code · offline", label.getText());

        listener.onSessionListUpdated(List.of());
        flushEdt();
        assertEquals("Claude Code · offline", label.getText(), "an empty list must stay offline");

        listener.onSessionListUpdated(List.of(mock(Session.class)));
        flushEdt();
        assertEquals("Claude Code · ready", label.getText());
    }

    private static JLabel getLabelOnEdt(AssistantStatusElement element) throws Exception {
        final Component[] holder = new Component[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = element.getStatusLineElement());
        return assertInstanceOf(JLabel.class, holder[0]);
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }
}
