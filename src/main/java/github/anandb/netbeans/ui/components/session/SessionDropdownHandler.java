package github.anandb.netbeans.ui.components.session;

import java.util.function.Predicate;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;


/**
 * Handles session dropdown popup behavior: tracking session selection changes
 * and restoring focus to the input area after popup interactions.
 */
// DSL-CONTROLLER: not a view — dropdown popup visibility / hide-on-outside-click
// state. Stays imperative; the JComboBox it drives is bound by ChatLayoutSpec.
public class SessionDropdownHandler {

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();

    private final PlaceholderTextArea inputArea;
    private final Predicate<Session> sessionSwitcher;

    public SessionDropdownHandler(JComboBox<SessionItem> sessionDropdown, PlaceholderTextArea inputArea) {
        this(sessionDropdown, inputArea, null);
    }

    public SessionDropdownHandler(JComboBox<SessionItem> sessionDropdown, PlaceholderTextArea inputArea,
                                  Predicate<Session> sessionSwitcher) {
        this.inputArea = inputArea;
        this.sessionSwitcher = sessionSwitcher;
        installListeners(sessionDropdown);
    }

    private boolean switchTo(Session session) {
        if (sessionSwitcher != null) {
            return sessionSwitcher.test(session);
        }
        return sessionService.get().loadSession(session);
    }

    private void installListeners(JComboBox<SessionItem> sessionDropdown) {
        final Object[] prePopupSession = {null};
        final long[] lastSessionSwitch = {0L};

        sessionDropdown.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                prePopupSession[0] = sessionDropdown.getSelectedItem();
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                long now = System.currentTimeMillis();
                SessionItem selected = (SessionItem) sessionDropdown.getSelectedItem();
                String currentId = selected != null ? selected.session().id() : null;
                String previousId = prePopupSession[0] != null
                        ? ((SessionItem) prePopupSession[0]).session().id() : null;
                if (currentId != null && previousId != null && !currentId.equals(previousId)) {
                    if (now - lastSessionSwitch[0] < 500) return;
                    lastSessionSwitch[0] = now;
                    boolean success = switchTo(selected.session());
                    if (!success) {
                        Logger.from(SessionDropdownHandler.class)
                                .warn("Failed to load session {0} from dropdown", currentId);
                        SwingUtilities.invokeLater(() -> sessionDropdown.setSelectedItem(prePopupSession[0]));
                    }
                }
                SwingUtilities.invokeLater(() -> inputArea.requestFocusInWindow());
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
                if (prePopupSession[0] != null) {
                    sessionDropdown.setSelectedItem(prePopupSession[0]);
                }
                SwingUtilities.invokeLater(() -> inputArea.requestFocusInWindow());
            }
        });
    }
}
