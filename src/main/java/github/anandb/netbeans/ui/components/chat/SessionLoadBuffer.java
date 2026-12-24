package github.anandb.netbeans.ui.components.chat;


import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.MessageIdGenerator;
import github.anandb.netbeans.support.TokenCounter;
import github.anandb.netbeans.support.ToolDataExtractor;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;

import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.length;

/**
 * Bounded FIFO buffer for replayed messages during a session load.
 *
 * <p>Consecutive mergeable streaming chunks are coalesced in place so each logical
 * conversation message occupies a single slot regardless of how many wire chunks
 * delivered it. Conversation messages ({@code user} and {@code assistant}) are
 * tracked separately from tool/thought activity rows: when {@code maxMessages > 0},
 * oldest unpinned turns are evicted once the conversation count exceeds
 * {@code maxMessages}, and a hard ceiling of {@code 5 * maxMessages} total entries
 * prevents tool-heavy transcripts from growing unboundedly. When the queue holds up
 * to {@code maxMessages} conversation messages alongside activity rows (total count
 * greater than {@code maxMessages}), every retained entry in the queue is rendered.
 * Pinned evicted entries are retained in order ahead of the sliding window.</p>
 *
 * <p>On {@link #drain()}, entries are emitted as finalized non-streaming messages
 * with blank/dot-only assistant/thought entries and noise-only user entries already
 * filtered out.</p>
 */
final class SessionLoadBuffer {

    /** Hard ceiling multiplier on total queued entries (conversation + tool/thought). */
    static final int MAX_ENTRIES_MULTIPLIER = 5;

    record DrainResult(List<ProcessedMessage> messages, boolean firstUserEvicted) { }

    private final String sessionId;
    private final int maxMessages;
    private final int maxTotalEntries;
    private final boolean ignoresMessageIdForStreaming;
    private final boolean separateBubblesPerReplayChunk;
    private final Predicate<String> isPinned;
    private final Consumer<String> onSeenMessageId;

    private final ArrayDeque<BufferedEntry> queue = new ArrayDeque<>();
    private final List<ProcessedMessage> pinnedOverflow = new ArrayList<>();

    /** Count of user/assistant entries currently in {@link #queue}, excluding tool/thought rows. */
    private int conversationCount;
    private int totalTokens;
    private boolean seenAnyUser;
    private boolean firstUserEvicted;

    SessionLoadBuffer(String sessionId, int maxMessages,
                      boolean ignoresMessageIdForStreaming,
                      boolean separateBubblesPerReplayChunk,
                      Predicate<String> isPinned,
                      Consumer<String> onSeenMessageId) {
        this.sessionId = sessionId;
        this.maxMessages = Math.max(0, maxMessages);
        this.maxTotalEntries = this.maxMessages > 0
                ? (int) Math.min((long) this.maxMessages * MAX_ENTRIES_MULTIPLIER, Integer.MAX_VALUE)
                : 0;
        this.ignoresMessageIdForStreaming = ignoresMessageIdForStreaming;
        this.separateBubblesPerReplayChunk = separateBubblesPerReplayChunk;
        this.isPinned = isPinned != null ? isPinned : id -> false;
        this.onSeenMessageId = onSeenMessageId != null ? onSeenMessageId : id -> { };
    }

    /** Buffers one replayed message, coalescing chunks and evicting past the cap. */
    synchronized void offer(ProcessedMessage pm) {
        if (pm == null || pm.isIgnorable()) {
            return;
        }
        String text = pm.messageType() == MessageType.notice && isNotBlank(pm.rawText())
                ? pm.rawText()
                : (pm.text() == null ? "" : pm.text());
        String role = pm.messageType().roleName();

        if (pm.messageId() != null) {
            onSeenMessageId.accept(pm.messageId());
        }

        if (pm.messageType().isCompaction()) {
            offerCompaction(pm, text);
            return;
        }

        if (pm.messageType().isAssistant() && StartupInfoBubble.isStartupMessage(text)) {
            BufferedEntry banner = new BufferedEntry(pm, text, false, true, false);
            totalTokens += banner.countTokens(text);
            queue.addLast(banner);
            evictOverflow();
            return;
        }

        if (pm.streaming()) {
            boolean separateReplayChunk = pm.messageType() == MessageType.agent_message_chunk
                    && separateBubblesPerReplayChunk;
            if (!separateReplayChunk) {
                if (tryMergeIntoTail(pm, text, role)) {
                    return;
                }
                if ("assistant".equals(role) && pm.messageId() != null) {
                    BufferedEntry owner = findAssistantOwnerInCurrentTurn(pm.messageId());
                    if (owner != null) {
                        appendToEntry(owner, text, pm.toolTitle());
                        return;
                    }
                    if (MessageMergePolicy.isDotPlaceholder(text)) {
                        return;
                    }
                }
            }
        } else if (pm.messageType().isAssistant() && MessageMergePolicy.isDotPlaceholder(text)) {
            return;
        }

        discardEmptyUnownedTail();

        boolean isFirstUser = false;
        if ("user".equals(role) && !seenAnyUser) {
            seenAnyUser = true;
            isFirstUser = true;
        }
        BufferedEntry entry = new BufferedEntry(pm, text, false, false, isFirstUser);
        totalTokens += entry.countTokens(text);
        queue.addLast(entry);

        if (countsTowardCap(entry)) {
            conversationCount++;
        }
        evictOverflow();
    }

