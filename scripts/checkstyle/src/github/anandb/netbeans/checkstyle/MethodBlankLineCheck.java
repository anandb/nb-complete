package github.anandb.netbeans.checkstyle;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Requires a blank line between consecutive method definitions, except when both
 * methods are single-line methods with braces on the same line.
 */
public final class MethodBlankLineCheck extends AbstractCheck {

    private static final String MESSAGE =
            "Two methods need a blank line between them unless both are one-line methods with braces on the same line.";

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.METHOD_DEF};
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
    public void visitToken(DetailAST method) {
        DetailAST parent = method.getParent();
        if (parent == null || parent.getType() != TokenTypes.OBJBLOCK) {
            return;
        }
        DetailAST previous = method.getPreviousSibling();
        if (previous == null || previous.getType() != TokenTypes.METHOD_DEF) {
            return;
        }
        if (isOneLineMethod(previous) && isOneLineMethod(method)
                && !hasAnnotation(previous) && !hasAnnotation(method)) {
            return;
        }
        int methodLine = minLine(method);
        String[] lines = getLines();
        int commentStart = CommentBlockFinder.start(lines, methodLine - 2);
        int start = commentStart >= 0 ? commentStart : methodLine - 1;
        int before = start - 1;
        if (before >= 0 && !lines[before].trim().isEmpty()) {
            log(start + 1, MESSAGE);
        }
    }

    private static boolean isOneLineMethod(DetailAST method) {
        if (method.findFirstToken(TokenTypes.SLIST) == null) {
            return false;
        }
        return minLine(method) == maxLine(method);
    }

    private static boolean hasAnnotation(DetailAST member) {
        DetailAST modifiers = member.findFirstToken(TokenTypes.MODIFIERS);
        return modifiers != null && containsAnnotation(modifiers);
    }

    private static boolean containsAnnotation(DetailAST ast) {
        if (ast.getType() == TokenTypes.ANNOTATION) {
            return true;
        }
        for (DetailAST child = ast.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (containsAnnotation(child)) {
                return true;
            }
        }
        return false;
    }

    private static int minLine(DetailAST ast) {
        int min = ast.getLineNo();
        for (DetailAST child = ast.getFirstChild(); child != null; child = child.getNextSibling()) {
            min = Math.min(min, minLine(child));
        }
        return min;
    }

    private static int maxLine(DetailAST ast) {
        int max = ast.getLineNo();
        for (DetailAST child = ast.getFirstChild(); child != null; child = child.getNextSibling()) {
            max = Math.max(max, maxLine(child));
        }
        return max;
    }
}
