package github.anandb.netbeans.ui.components.statusbar;

import java.awt.Component;
import java.util.List;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.openide.awt.StatusLineElementProvider;
import org.openide.util.lookup.ServiceProvider;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Compact status-bar indicator showing the active harness and connection/turn state.
 */
@ServiceProvider(service = StatusLineElementProvider.class, position = 100)
public final class AssistantStatusElement implements StatusLineElementProvider {

    /** Coarse state shown next to the harness name. */
    enum State { OFFLINE, LOADING, READY, RUNNING, STOPPING, ERROR }

    private final Supplier<SessionControl> sessionControlSupplier;
    private final Supplier<ProcessControl> processControlSupplier;
    private JLabel label;
    private boolean listenerAttached;
    private volatile State state = State.OFFLINE;
    private volatile String error = "";

    public AssistantStatusElement() {
        this(PlatformBridge::sessionControl, PlatformBridge::processControl);
    }

    AssistantStatusElement(Supplier<SessionControl> sessionControlSupplier,
                           Supplier<ProcessControl> processControlSupplier) {
        this.sessionControlSupplier = sessionControlSupplier;
        this.processControlSupplier = processControlSupplier;
    }

    @Override
    public synchronized Component getStatusLineElement() {
        boolean created = false;
        if (label == null) {
            label = new JLabel();
            label.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            created = true;
        }
        if (!listenerAttached) {
            attach();
        }
        if (created) {
            refresh();
        }
        return label;
    }

    private void attach() {
        SessionControl sessions = sessionControlSupplier.get();
        if (sessions != null) {
            if (sessions.getCurrentSessionId() != null) {
                state = State.READY;
            }
            sessions.addSessionListener(new Listener());
            listenerAttached = true;
        }
    }

    private void set(State next, String message) {
        state = next;
        error = message == null ? "" : message;
        if (SwingUtilities.isEventDispatchThread()) {
            refresh();
        } else {
            SwingUtilities.invokeLater(this::refresh);
        }
    }

    /** EDT only. */
    private void refresh() {
        if (label == null) {
            return;
        }
        ProcessControl pc = processControlSupplier.get();
        Harness harness = pc != null ? pc.getCapabilities() : null;
        String name = (harness != null && !(state == State.OFFLINE && harness == HarnessCatalog.UNKNOWN))
                ? harness.displayName()
                : null;
        if (name == null || name.isBlank()) {
            name = UIUtils.msg("LBL_StatusBarDefaultName");
        }
        String stateText = UIUtils.msg("LBL_StatusBarState_" + state.name());
        label.setText(name + " · " + stateText);
        String tip = UIUtils.msg("TT_StatusBar", name, stateText);
        label.setToolTipText(error.isEmpty() ? tip : tip + " — " + error);
    }

    private final class Listener implements SessionListener {
        @Override
        public void onSessionListUpdated(List<Session> sessions) {
            if (sessions != null && !sessions.isEmpty() && state == State.OFFLINE) {
                set(State.READY, null);
            }
        }

        @Override
        public void onSessionStarted(String sessionId) {
            set(State.READY, null);
        }

        @Override
        public void onSessionLoaded(String sessionId, List<SessionConfigOption> configOptions, boolean isStartup) {
            set(State.READY, null);
        }

        @Override
        public void onSessionLoading(boolean isLoading) {
            if (isLoading) {
                set(State.LOADING, null);
            } else if (state == State.LOADING) {
                set(State.READY, null);
            }
        }

        @Override
        public void onTurnStateChanged(TurnState turn) {
            switch (turn) {
                case RUNNING -> set(State.RUNNING, null);
                case STOPPING -> set(State.STOPPING, null);
                default -> set(State.READY, null);
            }
        }

        @Override
        public void onSessionError(String message) {
            set(State.ERROR, message);
        }

        @Override
        public void onSessionUpdate(SessionUpdate update) {
            // not shown
        }

        @Override
        public void onServerRestarted() {
            set(State.OFFLINE, null);
        }
    }
}
