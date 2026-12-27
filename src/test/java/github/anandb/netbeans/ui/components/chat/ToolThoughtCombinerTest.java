package github.anandb.netbeans.ui.components.chat;




import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleToolPane;
import github.anandb.netbeans.ui.components.collapsible.BaseCollapsiblePane;
import github.anandb.netbeans.model.MessageType;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.Box;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolThoughtCombinerTest {

    private static MessageBubble toolBubble(String text, String title) {
        return new MessageBubble(MessageType.tool_call, text, null,
                title, MessageBubble.AvatarPosition.NONE);
    }

    private static MessageBubble thoughtBubble(String text) {
        return new MessageBubble(MessageType.agent_thought_chunk, text, null,
                null, MessageBubble.AvatarPosition.NONE);
    }

    @Test
    void compositeAdoptsLivePanesInsteadOfRebuilding() throws Exception {
        JPanel container = new JPanel();
        MessageBubble tool = toolBubble("output", "Search");
        MessageBubble thought = thoughtBubble("thinking");
        container.add(tool);
        container.add(Box.createVerticalStrut(4));
        container.add(thought);
        container.add(Box.createVerticalStrut(4));

        BaseCollapsiblePane toolPane = tool.childPanes().get(0);
        BaseCollapsiblePane thoughtPane = thought.childPanes().get(0);

        SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

        assertEquals(2, container.getComponentCount());
        assertTrue(container.getComponent(0) instanceof MessageBubble);
        MessageBubble combined = (MessageBubble) container.getComponent(0);
        assertEquals(Boolean.TRUE, combined.getClientProperty("nb-complete.combined"));
        // Same pane instances survive; bodies are never re-parsed.
        assertEquals(List.of(toolPane, thoughtPane), combined.childPanes());
        assertSame(toolPane, combined.childPanes().get(0));
        @SuppressWarnings("unchecked")
        List<CollapsibleToolPane.ToolSegment> segments =
                (List<CollapsibleToolPane.ToolSegment>) combined.getClientProperty("nb-complete.segments");
        assertEquals(2, segments.size());
        int[] applied = new int[1];
        SwingUtilities.invokeAndWait(() -> applied[0] = combined.applyCompositeFilter());
        assertEquals(2, applied[0]);
    }

    @Test
    void readToolPaneKeepsHeaderOnlyBody() throws Exception {
        JPanel container = new JPanel();
        MessageBubble read = toolBubble("file bytes", "read /tmp/x.txt");
        container.add(read);
        container.add(Box.createVerticalStrut(4));

        SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

        assertTrue(container.getComponent(0) instanceof MessageBubble);
        MessageBubble combined = (MessageBubble) container.getComponent(0);
        assertEquals(1, combined.childPanes().size());
        assertEquals("", combined.childPanes().get(0).getContentToCopy().strip());
    }

    @Test
    void aCompactionEntrySeparatesToolActivityIntoTurns() throws Exception {
        JPanel container = new JPanel();
        MessageBubble before = toolBubble("first output", "Search");
        MessageBubble compaction = new MessageBubble(MessageType.compaction_update, "retained",
                "compaction:c1", "Context compacted", MessageBubble.AvatarPosition.NONE);
        MessageBubble after = toolBubble("second output", "Run tests");
        container.add(before);
        container.add(Box.createVerticalStrut(4));
        container.add(compaction);
        container.add(Box.createVerticalStrut(4));
        container.add(after);

        SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

        List<MessageBubble> bubbles = new ArrayList<>();
        for (Component c : container.getComponents()) {
            if (c instanceof MessageBubble mb) {
                bubbles.add(mb);
            }
        }
        assertEquals(3, bubbles.size(), "tool activity must not merge across a compaction entry");
        assertSame(before, bubbles.get(0));
        assertSame(compaction, bubbles.get(1));
        assertEquals(Boolean.TRUE, bubbles.get(2).getClientProperty("nb-complete.combined"));
        assertEquals(1, bubbles.get(2).childPanes().size(),
                "only the post-compaction tool activity belongs in the group");
    }

    @Test
    void noToolThoughtLeavesContainerAlone() throws Exception {
        JPanel container = new JPanel();
        MessageBubble user = new MessageBubble(MessageType.user_message_chunk, "hi", null,
                null, MessageBubble.AvatarPosition.NONE);
        container.add(user);

        SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

        assertEquals(1, container.getComponentCount());
    }

    @Test
    void compositeHeaderHidesPanesWithoutRemoving() throws Exception {
        JPanel container = new JPanel();
        container.add(toolBubble("output", "Search"));
        container.add(Box.createVerticalStrut(4));
        container.add(thoughtBubble("thinking"));
        container.add(Box.createVerticalStrut(4));

        SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

        MessageBubble combined = (MessageBubble) container.getComponent(0);
        assertEquals(2, combined.childPanes().size());

        SwingUtilities.invokeAndWait(() -> combined.setExpanded(false));
        assertEquals(2, combined.childPanes().size());
        assertTrue(combined.childPanes().stream().noneMatch(Component::isVisible));

        SwingUtilities.invokeAndWait(() -> combined.setExpanded(true));
        assertTrue(combined.childPanes().stream().allMatch(Component::isVisible));
    }

    @Test
    void compositeHeaderUsesChevronIconAndFullWidthWithoutTofuGlyph() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel container = new JPanel();
            for (int i = 0; i < 4; i++) {
                container.add(toolBubble("output " + i, "Search " + i));
                container.add(Box.createVerticalStrut(4));
            }

            ToolThoughtCombiner.combine(container, false, null);

            MessageBubble combined = (MessageBubble) container.getComponent(0);
            combined.setSize(400, 60);
            layoutTree(combined);

            JLabel headerLabel = findLabelContaining(combined, "Execution Steps (4)");
            assertNotNull(headerLabel, "composite header label must show Execution Steps (4)");
            assertFalse(headerLabel.getText().contains("\u25B8") || headerLabel.getText().contains("\u25BE"),
                    "header must not use font-dependent Unicode triangles that render as tofu");
            Icon collapsedIcon = headerLabel.getIcon();
            assertNotNull(collapsedIcon, "collapsed header must use SVG chevron icon");
            assertTrue(headerLabel.getWidth() > headerLabel.getPreferredSize().width,
                    "header label must span the row instead of clamping to preferred width and clipping ')'");

            combined.setExpanded(true);
            Icon expandedIcon = headerLabel.getIcon();
            assertNotNull(expandedIcon, "expanded header must use SVG chevron icon");
            assertNotEquals(collapsedIcon, expandedIcon, "chevron icon must switch on expand");
            assertFalse(headerLabel.getText().contains("\u25B8") || headerLabel.getText().contains("\u25BE"));
        });
    }

    @Test
    void combineUnderHiddenFiltersKeepsHiddenCompositeAndRevealsOnUnhide() throws Exception {
        MessageFilterManager.setTypeHidden("tool", true);
        MessageFilterManager.setTypeHidden("thought", true);
        try {
            JPanel container = new JPanel();
            container.add(toolBubble("output", "Search"));
            container.add(Box.createVerticalStrut(4));
            container.add(thoughtBubble("thinking"));
            container.add(Box.createVerticalStrut(4));

            SwingUtilities.invokeAndWait(() -> ToolThoughtCombiner.combine(container, true, null));

            assertEquals(2, container.getComponentCount(),
                    "combined bubble and trailing strut must stay in container when all segments are filtered");
            assertTrue(container.getComponent(0) instanceof MessageBubble);
            MessageBubble combined = (MessageBubble) container.getComponent(0);
            assertEquals(Boolean.TRUE, combined.getClientProperty("nb-complete.combined"));
            @SuppressWarnings("unchecked")
            List<CollapsibleToolPane.ToolSegment> segments =
                    (List<CollapsibleToolPane.ToolSegment>) combined.getClientProperty("nb-complete.segments");
            assertNotNull(segments);
            assertEquals(2, segments.size());
            assertFalse(combined.isVisible(), "composite bubble must be hidden while all segment types are filtered");
            assertFalse(container.getComponent(1).isVisible(), "trailing strut must also be hidden");

            MessageFilterManager.setTypeHidden("tool", false);
            MessageFilterManager.setTypeHidden("thought", false);
            SwingUtilities.invokeAndWait(() -> TypeFilterApplier.applyVisibilityNow(container));

            assertTrue(combined.isVisible(), "composite bubble must reappear when filters are un-hidden");
            assertEquals(2, combined.childPanes().size());
            for (BaseCollapsiblePane pane : combined.childPanes()) {
                assertTrue(pane.isVisible(), "child pane must be visible after un-hiding filters");
            }
        } finally {
            MessageFilterManager.setTypeHidden("tool", false);
            MessageFilterManager.setTypeHidden("thought", false);
        }
    }

    private static void layoutTree(Container root) {
        root.doLayout();
        for (Component c : root.getComponents()) {
            if (c instanceof Container child) {
                layoutTree(child);
            }
        }
    }

    private static JLabel findLabelContaining(Container root, String needle) {
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel label && label.getText() != null && label.getText().contains(needle)) {
                return label;
            }
            if (c instanceof Container child) {
                JLabel found = findLabelContaining(child, needle);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
