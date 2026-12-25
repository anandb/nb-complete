package github.anandb.netbeans.checkstyle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Requires an explicit {@code Executor} / {@code RequestProcessor} argument on
 * {@code CompletableFuture.runAsync}, {@code supplyAsync}, and {@code completeAsync}
 * calls, preventing accidental scheduling on {@code ForkJoinPool.commonPool()}.
 * <p>
 * Covers class-qualified and instance-style calls (including explicit type
 * witnesses), static-imported calls, method references, subclass receivers
 * (simple name ending in {@code CompletableFuture}), single-identifier receivers,
 * and an explicit {@code null} executor argument. Receiver recognition is a
 * syntactic heuristic: this check has no symbol resolution.
 */
public final class ExplicitAsyncExecutorCheck extends AbstractCheck {

    private static final Set<String> ASYNC_METHODS = Set.of("runAsync", "supplyAsync", "completeAsync");

    private final Set<String> staticImportedAsyncMethods = new HashSet<>();
    private boolean wildcardStaticImport;

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.METHOD_CALL, TokenTypes.METHOD_REF, TokenTypes.IMPORT,
            TokenTypes.STATIC_IMPORT};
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
        staticImportedAsyncMethods.clear();
        wildcardStaticImport = false;
    }

    @Override
    public void visitToken(DetailAST node) {
        if (node.getType() == TokenTypes.IMPORT || node.getType() == TokenTypes.STATIC_IMPORT) {
            visitImport(node);
        } else if (node.getType() == TokenTypes.METHOD_REF) {
            visitMethodRef(node);
        } else {
            visitMethodCall(node);
        }
    }

    private void visitImport(DetailAST importNode) {
        List<String> idents = new ArrayList<>();
        DetailAST dot = findChild(importNode, TokenTypes.DOT);
        if (dot != null) {
            collectIdents(dot, idents);
        }
        if (idents.size() < 2) {
            return;
        }
        String member = idents.get(idents.size() - 1);
        String owner = idents.get(idents.size() - 2);
        if (!"CompletableFuture".equals(owner) && !"*".equals(member)) {
            return;
        }
        if ("*".equals(member)) {
            wildcardStaticImport = true;
        } else if (ASYNC_METHODS.contains(member)) {
            staticImportedAsyncMethods.add(member);
        }
    }

    private void visitMethodCall(DetailAST call) {
        DetailAST target = call.getFirstChild();
        if (target == null) {
            return;
        }
        String methodName;
        if (target.getType() == TokenTypes.DOT) {
            DetailAST method = lastIdentChild(target);
            if (method == null || !ASYNC_METHODS.contains(method.getText())) {
                return;
            }
            methodName = method.getText();
            DetailAST receiver = target.getFirstChild();
            if (!looksLikeCompletableFuture(receiver)) {
                return;
            }
        } else if (target.getType() == TokenTypes.IDENT) {
            methodName = target.getText();
            if (!ASYNC_METHODS.contains(methodName)
                    || !(wildcardStaticImport || staticImportedAsyncMethods.contains(methodName))) {
                return;
            }
        } else {
            return;
        }
        checkArguments(call, methodName);
    }

    private void visitMethodRef(DetailAST ref) {
        DetailAST method = lastIdentChild(ref);
        if (method == null || !ASYNC_METHODS.contains(method.getText())) {
            return;
        }
        DetailAST receiver = ref.getFirstChild();
        if (receiver != null && looksLikeCompletableFuture(receiver)) {
            log(ref.getLineNo(), ref.getColumnNo(),
                    "Pass an explicit RequestProcessor or Executor instead of referencing CompletableFuture."
                            + method.getText() + " without one (shared common pool).");
        }
    }

    private void checkArguments(DetailAST call, String methodName) {
        DetailAST elist = call.findFirstToken(TokenTypes.ELIST);
        List<DetailAST> args = new ArrayList<>();
        if (elist != null) {
            for (DetailAST child = elist.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child.getType() == TokenTypes.COMMA) {
                    continue;
                }
                // Arguments are EXPR-wrapped, except lambdas which appear bare.
                args.add(child.getType() == TokenTypes.EXPR ? child.getFirstChild() : child);
            }
        }
        if (args.size() == 1) {
            log(call.getLineNo(), call.getColumnNo(),
                    "Pass an explicit RequestProcessor or Executor to CompletableFuture."
                            + methodName + "() instead of using the shared common pool.");
        } else if (args.size() >= 2 && args.get(1) != null
                && args.get(1).getType() == TokenTypes.LITERAL_NULL) {
            log(call.getLineNo(), call.getColumnNo(),
                    "Do not pass a null Executor to CompletableFuture." + methodName
                            + "(); pass an explicit RequestProcessor or Executor.");
        }
    }

    private boolean looksLikeCompletableFuture(DetailAST receiver) {
        if (receiver == null) {
            return false;
        }
        if (receiver.getType() == TokenTypes.IDENT) {
            // Class name (possibly a subclass) or a variable holding a future.
            return true;
        }
        if (receiver.getType() == TokenTypes.DOT) {
            DetailAST last = lastIdentChild(receiver);
            return last != null && last.getText().endsWith("CompletableFuture");
        }
        return false;
    }

    private static DetailAST findChild(DetailAST node, int type) {
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == type) {
                return child;
            }
        }
        return null;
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
            if (child.getType() == TokenTypes.IDENT || child.getType() == TokenTypes.DOT
                    || child.getType() == TokenTypes.STAR) {
                if (child.getType() == TokenTypes.STAR) {
                    out.add("*");
                } else {
                    collectIdents(child, out);
                }
            }
        }
    }
}
