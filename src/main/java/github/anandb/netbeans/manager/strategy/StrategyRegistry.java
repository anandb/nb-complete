package github.anandb.netbeans.manager.strategy;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.pattern.SystemReminderPattern;
import github.anandb.netbeans.support.ToolDataExtractor;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.ModelRecords.MessageClassification;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.ToolCallData;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.model.UsageRecords.MessageEvent;
import github.anandb.netbeans.model.UsageRecords.MessageKind;
import github.anandb.netbeans.model.UsageRecords.MessageUsageRow;
import github.anandb.netbeans.model.UsageRecords.UsageUpdateRow;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.SteerEchoes;

import org.openide.util.Lookup;
import org.openide.util.lookup.ServiceProvider;

import static org.apache.commons.lang3.ObjectUtils.firstNonNull;
import static org.apache.commons.lang3.StringUtils.abbreviate;
import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

import org.apache.commons.lang3.Strings;

import java.util.logging.Level;

@ServiceProvider(service = UpdateDispatcher.class)
public class StrategyRegistry implements UpdateDispatcher {
    private static final Logger LOG = Logger.from(StrategyRegistry.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private static final Cache<String, Map<String, ToolCallData>> TOOL_CALL_CACHE =
        Caffeine.newBuilder()
            .expireAfterAccess(60, TimeUnit.MINUTES)
            .maximumSize(1024)
            .recordStats()
            .build();

    /** Guards CAP-6 message counting against re-counting the same streamed message id. */
    private static final Cache<String, Boolean> COUNTED_MESSAGES =
        Caffeine.newBuilder()
            .expireAfterAccess(30, TimeUnit.MINUTES)
            .maximumSize(20_000)
            .build();

    /** Guards per-message usage capture against a repeated notification for one message id. */
    private static final Cache<String, Boolean> CAPTURED_USAGE =
        Caffeine.newBuilder()
            .expireAfterAccess(30, TimeUnit.MINUTES)
            .maximumSize(20_000)
            .build();

    /** Per-run compaction state (summary text and last status) by session and compaction id. */
    private static final Cache<String, Map<String, CompactionBuffer>> COMPACTION_SUMMARIES =
        Caffeine.newBuilder()
            .expireAfterAccess(60, TimeUnit.MINUTES)
            .maximumSize(1024)
            .build();

    /** Active opencode compaction id per session; the meta event carries no id of its own. */
    private static final Cache<String, String> OPENCODE_COMPACTION_IDS =
        Caffeine.newBuilder()
            .expireAfterAccess(60, TimeUnit.MINUTES)
            .maximumSize(1024)
            .build();

    /** Per-session sequence behind the synthetic opencode compaction ids. */
    private static final Cache<String, AtomicInteger> OPENCODE_COMPACTION_SEQ =
        Caffeine.newBuilder()
            .expireAfterAccess(60, TimeUnit.MINUTES)
            .maximumSize(1024)
            .build();

    public StrategyRegistry() {
    }

    public static StrategyRegistry getInstance() {
        UpdateDispatcher dispatcher = Lookup.getDefault().lookup(UpdateDispatcher.class);
        if (dispatcher instanceof StrategyRegistry reg) {
            return reg;
        }
        throw new IllegalStateException(
                "StrategyRegistry not found in Lookup — @ServiceProvider registration is broken");
    }

    /** Invalidates the per-session deduplication and compaction caches. */
    public static void invalidateSession(String sessionId) {
        TOOL_CALL_CACHE.invalidate(sessionId);
        COMPACTION_SUMMARIES.invalidate(sessionId);
        OPENCODE_COMPACTION_IDS.invalidate(sessionId);
        OPENCODE_COMPACTION_SEQ.invalidate(sessionId);
    }

    /** Dispatches a SessionUpdate to the appropriate extraction logic via a type switch. */
    @Override
    public void handle(SessionUpdate update, UIHandler handler) {
        String type = update.type();
        if (type == null) {
            LOG.warn("Received a message with NULL type {0}", update);
            LOG.fine("Unknown update payload: {0}", update);
            return;
        }

        type = defaultIfBlank(reClassify(update), update.type());
        if (hasAnnotationFilter(update) && shouldSkip(update.content())) {
            LOG.fine("Ignoring message type={0}: annotation filter matched, update={1}", type, update);
            return;
        }

        LOG.fine("Processing update type: {0}", type);

        switch (type) {
            case "config_option_update" -> {
                if (update.update() != null) {
                    handler.updateConfig(update.update().configOptions());
                }
            }

            case "usage_update" -> {
                if (update.update() != null) {
                    handler.updateUsage(update.update().used(), update.update().size());
                    captureUsageUpdate(update);
                }
            }

            case "message_usage" -> captureMessageUsage(update);

            case "compaction_update", "compaction_summary_chunk" -> renderCompaction(update, handler, type);

            case "notice" -> renderNotice(update, handler);

            case "status_message" -> {
                JsonNode notice = update.statusMessage();
                String message = notice != null ? notice.path("message").asText("") : "";
                if (isBlank(message)) {
                    LOG.fine("Ignoring status_message without a message, update={0}", update);
                    return;
                }
                handler.showStatus(message);
            }

            case "system_notice" -> {
                String message = extractText(update.content());
                if (isBlank(message)) {
                    LOG.fine("Ignoring system_notice without a message, update={0}", update);
                    return;
                }
                handler.onSystemNotice(update.kind(), message);
            }

            case "session_info_update" -> {
                // Session data is merged into SessionManager's cache before strategy
                // dispatch. Do not refresh the list for retry metadata updates.
                notifyQueuedSteer(update, handler);
                showHarnessMetaStatus(update, handler);
            }

            case "current_mode_update" -> {
                // Mode changes are reflected through config_option_update
                // (category="mode"); nothing to render from this payload.
            }

            case "available_commands_update" -> {
                // Already handled by ProcessManager notification handler;
                // nothing to display or update here.
            }

            case "agent_thought_chunk" -> {
                String text = extractText(update.content());
                if (isSystemPromptThought(text)) {
                    LOG.fine("Ignoring harness system-prompt thought");
                    return;
                }
                captureMessage(update, MessageKind.THOUGHT);
                String tTitle = SubAgentTitleResolver.resolve(null,
                        update.params() != null ? update.params().sessionId() : null,
                        "Sub-Agent", "Thinking");
                handler.displayMessage(new ProcessedMessage.Builder()
                        .messageType(MessageType.valueOf(update.type()))
                        .text(text)
                        .messageId(update.messageId())
                        .kind(update.kind())
                        .toolTitle(tTitle)
                        .rawText(text)
                        .streaming(true)
                        .build());
            }

            case "user_message_chunk" -> {
                String text = extractText(update.content());
                if (isBlank(text)) {
                    LOG.fine("Ignoring user_message_chunk: empty text, update={0}", update);
                    return;
                }
                captureMessage(update, MessageKind.USER);
                String userSessionId = update.params() != null ? update.params().sessionId() : null;
                // The echo is the turn consuming the steer: whatever was queued has landed.
                handler.onSteerQueued(userSessionId, update.messageId(), false);
                if (SteerEchoes.consume(userSessionId, update.messageId())) {
                    LOG.fine("Skipping echoed steer {0}: already rendered locally", update.messageId());
                    return;
                }
                // `_session/steering` reports an outcome instead of a message id, so that echo is
                // matched by text; only the steer we drew locally is registered here.
                if (SteerEchoes.consumeText(userSessionId, text)) {
                    LOG.fine("Skipping text-matched echoed steer for session {0}", userSessionId);
                    return;
                }
                // Harness reminders never enter the transcript: they are replay state and
                // are dropped. Notice blocks are not stripped — ACP notices arrive as
                // their own update and are rendered as entries.
                String body = SystemReminderPattern.stripFrom(text);
                if (isBlank(body)) {
                    LOG.fine("Ignoring user_message_chunk: only harness reminders, update={0}", update);
                    return;
                }
                handler.displayMessage(buildStreamingMessage(update, body));
            }

            case "agent_message_chunk" -> {
                String text = extractMarkdown(update.content());
                captureMessage(update, MessageKind.ASSISTANT);
                ProcessedMessage msg = buildStreamingMessage(update, text);
                if (msg.messageType() != null) {
                    handler.displayMessage(msg);
                }
            }

            case "tool_call_update", "tool_call" -> {
                ExternalMcpToolCapture.capture(update);
                if (isPlanToolCall(update)) {
                    LOG.fine("Ignoring tool_call: plan tool call, update={0}", update);
                    return;
                }

                if (ToolDataExtractor.isDetailLessToolCall(update)) {
                    LOG.fine("Ignoring tool_call: no detail beyond the tool name, update={0}", update);
                    return;
                }

                final String sessionId = update.params() != null ? update.params().sessionId() : null;
                final String messageId = update.messageId();
                if (isBlank(messageId) || isBlank(sessionId)) {
                    LOG.fine("Ignoring tool_call: blank messageId or sessionId, update={0}", update);
                    return;
                }
                final String command = update.command();
                final String kind = update.kind();
                Map<String, ToolCallData> sessionMap = TOOL_CALL_CACHE.get(sessionId, k -> new ConcurrentHashMap<>());
                ToolCallData fresh = new ToolCallData(messageId, command);
                ToolCallData existing = sessionMap.putIfAbsent(messageId, fresh);
                if (existing == null) {
                    captureMessage(update, MessageKind.TOOL);
                }
                ToolCallData data = existing != null ? existing : fresh;
                // Wrap isDone() check + process + shouldDisplay under the same
                // lock to prevent TOCTOU: a concurrent update could set status
                // to "completed" between the isDone() guard and the process call,
                // and shouldDisplay() reads lastDisplayedText unsynchronized.
                // Java's synchronized is reentrant, so the nested lock inside
                // processToolMessage is safe.
                synchronized (data) {
                    if (data.isDone()) {
                        LOG.fine("Ignoring tool_call: already completed, update={0}", update);
                        return;
                    }

                    ProcessedMessage target = processToolMessage(data, command, update, kind, messageId);
                    if (Strings.CS.contains(target.rawText(), "Could not find oldString in the file.")) {
                        LOG.fine("Ignoring tool_call: Failed Edit, update={0}", update);
                        return;
                    } else if (Strings.CS.contains(target.rawText(), "No changes to apply: oldString and newString are identical")) {
                        LOG.fine("Ignoring tool_call: Failed Edit, update={0}", update);
                        return;
                    }

                    if (data.shouldDisplay(target.text())) {
                        handler.displayMessage(target);
                    }
                }
            }

            case "message" -> {
                Message msg = update.message();
                if (msg == null) {
                    LOG.fine("Ignoring message: null message object, update={0}", update);
                    return;
                }
                String role = msg.type() != null ? msg.type() : "assistant";
                StringBuilder sb = new StringBuilder();
                if ("user".equals(role) && msg.prompt() != null) {
                    if (msg.prompt().text() != null) sb.append(msg.prompt().text());
                    appendParts(sb, msg.prompt().parts(), "\n", false);
                } else if (msg.completion() != null) {
                    if (msg.completion().text() != null) sb.append(msg.completion().text());
                    appendParts(sb, msg.completion().parts(), "\n\n", true);
                }
                String text = sb.toString().stripTrailing();
                if (isBlank(text)) {
                    LOG.warn("Message: empty text for msgId={0}, role={1}, skipping display",
                        new Object[]{msg.id(), role});
                    return;
                }
                MessageType msgType = "user".equals(role)
                    ? MessageType.user_message_chunk
                    : MessageType.agent_message_chunk;
                ProcessedMessage target = new ProcessedMessage.Builder()
                        .messageType(msgType)
                        .text(text)
                        .messageId(msg.id())
                        .rawText(text)
                        .streaming(false)
                        .build();
                if (target.messageType() != null) {
                    handler.displayMessage(target);
                }
            }

            case "plan" -> {
                JsonNode entriesNode = update.update() != null ? update.update().entries() : null;
                if (entriesNode == null || !entriesNode.isArray()) {
                    LOG.fine("Ignoring plan update: no entries array, update={0}", update);
                    return;
                }
                List<PlanEntry> entries = sortedPlanEntries(entriesNode);
                if (entries == null) {
                    return;
                }
                if (entries.isEmpty()) {
                    LOG.fine("Ignoring plan update: empty entries, update={0}", update);
                    return;
                }
                // The plan renders in the slideout above the message thread
                // (ui/PlanPanel), not as a chat bubble.
                handler.updatePlan(entries);
            }

            case "plan_update" -> renderPlanUpdate(update, handler);

            case "plan_removed" -> renderPlanRemoved(update, handler);

            default -> {
                LOG.warn("Received unknown ACP session update type: {0}", type);
                LOG.fine("Unknown update payload: {0}", update);
            }
        }
    }

    public boolean hasAnnotationFilter(SessionUpdate update) {
        String t = update.type();
        return MessageType.agent_message_chunk.name().equals(t)
            || MessageType.agent_thought_chunk.name().equals(t)
            || MessageType.user_message_chunk.name().equals(t);
    }

    /** A harness that sends its system prompt as a thought chunk (OpenHands) hides it, not reasoning. */
    private static boolean isSystemPromptThought(String text) {
        if (text == null || !text.startsWith("System Prompt:")) {
            return false;
        }
        ProcessControl proc = Lookup.getDefault().lookup(ProcessControl.class);
        Harness caps = proc == null ? null : proc.getCapabilities();
        return caps != null && caps.sendsSystemPromptAsThought();
    }

    // ---------------------------------------------------------------
    // Annotation filtering
    // ---------------------------------------------------------------

    private boolean shouldSkip(JsonNode content) {
        if (content == null || !content.isObject() || !content.has("annotations")) return false;
        JsonNode annotations = content.get("annotations");

        if (annotations == null || !annotations.isObject()) return false;
        if (annotations.has("audience") && annotations.get("audience").isArray()) {
            for (JsonNode aud : annotations.get("audience")) {
                if ("assistant".equals(aud.asText()))
                    return true;
            }
        }

        if (annotations.has("tags") && annotations.get("tags").isArray()) {
            for (JsonNode tag : annotations.get("tags")) {
                if ("hidden".equals(tag.asText()))
                    return true;
            }
        }

        return false;
    }

    // ---------------------------------------------------------------
    // Type reclassification
    // ---------------------------------------------------------------

    private String reClassify(SessionUpdate update) {
        String type = update.type();
        if (update.update() == null) {
            return type;
        }
        // Synthetic harness notices are account-wide, and compaction updates are state, not
        // tool output: the DCP and other text heuristics below must not reclassify either.
        MessageType messageType = update.update().type();
        if (messageType != null
                && (messageType == MessageType.system_notice || messageType == MessageType.notice
                        || messageType.isCompaction())) {
            return type;
        }
        try {
            JsonNode content = update.content();
            String text = (content != null && content.isObject() && content.has("text"))
                    ? content.get("text").asText()
                    : MAPPER.writeValueAsString(content);
            var meta = ToolDataExtractor.classify(update.update().type(), text, update.kind(), update.update().title());
            if (meta.type() != update.update().type()) {
                type = meta.type().name();
            }
        } catch (JsonProcessingException e) {
            LOG.fine("Problem converting node to json {0}", update.messageId());
        }
        return type;
    }

    // ---------------------------------------------------------------
    // Extraction helpers
    // ---------------------------------------------------------------

    /** Builds a streaming ProcessedMessage from a SessionUpdate and extracted text. */
    private static ProcessedMessage buildStreamingMessage(SessionUpdate update, String text) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.valueOf(update.type()))
                .text(text)
                .messageId(update.messageId())
                .kind(update.kind())
                .rawText(text)
                .streaming(true)
                .build();
    }

    /** Extracts plain text from a JsonNode content structure. */
    private static String extractText(JsonNode content) {
        if (content == null) return "";
        if (content.isTextual()) return content.asText();
        if (content.has("text")) return content.get("text").asText();

        StringBuilder sb = new StringBuilder();
        if (content.isArray()) {
            for (JsonNode part : content) {
                if (part.has("type") && "text".equals(part.get("type").asText()) && part.has("text")) {
                    sb.append(part.get("text").asText());
                }
            }
        }

        String result = sb.toString();
        if (result.isEmpty()) {
            LOG.fine("Could not extract non-empty text from content: {0}", content);
        }
        return result;
    }

    /** An image MIME type safe to place in a markdown data URL. */
    private static final Pattern IMAGE_MIME = Pattern.compile("image/[A-Za-z0-9.+-]+", Pattern.CASE_INSENSITIVE);

    /** Base64 payload characters, including the line breaks some agents insert. */
    private static final Pattern BASE64_PAYLOAD = Pattern.compile("[A-Za-z0-9+/=\\r\\n]+");

    /** Characters of base64 payload accepted for one inline image (~10 MB decoded). */
    private static final int MAX_INLINE_IMAGE_CHARS = 14 * 1024 * 1024;

    /**
     * Display markdown for an ACP content block. Text stays text; an {@code image}
     * block becomes an inline markdown data URL so it renders as part of the
     * message body. Audio and resource blocks are dropped.
     */
    static String extractMarkdown(JsonNode content) {
        if (content == null) {
            return "";
        }
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                String markdown = blockMarkdown(part);
                if (!markdown.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(markdown);
                }
            }
            return sb.toString();
        }
        return blockMarkdown(content);
    }

    private static String blockMarkdown(JsonNode part) {
        if (part == null || !part.isObject()) {
            return "";
        }
        String type = part.path("type").asText("");
        // Some harnesses (and synthesized updates) omit the block type on text.
        if (type.isEmpty() || "text".equals(type)) {
            return part.path("text").asText("");
        }
        if ("image".equals(type)) {
            return imageMarkdown(part.path("mimeType").asText(""), part.path("data").asText(""));
        }
        return "";
    }

    /**
     * Inline markdown image for a validated payload. Malformed payloads degrade to a
     * text placeholder; the MIME type is pattern-checked so it cannot inject markdown.
     */
    private static String imageMarkdown(String mimeType, String data) {
        if (mimeType.isEmpty()) {
            return "";
        }
        if (!IMAGE_MIME.matcher(mimeType).matches()) {
            return "[Image]";
        }
        if (data.isEmpty() || data.length() > MAX_INLINE_IMAGE_CHARS
                || !BASE64_PAYLOAD.matcher(data).matches()) {
            return "[Image: " + mimeType + "]";
        }
        return "![image](data:" + mimeType + ";base64," + data + ")";
    }

    /** Detects plan tool calls by inspecting the output structure. */
    static boolean isPlanToolCall(SessionUpdate update) {
        if (!"completed".equals(update.status())) return false;
        JsonNode rawOutput = update.update() != null ? update.update().rawOutput() : null;
        if (rawOutput == null || !rawOutput.has("output")) return false;
        JsonNode output = rawOutput.get("output");
        if (!output.isTextual()) return false;
        try {
            String outText = output.asText().trim();
            if (!outText.startsWith("[")) return false;
            // Guard: next non-whitespace char must be '{' (plan entries are [{...}])
            // This avoids JsonParseException on git log lines like "[main abc123]..."
            int idx = 1;
            while (idx < outText.length() && outText.charAt(idx) <= ' ') idx++;
            if (idx >= outText.length() || outText.charAt(idx) != '{') return false;
            JsonNode arr = MAPPER.readTree(outText);
            if (!arr.isArray() || arr.isEmpty()) return false;
            JsonNode first = arr.get(0);
            return first.has("content") && first.has("status") && first.has("priority");
        } catch (Exception e) {
            LOG.warn("Skipping unparseable tool_call update: {0}", ExceptionUtils.getMessage(e));
            return false;
        }
    }

    /** Builds a ProcessedMessage for a tool call, using the dedup cache for state accumulation. */
    private static ProcessedMessage processToolMessage(ToolCallData data, final String command,
                                                        SessionUpdate update, String kind, final String messageId) {
        String tt;
        String text;
        MessageClassification m;
        synchronized (data) {
            String effectiveCommand = data.setCommand(command);
            data.setStatus(defaultIfBlank(update.status(), "completed"));

            // For edit tools, include the file path in the body
            String filePath = null;
            if (update.update() != null && update.update().rawInput() != null
                    && update.update().rawInput().isObject()) {
                JsonNode ri = update.update().rawInput();
                filePath = ri.has("path") ? ri.get("path").asText(null) : null;
            }
            if (filePath == null && ToolDataExtractor.isEditToolCall(update, kind)) {
                filePath = ToolDataExtractor.extractEditFilePath(update);
            }
            String pathPrefix = isNotBlank(filePath) ? filePath + "\n\n" : "";

            text = data.setText(new StringBuilder()
                    .append(pathPrefix)
                    .append(isNotBlank(effectiveCommand) ? "$ " : "")
                    .append(abbreviate(effectiveCommand, 80))
                    .append(isNotBlank(effectiveCommand) ? "\n\n" : "")
                    .append(firstNonNull(ToolDataExtractor.contentText(update.content()), ""))
                    .toString());
            m = ToolDataExtractor.classify(update.update().type(), text, kind, update.update().title());
            String extractedTitle = ToolDataExtractor.extractToolTitle(defaultString(messageId), text, m, update);
            extractedTitle = SubAgentTitleResolver.resolve(extractedTitle,
                    update.params() != null ? update.params().sessionId() : null,
                    "Sub-Agent", extractedTitle);
            tt = data.setTitle(titleWithIntent(extractedTitle, update));
            kind = data.setKind(kind);
        }

        return new ProcessedMessage.Builder()
                .messageType(m.type())
                .text(text)
                .messageId(defaultString(messageId))
                .kind(kind)
                .toolTitle(tt)
                .rawText(text)
                .streaming(true)
                .status(defaultString(update.status()))
                .build();
    }

    /**
     * Appends omp's brief intent label ({@code _meta.intent}) to the tool title. omp puts
     * the command or eval cell text in the title, so the intent would otherwise be
     * invisible; when the title already is the intent, nothing is appended.
     */
    private static String titleWithIntent(String title, SessionUpdate update) {
        JsonNode meta = update.meta();
        JsonNode intentNode = meta != null ? meta.get("intent") : null;
        if (intentNode == null || !intentNode.isTextual()) {
            return title;
        }
        String intent = intentNode.asText().trim();
        String current = defaultString(title).trim();
        if (intent.isEmpty()
                || current.toLowerCase(Locale.ROOT).contains(intent.toLowerCase(Locale.ROOT))) {
            return title;
        }
        return current.isEmpty() ? intent : title + " · " + intent;
    }

    /** Appends ContentPart display text to a StringBuilder with a separator. */
    private void appendParts(StringBuilder sb, List<Message.ContentPart> parts, String separator,
                             boolean imagesAsMarkdown) {
        if (parts == null) return;
        for (Message.ContentPart part : parts) {
            String pt = imagesAsMarkdown ? part.toMarkdown() : part.getDisplayText();
            if (pt != null && !pt.isEmpty()) {
                if (sb.length() > 0) sb.append(separator);
                sb.append(pt);
            }
        }
    }

    /** Parses and priority-sorts a plan entries array; null on malformed input. */
    private static List<PlanEntry> sortedPlanEntries(JsonNode entriesNode) {
        if (entriesNode == null || !entriesNode.isArray()) {
            return null;
        }
        try {
            List<PlanEntry> entries = MAPPER.convertValue(
                    entriesNode, new TypeReference<List<PlanEntry>>() {});
            List<PlanEntry> sorted = new ArrayList<>(entries);
            sorted.sort(Comparator.comparingInt(e -> priorityWeight(e.priority())));
            return sorted;
        } catch (Exception e) {
            LOG.warn("Failed to deserialize plan entries: {0}", ExceptionUtils.getMessage(e));
            return null;
        }
    }

    /**
     * Handles ACP keyed plan updates. {@code plan_update} carries a plan object with
     * {@code type}, {@code planId} and either {@code entries} (items) or {@code content}
     * plus optional {@code path} (markdown). Unknown shapes are ignored.
     */
    private static void renderPlanUpdate(SessionUpdate update, UIHandler handler) {
        SessionUpdate.UpdateData data = update.update();
        JsonNode payload = data != null ? data.plan() : null;
        if (payload == null || !payload.isObject()) {
            LOG.fine("Ignoring plan_update without a plan object, update={0}", update);
            return;
        }
        String planId = payload.path("planId").asText("");
        if (isBlank(planId)) {
            LOG.fine("Ignoring plan_update without a planId, update={0}", update);
            return;
        }
        String type = payload.path("type").asText("");
        switch (type) {
            case "items" -> {
                List<PlanEntry> entries = sortedPlanEntries(payload.get("entries"));
                if (entries == null) {
                    LOG.fine("Ignoring plan_update items without an entries array, update={0}", update);
                    return;
                }
                handler.updatePlanItems(planId, entries);
            }
            case "markdown" -> {
                JsonNode contentNode = payload.get("content");
                String content = contentNode != null && contentNode.isTextual()
                        ? contentNode.asText() : "";
                JsonNode pathNode = payload.get("path");
                String path = pathNode != null && pathNode.isTextual() ? pathNode.asText() : null;
                handler.updatePlanMarkdown(planId, content, path);
            }
            default -> LOG.fine("Ignoring plan_update with unsupported plan type: {0}", type);
        }
    }

    /** Handles {@code plan_removed}: drops the keyed plan; unknown ids are ignored. */
    private static void renderPlanRemoved(SessionUpdate update, UIHandler handler) {
        SessionUpdate.UpdateData data = update.update();
        String planId = data != null ? data.planId() : null;
        if (isBlank(planId)) {
            LOG.fine("Ignoring plan_removed without a planId, update={0}", update);
            return;
        }
        handler.removePlan(planId);
    }

    /** Maps a priority string to a sort weight (1 = highest). */
    private static int priorityWeight(String priority) {
        if (priority == null) return 3;
        return switch (priority.toLowerCase()) {
            case "high" -> 1;
            case "medium" -> 2;
            case "low" -> 3;
            default -> 3;
        };
    }

    /**
     * Captures a {@code usage_update} notification as one stats row. The cost
     * object may be absent; such a row is still recorded with 0 USD, because a
     * free or cost-less update is never skipped.
     */
    private static void captureUsageUpdate(SessionUpdate update) {
        if (!captureAllowed()) {
            return;
        }
        UsageStatsStore store = Lookup.getDefault().lookup(UsageStatsStore.class);
        if (store == null) {
            return;
        }
        String sessionId = update.params() != null ? update.params().sessionId() : null;
        if (isBlank(sessionId)) {
            return;
        }
        SessionUpdate.UpdateData data = update.update();
        JsonNode cost = data.cost();
        double amount = cost != null && cost.hasNonNull("amount") ? cost.get("amount").asDouble(0) : 0;
        String currency = cost != null && cost.hasNonNull("currency")
                ? cost.get("currency").asText("USD") : "USD";
        store.recordUsageUpdate(new UsageUpdateRow(attribution(sessionId), System.currentTimeMillis(),
                data.used() != null ? data.used() : 0, data.size(), amount, currency));
    }

    /**
     * Records one goose {@code message_usage} notification. Session replay sends these
     * again on load, so the load window is skipped like every other capture, and a
     * repeated message id inside a live turn is deduped. Compaction usage carries no
     * message id and is stored, since it is real spend.
     */
    private static void captureMessageUsage(SessionUpdate update) {
        if (!captureAllowed()) {
            return;
        }
        JsonNode usage = update.usage();
        String sessionId = update.params() != null ? update.params().sessionId() : null;
        if (usage == null || !usage.isObject() || isBlank(sessionId)) {
            return;
        }
        UsageStatsStore store = Lookup.getDefault().lookup(UsageStatsStore.class);
        if (store == null) {
            return;
        }
        String messageId = update.messageId();
        if (isNotBlank(messageId)
                && CAPTURED_USAGE.asMap().putIfAbsent(sessionId + '|' + messageId, Boolean.TRUE) != null) {
            return;
        }
        long input = usage.path("inputTokens").asLong(0);
        long output = usage.path("outputTokens").asLong(0);
        long total = usage.hasNonNull("totalTokens") ? usage.get("totalTokens").asLong() : input + output;
        store.recordMessageUsage(new MessageUsageRow(attribution(sessionId, update), System.currentTimeMillis(),
                messageId, input, output, total,
                optLong(usage, "cacheReadTokens"), optLong(usage, "cacheWriteTokens"),
                usage.hasNonNull("cost") ? usage.get("cost").asDouble() : null,
                optLong(usage, "elapsedMs"), optLong(usage, "timeToFirstTokenMs"),
                usage.path("isCompaction").asBoolean(false)));
    }

    /** Reads an optional numeric field as a {@code Long}; absent or non-numeric is null. */
    private static Long optLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isNumber() ? value.asLong() : null;
    }

    /**
     * Counts one user, assistant, tool or thought update for the overview
     * message total. A repeated {@code messageId} is counted once, so a chatty
     * streaming harness does not inflate the count.
     */
    private static void captureMessage(SessionUpdate update, MessageKind kind) {
        if (!captureAllowed()) {
            return;
        }
        UsageStatsStore store = Lookup.getDefault().lookup(UsageStatsStore.class);
        if (store == null) {
            return;
        }
        String sessionId = update.params() != null ? update.params().sessionId() : null;
        if (isBlank(sessionId) || !firstCount(sessionId, kind, update.messageId())) {
            return;
        }
        store.recordMessage(new MessageEvent(attribution(sessionId, update), System.currentTimeMillis(), kind));
    }

    /** True the first time a (session, kind, messageId) triple is seen. */
    private static boolean firstCount(String sessionId, MessageKind kind, String messageId) {
        if (isBlank(messageId)) {
            return true;
        }
        String key = sessionId + '|' + kind + '|' + messageId;
        return COUNTED_MESSAGES.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    /**
     * False only while the plugin is loading a session and the harness is
     * replaying history. Replayed updates are not new events: counting them
     * makes the overview message total climb on every reload, and recording
     * their {@code usage_update} rows re-sums cost and tokens already captured.
     * Replay chunks carry no {@code messageId}, so the per-id dedup cannot
     * filter them — the load window is the only reliable signal.
     */
    static boolean shouldCapture(SessionState state) {
        return state != SessionState.LOADING;
    }

    private static boolean captureAllowed() {
        SessionExportControl export = Lookup.getDefault().lookup(SessionExportControl.class);
        if (export != null && export.isTranscriptCaptureActive()) {
            return false;
        }
        SessionQuery sessions = Lookup.getDefault().lookup(SessionQuery.class);
        return shouldCapture(sessions != null ? sessions.getCurrentState() : null);
    }

    /**
     * Resolves the session's harness, model and project at capture time. Harness
     * and model come from the in-memory current values for the session the
     * message belongs to, so a message from a previously open session is never
     * stamped with the wrong harness or model.
     */
    private static Attribution attribution(String sessionId) {
        SessionQuery sessions = Lookup.getDefault().lookup(SessionQuery.class);
        if (sessions == null) {
            return new Attribution(sessionId, null, null, null);
        }
        return new Attribution(sessionId, sessions.getHarnessId(),
                sessions.getSessionModelId(sessionId), sessions.getSessionDirectory(sessionId));
    }

    /**
     * Attribution for a message-bearing update: the harness reports which model actually
     * answered in {@code _meta.goose.inference}, which can differ from the dropdown value
     * (a resolved variant, or a sub-agent on another model). Falls back to the session's
     * current model when the harness is silent.
     */
    private static Attribution attribution(String sessionId, SessionUpdate update) {
        Attribution base = attribution(sessionId);
        String resolved = resolvedModel(update);
        return resolved == null ? base
                : new Attribution(base.sessionId(), base.harnessId(), resolved, base.project());
    }

    /** {@code _meta.goose.inference.resolvedModel}, falling back to the requested model. */
    private static String resolvedModel(SessionUpdate update) {
        JsonNode meta = update.meta();
        if (meta == null || !meta.isObject()) {
            return null;
        }
        JsonNode inference = meta.path("goose").path("inference");
        if (!inference.isObject()) {
            return null;
        }
        String resolved = inference.path("resolvedModel").asText("");
        if (isNotBlank(resolved)) {
            return resolved;
        }
        String requested = inference.path("requestedModel").asText("");
        return isNotBlank(requested) ? requested : null;
    }

    /**
     * goose accepts a steer into the running turn and announces it on {@code session_info_update}
     * as {@code _meta.goose.queuedSteer {messageId, runId}}. Until the matching
     * {@code user_message_chunk} echo arrives the turn has not consumed the text, so the bubble
     * is drawn as queued rather than pretending it landed.
     */
    private static void notifyQueuedSteer(SessionUpdate update, UIHandler handler) {
        JsonNode meta = update.meta();
        if (meta == null || !meta.isObject()) {
            return;
        }
        JsonNode queued = meta.path("goose").path("queuedSteer");
        if (!queued.isObject()) {
            return;
        }
        String messageId = queued.path("messageId").asText("");
        if (isBlank(messageId)) {
            LOG.fine("Ignoring queuedSteer without a messageId: {0}", queued);
            return;
        }
        handler.onSteerQueued(update.params() != null ? update.params().sessionId() : null, messageId, true);
    }

    /**
     * Surfaces opencode's per-session {@code _meta} status: a scheduled provider retry and
     * compaction progress. Other harnesses leave both keys out, so this is a no-op for them.
     * A retry object without a positive attempt is malformed, not cleared: only an explicit
     * null clears the indicator, so a bad payload cannot wipe a live countdown.
     */
    private static void showHarnessMetaStatus(SessionUpdate update, UIHandler handler) {
        JsonNode meta = update.meta();
        if (meta == null || !meta.isObject()) {
            return;
        }
        JsonNode retry = meta.get("opencode/retry");
        if (retry != null) {
            if (retry.isNull()) {
                handler.showRetryStatus(0, null, null);
            } else if (retry.isObject()) {
                long attempt = metaLong(retry, "attempt", -1);
                if (attempt <= 0) {
                    LOG.fine("Ignoring opencode/retry without a positive attempt: {0}", retry);
                } else {
                    handler.showRetryStatus((int) Math.min(attempt, Integer.MAX_VALUE),
                            retry.path("nextRetryAt").asText(""),
                            retry.path("error").path("message").asText(""));
                }
            } else {
                LOG.fine("Ignoring malformed opencode/retry: {0}", retry);
            }
        }
        JsonNode compaction = meta.get("opencode/compaction");
        if (compaction != null && compaction.isObject()) {
            emitOpencodeCompaction(update, handler, compaction);
        }
    }

    /**
     * Renders the standard ACP compaction updates as one tool-style entry per
     * compaction id. Summary chunks accumulate; a {@code summary} array replaces the
     * accumulation and {@code summary: null} clears it. Missing status means in
     * progress. Nothing is captured as transcript content.
     */
    private static void renderCompaction(SessionUpdate update, UIHandler handler, String type) {
        SessionUpdate.UpdateData data = update.update();
        if (data == null) {
            return;
        }
        String compactionId = data.compactionId();
        if (isBlank(compactionId)) {
            LOG.fine("Ignoring {0} without a compactionId, update={1}", type, update);
            return;
        }
        String sessionKey = update.params() != null && isNotBlank(update.params().sessionId())
                ? update.params().sessionId() : "";
        if (isBlank(sessionKey)) {
            // Without a session the buffers and ids would be shared by every session.
            LOG.fine("Ignoring {0} without a session id, update={1}", type, update);
            return;
        }
        String status = defaultIfBlank(data.statusText(), "in_progress");
        String error = compactionError(data.error());
        Map<String, CompactionBuffer> buffers =
                COMPACTION_SUMMARIES.get(sessionKey, k -> new ConcurrentHashMap<>());
        CompactionBuffer entry = buffers.computeIfAbsent(compactionId, k -> new CompactionBuffer());
        String body;
        synchronized (entry) {
            // A finished run is final: a late chunk or patch must not regress the bubble.
            if (isTerminalStatus(entry.lastStatus)) {
                LOG.fine("Ignoring late {0} for the finished compaction {1}", type, compactionId);
                return;
            }
            if ("compaction_summary_chunk".equals(type)) {
                String chunk = ToolDataExtractor.contentText(data.content());
                if (isNotBlank(chunk)) {
                    entry.text.append(chunk);
                }
            } else if (data.summary() != null) {
                entry.text.setLength(0);
                if (!data.summary().isNull()) {
                    entry.text.append(ToolDataExtractor.summaryText(data.summary()));
                }
            }
            entry.lastStatus = status;
            body = compactionBody(entry.text, status, error);
        }
        emitCompaction(handler, "compaction:" + compactionId, status, body);
    }

    /**
     * Renders a standard ACP notice as an assistant-style notice bubble. The payload is
     * plain text, not markdown: the title is bolded and both fields are escaped so
     * asterisks or underscores in the harness message cannot turn into formatting.
     * Unknown severities render as info. Live only — never captured, never exported.
     */
    private static void renderNotice(SessionUpdate update, UIHandler handler) {
        SessionUpdate.UpdateData data = update.update();
        if (data == null) {
            return;
        }
        String title = defaultString(data.title());
        String description = defaultString(data.description());
        if (isBlank(title) && isBlank(description)) {
            LOG.fine("Ignoring notice without title or description, update={0}", update);
            return;
        }
        Level severity = normalizeNoticeSeverity(data.severity());
        StringBuilder markdown = new StringBuilder();
        if (isNotBlank(title)) {
            markdown.append("**").append(escapeMarkdown(title)).append("**");
        }
        if (isNotBlank(description)) {
            if (markdown.length() > 0) {
                markdown.append("\n\n");
            }
            markdown.append(escapeMarkdown(description));
        }
        String raw = isNotBlank(title) && isNotBlank(description) ? title + "\n\n" + description
                : isNotBlank(title) ? title : description;
        ProcessedMessage notice = new ProcessedMessage.Builder()
                .messageType(MessageType.notice)
                .text(markdown.toString())
                .rawText(raw)
                .toolTitle(isNotBlank(title) ? title : null)
                .severity(severity)
                .build();
        handler.displayMessage(notice);
    }

    /** Maps a notice severity to a {@link Level}; missing or unknown severities render as info. */
    private static Level normalizeNoticeSeverity(String severity) {
        return switch (defaultString(severity).trim().toLowerCase(Locale.ROOT)) {
            case "warning", "warn" -> Level.WARNING;
            case "error", "severe" -> Level.SEVERE;
            default -> Level.INFO;
        };
    }

    private static final String INLINE_MARKDOWN = "\\`*_[]<>~|";

    /**
     * CommonMark backslash escapes, so plain notice text renders literally: inline
     * emphasis/code/link markers anywhere, and block markers (#, >, -, +, ordered list
     * digits) only at the start of a line — escaping those mid-line would litter the
     * text with backslashes for no benefit.
     */
    private static String escapeMarkdown(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                escaped.append('\n');
            }
            escapeMarkdownLine(escaped, lines[i]);
        }
        return escaped.toString();
    }

    private static void escapeMarkdownLine(StringBuilder escaped, String line) {
        int k = 0;
        while (k < line.length() && Character.isWhitespace(line.charAt(k))) {
            escaped.append(line.charAt(k));
            k++;
        }
        if (k < line.length()) {
            char first = line.charAt(k);
            if (first == '#' || first == '>' || first == '-' || first == '+' || first == '=') {
                escaped.append('\\').append(first);
                k++;
            } else {
                int digits = k;
                while (digits < line.length() && Character.isDigit(line.charAt(digits))) {
                    digits++;
                }
                if (digits > k && digits < line.length()
                        && (line.charAt(digits) == '.' || line.charAt(digits) == ')')) {
                    escaped.append(line, k, digits).append('\\').append(line.charAt(digits));
                    k = digits + 1;
                }
            }
        }
        for (; k < line.length(); k++) {
            char c = line.charAt(k);
            if (INLINE_MARKDOWN.indexOf(c) >= 0) {
                escaped.append('\\');
            }
            escaped.append(c);
        }
    }

    /** Per-run compaction state: the accumulated summary and the last status seen. */
    private static final class CompactionBuffer {
        final StringBuilder text = new StringBuilder();
        String lastStatus = "";
    }

    /** True for the wire statuses that end a compaction run. */
    private static boolean isTerminalStatus(String status) {
        return "completed".equals(status) || "failed".equals(status)
                || "cancelled".equals(status) || "canceled".equals(status);
    }

    /**
     * Failure text from a compaction update: plain text per the ACP schema, but some
     * harnesses send the opencode-shaped {@code {"message": ...}} object instead.
     */
    private static String compactionError(JsonNode error) {
        if (error == null || error.isNull()) {
            return "";
        }
        return error.isTextual() ? error.asText("") : error.path("message").asText("");
    }

    /** Body text for a compaction entry: the failure reason, else the accumulated summary. */
    private static String compactionBody(StringBuilder buffer, String status, String error) {
        String summary;
        synchronized (buffer) {
            summary = buffer.toString().strip();
        }
        if ("failed".equals(status) && isNotBlank(error)) {
            return error;
        }
        return summary;
    }

    /** Title shown on the tool-style compaction entry for a wire status. */
    private static String compactionTitle(String status) {
        return switch (status) {
            case "in_progress", "started" -> "Compacting context";
            case "completed" -> "Context compacted";
            case "failed" -> "Compaction failed";
            case "cancelled", "canceled" -> "Compaction cancelled";
            default -> "Context compaction (" + status + ")";
        };
    }

    /**
     * Emits one streaming tool-style message. The stable message id keeps every update
     * of a run in a single bubble; {@code ChatThreadPanel} merges compaction ids by
     * exact equality only, so two runs never share a bubble.
     */
    private static void emitCompaction(UIHandler handler, String messageId, String status, String body) {
        String text = defaultString(body);
        handler.displayMessage(new ProcessedMessage.Builder()
                .messageType(MessageType.compaction_update)
                .text(text)
                .messageId(messageId)
                .toolTitle(compactionTitle(status))
                .rawText(text)
                .streaming(true)
                .status(status)
                .build());
    }

    /**
     * Folds opencode's id-less {@code _meta["opencode/compaction"]} into the same entry
     * style as the standard updates: a per-session sequence mints an id on the first
     * event of a run, later events update it, and a terminal event closes the run.
     */
    private static void emitOpencodeCompaction(SessionUpdate update, UIHandler handler,
                                               JsonNode compaction) {
        String status = compaction.path("status").asText("");
        if (isBlank(status)) {
            LOG.fine("Ignoring opencode/compaction without a status: {0}", compaction);
            return;
        }
        String sessionKey = update.params() != null && isNotBlank(update.params().sessionId())
                ? update.params().sessionId() : "";
        if (isBlank(sessionKey)) {
            LOG.fine("Ignoring opencode/compaction without a session id: {0}", compaction);
            return;
        }
        String active = OPENCODE_COMPACTION_IDS.getIfPresent(sessionKey);
        if ("started".equals(status) || active == null) {
            int seq = OPENCODE_COMPACTION_SEQ.get(sessionKey, k -> new AtomicInteger())
                    .incrementAndGet();
            active = "opencode:" + seq;
            OPENCODE_COMPACTION_IDS.put(sessionKey, active);
        }
        String wireStatus = "started".equals(status) ? "in_progress" : status;
        String error = compaction.path("error").path("message").asText("");
        emitCompaction(handler, "compaction:" + active, wireStatus,
                "failed".equals(wireStatus) ? error : "");
        // Any status other than started/in_progress ends the run: a cancelled compaction
        // must not leave the id open for a later event to resurrect the bubble.
        if (!"started".equals(status) && !"in_progress".equals(status)) {
            OPENCODE_COMPACTION_IDS.invalidate(sessionKey);
        }
    }

    /** Numeric-or-numeric-string field reader; {@code fallback} when absent or not numeric. */
    private static long metaLong(JsonNode node, String field, long fallback) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (value.isNumber()) {
            return value.asLong();
        }
        if (value.isTextual()) {
            try {
                return Long.parseLong(value.asText().strip());
            } catch (NumberFormatException notNumeric) {
                return fallback;
            }
        }
        return fallback;
    }

}
