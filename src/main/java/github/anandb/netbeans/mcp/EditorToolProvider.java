package github.anandb.netbeans.mcp;

import static org.openide.util.NbBundle.getMessage;

import github.anandb.netbeans.mcp.input.EmptyToolInput;
import github.anandb.netbeans.mcp.input.FixImportsInput;
import github.anandb.netbeans.mcp.input.OpenFileInput;
import github.anandb.netbeans.mcp.input.RenameSessionInput;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.json.Json;

import github.anandb.netbeans.contract.EditorContextQuery;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.stereotype.McpToolProvider;

import org.openide.util.Lookup;

import java.awt.event.ActionEvent;

import javax.swing.Action;
import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.netbeans.api.editor.EditorRegistry;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.editor.BaseKit;
import org.netbeans.modules.editor.NbEditorUtilities;
import org.openide.cookies.LineCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.text.Line;

import java.io.File;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;

import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@McpToolProvider
public class EditorToolProvider {

    private static final Logger LOG = Logger.from(EditorToolProvider.class);

    private volatile BooleanSupplier breakModeSupplier = PermissionAutoAllow::isEnabled;

    void setBreakModeSupplier(BooleanSupplier supplier) {
        this.breakModeSupplier = supplier != null ? supplier : PermissionAutoAllow::isEnabled;
    }

    public void registerTools(McpTools mcpTools) {
        registerGetCurrentFileContext(mcpTools);
        registerGetOpenedFiles(mcpTools);
        registerOpenFileAtLine(mcpTools);
        registerRenameSession(mcpTools);
        registerFixImports(mcpTools);
    }

    private void registerGetCurrentFileContext(McpTools mcpTools) {
        Json schema = ToolSchema.object().build();

        mcpTools.registerTool(
                "get_current_file_context",
                ToolDescriptions.get("get_current_file_context"),
                schema,
                new ToolExecutor<EmptyToolInput, Map<String, Object>>(EmptyToolInput.class) {
                    @Override
                    public Map<String, Object> execute(EmptyToolInput args) throws Exception {
                        EditorContextQuery query = Lookup.getDefault().lookup(EditorContextQuery.class);
                        if (query == null) {
                            return ToolResults.unavailable("Editor context service");
                        }
                        Map<String, Object>[] result = new Map[1];
                        runOnEdtAndWait(() -> result[0] = query.capture());
                        return result[0];
                    }
                });
    }

    private void registerGetOpenedFiles(McpTools mcpTools) {
        Json schema = ToolSchema.object().build();

        mcpTools.registerTool(
                "get_tabs",
                "Returns a list of file paths currently open in editor tabs",
                schema,
                new ToolExecutor<EmptyToolInput, List<String>>(EmptyToolInput.class) {
                    @Override
                    public List<String> execute(EmptyToolInput args) throws Exception {
                        // EditorRegistry.componentList() reads a CopyOnWriteArrayList
                        // and NbEditorUtilities.getFileObject() takes a Document (model
                        // object, not a Swing component) — both are safe off-EDT.
                        List<String> paths = new ArrayList<>();
                        for (var editor : EditorRegistry.componentList()) {
                            FileObject fo = NbEditorUtilities.getFileObject(editor.getDocument());
                            if (fo == null) continue;
                            String filePath = ProjectPaths.nativePath(fo);
                            // Only include files inside open projects — phantom paths
                            // like /tmp/xxx (when no project is open) confuse the AI.
                            if (ProjectPathGuard.isInOpenProjectOrVirtual(filePath)) {
                                paths.add(filePath);
                            }
                        }
                        return paths;
                    }
                });
    }

