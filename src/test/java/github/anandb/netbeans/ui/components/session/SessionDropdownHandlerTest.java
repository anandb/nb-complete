package github.anandb.netbeans.ui.components.session;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.function.Predicate;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

class SessionDropdownHandlerTest {

    @Test
    void routesSelectionThroughCustomSwitcherInsteadOfDirectLoadSession() throws Exception {
        SessionControl sessionControl = mock(SessionControl.class);
        @SuppressWarnings("unchecked")
        Predicate<Session> switcher = mock(Predicate.class);
        SessionItem item1 = item("s1");
        SessionItem item2 = item("s2");
        when(switcher.test(item2.session())).thenReturn(true);

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PlatformBridge> bridge = mockStatic(PlatformBridge.class)) {
                bridge.when(PlatformBridge::sessionServiceSafe)
                        .thenReturn((SessionService) () -> sessionControl);
                JComboBox<SessionItem> dropdown = new JComboBox<>(new SessionItem[]{item1, item2});
                PlaceholderTextArea input = mock(PlaceholderTextArea.class);
                new SessionDropdownHandler(dropdown, input, switcher);

                dropdown.setSelectedItem(item1);
                dropdown.firePopupMenuWillBecomeVisible();
                dropdown.setSelectedItem(item2);
                dropdown.firePopupMenuWillBecomeInvisible();
            }
        });
        flushEdt();

        verify(switcher).test(item2.session());
        verify(sessionControl, never()).loadSession("s2");
    }

    @Test
    void revertsSelectionWhenCustomSwitcherDeclines() throws Exception {
        SessionControl sessionControl = mock(SessionControl.class);
        @SuppressWarnings("unchecked")
        Predicate<Session> switcher = mock(Predicate.class);
        SessionItem item1 = item("s1");
        SessionItem item2 = item("s2");
        when(switcher.test(item2.session())).thenReturn(false);
        JComboBox<SessionItem>[] dropdownRef = new JComboBox[1];

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PlatformBridge> bridge = mockStatic(PlatformBridge.class)) {
                bridge.when(PlatformBridge::sessionServiceSafe)
                        .thenReturn((SessionService) () -> sessionControl);
                JComboBox<SessionItem> dropdown = new JComboBox<>(new SessionItem[]{item1, item2});
                dropdownRef[0] = dropdown;
                PlaceholderTextArea input = mock(PlaceholderTextArea.class);
                new SessionDropdownHandler(dropdown, input, switcher);

                dropdown.setSelectedItem(item1);
                dropdown.firePopupMenuWillBecomeVisible();
                dropdown.setSelectedItem(item2);
                dropdown.firePopupMenuWillBecomeInvisible();
            }
        });
        flushEdt();

        verify(switcher).test(item2.session());
        SwingUtilities.invokeAndWait(() -> assertEquals(item1, dropdownRef[0].getSelectedItem(),
                "declined switch must revert dropdown to the pre-popup session"));
    }

    @Test
    void twoArgConstructorFallsBackToSessionControlLoadSession() throws Exception {
        SessionControl sessionControl = mock(SessionControl.class);
        SessionItem item1 = item("s1");
        SessionItem item2 = item("s2");
        when(sessionControl.loadSession(item2.session())).thenReturn(true);

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PlatformBridge> bridge = mockStatic(PlatformBridge.class)) {
                bridge.when(PlatformBridge::sessionServiceSafe)
                        .thenReturn((SessionService) () -> sessionControl);
                JComboBox<SessionItem> dropdown = new JComboBox<>(new SessionItem[]{item1, item2});
                PlaceholderTextArea input = mock(PlaceholderTextArea.class);
                new SessionDropdownHandler(dropdown, input);

                dropdown.setSelectedItem(item1);
                dropdown.firePopupMenuWillBecomeVisible();
                dropdown.setSelectedItem(item2);
                dropdown.firePopupMenuWillBecomeInvisible();
            }
        });
        flushEdt();

        verify(sessionControl).loadSession(item2.session());
    }

    private static SessionItem item(String id) {
        Session session = Session.builder().id(id).title("Session " + id)
                .cwd("/tmp/" + id).updatedAt("2026-01-01T00:00:00Z").build();
        return new SessionItem(session, "Session " + id);
    }

    private static void flushEdt() throws Exception {
        for (int i = 0; i < 3; i++) {
            SwingUtilities.invokeAndWait(() -> { });
        }
    }
}
