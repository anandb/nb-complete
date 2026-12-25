package github.anandb.netbeans.checkstyle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Flags {@code Pattern.compile(...)} calls with a compile-time string literal outside a
 * {@code static final} field initializer or static initializer block, preventing repeated
 * regex compilation at runtime while still allowing dynamic user/runtime patterns.
 * <p>
 * Covers class-qualified and static-imported calls, method references, parenthesized
 * literals, literals concatenated with {@code static final String} constants declared
 * in the same file, and references to such constants. Recognition is syntactic: this
 * check has no symbol resolution across files.
 */
public final class PrecompiledPatternCheck extends AbstractCheck {

    private static final String MESSAGE =
            "Precompile constant Pattern.compile(...) calls into a static final field.";

    private final Set<String> staticFinalStringNames = new HashSet<>();
    private boolean staticImportCompile;
    private boolean wildcardPatternStaticImport;

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.METHOD_CALL, TokenTypes.METHOD_REF, TokenTypes.STATIC_IMPORT,
            TokenTypes.VARIABLE_DEF};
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
        staticFinalStringNames.clear();
        staticImportCompile = false;
        wildcardPatternStaticImport = false;
    }

    @Override
    public void visitToken(DetailAST node) {
        if (node.getType() == TokenTypes.STATIC_IMPORT) {
            visitStaticImport(node);
        } else if (node.getType() == TokenTypes.VARIABLE_DEF) {
            visitVariableDef(node);
        } else if (node.getType() == TokenTypes.METHOD_REF) {
            visitMethodRef(node);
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
        if (!"Pattern".equals(owner)) {
            return;
        }
        if ("*".equals(member)) {
            wildcardPatternStaticImport = true;
        } else if ("compile".equals(member)) {
            staticImportCompile = true;
        }
    }

    private void visitVariableDef(DetailAST variableDef) {
        DetailAST modifiers = variableDef.getFirstChild();
        boolean isStaticFinal = modifiers != null
                && modifiers.getFirstChild() != null
                && hasChild(modifiers, TokenTypes.LITERAL_STATIC)
                && hasChild(modifiers, TokenTypes.FINAL);
        if (!isStaticFinal) {
            return;
        }
        DetailAST type = findChild(variableDef, TokenTypes.TYPE);
        DetailAST typeIdent = type == null ? null : firstIdent(type);
        if (typeIdent == null || !"String".equals(typeIdent.getText())) {
            return;
        }
        for (DetailAST child = variableDef.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == TokenTypes.IDENT) {
                staticFinalStringNames.add(child.getText());
            }
        }
    }

    private void visitMethodRef(DetailAST ref) {
        DetailAST method = lastIdentChild(ref);
        if (method == null || !"compile".equals(method.getText())) {
            return;
        }
        DetailAST receiver = ref.getFirstChild();
        DetailAST receiverIdent = receiver == null ? null
                : receiver.getType() == TokenTypes.DOT ? lastIdentChild(receiver) : receiver;
        if (receiverIdent != null && "Pattern".equals(receiverIdent.getText())) {
            log(ref.getLineNo(), ref.getColumnNo(), MESSAGE);
        }
    }

    private void visitMethodCall(DetailAST call) {
        DetailAST target = call.getFirstChild();
        if (target == null) {
            return;
        }
        boolean isPatternCompile;
        if (target.getType() == TokenTypes.DOT) {
            DetailAST method = lastIdentChild(target);
            DetailAST receiver = target.getFirstChild();
            DetailAST receiverIdent = receiver == null ? null
                    : receiver.getType() == TokenTypes.DOT ? lastIdentChild(receiver) : receiver;
            isPatternCompile = method != null && "compile".equals(method.getText())
                    && receiverIdent != null && "Pattern".equals(receiverIdent.getText());
        } else if (target.getType() == TokenTypes.IDENT) {
            isPatternCompile = "compile".equals(target.getText())
                    && (staticImportCompile || wildcardPatternStaticImport);
        } else {
            isPatternCompile = false;
        }
        if (!isPatternCompile) {
            return;
        }
        DetailAST elist = call.findFirstToken(TokenTypes.ELIST);
        if (elist == null) {
            return;
        }
        DetailAST firstExpr = elist.findFirstToken(TokenTypes.EXPR);
        if (firstExpr == null || !isStringLiteralExpr(firstExpr.getFirstChild())) {
            return;
        }
        if (!isInStaticFinalFieldOrStaticInit(call)) {
            log(call.getLineNo(), call.getColumnNo(), MESSAGE);
        }
    }

    private boolean isStringLiteralExpr(DetailAST node) {
        if (node == null) {
            return false;
        }
        int type = node.getType();
        if (type == TokenTypes.STRING_LITERAL || type == TokenTypes.TEXT_BLOCK_LITERAL_BEGIN) {
            return true;
        }
        if (type == TokenTypes.LPAREN) {
            // Parentheses are flat siblings in the Checkstyle AST: the
            // parenthesized expression is the LPAREN node's next sibling.
            return isStringLiteralExpr(node.getNextSibling());
        }
        if (type == TokenTypes.EXPR) {
            return isStringLiteralExpr(node.getFirstChild());
        }
        if (type == TokenTypes.IDENT) {
            return staticFinalStringNames.contains(node.getText());
        }
        if (type == TokenTypes.PLUS) {
            DetailAST left = node.getFirstChild();
            DetailAST right = left != null ? left.getNextSibling() : null;
            return isStringLiteralExpr(left) && isStringLiteralExpr(right);
        }
        return false;
    }

    private static boolean isInStaticFinalFieldOrStaticInit(DetailAST node) {
        for (DetailAST cur = node.getParent(); cur != null; cur = cur.getParent()) {
            int type = cur.getType();
            if (type == TokenTypes.STATIC_INIT) {
                return true;
            }
            if (type == TokenTypes.METHOD_DEF || type == TokenTypes.CTOR_DEF || type == TokenTypes.LAMBDA) {
                return false;
            }
            if (type == TokenTypes.VARIABLE_DEF) {
                DetailAST parent = cur.getParent();
                if (parent != null && parent.getType() == TokenTypes.OBJBLOCK) {
                    DetailAST mods = cur.findFirstToken(TokenTypes.MODIFIERS);
                    return mods != null
                            && mods.findFirstToken(TokenTypes.LITERAL_STATIC) != null
                            && mods.findFirstToken(TokenTypes.FINAL) != null;
                }
            }
        }
        return false;
    }

    private static boolean hasChild(DetailAST node, int type) {
        return findChild(node, type) != null;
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
        for (DetailAST child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() == TokenTypes.IDENT) {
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
            if (child.getType() == TokenTypes.IDENT || child.getType() == TokenTypes.DOT) {
                collectIdents(child, out);
            } else if (child.getType() == TokenTypes.STAR) {
                out.add("*");
            }
        }
    }
}
