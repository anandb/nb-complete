package github.anandb.netbeans.ui.components.chat;


import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleToolPane;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleActivityPane;
import github.anandb.netbeans.ui.components.collapsible.BaseCollapsiblePane;
import java.awt.Component;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.ListIterator;

import javax.swing.Box;
import javax.swing.JPanel;

import github.anandb.netbeans.support.PluginSettings;
import org.openide.util.NbBundle;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.pattern.ToolPrefixPattern;
import github.anandb.netbeans.ui.UIBundle;

/**
 * Combines individual tool/thought bubbles into a single composite
 * "Execution Steps" activity bubble. The combined bubble adopts the live
 * panes, so bodies are never rebuilt from strings. Shells are removed.
 */
// DSL-LEAF: not a controller — combines adjacent tool-call + thought activity
// panes into one collapsible (group header). Migration target:
// CombinedActivitySpec; the combination merge logic stays imperative.
public final class ToolThoughtCombiner {

    private ToolThoughtCombiner() {
    }

    /** True for the standalone compaction entries, which must not be folded into a group. */
    private static boolean isCompactionBubble(MessageBubble bubble) {
        String messageId = bubble.getMessageId();
        return messageId != null && messageId.startsWith("compaction:");
    }

    /**
     * Walks the container backwards and returns true if any individual (non-combined)
     * tool/thought bubble exists after the last user/assistant/combined bubble.
     * User and assistant bubbles act as turn separators — tool/thoughts before them
     * belong to a previous turn and must not be included.
     * Used as a fast-path early exit before the full combine scan.
     */
    private static boolean hasPendingIndividualToolThought(JPanel messagesContainer) {
        Component[] comps = messagesContainer.getComponents();
        for (int i = comps.length - 1; i >= 0; i--) {
            Component c = comps[i];
            if (c instanceof MessageBubble mb) {
                String role = mb.getRole();
                // User/assistant bubbles act as turn separators — stop here
                if ("user".equals(role) || "assistant".equals(role)) {
                    return false;
                }
                // Already-combined bubble also acts as a boundary
                if (Boolean.TRUE.equals(mb.getClientProperty("nb-complete.combined"))) {
                    return false;
                }
                // A compaction entry is a turn event marker: tool activity on its far side
                // belongs to a different segment of the conversation.
                if (isCompactionBubble(mb)) {
                    return false;
                }
                if ("tool".equals(role) || "thought".equals(role)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Scans the container for individual tool/thought bubbles, merges them
     * into one combined bubble, and updates the container.
     *
     * @param messagesContainer the container holding message bubbles
     * @param allBlocksExpanded whether combined blocks should start expanded
     * @param scrollController   used to release wheel-redirect listeners on
     *                           removed bubbles so they are not retained by the
     *                           controller's strong-keyed map (memory leak)
     */
    public static void combine(JPanel messagesContainer, boolean allBlocksExpanded,
                               ScrollController scrollController) {
        // Respect user preference: if unchecked, skip combining
        if (!PluginSettings.isCombineToolThoughtEnabled()) {
            return;
        }

        // Fast path: nothing pending after the last turn boundary — skip the
        // full scan.
        if (!hasPendingIndividualToolThought(messagesContainer)) {
            return;
        }

        // Find all individual tool/thought bubbles after the last
        // user/assistant/combined boundary. Scan only the tail region
        // to avoid O(N) per-call on the full container.
        List<Component> toRemove = new ArrayList<>();
        List<CollapsibleToolPane.ToolSegment> allSegments = new ArrayList<>();
        List<MessageBubble> owners = new ArrayList<>();
        int insertIndex = -1;

        Component[] comps = messagesContainer.getComponents();

        // Find scan start: after the last user, assistant, combined, or compaction bubble.
        // A compaction entry separates the activity before it from the activity after it.
        int scanStart = 0;
        for (int i = comps.length - 1; i >= 0; i--) {
            Component c = comps[i];
            if (c instanceof MessageBubble mb) {
                String role = mb.getRole();
                if ("user".equals(role) || "assistant".equals(role)
                        || Boolean.TRUE.equals(mb.getClientProperty("nb-complete.combined"))
                        || isCompactionBubble(mb)) {
                    scanStart = i + 1;
                    break;
                }
            }
        }

        List<Component> compList = Arrays.asList(comps);
        ListIterator<Component> it = compList.listIterator(scanStart);
        while (it.hasNext()) {
            Component c = it.next();
            if (c instanceof MessageBubble mb) {
                if (isCompactionBubble(mb)) {
                    // Boundary: never merge tool segments across a compaction entry.
                    break;
                }
                String role = mb.getRole();
                // Safety guard: stop if we cross a user/assistant boundary
                if ("user".equals(role) || "assistant".equals(role)) {
                    break;
                }
                if (("tool".equals(role) || "thought".equals(role))
                        && !Boolean.TRUE.equals(mb.getClientProperty("nb-complete.combined"))) {
                    if (insertIndex < 0) {
                        insertIndex = it.previousIndex();
                    }
                    String text = mb.getRawText();
                    if (text != null && !text.isEmpty()) {
                        String segTitle = mb.getToolTitle();
                        if ("thought".equals(role) && (segTitle == null || segTitle.isEmpty())) {
                            segTitle = NbBundle.getMessage(UIBundle.class, "LBL_ThinkingProcess");
                        } else if ("tool".equals(role) && (segTitle == null || segTitle.isEmpty())) {
                            segTitle = NbBundle.getMessage(UIBundle.class, "LBL_ToolFallback");
                        }
                        // For "read" tool segments, skip body content — show header only
                        if ("tool".equals(role) && segTitle != null) {
                            String stripped = ToolPrefixPattern.stripPrefix(segTitle);
                            int pos = stripped.indexOf(' ');
                            String firstWord = (pos > 1) ? stripped.substring(0, pos) : stripped;
                            if ("read".equalsIgnoreCase(firstWord)
                                    || "functions.read".equalsIgnoreCase(firstWord)
                                    || "functions.webfetch".equalsIgnoreCase(firstWord)) {
                                text = "";
                            }
                        }
                        allSegments.add(new CollapsibleToolPane.ToolSegment(
                                text, "thought".equals(role), segTitle));
                        owners.add(mb);
                    }
                    toRemove.add(c);
                    // Remove trailing strut as well
                    if (it.hasNext() && compList.get(it.nextIndex()) instanceof Box.Filler) {
                        toRemove.add(it.next());
                    }
                }
            }
        }

        if (allSegments.isEmpty()) {
            return;
        }

        // Adopt the live panes instead of rebuilding bodies from strings.
        // Each pane keeps its header, collapse state and copy button.
        // Keep the composite bubble even when all segments are currently hidden
        // by filters so un-hiding the filter later reveals the activity run.
        List<BaseCollapsiblePane> adopted = new ArrayList<>();
        for (int i = 0; i < owners.size(); i++) {
            MessageBubble owner = owners.get(i);
            CollapsibleToolPane.ToolSegment seg = allSegments.get(i);
            BaseCollapsiblePane pane = owner.detachPane();
            if (pane == null) {
                owner.finalizeStreaming(allBlocksExpanded, true);
                pane = owner.detachPane();
            }
            if (pane == null) {
                continue;
            }
            if (!seg.isThought() && seg.text().isEmpty()) {
                pane.setContent("");
            }
            pane.putClientProperty("nb-complete.segment", seg);
            adopted.add(pane);
        }

        // Adoption failed for every owner: removing the shells would delete the
        // whole activity run behind an empty header. Keep the individual bubbles.
        if (adopted.isEmpty()) {
            return;
        }

        // Remove from back to front to keep indices valid
        for (int ri = toRemove.size() - 1; ri >= 0; ri--) {
            Component removed = toRemove.get(ri);
            messagesContainer.remove(removed);
            if (scrollController != null) {
                scrollController.unfixMouseWheel(removed);
            }
        }

        // Create combined bubble holding the adopted panes behind a count caption
        String title = MessageBubble.executionStepsTitle(adopted.size());
        MessageBubble combined = new MessageBubble(
                MessageType.tool_call, "", null, title, MessageBubble.AvatarPosition.NONE);
        combined.adoptPanes(adopted);
        combined.setExpanded(allBlocksExpanded);
        combined.putClientProperty("nb-complete.combined", Boolean.TRUE);
        // Store ALL segments (unfiltered) for later re-filtering by applyTypeFilters()
        combined.putClientProperty("nb-complete.segments", allSegments);

        int shown = combined.applyCompositeFilter();
        boolean visible = shown > 0;
        combined.setVisible(visible);
        Component strut = Box.createVerticalStrut(4);
        strut.setVisible(visible);

        int safeIdx = Math.max(0, Math.min(insertIndex, messagesContainer.getComponentCount()));
        messagesContainer.add(combined, safeIdx);
        messagesContainer.add(strut, safeIdx + 1);
        messagesContainer.revalidate();
    }

    /**
     * Reconstructs a combined activity bubble directly from saved {@link CollapsibleToolPane.ToolSegment}s
     * without re-running {@link #combine}, preserving header-only segments (such as {@code read} tools
     * whose body text is intentionally empty) and unfiltered segment metadata.
     */
    static MessageBubble buildCombinedBubble(List<CollapsibleToolPane.ToolSegment> segments, boolean expanded) {
        if (segments == null || segments.isEmpty()) {
            return null;
        }
        List<BaseCollapsiblePane> panes = new ArrayList<>(segments.size());
        for (CollapsibleToolPane.ToolSegment seg : segments) {
            String title = seg.title();
            if (title == null || title.isEmpty()) {
                title = seg.isThought()
                        ? NbBundle.getMessage(UIBundle.class, "LBL_ThinkingProcess")
                        : NbBundle.getMessage(UIBundle.class, "LBL_ToolFallback");
            }
            CollapsibleActivityPane pane = new CollapsibleActivityPane(
                    title, seg.text() != null ? seg.text() : "", false);
            pane.putClientProperty("nb-complete.segment", seg);
            panes.add(pane);
        }
        String title = MessageBubble.executionStepsTitle(panes.size());
        MessageBubble combined = new MessageBubble(
                MessageType.tool_call, "", null, title, MessageBubble.AvatarPosition.NONE);
        combined.adoptPanes(panes);
        combined.setExpanded(expanded);
        combined.putClientProperty("nb-complete.combined", Boolean.TRUE);
        combined.putClientProperty("nb-complete.segments", List.copyOf(segments));
        int shown = combined.applyCompositeFilter();
        combined.setVisible(shown > 0);
        return combined;
    }
}