    private void registerOpenFileAtLine(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", getMessage(EditorToolProvider.class, "DESC_FilePath"))
                .integer("line", getMessage(EditorToolProvider.class, "DESC_LineNumber"), 1)
                .bool("focus", getMessage(EditorToolProvider.class, "DESC_Focus"), false)
                .require("filePath")
                .build();

        mcpTools.registerTool(
                "open_file",
                ToolDescriptions.get("open_file"),
                schema,
                new ToolExecutor<OpenFileInput, Map<String, Object>>(OpenFileInput.class) {
                    @Override
                    public Map<String, Object> execute(OpenFileInput args) throws Exception {
                        if (args.filePath() == null) {
                            return ToolResults.error("No file path provided");
                        }
                        try {
                            File requestedFile = new File(args.filePath()).getCanonicalFile();
                            if (!ProjectPathGuard.isInOpenProject(requestedFile.getCanonicalPath())) {
                                return ToolResults.error("File is not in the current project");
                            }
                            FileObject fo = FileUtil.toFileObject(requestedFile);
                            if (fo != null) {
                                DataObject data = DataObject.find(fo);
                                LineCookie lc = data.getLookup().lookup(LineCookie.class);
                                if (lc != null) {
                                    Line.Set lineSet = lc.getLineSet();
                                    Line line = lineSet.getOriginal(Math.max(0, args.line() - 1));
                                    // focus=true means the user asked to be taken
                                    // there ("show me..."); the default is background
                                    // navigation. OPEN + NONE (= SHOW_SHOW) opens the
                                    // editor and moves the caret without focusing it;
                                    // FOCUS (= SHOW_GOTO) activates the editor, which
                                    // would interrupt the user mid-edit.
                                    Line.ShowVisibilityType visibility = args.focus()
                                            ? Line.ShowVisibilityType.FOCUS
                                            : Line.ShowVisibilityType.NONE;
                                    SwingUtilities.invokeLater(() -> {
                                        try {
                                            line.show(Line.ShowOpenType.OPEN, visibility);
                                        } catch (Exception e) {
                                            LOG.warn("Failed to show line in editor: {0}", ExceptionUtils.getMessage(e));
                                        }
                                    });
                                    return Map.of("status", "ok");
                                }
                            }
                        } catch (Exception e) {
                            LOG.warn("Failed to resolve file at line on background thread: {0}", ExceptionUtils.getMessage(e));
                            return ToolResults.fatal("Failed to open file");
                        }
                        return ToolResults.error("File or line not found");
                    }
                });
    }

    private void registerRenameSession(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("sessionId", "The ID of the session to rename. Omit to rename the current session.")
                .str("title", "The new custom title for the session")
                .require("title")
                .build();

        mcpTools.registerTool(
                "rename_session",
                ToolDescriptions.get("rename_session"),
                schema,
                new ToolExecutor<RenameSessionInput, Map<String, Object>>(RenameSessionInput.class) {
                    @Override
                    public Map<String, Object> execute(RenameSessionInput args) throws Exception {
                        if (isBlank(args.title())) {
                            return ToolResults.required("title");
                        }

                        LOG.info("rename_session tool called: title=\"{0}\", sessionId={1}",
                                args.title(), isNotBlank(args.sessionId()) ? args.sessionId() : "(current)");

                        final String title = args.title().trim();
                        final SessionControl sc = Lookup.getDefault().lookup(SessionControl.class);
                        final String sessionId = defaultIfBlank(args.sessionId(), sc.getCurrentSessionId());

                        if (isBlank(sessionId)) {
                            LOG.warn("rename_session: no active session");
                            return ToolResults.error("No active session");
                        }

                        sc.renameSession(sessionId, title);
                        LOG.info("rename_session completed: sessionId={0}, title=\"{1}\"", sessionId, title);
                        return Map.of("status", "ok");
                    }
                });
    }

    private void registerFixImports(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", getMessage(EditorToolProvider.class, "DESC_FixImportsFilePath"))
                .build();

        mcpTools.registerTool(
                "fix_imports",
                ToolDescriptions.get("fix_imports"),
                schema,
                new ToolExecutor<FixImportsInput, Map<String, Object>>(FixImportsInput.class) {
                    @Override
                    public Map<String, Object> execute(FixImportsInput args) throws Exception {
                        // Ambiguous imports open a resolution dialog nobody is there to
                        // answer in break mode, and ambiguity cannot be ruled out without
                        // running the analysis — refuse up front instead of stalling.
                        if (breakModeSupplier.getAsBoolean()) {
                            return ToolResults.error(
                                    "fix_imports is temporarily unavailable in break mode");
                        }
                        // EditorRegistry reads and Document lookups are safe off the EDT
                        // (CopyOnWriteArrayList + model objects, as in get_tabs), and
                        // JavaFixAllImports schedules its own analysis off the EDT, so the
                        // whole call stays on this background thread.
                        String[] error = new String[1];
                        JTextComponent editor = resolveFixImportsTarget(args.filePath(), error);
                        if (editor == null) {
                            return ToolResults.error(error[0]);
                        }
                        FileObject fo = NbEditorUtilities.getFileObject(editor.getDocument());
                        if (fo == null || JavaSource.forFileObject(fo) == null) {
                            return ToolResults.error(
                                    "Fix Imports is not available for this file (Java files only)");
                        }
                        // Invoke the kit action by name: the action instance is owned by the
                        // java.editor classloader (its packages are not exported), so beanbot
                        // only ever holds the public Swing Action. The action itself
                        // schedules the analysis off the EDT and returns immediately.
                        String[] failure = new String[1];
                        runOnEdtAndWait(() -> {
                            try {
                                Action action = fixImportsAction(editor);
                                if (action == null) {
                                    failure[0] = "Fix Imports is not available for this file (Java files only)";
                                    return;
                                }
                                action.actionPerformed(new ActionEvent(editor,
                                        ActionEvent.ACTION_PERFORMED, "fix-imports"));
                            } catch (Exception | LinkageError ex) {
                                LOG.warn("fix_imports failed: {0}", ExceptionUtils.getMessage(ex));
                                failure[0] = "Failed to run Fix Imports";
                            }
                        });
                        if (failure[0] != null) {
                            return ToolResults.error(failure[0]);
                        }
                        String fixedPath = ProjectPaths.nativePath(fo);
                        return Map.of("status", "ok", "file", fixedPath != null ? fixedPath : "");
                    }
                });
    }

