package github.anandb.netbeans.manager;

import org.apache.commons.lang3.exception.ExceptionUtils;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import javax.swing.text.Document;


import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileSystem;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.util.Lookup;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.ToolCallRecorder;
import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import github.anandb.netbeans.model.UsageRecords.ToolCallStatus;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.json.ObjectBuilder;
import github.anandb.netbeans.json.TypedArrayBuilder;

import javax.swing.SwingUtilities;

import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.FileAccessGuard;
import github.anandb.netbeans.support.JsonFields;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.ProtectedPaths;
import github.anandb.netbeans.support.SecretPaths;
import github.anandb.netbeans.support.ToolDataExtractor;

class AcpRequestRouter {
    private static final Logger LOG = Logger.from(AcpRequestRouter.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /** Filesystem reads/writes for the fs/* tools; keeps them off the shared default pool. */
    private static final RequestProcessor FS_RP = new RequestProcessor("ACP-FsTools", 2);
    private static final String[] PATH_ARG_KEYS = {
        "filePath", "filepath", "file_path", "path", "dirPath", "dir_path",
        "targetPath", "target_path", "fileName", "filename"
    };
    private static final Set<String> READ_TOOL_NAMES = Set.of(
            "read", "read_file", "read_text_file", "readtextfile", "list_directory", "list_dir",
            "ls", "view_file", "get_file", "open_file", "cat", "glob", "grep");
    private static final Set<String> WRITE_TOOL_NAMES = Set.of(
            "write", "write_file", "write_text_file", "writetextfile", "write_to_file", "edit",
            "edit_file", "replace_lines", "insert_in_file", "delete_lines",
            "delete_file", "apply_patch", "create_file", "multi_edit", "str_replace", "patch");
    private static final Set<String> NON_FILE_TOOL_NAMES = Set.of(
            "run_command", "bash", "shell", "execute", "terminal", "command", "exec");
    private volatile PermissionHandler permissionHandler;

    private final FileAccessEscalationCache escalationCache;

    /** Resolves the project directory an ACP session is confined to. */
    private volatile Function<String, String> sessionDirectoryResolver = AcpRequestRouter::lookupSessionDirectory;

    /** The file-access policy; a supplier so tests can inject one. */
    private volatile Supplier<AcpFsPolicy> fsPolicySupplier = PluginSettings::getAcpFsPolicy;

    /** Break-mode switch; a supplier so tests can inject one without mutating static state. */
    private volatile BooleanSupplier breakModeSupplier = PermissionAutoAllow::isEnabled;

    /** Resolves the active root session ID when a request omits {@code sessionId} or is a sub-agent. */
    private volatile Supplier<String> currentSessionIdSupplier = AcpRequestRouter::lookupCurrentSessionId;

    /** Reports whether {@code sessionId} is a descendant sub-agent of the active root session. */
    private volatile Predicate<String> descendantSessionPredicate = AcpRequestRouter::lookupIsDescendantOfCurrent;

    /** Records each handled fs request as a tool call; resolved from Lookup on first use. */
    private volatile ToolCallRecorder toolCallRecorder;

    AcpRequestRouter() {
        this(new FileAccessEscalationCache());
    }

    AcpRequestRouter(FileAccessEscalationCache escalationCache) {
        this.escalationCache = escalationCache != null ? escalationCache : new FileAccessEscalationCache();
    }

    FileAccessEscalationCache escalationCache() {
        return escalationCache;
    }

    void setPermissionHandler(PermissionHandler handler) {
        this.permissionHandler = handler;
    }

    void setToolCallRecorderForTest(ToolCallRecorder recorder) {
        this.toolCallRecorder = recorder;
    }

    void setSessionDirectoryResolver(Function<String, String> resolver) {
        this.sessionDirectoryResolver = resolver != null ? resolver : AcpRequestRouter::lookupSessionDirectory;
    }

    void setFsPolicySupplier(Supplier<AcpFsPolicy> supplier) {
        this.fsPolicySupplier = supplier != null ? supplier : PluginSettings::getAcpFsPolicy;
    }

    void setBreakModeSupplier(BooleanSupplier supplier) {
        this.breakModeSupplier = supplier != null ? supplier : PermissionAutoAllow::isEnabled;
    }

    void setCurrentSessionIdSupplier(Supplier<String> supplier) {
        this.currentSessionIdSupplier = supplier != null ? supplier : AcpRequestRouter::lookupCurrentSessionId;
    }

    void setDescendantSessionPredicate(Predicate<String> predicate) {
        this.descendantSessionPredicate = predicate != null
                ? predicate : AcpRequestRouter::lookupIsDescendantOfCurrent;
    }

    private static String lookupSessionDirectory(String sessionId) {
        SessionControl control = Lookup.getDefault().lookup(SessionControl.class);
        SessionQuery query = control != null ? control : Lookup.getDefault().lookup(SessionQuery.class);
        if (query == null) {
            return null;
        }
        return sessionId != null ? query.getSessionDirectory(sessionId) : query.getCurrentSessionDirectory();
    }

    private static String lookupCurrentSessionId() {
        SessionControl control = Lookup.getDefault().lookup(SessionControl.class);
        if (control != null) {
            return control.getCurrentSessionId();
        }
        SessionQuery query = Lookup.getDefault().lookup(SessionQuery.class);
        return query != null ? query.getCurrentSessionId() : null;
    }

    private static boolean lookupIsDescendantOfCurrent(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        SessionControl control = Lookup.getDefault().lookup(SessionControl.class);
        return control != null && control.isDescendantOfCurrent(sessionId);
    }

    /**
     * Applies the file-access policy to one fs request. Reads are confined to
     * the project except under {@link AcpFsPolicy#READ_ANY_WRITE_PROJECT}; writes
     * are confined to the project or rejected.
     *
     * @return the rejection message, or {@code null} when the request may proceed
     */
    private String checkFsAccess(JsonNode params, String filePath, boolean write) {
        String sessionId = JsonFields.firstText(params, "sessionId", "session_id");
        String root = sessionDirectoryResolver.apply(sessionId);
        AcpFsPolicy policy = fsPolicySupplier.get();
        FileAccessGuard.Denial denial = FileAccessGuard.check(policy, filePath, write,
                path -> root != null && !root.isBlank() && FileAccessGuard.isInsideProject(root, path));
        switch (denial) {
            case ALLOWED:
                return null;
            case SECRET_FILE:
                return NbBundle.getMessage(ProcessManager.class, "ERR_FsSecretFile", filePath);
            case PROTECTED_PATH:
                return NbBundle.getMessage(ProcessManager.class, "ERR_FsProtectedPath", filePath);
            case WRITE_DENIED:
                return NbBundle.getMessage(ProcessManager.class, "ERR_FsReadOnly");
            case OUTSIDE_PROJECT:
            default:
                if (root == null || root.isBlank()) {
                    return NbBundle.getMessage(ProcessManager.class, "ERR_FsNoProjectDirectory");
                }
                if (FileAccessGuard.isEscalatable(policy, denial, write, breakModeSupplier.getAsBoolean())) {
                    String effectiveSessionId = (sessionId != null && !sessionId.isBlank())
                            ? sessionId : currentSessionIdSupplier.get();
                    if (escalationCache.consumeApproval(effectiveSessionId, filePath, write)) {
                        LOG.fine("Allowed escalated {0} access to {1} for session {2}",
                                write ? "write" : "read", filePath, effectiveSessionId);
                        return null;
                    }
                    escalationCache.recordPending(effectiveSessionId, filePath, write);
                    return NbBundle.getMessage(ProcessManager.class, "ERR_FsConfirmOutsideProject",
                            filePath, root);
                }
                return NbBundle.getMessage(ProcessManager.class, "ERR_FsOutsideProject", filePath, root);
        }
    }

    CompletableFuture<JsonNode> handleRequestPermission(JsonNode params) {
        String sessionId = params != null ? JsonFields.firstText(params, "sessionId", "session_id") : null;
        String toolCallId = params != null ? ToolDataExtractor.extractToolCallId(params) : null;

        final String extractedId = toolCallId;
        final FilePermissionTarget permissionTarget = extractFilePermissionTarget(params, sessionId);
        // Capture any matching pending entry at arrival (on the reader thread, off EDT)
        // so slow human deliberation does not expire the 30-second handshake window.
        final List<FileAccessEscalationCache.PendingClaim> claimedPending =
                claimPendingForPermission(sessionId, permissionTarget);

        CompletableFuture<String> response = new CompletableFuture<>();

        if (permissionHandler != null) {
            // Capture the message epoch on this (reader) thread, i.e. at the moment the
            // request is received. If the user sends a new message before the panel is
            // displayed on the EDT, the epoch advances and this request is stale: it
            // belongs to a turn that was superseded. Showing it would leave the server
            // waiting forever on a decision for an abandoned tool call, hanging the plugin.
            final long epochAtReceipt = permissionHandler.currentPermissionEpoch();
            SwingUtilities.invokeLater(() -> {
                if (permissionHandler.currentPermissionEpoch() != epochAtReceipt) {
                    LOG.info("Rejecting stale permission request: superseded by a newer user message");
                    response.complete("reject");
                    return;
                }
                permissionHandler.handlePermissionRequest(sessionId, params, response);
            });
        } else {
            response.complete("reject");
        }

        CompletableFuture<JsonNode> result = response.thenApply(optionId -> {
            // Map common internal IDs to standard ACP ones if needed
            String mappedId = optionId;
            if ("allow".equals(optionId) || "true".equals(optionId)) {
                mappedId = "once";
            } else if ("deny".equals(optionId) || "false".equals(optionId)) {
                mappedId = "reject";
            }
            if (mappedId == null) {
                // Fail CLOSED. A null decision means "we do not know" — a dismissed panel,
                // an error path, or a handler that completed empty. Every other unknown in
                // this method rejects (no handler above), and an allow here would let the
                // agent act on a tool call the user never approved. There is no undo for
                // that, so an unresolvable decision is a rejection, not a grant.
                LOG.log(Level.WARNING, "session/request_permission returned no option id "
                        + "for session {0}, tool call {1} — rejecting", sessionId, extractedId);
                mappedId = "reject";
            }

            if (permissionTarget != null) {
                recordEscalationOutcome(sessionId, params, permissionTarget, claimedPending, optionId, mappedId);
            }

            // Match ACP outcome structure
            ObjectBuilder res = obj("outcome", obj("outcome", "selected").put("optionId", mappedId));

            if (sessionId != null) {
                res.put("sessionId", sessionId);
            }
            if (extractedId != null) {
                res.put("toolCallId", extractedId);
                res.put("tool_call_id", extractedId);
            }

            // Compatibility fields
            // Legacy boolean for older harnesses. Derive it from the NORMALISED id, not the
            // raw one: keying this off the raw optionId let a null decision write allow=true
            // while outcome.optionId above said "reject", so a harness reading this field was
            // granted access the standard field had just denied. The two must never disagree.
            // Residual: an arbitrary harness-supplied option id whose semantics we cannot
            // read is still treated as non-reject. That is deliberate — it is what the
            // outcome field already says, and the outcome field is the ACP standard one.
            res.put("allow", !"reject".equals(mappedId));

            return toJsonNode(res);
        });
        // The protocol layer completes only this derived future when the agent withdraws the
        // request ($/cancel_request): a CompletableFuture does not propagate upstream, so the
        // dialog the user is looking at stays open, blocks every send through
        // isPermissionPending(), and a withdrawn request still queued behind it gets surfaced.
        // Pushing the withdrawal back into the decision future is what closes the panel and
        // lets the queue drain.
        result.whenComplete((node, error) -> {
            if (error != null) {
                response.complete("reject");
            }
        });
        return result;
    }

    /**
     * Handles one {@code elicitation/create} request: parses the form schema, displays it on
     * the EDT, and serializes the user's answer as an ACP {@code CreateElicitationResponse}.
     * Unknown modes, malformed schemas, a superseded turn and every failure path cancel,
     * because an unanswered elicitation blocks the agent indefinitely.
     */
    CompletableFuture<JsonNode> handleCreateElicitation(JsonNode params) {
        ElicitationRequest request = parseElicitationRequest(params);
        PermissionHandler handler = permissionHandler;
        if (request == null || handler == null) {
            LOG.fine("Cancelling elicitation request that cannot be rendered");
            return CompletableFuture.completedFuture(elicitationResponse(ElicitationOutcome.cancel()));
        }
        // Scope ids are the only way to tie a form to the turn or tool call that asked for it;
        // real agents may send either, both or neither (omp sends sessionId alone). The prompt
        // text stays out of the log — FINE is the ceiling for anything the user typed into.
        if (request.requestId() != null || request.toolCallId() != null) {
            LOG.fine("Elicitation for session {0} (request {1}, tool call {2})",
                    request.sessionId(), request.requestId(), request.toolCallId());
        }

        // Capture the message epoch at receipt, exactly like session/request_permission:
        // a form that belongs to a turn superseded by a newer message must not block it.
        final long epochAtReceipt = handler.currentPermissionEpoch();
        CompletableFuture<ElicitationOutcome> decision = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            if (handler.currentPermissionEpoch() != epochAtReceipt) {
                LOG.info("Cancelling stale elicitation request: superseded by a newer user message");
                decision.complete(ElicitationOutcome.cancel());
                return;
            }
            try {
                handler.handleElicitationRequest(request, decision);
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Elicitation handler failed", ex);
                decision.complete(ElicitationOutcome.cancel());
            }
        });
        CompletableFuture<JsonNode> response = decision.thenApply(
                outcome -> elicitationResponse(outcome, request.isUrlMode()));
        // The protocol layer completes only this derived future when the agent withdraws the
        // request ($/cancel_request): a CompletableFuture does not propagate upstream, so
        // without this the form stays on screen forever, the composer stays blocked, and a
        // withdrawn form still waiting in the queue is surfaced later.
        response.whenComplete((result, error) -> {
            if (error != null) {
                decision.complete(ElicitationOutcome.cancel());
            }
        });
        return response;
    }

    private static ElicitationRequest parseElicitationRequest(JsonNode params) {
        if (params == null || !params.isObject()) {
            return null;
        }
        String mode = JsonFields.firstText(params, "mode");
        if ("url".equals(mode)) {
            return parseUrlElicitation(params);
        }
        if (!"form".equals(mode)) {
            return null;
        }
        JsonNode schemaNode = params.has("requestedSchema")
                ? params.get("requestedSchema") : params.get("schema");
        if (schemaNode == null || !schemaNode.isObject()) {
            return null;
        }
        JsonNode propertiesNode = schemaNode.get("properties");
        if (propertiesNode == null || !propertiesNode.isObject()) {
            return null;
        }

        List<String> required = new ArrayList<>();
        JsonNode requiredNode = schemaNode.get("required");
        if (requiredNode != null && !requiredNode.isNull()) {
            if (!requiredNode.isArray()) {
                // A required list in an unusable shape cannot be honoured; answering accept with
                // every field optional would claim conformance the schema never granted.
                return null;
            }
            for (JsonNode entry : requiredNode) {
                if (entry != null && entry.isTextual()) {
                    required.add(entry.asText());
                }
            }
        }

        Map<String, ElicitationProperty> properties = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = propertiesNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            ElicitationProperty property = parseElicitationProperty(field.getKey(), field.getValue(),
                    required.contains(field.getKey()));
            if (property == null) {
                // One property we cannot render makes the whole form a lie: the field would be
                // missing from the answer while the request still resolves as accepted.
                return null;
            }
            properties.put(field.getKey(), property);
        }
        if (!properties.keySet().containsAll(required)) {
            return null;
        }

        ElicitationSchema schema = new ElicitationSchema(
                JsonFields.firstText(schemaNode, "title"),
                JsonFields.firstText(schemaNode, "description"),
                required,
                properties);
        return new ElicitationRequest(
                "form",
                JsonFields.firstText(params, "sessionId", "session_id"),
                JsonFields.firstText(params, "toolCallId", "tool_call_id"),
                JsonFields.firstText(params, "requestId", "request_id"),
                JsonFields.firstText(params, "message"),
                schema);
    }

    /**
     * Parses a URL-mode request. Accept only an absolute http(s) address with a host and no
     * credentials, because {@code Open} hands the address to the system browser: a
     * {@code javascript:}, {@code file:} or {@code data:} target, or one with user info in the
     * authority, cancels the request instead of being shown as openable.
     */
    private static ElicitationRequest parseUrlElicitation(JsonNode params) {
        String url = JsonFields.firstText(params, "url");
        if (!isOpenableHttpUrl(url)) {
            return null;
        }
        String message = JsonFields.firstText(params, "message");
        if (message == null) {
            return null;
        }
        return ElicitationRequest.url(
                JsonFields.firstText(params, "sessionId", "session_id"),
                JsonFields.firstText(params, "toolCallId", "tool_call_id"),
                JsonFields.firstText(params, "requestId", "request_id"),
                JsonFields.firstText(params, "elicitationId", "elicitation_id"),
                url,
                message);
    }

    /** True for an absolute {@code http}/{@code https} URL with a host and no user info. */
    static boolean isOpenableHttpUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(url);
            if (!uri.isAbsolute() || uri.isOpaque() || uri.getHost() == null
                    || uri.getHost().isBlank() || uri.getRawUserInfo() != null) {
                return false;
            }
            String scheme = uri.getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (URISyntaxException ex) {
            return false;
        }
    }

    private static ElicitationProperty parseElicitationProperty(String key, JsonNode node,
            boolean required) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String type = JsonFields.firstText(node, "type");
        if (type == null) {
            return null;
        }

        List<EnumOption> options = parseOptionArray(node.get("oneOf"));
        if (options.isEmpty()) {
            options = parseStringEnum(node.get("enum"));
        }
        PropertyType propertyType;
        switch (type) {
            case "string":
                propertyType = options.isEmpty() ? PropertyType.STRING : PropertyType.SINGLE_SELECT;
                break;
            case "boolean":
                propertyType = PropertyType.BOOLEAN;
                break;
            case "integer":
                propertyType = PropertyType.INTEGER;
                break;
            case "number":
                propertyType = PropertyType.NUMBER;
                break;
            case "array":
                options = parseArrayItemOptions(node.get("items"));
                if (options.isEmpty()) {
                    return null;
                }
                propertyType = PropertyType.MULTI_SELECT;
                break;
            default:
                return null;
        }
        if (propertyType == PropertyType.SINGLE_SELECT && options.isEmpty()) {
            return null;
        }
        if (propertyType == PropertyType.STRING && choicesDeclared(node)) {
            // The schema offered choices but none was usable (an empty list, or every `const` a
            // container): free text is not the answer that was asked for.
            return null;
        }
        if ((propertyType == PropertyType.BOOLEAN || propertyType == PropertyType.INTEGER
                || propertyType == PropertyType.NUMBER) && !options.isEmpty()) {
            // A choice list on a scalar has no control in this form (ADR 0049): a free numeric or
            // boolean field would silently answer a value the schema forbids.
            return null;
        }

        Integer minLength = integerValue(node.get("minLength"));
        Integer maxLength = integerValue(node.get("maxLength"));
        Integer minItems = integerValue(node.get("minItems"));
        Integer maxItems = integerValue(node.get("maxItems"));
        Number minimum = numericValue(node.get("minimum"));
        Number maximum = numericValue(node.get("maximum"));
        boolean impossible = !satisfiable(minLength, maxLength) || !satisfiable(minimum, maximum)
                || !satisfiable(minItems, maxItems)
                || (minItems != null && minItems > options.size());
        if (impossible) {
            // A constraint set nothing can satisfy renders a form whose Submit never enables and
            // never says why; cancelling reports the real problem to the agent instead.
            return null;
        }

        return new ElicitationProperty(
                key,
                propertyType,
                JsonFields.firstText(node, "title"),
                JsonFields.firstText(node, "description"),
                required,
                parseDefaultValue(node.get("default"), propertyType),
                options,
                integerValue(node.get("minLength")),
                integerValue(node.get("maxLength")),
                // pattern is parsed as wire data and deliberately never matched here (ADR 0049).
                JsonFields.firstText(node, "pattern"),
                JsonFields.firstText(node, "format"),
                minimum,
                maximum,
                minItems,
                maxItems);
    }

    /**
     * True when the property declares a {@code oneOf}/{@code enum} at all. Declaring one and
     * having nothing usable in it (absent {@code const}, a container {@code const}, an empty
     * list) is not the same as asking for free text.
     */
    private static boolean choicesDeclared(JsonNode node) {
        return node.has("oneOf") || node.has("enum");
    }

    /** False when both bounds are present and no value can satisfy them. */
    private static boolean satisfiable(Number minimum, Number maximum) {
        return minimum == null || maximum == null
                || minimum.doubleValue() <= maximum.doubleValue();
    }

    /** Parses {@code oneOf}/{@code anyOf} entries shaped {@code {const, title, description}}. */
    private static List<EnumOption> parseOptionArray(JsonNode array) {
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<EnumOption> options = new ArrayList<>();
        for (JsonNode entry : array) {
            if (entry == null || !entry.isObject() || !entry.hasNonNull("const")) {
                continue;
            }
            JsonNode value = entry.get("const");
            if (!value.isValueNode() || value.isNull() || value.isBinary()) {
                // A container const has no scalar value to answer with; asText() on one is "".
                continue;
            }
            options.add(new EnumOption(
                    value.asText(),
                    JsonFields.firstText(entry, "title"),
                    JsonFields.firstText(entry, "description")));
        }
        return options;
    }

    /** Parses a plain {@code enum: ["a", "b"]} choice list. */
    private static List<EnumOption> parseStringEnum(JsonNode array) {
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<EnumOption> options = new ArrayList<>();
        for (JsonNode entry : array) {
            if (entry == null || entry.isNull() || !entry.isValueNode() || entry.isBinary()) {
                continue;
            }
            options.add(new EnumOption(entry.asText(), null, null));
        }
        return options;
    }

    /** Parses the choices of an array property's {@code items} schema. */
    private static List<EnumOption> parseArrayItemOptions(JsonNode items) {
        if (items == null || !items.isObject()) {
            return List.of();
        }
        List<EnumOption> options = parseOptionArray(items.get("anyOf"));
        if (options.isEmpty()) {
            options = parseOptionArray(items.get("oneOf"));
        }
        if (options.isEmpty()) {
            options = parseStringEnum(items.get("enum"));
        }
        return options;
    }

    private static Object parseDefaultValue(JsonNode node, PropertyType type) {
        if (node == null || node.isNull()) {
            return null;
        }
        switch (type) {
            case STRING:
            case SINGLE_SELECT:
                return node.asText();
            case BOOLEAN:
                return node.asBoolean();
            case INTEGER:
                return node.isNumber() ? (Object) node.asLong() : null;
            case NUMBER:
                return node.isNumber() ? (Object) node.asDouble() : null;
            case MULTI_SELECT:
                if (!node.isArray()) {
                    return null;
                }
                List<String> values = new ArrayList<>();
                for (JsonNode entry : node) {
                    if (entry != null && !entry.isNull()) {
                        values.add(entry.asText());
                    }
                }
                return values;
            default:
                return null;
        }
    }

    private static Integer integerValue(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private static Number numericValue(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        return node.isIntegralNumber() ? (Number) node.asLong() : (Number) node.asDouble();
    }

    private static JsonNode elicitationResponse(ElicitationOutcome outcome) {
        return elicitationResponse(outcome, false);
    }

    /**
     * Serializes an answer. {@code urlMode} accepts omit {@code content}: the ACP contract
     * makes accept there consent to open the URL, and the interaction happens out of band.
     */
    private static JsonNode elicitationResponse(ElicitationOutcome outcome, boolean urlMode) {
        Action action = outcome != null ? outcome.action() : null;
        if (action == Action.ACCEPT) {
            ObjectBuilder response = obj("action", "accept");
            if (!urlMode) {
                ObjectBuilder content = obj();
                Map<String, Object> values =
                        outcome.content() != null ? outcome.content() : Map.of();
                for (Map.Entry<String, Object> entry : values.entrySet()) {
                    putElicitationValue(content, entry.getKey(), entry.getValue());
                }
                response.put("content", content);
            }
            return toJsonNode(response);
        }
        return toJsonNode(obj("action", action == Action.DECLINE ? "decline" : "cancel"));
    }

    private static void putElicitationValue(ObjectBuilder content, String key, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Boolean bool) {
            content.put(key, bool);
        } else if (value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte) {
            content.put(key, ((Number) value).longValue());
        } else if (value instanceof Number number) {
            double asDouble = number.doubleValue();
            if (!Double.isFinite(asDouble)) {
                // NaN/Infinity have no JSON representation: Jackson quotes them, which hands the
                // agent a string where the schema declared a number.
                return;
            }
            content.put(key, asDouble);
        } else if (value instanceof List<?> list) {
            TypedArrayBuilder<Json> array = arr();
            for (Object item : list) {
                if (item instanceof Number number) {
                    array.add(val(number.doubleValue()));
                } else if (item instanceof Boolean bool) {
                    array.add(val(bool));
                } else if (item != null) {
                    array.add(val(String.valueOf(item)));
                }
            }
            content.put(key, array);
        } else {
            content.put(key, String.valueOf(value));
        }
    }

    private List<FileAccessEscalationCache.PendingClaim> claimPendingForPermission(
            String sessionId, FilePermissionTarget target) {
        if (target == null || target.canonicalPaths().isEmpty() || breakModeSupplier.getAsBoolean()) {
            return List.of();
        }
        List<FileAccessEscalationCache.PendingClaim> claims = new ArrayList<>(
                escalationCache.claimPendingCanonical(sessionId, target.canonicalPaths(), target.writeHint()));
        // Sub-agent permission requests carry the child sessionId while MCP file
        // tools record pending entries under the active root sessionId.
        if (sessionId != null && !sessionId.isBlank() && descendantSessionPredicate.test(sessionId)) {
            String rootSessionId = currentSessionIdSupplier.get();
            if (rootSessionId != null && !rootSessionId.isBlank() && !rootSessionId.equals(sessionId)) {
                claims.addAll(escalationCache.claimPendingCanonical(
                        rootSessionId, target.canonicalPaths(), target.writeHint()));
            }
        }
        return claims;
    }

    /**
     * Updates the escalation cache from the completed permission decision.
     * Runs synchronously in {@code response.thenApply} (often on the Swing EDT),
     * so every path here is pre-canonicalized and pre-filtered off-EDT in
     * {@link #extractFilePermissionTarget} — zero filesystem I/O occurs here.
     */
    private void recordEscalationOutcome(String sessionId, JsonNode params, FilePermissionTarget target,
            List<FileAccessEscalationCache.PendingClaim> claimedPending, String rawOptionId, String mappedId) {
        boolean approved = isPermissionApproved(params, rawOptionId, mappedId);
        if (approved && !breakModeSupplier.getAsBoolean()) {
            Set<String> recordedKeys = new HashSet<>();
            for (FileAccessEscalationCache.PendingClaim claim : claimedPending) {
                escalationCache.recordApproval(claim);
                recordedKeys.add(claim.sessionId() + "\0" + claim.canonicalPath() + "\0" + claim.write());
            }
            // Pre-approvals require an explicit read/write direction so unclassified
            // non-file or read-only MCP tools can never grant write approvals.
            Boolean explicitWrite = target.writeHint();
            if (explicitWrite != null) {
                String normSession = FileAccessEscalationCache.normalizeSessionId(sessionId);
                for (String canonical : target.preApprovableCanonicalPaths()) {
                    String key = normSession + "\0" + canonical + "\0" + explicitWrite;
                    if (!recordedKeys.contains(key)) {
                        escalationCache.recordApprovalCanonical(sessionId, canonical, explicitWrite);
                    }
                }
            }
        } else if (!approved) {
            for (FileAccessEscalationCache.PendingClaim claim : claimedPending) {
                escalationCache.clearCanonical(claim.sessionId(), claim.canonicalPath(), claim.write());
            }
            for (String canonical : target.canonicalPaths()) {
                escalationCache.clearCanonical(sessionId, canonical, target.writeHint());
            }
        }
    }

    private enum ToolDirection {
        READ, WRITE, UNKNOWN, NON_FILE
    }

    private record FilePermissionTarget(List<String> canonicalPaths,
            List<String> preApprovableCanonicalPaths, Boolean writeHint) {}

    private FilePermissionTarget extractFilePermissionTarget(JsonNode params, String sessionId) {
        if (params == null || !params.isObject()) {
            return null;
        }
        JsonNode toolCall = params.has("toolCall") && params.get("toolCall").isObject()
                ? params.get("toolCall")
                : params.has("tool_call") && params.get("tool_call").isObject()
                        ? params.get("tool_call") : params;
        ToolDirection direction = classifyPermissionTool(params, toolCall);
        if (direction == ToolDirection.NON_FILE) {
            return null;
        }

        LinkedHashSet<String> rawPaths = new LinkedHashSet<>();
        collectCandidatePaths(toolCall, rawPaths);
        if (toolCall != params) {
            collectCandidatePaths(params, rawPaths);
        }
        if (rawPaths.isEmpty()) {
            return null;
        }

        String root = sessionDirectoryResolver.apply(sessionId);
        Boolean writeHint = switch (direction) {
            case READ -> Boolean.FALSE;
            case WRITE -> Boolean.TRUE;
            default -> null;
        };

        // Pre-canonicalize and filter hard-denied / in-project paths off the EDT.
        LinkedHashSet<String> canonicalPaths = new LinkedHashSet<>(rawPaths.size());
        LinkedHashSet<String> preApprovable = new LinkedHashSet<>(rawPaths.size());
        for (String candidate : rawPaths) {
            File file = new File(candidate);
            String resolvedPath = (!file.isAbsolute() && root != null && !root.isBlank())
                    ? new File(root, candidate).getPath() : candidate;
            String canonical = FileAccessEscalationCache.canonicalize(resolvedPath);
            if (canonical == null || SecretPaths.isSecret(canonical)) {
                continue;
            }
            boolean isProtected = ProtectedPaths.isProtected(canonical);
            if (Boolean.TRUE.equals(writeHint) && isProtected) {
                continue;
            }
            canonicalPaths.add(canonical);
            if (writeHint != null && (!writeHint || !isProtected)) {
                boolean insideProject = root != null && !root.isBlank()
                        && FileAccessGuard.isInsideProject(root, canonical);
                if (!insideProject) {
                    preApprovable.add(canonical);
                }
            }
        }
        if (canonicalPaths.isEmpty()) {
            return null;
        }
        return new FilePermissionTarget(List.copyOf(canonicalPaths), List.copyOf(preApprovable), writeHint);
    }

    private static ToolDirection classifyPermissionTool(JsonNode params, JsonNode toolCall) {
        String kind = JsonFields.firstText(toolCall, "kind");
        if (kind != null && !kind.isBlank()) {
            String lower = kind.trim().toLowerCase(Locale.ROOT);
            if ("read".equals(lower) || "search".equals(lower)) {
                return ToolDirection.READ;
            }
            if ("edit".equals(lower) || "write".equals(lower) || "delete".equals(lower) || "move".equals(lower)) {
                return ToolDirection.WRITE;
            }
            if ("execute".equals(lower) || "shell".equals(lower) || "fetch".equals(lower)
                    || "think".equals(lower) || "switch_mode".equals(lower)) {
                return ToolDirection.NON_FILE;
            }
        }

        JsonNode rawInput = firstObject(toolCall, "rawInput", "args", "arguments");
        String[] nameCandidates = {
            JsonFields.firstText(toolCall, "name"),
            rawInput != null ? JsonFields.firstText(rawInput, "tool", "toolName", "name") : null,
            JsonFields.firstText(params, "toolName", "tool")
        };
        for (String candidate : nameCandidates) {
            ToolDirection fromName = classifyToolName(candidate);
            if (fromName != ToolDirection.UNKNOWN) {
                return fromName;
            }
        }

        String title = JsonFields.firstText(toolCall, "title");
        if (title == null && toolCall != params) {
            title = JsonFields.firstText(params, "title");
        }
        ToolDirection fromTitle = classifyTitlePrefix(title);
        if (fromTitle != ToolDirection.UNKNOWN) {
            return fromTitle;
        }

        JsonNode content = toolCall.get("content");
        if (content != null && content.isArray()) {
            for (JsonNode block : content) {
                if ("diff".equalsIgnoreCase(block.path("type").asText())) {
                    return ToolDirection.WRITE;
                }
            }
        }
        return ToolDirection.UNKNOWN;
    }

    private static ToolDirection classifyToolName(String name) {
        if (name == null || name.isBlank()) {
            return ToolDirection.UNKNOWN;
        }
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        int doubleUnderscore = normalized.lastIndexOf("__");
        if (doubleUnderscore >= 0 && doubleUnderscore + 2 < normalized.length()) {
            normalized = normalized.substring(doubleUnderscore + 2).trim();
        }
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            if (normalized.startsWith("mcp_")) {
                normalized = normalized.substring(4).trim();
                stripped = true;
            } else if (normalized.startsWith("nb_") || normalized.startsWith("nb:")
                    || normalized.startsWith("nb/") || normalized.startsWith("fs/")) {
                normalized = normalized.substring(3).trim();
                stripped = true;
            }
        }
        if (READ_TOOL_NAMES.contains(normalized)) {
            return ToolDirection.READ;
        }
        if (WRITE_TOOL_NAMES.contains(normalized)) {
            return ToolDirection.WRITE;
        }
        if (NON_FILE_TOOL_NAMES.contains(normalized)) {
            return ToolDirection.NON_FILE;
        }
        return ToolDirection.UNKNOWN;
    }

    private static ToolDirection classifyTitlePrefix(String title) {
        if (title == null || title.isBlank()) {
            return ToolDirection.UNKNOWN;
        }
        String trimmed = title.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("nb:")) {
            trimmed = trimmed.substring(3).trim();
        } else if (lower.startsWith("nb ")) {
            trimmed = trimmed.substring(3).trim();
        }
        int end = trimmed.length();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c) || c == '\u00b7' || c == '(' || c == ':') {
                end = i;
                break;
            }
        }
        return classifyToolName(trimmed.substring(0, end));
    }

    private static void collectCandidatePaths(JsonNode node, Set<String> out) {
        if (node == null || !node.isObject()) {
            return;
        }
        collectPathKeys(node, out);
        for (String argsKey : new String[] {"args", "arguments", "rawInput"}) {
            JsonNode args = node.get(argsKey);
            if (args != null && args.isObject()) {
                collectPathKeys(args, out);
            }
        }
        collectArrayPaths(node.get("locations"), out);
        collectArrayPaths(node.get("content"), out);
        if (out.isEmpty()) {
            JsonNode patterns = node.get("patterns");
            if (patterns != null && patterns.isArray()) {
                for (JsonNode entry : patterns) {
                    if (entry.isTextual()) {
                        String val = entry.asText().trim();
                        if (!val.isEmpty()
                                && (val.indexOf('/') >= 0 || val.indexOf(File.separatorChar) >= 0)
                                && val.indexOf('*') < 0 && val.indexOf('?') < 0 && val.indexOf('[') < 0) {
                            out.add(val);
                        }
                    }
                }
            }
        }
    }

    private static void collectPathKeys(JsonNode obj, Set<String> out) {
        for (String key : PATH_ARG_KEYS) {
            JsonNode val = obj.get(key);
            if (val != null && val.isTextual() && !val.asText().isBlank()) {
                out.add(val.asText().trim());
            }
        }
    }

    private static void collectArrayPaths(JsonNode array, Set<String> out) {
        if (array == null || !array.isArray()) {
            return;
        }
        for (JsonNode item : array) {
            if (item != null && item.isObject()) {
                JsonNode path = item.get("path");
                if (path != null && path.isTextual() && !path.asText().isBlank()) {
                    out.add(path.asText().trim());
                }
            }
        }
    }

    private static JsonNode firstObject(JsonNode parent, String... keys) {
        for (String key : keys) {
            JsonNode child = parent.get(key);
            if (child != null && child.isObject()) {
                return child;
            }
        }
        return null;
    }

    private static boolean isPermissionApproved(JsonNode params, String rawOptionId, String mappedId) {
        if (mappedId == null || "reject".equals(mappedId)) {
            return false;
        }
        JsonNode options = params != null ? params.get("options") : null;
        if (options != null && options.isArray()) {
            for (JsonNode opt : options) {
                String optId = JsonFields.firstText(opt, "optionId", "id");
                if (optId != null && (optId.equals(rawOptionId) || optId.equals(mappedId))) {
                    String kind = JsonFields.firstText(opt, "kind");
                    if (kind != null && !kind.isBlank()) {
                        String lowerKind = kind.toLowerCase(Locale.ROOT);
                        return lowerKind.contains("allow")
                                && !lowerKind.contains("reject")
                                && !lowerKind.contains("deny");
                    }
                }
            }
        }
        String lowerId = mappedId.toLowerCase(Locale.ROOT);
        if (lowerId.contains("reject") || lowerId.contains("deny")
                || lowerId.contains("cancel") || lowerId.contains("decline")
                || lowerId.contains("abort")) {
            return false;
        }
        return "once".equals(lowerId) || "always".equals(lowerId) || "yes".equals(lowerId)
                || lowerId.contains("allow") || lowerId.contains("approve") || lowerId.contains("permit");
    }

    CompletableFuture<JsonNode> handleReadTextFile(JsonNode params) {
        return captureFsCall("fs/read_text_file", () -> readTextFile(params));
    }

    private CompletableFuture<JsonNode> readTextFile(JsonNode params) {
        String filePath = extractFilePath(params);

        if (filePath == null) {
            return CompletableFuture.failedFuture(new RequestRejectedException(
                    NbBundle.getMessage(ProcessManager.class, "ERR_MissingFilePath")));
        }

        String accessError = checkFsAccess(params, filePath, false);
        if (accessError != null) {
            LOG.fine("Rejected fs/readTextFile: {0}", accessError);
            return CompletableFuture.failedFuture(new RequestRejectedException(accessError));
        }

        File file = new File(filePath);
        if (!file.exists()) {
            return CompletableFuture.failedFuture(new RequestRejectedException(
                    NbBundle.getMessage(ProcessManager.class, "ERR_FileNotFound", filePath)));
        }

        CompletableFuture<JsonNode> resultFuture = new CompletableFuture<>();

        // ACP optionally scopes a read to a 1-based start line and a line count.
        // Absent values mean the whole file; a non-positive limit reads nothing.
        int startLine = Math.max(1, params.path("line").asInt(1));
        Integer lineLimit = params.hasNonNull("limit") ? Math.max(0, params.path("limit").asInt(0)) : null;

        FileObject fo = FileUtil.toFileObject(file);
        if (fo != null) {
            SwingUtilities.invokeLater(() -> {
                try {
                    DataObject dobj = DataObject.find(fo);
                    EditorCookie ec = dobj.getLookup().lookup(EditorCookie.class);
                    if (ec != null) {
                        Document doc = ec.getDocument();
                        if (doc != null) {
                            String content = selectLines(doc.getText(0, doc.getLength()), startLine, lineLimit);
                            resultFuture.complete(toJsonNode(obj("content", content)));
                            return;
                        }
                    }
                } catch (Exception e) {
                    LOG.warn("Could not read from editor for {0}, falling back to disk", filePath, e);
                }

                readFromDisk(file, startLine, lineLimit, resultFuture);
            });
        } else {
            readFromDisk(file, startLine, lineLimit, resultFuture);
        }

        return resultFuture;
    }

    private void readFromDisk(File file, int startLine, Integer lineLimit,
            CompletableFuture<JsonNode> resultFuture) {
        CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes = Files.readAllBytes(file.toPath());
                String content = new String(bytes, StandardCharsets.UTF_8);
                content = selectLines(content, startLine, lineLimit);
                return toJsonNode(obj("content", content));
            } catch (Exception e) {
                LOG.severe("fs/readTextFile failed: {0}", ExceptionUtils.getMessage(e));
                LOG.log(Level.FINE, "fs/readTextFile details", e);
                throw new RequestRejectedException("Failed to read file");
            }
        }, FS_RP).thenAccept(resultFuture::complete)
          .exceptionally(ex -> {
              resultFuture.completeExceptionally(ex);
              return null;
          });
    }

    /**
     * Selects the ACP {@code line}/{@code limit} window from {@code content}.
     * {@code startLine} is 1-based; {@code limit} is a line count where
     * {@code null} means "to end of file" and a non-positive value yields an
     * empty string. A start line past the end of the file also yields an empty
     * string. The returned slice keeps the newline that terminates the last
     * selected line, matching the source text.
     */
    static String selectLines(String content, int startLine, Integer limit) {
        if (limit != null && limit <= 0) {
            return "";
        }
        int start = 0;
        for (int current = 1; current < startLine; current++) {
            int newline = content.indexOf('\n', start);
            if (newline < 0) {
                return "";
            }
            start = newline + 1;
        }
        int maxLines = limit == null ? Integer.MAX_VALUE : limit;
        int end = start;
        for (int read = 0; read < maxLines; read++) {
            int newline = content.indexOf('\n', end);
            if (newline < 0) {
                end = content.length();
                break;
            }
            end = newline + 1;
        }
        return content.substring(start, end);
    }

    CompletableFuture<JsonNode> handleWriteTextFile(JsonNode params) {
        return captureFsCall("fs/write_text_file", () -> writeTextFile(params));
    }

    private CompletableFuture<JsonNode> writeTextFile(JsonNode params) {
        String filePath = extractFilePath(params);
        String content = params.has("content") ? params.get("content").asText() : "";

        if (filePath == null) {
            return CompletableFuture.failedFuture(new RequestRejectedException(
                    NbBundle.getMessage(ProcessManager.class, "ERR_MissingFilePath")));
        }

        String accessError = checkFsAccess(params, filePath, true);
        if (accessError != null) {
            LOG.fine("Rejected fs/writeTextFile: {0}", accessError);
            return CompletableFuture.failedFuture(new RequestRejectedException(accessError));
        }
        File file = new File(filePath);

        // The policy confines writes to the session's project directory; the
        // harness still raises its own session/request_permission prompt.

        CompletableFuture<JsonNode> result = new CompletableFuture<>();
        // Offload filesystem work (folder creation, file creation, writing new
        // files) off the EDT so the UI cannot hang on slow disks or large writes.
        CompletableFuture.supplyAsync(() -> {
            try {
                boolean wasNew = !file.exists();
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    FileUtil.createFolder(parent);
                }
                FileObject fo = FileUtil.toFileObject(file);
                if (fo == null) {
                    FileObject parentFo = FileUtil.toFileObject(parent);
                    if (parentFo != null) {
                        fo = parentFo.createData(file.getName());
                    }
                }
                if (fo == null) {
                    throw new IOException("Could not create FileObject for " + filePath);
                }
                if (wasNew) {
                    // New files: content is already on disk; no editor
                    // involvement, so no tab opens and nothing steals focus.
                    try (OutputStream os = fo.getOutputStream()) {
                        os.write(content.getBytes(StandardCharsets.UTF_8));
                    }
                }
                return new WriteContext(fo, wasNew);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }, FS_RP).thenAccept(ctx -> {
            if (ctx.wasNew) {
                result.complete(toJsonNode(obj()));
                return;
            }
            SwingUtilities.invokeLater(() -> {
                try {
                    DataObject dobj = DataObject.find(ctx.fo);
                    EditorCookie ec = dobj != null ? dobj.getLookup().lookup(EditorCookie.class) : null;
                    if (ec == null) {
                        throw new IOException("File is not editable: " + filePath);
                    }
                    // openDocument() loads the buffer without opening a visible
                    // editor tab (unlike open(), which also requests focus).
                    Document doc = ec.openDocument();
                    doc.remove(0, doc.getLength());
                    doc.insertString(0, content, null);
                    FileUtil.runAtomicAction((FileSystem.AtomicAction) () -> ec.saveDocument());
                    LOG.fine("Wrote fs/writeTextFile via editor: {0}", filePath);
                    result.complete(toJsonNode(obj()));
                } catch (Exception e) {
                    LOG.severe("fs/writeTextFile failed: {0}", ExceptionUtils.getMessage(e));
                    LOG.log(Level.FINE, "fs/writeTextFile details", e);
                    result.completeExceptionally(new RequestRejectedException(
                            NbBundle.getMessage(ProcessManager.class, "ERR_WriteFileFailed", filePath)));
                }
            });
        }).exceptionally(ex -> {
            LOG.severe("fs/writeTextFile failed: {0}", ExceptionUtils.getMessage(ex));
            LOG.log(Level.FINE, "fs/writeTextFile details", ex);
            result.completeExceptionally(new RequestRejectedException(
                    NbBundle.getMessage(ProcessManager.class, "ERR_WriteFileFailed", filePath)));
            return null;
        });
        return result;
    }

    private record WriteContext(FileObject fo, boolean wasNew) {}

    /** Records one fs request, whichever protocol spelling registered the handler. */
    private CompletableFuture<JsonNode> captureFsCall(String toolName,
            Supplier<CompletableFuture<JsonNode>> call) {
        long startedAt = System.currentTimeMillis();
        CompletableFuture<JsonNode> future;
        try {
            future = call.get();
        } catch (RuntimeException ex) {
            record(toolName, startedAt, ToolCallStatus.ERROR);
            throw ex;
        }
        return future.whenComplete((result, ex) ->
                record(toolName, startedAt, ex == null ? ToolCallStatus.OK : ToolCallStatus.ERROR));
    }

    private void record(String toolName, long startedAt, ToolCallStatus status) {
        ToolCallRecorder target = recorder();
        if (target == null) {
            return;
        }
        long now = System.currentTimeMillis();
        try {
            target.record(toolName, now, now - startedAt, status);
        } catch (RuntimeException ex) {
            LOG.fine("Tool-call capture failed for {0}: {1}", toolName, ExceptionUtils.getMessage(ex));
        }
    }

    /** The recorder seam, resolved from Lookup once and then cached. */
    private ToolCallRecorder recorder() {
        ToolCallRecorder current = toolCallRecorder;
        if (current == null) {
            current = Lookup.getDefault().lookup(ToolCallRecorder.class);
            if (current != null) {
                toolCallRecorder = current;
            }
        }
        return current;
    }

    /** Resolves the file path param, which may be named "filePath" or "path". */
    private static String extractFilePath(JsonNode params) {
        return params.has("filePath") ? params.get("filePath").asText()
                : params.has("path") ? params.get("path").asText() : null;
    }
}
