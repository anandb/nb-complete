package github.anandb.netbeans.checkstyle;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Requires a blank line before the comment block attached to a member variable
 * when the variable follows another member without one.
 */
public final class CommentedFieldBlankLineCheck extends AbstractCheck {

    private static final String MESSAGE =
            "A member variable with a comment above needs a blank line before the previous member.";

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.VARIABLE_DEF};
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
    public void visitToken(DetailAST ast) {
        DetailAST parent = ast.getParent();
        if (parent == null || parent.getType() != TokenTypes.OBJBLOCK) {
            return;
        }
        DetailAST previous = ast.getPreviousSibling();
        if (previous == null || previous.getType() == TokenTypes.LCURLY) {
            return;
        }
        int fieldLine = minLine(ast);
        String[] lines = getLines();
        int commentStart = CommentBlockFinder.start(lines, fieldLine - 2);
        if (commentStart < 0) {
            return;
        }
        int before = commentStart - 1;
        if (before >= 0 && !lines[before].trim().isEmpty()) {
            log(commentStart + 1, MESSAGE);
        }
    }

    private static int minLine(DetailAST ast) {
        int min = ast.getLineNo();
        for (DetailAST child = ast.getFirstChild(); child != null; child = child.getNextSibling()) {
            min = Math.min(min, minLine(child));
        }
        return min;
    }
}
