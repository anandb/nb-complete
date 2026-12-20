package github.anandb.netbeans.ui.components.permission;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.chat.MessageFilterManager;

/**
 * Verifies that consecutive same-allowed permission results merge into a
 * single bubble while a reject (or a different result) starts a new one.
 */
class PermissionResultMergeTest {

    private ChatThreadPanel panel;
    private JPanel messagesContainer;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        SwingUtilities.invokeAndWait(() -> {
            panel = new ChatThreadPanel();
            messagesContainer = (JPanel) privateField(panel, "messagesContainer");
        });
    }

    @Test
    void consecutiveAllowedMerge() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addPermissionResult("Permission Granted", true);
            panel.addPermissionResult("Permission Granted", true);
            panel.addPermissionResult("Permission Granted", true);
        });
        flushEDT();
        assertEquals(1, permissionGroupCount(), "three consecutive approved results must merge into one bubble");
        JLabel lbl = findLabelByText("Permission");
        assertTrue(lbl.getText().contains("\u00D73"), "merged label should show ×3 but was: " + lbl.getText());
        assertTrue(lbl.getText().contains("\u00D73"), "merged label should show ×3 but was: " + lbl.getText());
    }

    @Test
    void rejectBreaksMerge() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addPermissionResult("Permission Granted", true);
            panel.addPermissionResult("Permission Denied", false);
            panel.addPermissionResult("Permission Granted", true);
        });
        flushEDT();
        assertEquals(3, permissionGroupCount(), "allow+reject+allow must produce three separate bubbles");
    }

    @Test
    void allowedAfterRejectStartsNewGroup() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addPermissionResult("Permission Denied", false);
            panel.addPermissionResult("Permission Granted", true);
            panel.addPermissionResult("Permission Granted", true);
        });
        flushEDT();
        assertEquals(2, permissionGroupCount(), "deny then two allows must produce two bubbles (deny + merged allow)");
    }

    @Test
    void hiddenToolMessageDoesNotBreakMerge() throws Exception {
        setFilterTool(true);
        try {
            // Two allows, then a HIDDEN tool message, then another allow: the
            // invisible message must not break the merge of consecutive Allowed results.
            SwingUtilities.invokeAndWait(() -> {
                panel.addPermissionResult("Permission Granted", true);
                panel.addPermissionResult("Permission Granted", true);
            });
            SwingUtilities.invokeAndWait(() -> addToolMessage("tool-1"));
            SwingUtilities.invokeAndWait(() -> panel.addPermissionResult("Permission Granted", true));
            flushEDT();
            assertEquals(1, permissionGroupCount(), "hidden tool message between allows must not split the group");
            JLabel lbl = findLabelByText("Permission");
            assertTrue(lbl.getText().contains("\u00D73"), "merged label should show ×3 but was: " + lbl.getText());
        } finally {
            setFilterTool(false);
        }
    }

    @Test
    void visibleToolMessageBreaksMerge() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addPermissionResult("Permission Granted", true);
            panel.addPermissionResult("Permission Granted", true);
        });
        SwingUtilities.invokeAndWait(() -> addToolMessage("tool-2"));
        SwingUtilities.invokeAndWait(() -> panel.addPermissionResult("Permission Granted", true));
        flushEDT();
        assertEquals(2, permissionGroupCount(), "a visible tool message between allows must split the group");
    }

    @Test
    void allowOnceIsDetectedFromTheOptionIdNotTheName() throws Exception {
        // Harness prose: the name says nothing about the scope. Only the id does.
        SwingUtilities.invokeAndWait(() -> panel.addPermissionResult("Yes", true, "allow_once"));
        flushEDT();
        assertNotNull(findLabelByText("Allowed Once"),
                "an allow_once id must be relabelled whatever the option is named");
    }

    @Test
    void widerScopesKeepTheirOptionName() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addPermissionResult("Yes, this session", true, "allow_session");
            // A reject between them keeps the two allows from merging into one label.
            panel.addPermissionResult("No", false, "reject");
            panel.addPermissionResult("Yes, always", true, "allow_always");
        });
        flushEDT();
        assertNotNull(findLabelByText("Yes, this session"),
                "a session-wide allow must keep the harness label");
        assertNotNull(findLabelByText("Yes, always"),
                "an always allow must keep the harness label");
    }

    private static void setFilterTool(boolean hidden) throws Exception {
        Field f = MessageFilterManager.class.getDeclaredField("filterTool");
        f.setAccessible(true);
        f.setBoolean(null, hidden);
    }

    private void addToolMessage(String id) {
        ProcessedMessage pm =
                new ProcessedMessage.Builder()
                        .messageType(MessageType.tool_call)
                        .text("running some tool")
                        .messageId(id)
                        .kind("tool")
                        .toolTitle("some-tool")
                        .rawText("running some tool")
                        .build();
        panel.addMessage(pm);
    }

    /** Runs on EDT after all pending invokeLater events (permission adds, message drain). */
    private void flushEDT() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }

    private int permissionGroupCount() throws Exception {
        AtomicInteger n = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<Integer> count = new AtomicReference<>(0);
            searchLabel(messagesContainer, "Permission", l -> count.set(count.get() + 1));
            n.set(count.get());
        });
        return n.get();
    }

    /** Recursively visits every JLabel whose text contains {@code prefix}. */
    private void searchLabel(Component c, String prefix, Consumer<JLabel> visitor) {
        if (c instanceof JLabel l && l.getText() != null && l.getText().contains(prefix)) {
            visitor.accept(l);
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                searchLabel(child, prefix, visitor);
            }
        }
    }

    private JLabel findLabelByText(String prefix) {
        AtomicReference<JLabel> found = new AtomicReference<>();
        searchLabel(messagesContainer, prefix, l -> {
            if (found.get() == null) {
                found.set(l);
            }
        });
        return found.get();
    }

    private static Object privateField(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}