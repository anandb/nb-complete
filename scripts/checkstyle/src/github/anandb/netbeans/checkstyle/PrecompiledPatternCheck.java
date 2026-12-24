package github.anandb.netbeans.checkstyle;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Flags {@code Pattern.compile(...)} calls with a compile-time string literal outside a
 * {@code static final} field initializer or static initializer block, preventing repeated
 * regex compilation at runtime while still allowing dynamic user/runtime patterns.
 */
public final class PrecompiledPatternCheck extends AbstractCheck {

    private static final String MESSAGE =
            "Precompile constant Pattern.compile(...) calls into a static final field.";

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.METHOD_CALL};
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
    public void visitToken(DetailAST call) {
        DetailAST target = call.getFirstChild();
        if (target == null || target.getType() != TokenTypes.DOT) {
            return;
        }
        DetailAST receiver = target.getFirstChild();
        DetailAST method = receiver != null ? receiver.getNextSibling() : null;
        if (method == null || method.getType() != TokenTypes.IDENT || !"compile".equals(method.getText())) {
            return;
        }
        if (!endsWithIdent(receiver, "Pattern")) {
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

    private static boolean endsWithIdent(DetailAST node, String name) {
        if (node == null) {
            return false;
        }
        if (node.getType() == TokenTypes.IDENT) {
            return name.equals(node.getText());
        }
        if (node.getType() == TokenTypes.DOT) {
            DetailAST last = node.getLastChild();
            return last != null && last.getType() == TokenTypes.IDENT && name.equals(last.getText());
        }
        return false;
    }

    private static boolean isStringLiteralExpr(DetailAST node) {
        if (node == null) {
            return false;
        }
        int type = node.getType();
        if (type == TokenTypes.STRING_LITERAL || type == TokenTypes.TEXT_BLOCK_LITERAL_BEGIN) {
            return true;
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
}