    /** Drops a trailing id-less blank/dot-only assistant or blank thought entry so it cannot consume a cap slot. */
    private void discardEmptyUnownedTail() {
        BufferedEntry tail = queue.peekLast();
        if (tail == null || tail.messageId != null || tail.compaction || tail.startupBanner) {
            return;
        }
        boolean dropAssistant = "assistant".equals(tail.role)
                && (isBlank(tail.text) || MessageMergePolicy.isDotPlaceholder(tail.text.toString()));
        boolean dropThought = "thought".equals(tail.role) && isBlank(tail.text);
        if (dropAssistant || dropThought) {
            queue.pollLast();
            if (countsTowardCap(tail)) {
                conversationCount--;
            }
        }
    }

    /** Total estimated tokens received across the entire replay so far (including evicted turns). */
    synchronized int totalTokens() {
        return totalTokens;
    }

    /** True when no buffered or pinned entries are held. */
    synchronized boolean isEmpty() {
        return pinnedOverflow.isEmpty() && queue.isEmpty();
    }

    /** Drains all retained entries as finalized non-streaming messages and clears the buffer. */
    synchronized DrainResult drain() {
        List<ProcessedMessage> result = new ArrayList<>(pinnedOverflow.size() + queue.size());
        result.addAll(pinnedOverflow);
        for (BufferedEntry entry : queue) {
            ProcessedMessage finalized = entry.toFinalizedMessage();
            if (finalized != null) {
                result.add(finalized);
            }
        }
        boolean evictedFirst = firstUserEvicted;
        queue.clear();
        pinnedOverflow.clear();
        conversationCount = 0;
        totalTokens = 0;
        seenAnyUser = false;
        firstUserEvicted = false;
        return new DrainResult(result, evictedFirst);
    }

    private void offerCompaction(ProcessedMessage pm, String text) {
        String id = pm.messageId();
        if (id != null) {
            for (BufferedEntry existing : queue) {
                if (existing.compaction && id.equals(existing.messageId)) {
                    existing.toolTitle = pm.toolTitle() == null ? "" : pm.toolTitle();
                    existing.text.setLength(0);
                    existing.text.append(text);
                    existing.status = pm.status();
                    return;
                }
            }
        }
        queue.addLast(new BufferedEntry(pm, text, true, false, false));
        evictOverflow();
    }

    private boolean tryMergeIntoTail(ProcessedMessage pm, String text, String role) {
        BufferedEntry tail = queue.peekLast();
        if (tail == null || !tail.streaming || tail.compaction || tail.startupBanner
                || !role.equals(tail.role)) {
            return false;
        }
        boolean canMerge = switch (role) {
            case "thought" -> true;
            case "notice" -> false;
            case "tool" -> {
                String lastTitle = defaultString(tail.toolTitle);
                yield MessageMergePolicy.canMergeMessages(pm.messageId(), tail.messageId)
                        || (pm.toolTitle() != null && pm.toolTitle().equals(lastTitle))
                        || (pm.toolTitle() != null && isBlank(lastTitle));
            }
            case "user" -> true;
            default -> ignoresMessageIdForStreaming
                    || MessageMergePolicy.canMergeMessages(pm.messageId(), tail.messageId);
        };
        if (!canMerge) {
            return false;
        }
        appendToEntry(tail, text, pm.toolTitle());
        return true;
    }

