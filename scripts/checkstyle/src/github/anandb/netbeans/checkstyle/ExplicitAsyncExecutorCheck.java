package github.anandb.netbeans.checkstyle;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Requires an explicit {@code Executor} / {@code RequestProcessor} argument on
 * {@code CompletableFuture.runAsync} and {@code CompletableFuture.supplyAsync},
 * preventing accidental scheduling on {@code ForkJoinPool.commonPool()}.
 */
public final class ExplicitAsyncExecutorCheck extends AbstractCheck {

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
        if (method == null || method.getType() != TokenTypes.IDENT) {
            return;
        }
        String methodName = method.getText();
        if (!"runAsync".equals(methodName) && !"supplyAsync".equals(methodName)) {
            return;
        }
        if (!endsWithIdent(receiver, "CompletableFuture")) {
            return;
        }
        DetailAST elist = call.findFirstToken(TokenTypes.ELIST);
        if (elist != null && countArgs(elist) == 1) {
            log(call.getLineNo(), call.getColumnNo(),
                    "Pass an explicit RequestProcessor or Executor to CompletableFuture."
                    + methodName + "() instead of using the shared common pool.");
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

    private static int countArgs(DetailAST elist) {
        int count = 0;
        for (DetailAST child = elist.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getType() != TokenTypes.COMMA) {
                count++;
            }
        }
        return count;
    }
}
