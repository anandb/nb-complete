package github.anandb.netbeans.checkstyle;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.puppycrawl.tools.checkstyle.api.AbstractCheck;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;

/**
 * Flags inline fully qualified class names (such as {@code java.util.Objects.equals(...)} or
 * {@code new java.io.File(...)}) outside {@code package} and {@code import} declarations.
 * Use an explicit {@code import} instead, or suppress with
 * {@code // CHECKSTYLE:SUPPRESS: NoInlineFqcnCheck} when disambiguating a genuine name collision.
 *
 * <p>Configure the leading package roots via the {@code rootPackages} Checkstyle property
 * (comma-separated list).</p>
 */
public final class NoInlineFqcnCheck extends AbstractCheck {

    private Set<String> rootPackages = Set.of(
            "java", "javax", "jakarta", "org", "com", "net", "io", "github");

    /** Sets the leading root package names to match (comma-separated in checkstyle.xml). */
    public void setRootPackages(String... packages) {
        Set<String> configured = new HashSet<>();
        if (packages != null) {
            for (String pkg : packages) {
                if (pkg != null) {
                    String trimmed = pkg.trim();
                    if (!trimmed.isEmpty()) {
                        configured.add(trimmed);
                    }
                }
            }
        }
        this.rootPackages = Set.copyOf(configured);
    }

    @Override
    public int[] getDefaultTokens() {
        return new int[] {TokenTypes.DOT};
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
    public void visitToken(DetailAST node) {
        // Only inspect the outermost DOT of a dotted chain so each FQCN is reported once.
        DetailAST parent = node.getParent();
        if (parent != null && parent.getType() == TokenTypes.DOT) {
            return;
        }
        if (isInsidePackageOrImport(node)) {
            return;
        }

        List<DetailAST> segments = collectLeadingIdentSegments(node);
        if (segments.size() < 3) {
            return;
        }
        if (!rootPackages.contains(segments.get(0).getText())) {
            return;
        }

        int classIndex = findFirstTypeSegment(segments);
        if (classIndex < 2) {
            return;
        }

        StringBuilder fqcn = new StringBuilder();
        for (int i = 0; i <= classIndex; i++) {
            if (i > 0) {
                fqcn.append('.');
            }
            fqcn.append(segments.get(i).getText());
        }
        DetailAST start = segments.get(0);
        log(start.getLineNo(), start.getColumnNo(),
                "Avoid inline fully qualified class name ''{0}''; import it instead.",
                fqcn.toString());
    }

    private static boolean isInsidePackageOrImport(DetailAST node) {
        for (DetailAST cur = node.getParent(); cur != null; cur = cur.getParent()) {
            int type = cur.getType();
            if (type == TokenTypes.PACKAGE_DEF
                    || type == TokenTypes.IMPORT
                    || type == TokenTypes.STATIC_IMPORT) {
                return true;
            }
        }
        return false;
    }

    /**
     * Collects the left-to-right chain of {@code IDENT} tokens along the left-recursive
     * {@code DOT} spine. Returns an empty list if the leftmost receiver is not an {@code IDENT}.
     */
    private static List<DetailAST> collectLeadingIdentSegments(DetailAST outermostDot) {
        Deque<DetailAST> spine = new ArrayDeque<>();
        DetailAST cur = outermostDot;
        while (cur != null && cur.getType() == TokenTypes.DOT) {
            spine.push(cur);
            cur = cur.getFirstChild();
        }
        if (cur == null || cur.getType() != TokenTypes.IDENT) {
            return List.of();
        }

        List<DetailAST> segments = new ArrayList<>();
        segments.add(cur);
        while (!spine.isEmpty()) {
            DetailAST dot = spine.pop();
            DetailAST left = dot.getFirstChild();
            DetailAST right = left != null ? left.getNextSibling() : null;
            if (right == null || right.getType() != TokenTypes.IDENT) {
                break;
            }
            segments.add(right);
        }
        return segments;
    }

    /**
     * Returns the index (&gt;= 2) of the first uppercase type segment preceded exclusively by
     * lowercase package segments, or {@code -1} if the chain does not start with a package path.
     */
    private static int findFirstTypeSegment(List<DetailAST> segments) {
        for (int i = 1; i < segments.size(); i++) {
            String text = segments.get(i).getText();
            if (isUpperCamelType(text)) {
                return i >= 2 ? i : -1;
            }
            if (!isPackageSegment(text)) {
                return -1;
            }
        }
        return -1;
    }

    private static boolean isPackageSegment(String text) {
        if (text.isEmpty() || text.charAt(0) < 'a' || text.charAt(0) > 'z') {
            return false;
        }
        for (int i = 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isUpperCamelType(String text) {
        if (text.isEmpty() || text.charAt(0) < 'A' || text.charAt(0) > 'Z') {
            return false;
        }
        // Exclude ALL_CAPS constants (e.g. SOME_CONST) while allowing single-letter or CamelCase types.
        for (int i = 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 'a' && c <= 'z') {
                return true;
            }
        }
        return false;
    }
}
