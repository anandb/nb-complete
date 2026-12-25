package github.anandb.netbeans.checkstyle;

import java.util.ArrayList;
import java.util.List;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * AST companion for the single-line {@code RegexpSinglelineJava} guards in
 * {@code scripts/checkstyle.xml}. Flags only the shapes those per-line regexes
 * cannot see, so the regex rules (and their suppressions) stay as they are:
 * <ul>
 *   <li>{@code Thread.sleep} split across lines, or statically imported;</li>
 *   <li>{@code toLowerCase}/{@code toUpperCase} with a {@code Locale.getDefault()}
 *       argument (the default-locale bug the regex exists to prevent), or with
 *       empty parentheses split across lines;</li>
 *   <li>{@code new File(... .getPath() ...)} where an earlier argument contains a
 *       nested call or the expression spans lines (the regex {@code [^)]*} fails).</li>
 * </ul>
 */
public final class IndirectBannedCallCheck extends AbstractCheck {

    private boolean staticImportSleep;
    private boolean staticImportGetDefault;

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.METHOD_CALL, TokenTypes.LITERAL_NEW, TokenTypes.STATIC_IMPORT};
    }

    @Override
    public int[] getAcceptableTokens() {
        return getDefaultTokens();
    }

    @Override
    public int[] getRequiredTokens() {
        return new int[0];
    }

    @Override
    public void beginTree(DetailAST root) {
        staticImportSleep = false;
        staticImportGetDefault = false;
    }

    @Override
    public void visitToken(DetailAST node) {
        if (node.getType() == TokenTypes.STATIC_IMPORT) {
            visitStaticImport(node);
        } else if (node.getType() == TokenTypes.LITERAL_NEW) {
            visitNewFile(node);
        } else {
            visitMethodCall(node);
        }
    }

    private void visitStaticImport(DetailAST importNode) {
        DetailAST dot = findChild(importNode, TokenTypes.DOT);
        if (dot == null) {
            return;
        }
        List<String> idents = new ArrayList<>();
        collectIdents(dot, idents);
        if (idents.size() < 2) {
            return;
        }
        String member = idents.get(idents.size() - 1);
        String owner = idents.get(idents.size() - 2);
        if ("Thread".equals(owner) && ("sleep".equals(member) || "*".equals(member))) {
            staticImportSleep = true;
        }
        if ("Locale".equals(owner) && ("getDefault".equals(member) || "*".equals(member))) {
            staticImportGetDefault = true;
        }
    }

    private void visitMethodCall(DetailAST call) {
        DetailAST target = call.getFirstChild();
        if (target == null) {
            return;
        }
        String methodName = methodNameOf(target);
        if (methodName == null) {
            return;
        }
        if ("sleep".equals(methodName)) {
            checkSleep(call, target);
        } else if ("toLowerCase".equals(methodName) || "toUpperCase".equals(methodName)) {
            checkCaseConversion(call, methodName);
        }
    }

    private void checkSleep(DetailAST call, DetailAST target) {
        if (target.getType() == TokenTypes.IDENT) {
            if (staticImportSleep) {
                log(call.getLineNo(), call.getColumnNo(),
                        "Avoid Thread.sleep(); schedule via RequestProcessor/Timer in production"
                                + " or Awaitility/latches in tests (static-imported form).");
            }
            return;
        }
        if (target.getType() != TokenTypes.DOT) {
            return;
        }
        DetailAST receiver = target.getFirstChild();
        DetailAST receiverIdent = firstIdent(receiver);
        if (receiverIdent == null || !"Thread".equals(receiverIdent.getText())) {
            return;
        }
        DetailAST method = lastIdentChild(target);
        if (method != null && method.getLineNo() != receiverIdent.getLineNo()) {
            log(call.getLineNo(), call.getColumnNo(),
                    "Avoid Thread.sleep(); schedule via RequestProcessor/Timer in production"
                            + " or Awaitility/latches in tests (multiline form).");
        }
    }

    private void checkCaseConversion(DetailAST call, String methodName) {
        DetailAST elist = call.findFirstToken(TokenTypes.ELIST);
        List<DetailAST> args = argumentNodes(elist);
        if (args.isEmpty()) {
            DetailAST rparen = findChild(call, TokenTypes.RPAREN);
            DetailAST method = lastIdentChild(call.getFirstChild());
            if (rparen != null && method != null && rparen.getLineNo() != method.getLineNo()) {
                log(call.getLineNo(), call.getColumnNo(),
                        "Pass Locale.ROOT (or an explicit Locale) to " + methodName + "().");
            }
            return;
        }
        if (containsGetDefaultCall(args.get(0))) {
            log(call.getLineNo(), call.getColumnNo(),
                    "Pass Locale.ROOT to " + methodName + "(), not Locale.getDefault().");
        }
    }

    private boolean containsGetDefaultCall(DetailAST node) {
        if (node == null) {
            return false;
        }
        if (node.getType() == TokenTypes.METHOD_CALL) {
            DetailAST target = node.getFirstChild();
            if (target != null && target.getType() == TokenTypes.DOT) {
                DetailAST method = lastIdentChild(target);
                DetailAST receiverIdent = firstIdent(target.getFirstChild());
                if (method != null && "getDefault".equals(method.getText())
                        && receiverIdent != null && "Locale".equals(receiverIdent.getText())) {
                    return true;
                }
            } else if (target != null && target.getType() == TokenTypes.IDENT
                    && "getDefault".equals(target.getText()) && staticImportGetDefault) {
                return true;
            }
        }
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (containsGetDefaultCall(child)) {
                return true;
            }
        }
        return false;
    }

    private void visitNewFile(DetailAST newNode) {
        // The created type is the first child (IDENT or a DOT chain), with no TYPE wrapper.
        DetailAST type = newNode.getFirstChild();
        DetailAST typeIdent = type == null ? null : lastIdentRecursive(type);
        if (typeIdent == null || !"File".equals(typeIdent.getText())) {
            return;
        }
        List<DetailAST> getPathCalls = new ArrayList<>();
        collectCallsNamed(newNode, "getPath", getPathCalls);
        if (getPathCalls.isEmpty()) {
            return;
        }
        DetailAST elist = findChild(newNode, TokenTypes.ELIST);
        List<DetailAST> args = argumentNodes(elist);
        DetailAST getPath = getPathCalls.get(0);
        boolean simpleSameLine = args.size() == 1
                && getPath.getLineNo() == newNode.getLineNo()
                && exprRoot(args.get(0)) == getPath;
        if (!simpleSameLine) {
            log(newNode.getLineNo(), newNode.getColumnNo(),
                    "Do not pass FileObject.getPath() to new File(...); use FileUtil.toFile(...)"
                            + " or ProjectPaths.nativePath(...).");
        }
    }

    private static DetailAST exprRoot(DetailAST exprArg) {
        if (exprArg == null) {
            return null;
        }
        return exprArg.getType() == TokenTypes.EXPR ? exprArg.getFirstChild() : exprArg;
    }

    private static void collectCallsNamed(DetailAST node, String name, List<DetailAST> out) {
        if (node.getType() == TokenTypes.METHOD_CALL) {
            DetailAST target = node.getFirstChild();
            if (target != null && target.getType() == TokenTypes.DOT) {
                DetailAST method = lastIdentChild(target);
                if (method != null && name.equals(method.getText())) {
                    out.add(node);
                }
            }
        }
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            collectCallsNamed(child, name, out);
        }
    }

    private static List<DetailAST> argumentNodes(DetailAST elist) {
        List<DetailAST> args = new ArrayList<>();
        if (elist != null) {
            for (DetailAST child = elist.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child.getType() != TokenTypes.COMMA) {
                    args.add(child.getType() == TokenTypes.EXPR ? child.getFirstChild() : child);
                }
            }
        }
        return args;
    }

    private static String methodNameOf(DetailAST target) {
        if (target.getType() == TokenTypes.IDENT) {
            return target.getText();
        }
        if (target.getType() == TokenTypes.DOT) {
            DetailAST method = lastIdentChild(target);
            return method == null ? null : method.getText();
        }
        return null;
    }

    private static DetailAST findChild(DetailAST node, int type) {
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == type) {
                return child;
            }
        }
        return null;
    }

    private static DetailAST firstIdent(DetailAST node) {
        if (node == null) {
            return null;
        }
        if (node.getType() == TokenTypes.IDENT) {
            return node;
        }
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            DetailAST found = firstIdent(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static DetailAST lastIdentRecursive(DetailAST node) {
        if (node.getType() == TokenTypes.IDENT) {
            return node;
        }
        DetailAST found = null;
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            DetailAST candidate = lastIdentRecursive(child);
            if (candidate != null) {
                found = candidate;
            }
        }
        return found;
    }

    private static DetailAST lastIdentChild(DetailAST node) {
        DetailAST found = null;
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == TokenTypes.IDENT) {
                found = child;
            }
        }
        return found;
    }

    private static void collectIdents(DetailAST node, List<String> out) {
        if (node.getType() == TokenTypes.IDENT) {
            out.add(node.getText());
            return;
        }
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == TokenTypes.IDENT || child.getType() == TokenTypes.DOT) {
                collectIdents(child, out);
            } else if (child.getType() == TokenTypes.STAR) {
                out.add("*");
            }
        }
    }
}