    /** The editor to fix: the open editor for {@code filePath}, or the focused one when blank. */
    private static JTextComponent resolveFixImportsTarget(String filePath, String[] error) {
        if (isBlank(filePath)) {
            JTextComponent focused = EditorRegistry.lastFocusedComponent();
            if (focused == null) {
                error[0] = "No editor is focused; open a file first or pass filePath";
            }
            return focused;
        }
        File requested;
        try {
            requested = new File(filePath).getCanonicalFile();
            if (!ProjectPathGuard.isInOpenProject(requested.getCanonicalPath())) {
                error[0] = "File is not in the current project";
                return null;
            }
            JTextComponent open = findOpenEditor(requested);
            if (open != null) {
                return open;
            }
            // Not open yet: open it in the background (like open_file with focus=false),
            // then wait briefly for the editor to register.
            if (!openInBackground(requested)) {
                error[0] = "File or line not found";
                return null;
            }
            open = awaitOpenEditor(requested);
            if (open != null) {
                return open;
            }
        } catch (Exception ex) {
            error[0] = "Failed to resolve file: " + ExceptionUtils.getMessage(ex);
            return null;
        }
        error[0] = "File is not open in the editor; open it first";
        return null;
    }

    /** The open editor for {@code requested}, or null when no tab shows it. */
    private static JTextComponent findOpenEditor(File requested) throws Exception {
        for (JTextComponent editor : EditorRegistry.componentList()) {
            FileObject fo = NbEditorUtilities.getFileObject(editor.getDocument());
            File open = fo != null ? FileUtil.toFile(fo) : null;
            if (open != null && open.getCanonicalPath().equals(requested.getCanonicalPath())) {
                return editor;
            }
        }
        return null;
    }

    /** Opens {@code requested} in a background editor tab (no focus), like {@code open_file}. */
    private static boolean openInBackground(File requested) {
        try {
            FileObject fo = FileUtil.toFileObject(requested);
            if (fo == null) {
                return false;
            }
            LineCookie lc = DataObject.find(fo).getLookup().lookup(LineCookie.class);
            if (lc == null) {
                return false;
            }
            Line line = lc.getLineSet().getOriginal(0);
            SwingUtilities.invokeLater(() -> {
                try {
                    line.show(Line.ShowOpenType.OPEN, Line.ShowVisibilityType.NONE);
                } catch (Exception ex) {
                    LOG.warn("Failed to open file in background: {0}", ExceptionUtils.getMessage(ex));
                }
            });
            return true;
        } catch (Exception ex) {
            LOG.warn("Failed to open file in background: {0}", ExceptionUtils.getMessage(ex));
            return false;
        }
    }

    /** Polls for the editor opened by {@link #openInBackground} to register. */
    private static JTextComponent awaitOpenEditor(File requested) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            try {
                JTextComponent editor = findOpenEditor(requested);
                if (editor != null) {
                    return editor;
                }
            } catch (Exception ex) {
                // Keep polling until the deadline; a transient lookup failure is not final.
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    /** Runs {@code task} synchronously on the EDT, or inline if already on the EDT. */
    private static void runOnEdtAndWait(Runnable task) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeAndWait(task);
        }
    }

    /** The Java kit's {@code fix-imports} action for this editor, or null when unavailable. */
    private static Action fixImportsAction(JTextComponent editor) {
        if (editor instanceof JEditorPane pane && pane.getEditorKit() instanceof BaseKit baseKit) {
            return baseKit.getActionByName("fix-imports");
        }
        return editor.getActionMap() != null ? editor.getActionMap().get("fix-imports") : null;
    }
}