    private BufferedEntry findAssistantOwnerInCurrentTurn(String messageId) {
        Iterator<BufferedEntry> it = queue.descendingIterator();
        while (it.hasNext()) {
            BufferedEntry entry = it.next();
            if ("user".equals(entry.role)) {
                return null;
            }
            if ("assistant".equals(entry.role) && !entry.startupBanner
                    && entry.messageId != null
                    && MessageMergePolicy.canMergeMessages(messageId, entry.messageId)) {
                return entry;
            }
        }
        return null;
    }

    private void appendToEntry(BufferedEntry entry, String text, String toolTitle) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (length(entry.toolTitle) < length(toolTitle)) {
            entry.toolTitle = toolTitle;
        }
        entry.text.append(text);
        totalTokens += entry.countTokens(text);
    }

    private void evictOverflow() {
        if (maxMessages <= 0) {
            return;
        }
        boolean evictedForConversationCap = false;
        while (conversationCount > maxMessages && !queue.isEmpty()) {
            handleEvicted(queue.pollFirst());
            evictedForConversationCap = true;
        }
        if (evictedForConversationCap) {
            while (!queue.isEmpty() && !countsTowardCap(queue.peekFirst())) {
                handleEvicted(queue.pollFirst());
            }
        }
        while (maxTotalEntries > 0 && queue.size() > maxTotalEntries && !queue.isEmpty()) {
            handleEvicted(queue.pollFirst());
        }
    }

    private void handleEvicted(BufferedEntry entry) {
        if (entry == null) {
            return;
        }
        if (entry.firstUser) {
            firstUserEvicted = true;
        }
        if (countsTowardCap(entry)) {
            conversationCount--;
        }
        String resolvedId = resolveIdForPinCheck(entry);
        if (resolvedId != null && isPinned.test(resolvedId)) {
            ProcessedMessage finalized = entry.toFinalizedMessage();
            if (finalized != null) {
                pinnedOverflow.add(finalized);
            }
        }
    }

    private String resolveIdForPinCheck(BufferedEntry entry) {
        if (entry.messageId != null) {
            return entry.messageId;
        }
        if ("assistant".equals(entry.role) && !entry.startupBanner && sessionId != null) {
            String fullText = entry.text.toString();
            if (!isBlank(fullText) && !MessageMergePolicy.isDotPlaceholder(fullText)) {
                String generated = MessageIdGenerator.generate(sessionId, fullText);
                onSeenMessageId.accept(generated);
                return generated;
            }
        }
        return null;
    }

    private static boolean countsTowardCap(BufferedEntry entry) {
        return !entry.startupBanner && ("user".equals(entry.role) || "assistant".equals(entry.role));
    }

    private static final class BufferedEntry {
        final MessageType messageType;
        final String role;
        final String messageId;
        final String kind;
        String toolTitle;
        final StringBuilder text;
        final boolean streaming;
        String status;
        final boolean queued;
        final Level severity;
        final boolean compaction;
        final boolean startupBanner;
        final boolean firstUser;
        final TokenCounter tokenCounter = new TokenCounter();

        BufferedEntry(ProcessedMessage pm, String initialText,
                      boolean compaction, boolean startupBanner, boolean firstUser) {
            this.messageType = pm.messageType();
            this.role = pm.messageType().roleName();
            this.messageId = pm.messageId();
            this.kind = pm.kind();
            this.toolTitle = pm.toolTitle();
            this.text = new StringBuilder(initialText);
            this.streaming = pm.streaming();
            this.status = pm.status();
            this.queued = pm.queued();
            this.severity = pm.severity();
            this.compaction = compaction;
            this.startupBanner = startupBanner;
            this.firstUser = firstUser;
        }

        int countTokens(String chunk) {
            return tokenCounter.add(chunk);
        }

        ProcessedMessage toFinalizedMessage() {
            String body = text.toString();
            if (!startupBanner && !compaction) {
                if ("assistant".equals(role) && (isBlank(body) || MessageMergePolicy.isDotPlaceholder(body))) {
                    return null;
                }
                if ("thought".equals(role) && isBlank(body)) {
                    return null;
                }
                if ("user".equals(role)) {
                    body = ToolDataExtractor.stripEditorContext(
                            PreambleBlockPattern.stripFrom(body));
                    if (ToolDataExtractor.stripMessageNoise(body).isBlank()) {
                        return null;
                    }
                }
            }
            return new ProcessedMessage(
                    messageType,
                    body,
                    messageId,
                    kind,
                    toolTitle,
                    body,
                    false,
                    status,
                    queued,
                    severity);
        }
    }
}
