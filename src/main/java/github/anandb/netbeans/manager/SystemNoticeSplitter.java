package github.anandb.netbeans.manager;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.MessageType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits harness-injected {@code <system-notice>...</system-notice>} blocks out of
 * incoming {@code session/update} user and assistant messages right at the protocol
 * client so each notice travels downstream as a standard {@code notice} update.
 *
 * <p>Streaming chunks can split a notice tag or body across consecutive notifications,
 * so a per-session buffer holds only an open {@code <system-notice} block or a short
 * trailing tag prefix until the closing tag arrives or a role/turn boundary flushes it.</p>
 */
final class SystemNoticeSplitter {

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private static final String OPEN_PREFIX = "<system-notice";
    private static final String CLOSE_PREFIX = "</system-notice";
    private static final int MAX_OPEN_TAG_CHARS = 2048;
    private static final int MAX_NOTICE_CHARS = 262_144;
    private static final Pattern ATTR_PATTERN = Pattern.compile(
            "([A-Za-z][A-Za-z0-9_-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    /** Metadata/telemetry updates that may interleave mid-stream without closing a text stream. */
    private static final Set<String> PASS_THROUGH_TYPES = Set.of(
            "usage_update",
            "session_info_update",
            "config_option_update",
            "available_commands_update",
            "current_mode_update",
            "message_usage",
            "status_message");

    private final Map<String, StreamBuffer> buffers = new HashMap<>();

    /**
     * Processes one raw {@code session/update} {@code params} object and returns the
     * resulting list of {@code params} objects in wire order (usually a singleton).
     */
    synchronized List<JsonNode> process(JsonNode params) {
        if (params == null || params.isNull()) {
            return List.of();
        }
        if (!params.isObject()) {
            return List.of(params);
        }
        String sessionId = textOrNull(params.get("sessionId"));
        String sessionKey = sessionId == null ? "" : sessionId;
        JsonNode update = params.get("update");
        if (update == null || !update.isObject()) {
            return flushThenPass(sessionKey, params);
        }

        String updateType = textOrNull(update.get("sessionUpdate"));
        if ("user_message_chunk".equals(updateType) || "agent_message_chunk".equals(updateType)) {
            return processChunk(sessionKey, sessionId, updateType, params, update);
        }
        if ("message".equals(updateType)) {
            List<JsonNode> out = new ArrayList<>();
            flushSessionInto(sessionKey, out);
            splitMessageUpdate(sessionId, params, update, out);
            return out;
        }
        if (updateType != null && PASS_THROUGH_TYPES.contains(updateType)) {
            return List.of(params);
        }
        return flushThenPass(sessionKey, params);
    }

    /** Flushes any buffered stream text for {@code sessionId} (e.g. on RPC turn completion). */
    synchronized List<JsonNode> flushSession(String sessionId) {
        String key = sessionId == null ? "" : sessionId;
        StreamBuffer buf = buffers.remove(key);
        if (buf == null) {
            return List.of();
        }
        List<JsonNode> out = new ArrayList<>(1);
        buf.flush(out);
        return out;
    }

    /** Flushes all open session buffers in deterministic order. */
    synchronized List<JsonNode> flushAll() {
        if (buffers.isEmpty()) {
            return List.of();
        }
        List<JsonNode> out = new ArrayList<>();
        for (StreamBuffer buf : buffers.values()) {
            buf.flush(out);
        }
        buffers.clear();
        return out;
    }

    /** Discards all buffered state without emitting (called when closing the client). */
    synchronized void clear() {
        buffers.clear();
    }

    private List<JsonNode> flushThenPass(String sessionKey, JsonNode params) {
        StreamBuffer existing = buffers.get(sessionKey);
        if (existing == null) {
            return List.of(params);
        }
        List<JsonNode> out = new ArrayList<>(2);
        flushSessionInto(sessionKey, out);
        out.add(params);
        return out;
    }

    private void flushSessionInto(String sessionKey, List<JsonNode> out) {
        StreamBuffer buf = buffers.remove(sessionKey);
        if (buf != null) {
            buf.flush(out);
        }
    }

    private List<JsonNode> processChunk(String sessionKey, String sessionId, String updateType,
                                        JsonNode params, JsonNode update) {
        JsonNode content = update.get("content");
        String messageId = textOrNull(update.get("messageId"));
        if (content != null && content.isTextual()) {
            return processSingleText(sessionKey, sessionId, updateType, messageId,
                    content.asText(), params);
        }
        if (content != null && content.isObject()) {
            if (!isSplitCandidateTextPart(content)) {
                return flushThenPass(sessionKey, params);
            }
            return processSingleText(sessionKey, sessionId, updateType, messageId,
                    content.get("text").asText(), params);
        }
        if (content != null && content.isArray()) {
            if (!buffers.containsKey(sessionKey) && !arrayHasAngleBracket(content)) {
                return List.of(params);
            }
            List<JsonNode> out = new ArrayList<>();
            for (JsonNode part : content) {
                JsonNode partParams = cloneWithSingleArrayPart(params, part);
                if (isSplitCandidateTextPart(part)) {
                    processTextChunk(sessionKey, sessionId, updateType, messageId,
                            part.get("text").asText(), partParams, out);
                } else {
                    flushSessionInto(sessionKey, out);
                    out.add(partParams);
                }
            }
            return out;
        }
        return flushThenPass(sessionKey, params);
    }

    private List<JsonNode> processSingleText(String sessionKey, String sessionId, String updateType,
                                             String messageId, String text, JsonNode params) {
        StreamBuffer existing = buffers.get(sessionKey);
        if ((existing == null || (!existing.hasPendingText() && !existing.justEmittedNotice))
                && text.indexOf('<') < 0) {
            return List.of(params);
        }
        List<JsonNode> out = new ArrayList<>();
        processTextChunk(sessionKey, sessionId, updateType, messageId, text, params, out);
        return out;
    }

    private void processTextChunk(String sessionKey, String sessionId, String updateType,
                                  String messageId, String text, JsonNode templateParams,
                                  List<JsonNode> out) {
        StreamBuffer buf = buffers.get(sessionKey);
        if (buf != null && (!buf.updateType.equals(updateType)
                || !Objects.equals(buf.messageId, messageId))) {
            buf.flush(out);
            buffers.remove(sessionKey);
            buf = null;
        }
        if (buf == null) {
            if (text.indexOf('<') < 0) {
                out.add(templateParams);
                return;
            }
            buf = new StreamBuffer(sessionId, updateType, messageId, templateParams);
            buffers.put(sessionKey, buf);
        }
        buf.append(text, templateParams, out);
        if (buf.canDiscard()) {
            buffers.remove(sessionKey);
        }
    }

    private static void splitMessageUpdate(String sessionId, JsonNode params, JsonNode update,
                                           List<JsonNode> out) {
        JsonNode msg = update.get("message");
        if (msg == null || !msg.isObject() || "thinking".equals(textOrNull(msg.get("state")))) {
            out.add(params);
            return;
        }
        String role = textOrNull(msg.get("type"));
        if (role == null) {
            role = "assistant";
        }
        String containerKey = "user".equals(role) ? "prompt" : "completion";
        JsonNode container = msg.get(containerKey);
        if (container == null || !container.isObject() || !containsOpenPrefix(container)) {
            out.add(params);
            return;
        }

        boolean emittedAny = false;
        if (container.has("text") && container.get("text").isTextual()) {
            emittedAny |= splitStaticMessageText(sessionId, params, containerKey,
                    container.get("text").asText(), out);
        }
        JsonNode parts = container.get("parts");
        if (parts != null && parts.isArray()) {
            for (JsonNode part : parts) {
                if (isSplitCandidateTextPart(part)) {
                    emittedAny |= splitStaticMessagePart(sessionId, params, containerKey, part, out);
                } else {
                    out.add(cloneMessageWithParts(params, containerKey, List.of(part), false));
                    emittedAny = true;
                }
            }
        }
        JsonNode toolCalls = "completion".equals(containerKey) ? container.get("toolCalls") : null;
        if (toolCalls != null && toolCalls.isArray() && !toolCalls.isEmpty()) {
            out.add(cloneMessageWithToolCalls(params, containerKey, toolCalls));
            emittedAny = true;
        }
        if (!emittedAny) {
            out.add(params);
        }
    }

    private static boolean splitStaticMessageText(String sessionId, JsonNode params, String containerKey,
                                                  String text, List<JsonNode> out) {
        List<TextSegment> segments = splitCompleteBlocks(text);
        if (segments.size() == 1 && !segments.get(0).isNotice()) {
            out.add(cloneMessageWithText(params, containerKey, segments.get(0).text()));
            return true;
        }
        return emitSegments(sessionId, segments, out,
                segText -> out.add(cloneMessageWithText(params, containerKey, segText)));
    }

    private static boolean splitStaticMessagePart(String sessionId, JsonNode params, String containerKey,
                                                  JsonNode part, List<JsonNode> out) {
        String text = part.get("text").asText();
        List<TextSegment> segments = splitCompleteBlocks(text);
        if (segments.size() == 1 && !segments.get(0).isNotice()) {
            out.add(cloneMessageWithParts(params, containerKey, List.of(part), false));
            return true;
        }
        return emitSegments(sessionId, segments, out, segText -> {
            ObjectNode partCopy = part.deepCopy();
            partCopy.put("text", segText);
            out.add(cloneMessageWithParts(params, containerKey, List.of(partCopy), false));
        });
    }

    /** Emits notice segments as built notices and plain segments via {@code emitPlain}. */
    private static boolean emitSegments(String sessionId, List<TextSegment> segments, List<JsonNode> out,
                                        Consumer<String> emitPlain) {
        boolean emitted = false;
        for (TextSegment seg : segments) {
            if (seg.isNotice()) {
                JsonNode notice = buildNoticeParams(sessionId, seg.attrs(), seg.text());
                if (notice != null) {
                    out.add(notice);
                    emitted = true;
                }
            } else if (!isBlank(seg.text())) {
                emitPlain.accept(seg.text());
                emitted = true;
            }
        }
        return emitted;
    }

    private record TextSegment(boolean isNotice, String attrs, String text) {}

    private static List<TextSegment> splitCompleteBlocks(String text) {
        List<TextSegment> segments = new ArrayList<>();
        int cursor = 0;
        while (cursor < text.length()) {
            int openIdx = findValidOpenTag(text, cursor, text.length());
            if (openIdx < 0) {
                segments.add(new TextSegment(false, null, text.substring(cursor)));
                break;
            }
            int openGt = findOpeningTagEnd(text, openIdx);
            if (openGt < 0) {
                segments.add(new TextSegment(false, null, text.substring(cursor)));
                break;
            }
            CloseTagMatch close = findClosingTag(text, openGt + 1);
            if (close == null) {
                segments.add(new TextSegment(false, null, text.substring(cursor)));
                break;
            }
            int nestedOpen = findValidOpenTag(text, openGt + 1, close.start);
            if (nestedOpen >= 0) {
                segments.add(new TextSegment(false, null, text.substring(cursor, nestedOpen)));
                cursor = nestedOpen;
                continue;
            }
            if (openIdx > cursor) {
                segments.add(new TextSegment(false, null, text.substring(cursor, openIdx)));
            }
            String attrs = text.substring(openIdx + OPEN_PREFIX.length(), openGt);
            String body = text.substring(openGt + 1, close.start);
            segments.add(new TextSegment(true, attrs, body));
            cursor = close.end;
        }
        return segments;
    }

    private static boolean containsOpenPrefix(JsonNode container) {
        JsonNode text = container.get("text");
        if (text != null && text.isTextual() && text.asText().contains(OPEN_PREFIX)) {
            return true;
        }
        JsonNode parts = container.get("parts");
        if (parts != null && parts.isArray()) {
            for (JsonNode part : parts) {
                if (isSplitCandidateTextPart(part) && part.get("text").asText().contains(OPEN_PREFIX)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean arrayHasAngleBracket(JsonNode content) {
        for (JsonNode part : content) {
            if (isSplitCandidateTextPart(part) && part.get("text").asText().indexOf('<') >= 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSplitCandidateTextPart(JsonNode part) {
        if (part == null || !part.isObject()) {
            return false;
        }
        String type = textOrNull(part.get("type"));
        if (type != null && !"text".equals(type)) {
            return false;
        }
        JsonNode text = part.get("text");
        return text != null && text.isTextual() && !isHiddenAnnotation(part);
    }

    private static boolean isHiddenAnnotation(JsonNode node) {
        JsonNode annotations = node.get("annotations");
        if (annotations == null || !annotations.isObject()) {
            return false;
        }
        JsonNode audience = annotations.get("audience");
        if (audience != null && audience.isArray()) {
            for (JsonNode aud : audience) {
                if ("assistant".equals(aud.asText())) {
                    return true;
                }
            }
        }
        JsonNode tags = annotations.get("tags");
        if (tags != null && tags.isArray()) {
            for (JsonNode tag : tags) {
                if ("hidden".equals(tag.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static JsonNode cloneWithSingleArrayPart(JsonNode params, JsonNode part) {
        ObjectNode root = params.deepCopy();
        ObjectNode update = (ObjectNode) root.get("update");
        ArrayNode arr = MAPPER.createArrayNode();
        arr.add(part.deepCopy());
        update.set("content", arr);
        return root;
    }

    private static JsonNode cloneMessageWithText(JsonNode params, String containerKey, String text) {
        ObjectNode root = params.deepCopy();
        ObjectNode msg = (ObjectNode) root.at("/update/message");
        ObjectNode container = (ObjectNode) msg.get(containerKey);
        container.put("text", text);
        container.remove("parts");
        container.remove("toolCalls");
        return root;
    }

    private static JsonNode cloneMessageWithParts(JsonNode params, String containerKey,
                                                  List<JsonNode> parts, boolean keepToolCalls) {
        ObjectNode root = params.deepCopy();
        ObjectNode msg = (ObjectNode) root.at("/update/message");
        ObjectNode container = (ObjectNode) msg.get(containerKey);
        container.remove("text");
        if (!keepToolCalls) {
            container.remove("toolCalls");
        }
        ArrayNode arr = MAPPER.createArrayNode();
        for (JsonNode p : parts) {
            arr.add(p.deepCopy());
        }
        container.set("parts", arr);
        return root;
    }

    private static JsonNode cloneMessageWithToolCalls(JsonNode params, String containerKey,
                                                      JsonNode toolCalls) {
        ObjectNode root = params.deepCopy();
        ObjectNode msg = (ObjectNode) root.at("/update/message");
        ObjectNode container = (ObjectNode) msg.get(containerKey);
        container.remove("text");
        container.remove("parts");
        container.set("toolCalls", toolCalls.deepCopy());
        return root;
    }

    private static JsonNode buildNoticeParams(String sessionId, String openingAttrs, String rawBody) {
        String description = rawBody == null ? "" : rawBody.strip();
        String title = extractAttr(openingAttrs, "title");
        if (isBlank(title) && isBlank(description)) {
            return null;
        }
        String severity = extractAttr(openingAttrs, "severity");
        if (isBlank(severity)) {
            severity = extractAttr(openingAttrs, "level");
        }
        if (isBlank(severity)) {
            severity = "info";
        }
        ObjectNode update = MAPPER.createObjectNode();
        update.put("sessionUpdate", MessageType.notice.name());
        update.put("severity", severity.strip());
        if (isNotBlank(title)) {
            update.put("title", title.strip());
        }
        if (isNotBlank(description)) {
            update.put("description", description);
        }
        ObjectNode root = MAPPER.createObjectNode();
        if (sessionId != null) {
            root.put("sessionId", sessionId);
        }
        root.set("update", update);
        return root;
    }

    private static String extractAttr(String attrs, String name) {
        if (isBlank(attrs)) {
            return null;
        }
        Matcher matcher = ATTR_PATTERN.matcher(attrs);
        while (matcher.find()) {
            if (name.equalsIgnoreCase(matcher.group(1))) {
                return matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            }
        }
        return null;
    }

    private static void emitChunkText(JsonNode templateParams, String text, List<JsonNode> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (text.equals(extractChunkText(templateParams))) {
            out.add(templateParams);
            return;
        }
        out.add(rewriteChunkText(templateParams, text));
    }

    private static String extractChunkText(JsonNode params) {
        JsonNode content = params.at("/update/content");
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isObject() && content.has("text") && content.get("text").isTextual()) {
            return content.get("text").asText();
        }
        if (content.isArray() && content.size() == 1) {
            JsonNode first = content.get(0);
            if (first.isObject() && first.has("text") && first.get("text").isTextual()) {
                return first.get("text").asText();
            }
        }
        return null;
    }

    private static JsonNode rewriteChunkText(JsonNode templateParams, String text) {
        ObjectNode root = templateParams.deepCopy();
        ObjectNode update = (ObjectNode) root.get("update");
        JsonNode content = update.get("content");
        if (content.isTextual()) {
            update.set("content", TextNode.valueOf(text));
        } else if (content.isObject()) {
            ((ObjectNode) content).put("text", text);
        } else if (content.isArray() && content.size() == 1 && content.get(0).isObject()) {
            ((ObjectNode) content.get(0)).put("text", text);
        }
        return root;
    }

    private static int findValidOpenTag(CharSequence cs, int fromIndex, int limit) {
        int idx = indexOf(cs, OPEN_PREFIX, fromIndex, limit);
        while (idx >= 0) {
            int after = idx + OPEN_PREFIX.length();
            if (after >= limit) {
                return idx;
            }
            char next = cs.charAt(after);
            if (next == '>' || Character.isWhitespace(next)) {
                return idx;
            }
            idx = indexOf(cs, OPEN_PREFIX, after, limit);
        }
        return -1;
    }

    private static int findOpeningTagEnd(CharSequence cs, int openStart) {
        char quote = 0;
        for (int i = openStart + OPEN_PREFIX.length(); i < cs.length(); i++) {
            char c = cs.charAt(i);
            if (quote == 0) {
                if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    return i;
                }
            } else if (c == quote) {
                quote = 0;
            }
        }
        return -1;
    }

    private record CloseTagMatch(int start, int end) {}

    private static CloseTagMatch findClosingTag(CharSequence cs, int fromIndex) {
        int idx = indexOf(cs, CLOSE_PREFIX, fromIndex, cs.length());
        while (idx >= 0) {
            int pos = idx + CLOSE_PREFIX.length();
            while (pos < cs.length() && Character.isWhitespace(cs.charAt(pos))) {
                pos++;
            }
            if (pos == cs.length()) {
                return null;
            }
            if (cs.charAt(pos) == '>') {
                return new CloseTagMatch(idx, pos + 1);
            }
            idx = indexOf(cs, CLOSE_PREFIX, idx + CLOSE_PREFIX.length(), cs.length());
        }
        return null;
    }

    private static int trailingPrefixLength(CharSequence cs, String prefix) {
        int maxLen = Math.min(cs.length(), prefix.length() - 1);
        int floor = cs.length() - maxLen;
        for (int i = cs.length() - 1; i >= floor; i--) {
            if (cs.charAt(i) == '<') {
                int len = cs.length() - i;
                if (regionMatches(cs, i, prefix, 0, len)) {
                    return len;
                }
                return 0;
            }
        }
        return 0;
    }

    private static int indexOf(CharSequence haystack, String needle, int fromIndex, int limit) {
        int maxStart = Math.min(limit, haystack.length()) - needle.length();
        for (int i = Math.max(0, fromIndex); i <= maxStart; i++) {
            if (regionMatches(haystack, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean regionMatches(CharSequence a, int aOff, String b, int bOff, int len) {
        for (int i = 0; i < len; i++) {
            if (a.charAt(aOff + i) != b.charAt(bOff + i)) {
                return false;
            }
        }
        return true;
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static final class StreamBuffer {
        final String sessionId;
        final String updateType;
        final String messageId;
        final StringBuilder sb = new StringBuilder();
        JsonNode templateParams;
        boolean inNotice;
        boolean justEmittedNotice;

        StreamBuffer(String sessionId, String updateType, String messageId, JsonNode templateParams) {
            this.sessionId = sessionId;
            this.updateType = updateType;
            this.messageId = messageId;
            this.templateParams = templateParams;
        }

        boolean hasPendingText() {
            return !sb.isEmpty();
        }

        boolean canDiscard() {
            return sb.isEmpty() && !inNotice && !justEmittedNotice;
        }

        void append(String chunkText, JsonNode currentParams, List<JsonNode> out) {
            int priorLength = sb.length();
            sb.append(chunkText);

            while (!sb.isEmpty()) {
                if (!inNotice) {
                    int openIdx = findValidOpenTag(sb, 0, sb.length());
                    if (openIdx >= 0) {
                        if (openIdx > 0) {
                            String before = sb.substring(0, openIdx);
                            if (!isBlank(before)) {
                                JsonNode tmpl = openIdx <= priorLength ? templateParams : currentParams;
                                emitChunkText(tmpl, before, out);
                            }
                            justEmittedNotice = false;
                            sb.delete(0, openIdx);
                            priorLength = Math.max(0, priorLength - openIdx);
                        }
                        if (sb.length() == OPEN_PREFIX.length()) {
                            if (priorLength == 0) {
                                templateParams = currentParams;
                            }
                            return;
                        }
                        inNotice = true;
                        justEmittedNotice = false;
                        if (priorLength == 0) {
                            templateParams = currentParams;
                        }
                    } else {
                        int tailPrefixLen = trailingPrefixLength(sb, OPEN_PREFIX);
                        int emitEnd = sb.length() - tailPrefixLen;
                        if (emitEnd > 0) {
                            String toEmit = sb.substring(0, emitEnd);
                            if (!(justEmittedNotice && isBlank(toEmit))) {
                                JsonNode tmpl = emitEnd <= priorLength ? templateParams : currentParams;
                                emitChunkText(tmpl, toEmit, out);
                                justEmittedNotice = false;
                            }
                            sb.delete(0, emitEnd);
                            priorLength = Math.max(0, priorLength - emitEnd);
                        }
                        if (!sb.isEmpty() && priorLength == 0) {
                            templateParams = currentParams;
                        }
                        return;
                    }
                } else {
                    int openGt = findOpeningTagEnd(sb, 0);
                    if (openGt < 0) {
                        if (sb.length() > MAX_OPEN_TAG_CHARS) {
                            emitChunkText(templateParams, sb.toString(), out);
                            sb.setLength(0);
                            inNotice = false;
                            justEmittedNotice = false;
                        }
                        return;
                    }
                    CloseTagMatch close = findClosingTag(sb, openGt + 1);
                    int searchLimit = close != null ? close.start() : sb.length();
                    int nestedOpen = findValidOpenTag(sb, openGt + 1, searchLimit);
                    if (nestedOpen >= 0) {
                        emitChunkText(templateParams, sb.substring(0, nestedOpen), out);
                        sb.delete(0, nestedOpen);
                        priorLength = Math.max(0, priorLength - nestedOpen);
                        if (priorLength == 0) {
                            templateParams = currentParams;
                        }
                        justEmittedNotice = false;
                        continue;
                    }
                    if (close != null) {
                        String attrs = sb.substring(OPEN_PREFIX.length(), openGt);
                        String body = sb.substring(openGt + 1, close.start());
                        JsonNode notice = buildNoticeParams(sessionId, attrs, body);
                        if (notice != null) {
                            out.add(notice);
                        }
                        sb.delete(0, close.end());
                        priorLength = Math.max(0, priorLength - close.end());
                        inNotice = false;
                        justEmittedNotice = true;
                        templateParams = currentParams;
                    } else {
                        if (sb.length() > MAX_NOTICE_CHARS) {
                            emitChunkText(templateParams, sb.toString(), out);
                            sb.setLength(0);
                            inNotice = false;
                            justEmittedNotice = false;
                        }
                        return;
                    }
                }
            }
        }

        void flush(List<JsonNode> out) {
            if (!sb.isEmpty()) {
                String remaining = sb.toString();
                if (!(justEmittedNotice && isBlank(remaining))) {
                    emitChunkText(templateParams, remaining, out);
                }
                sb.setLength(0);
            }
            inNotice = false;
            justEmittedNotice = false;
        }
    }
}
