package github.anandb.netbeans.support;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Finds the type and function declarations in one PHP file, without a PHP parser.
 *
 * <p>Comments, strings, heredocs and attributes are blanked first (same length, newlines kept), so
 * a {@code class} inside a comment or a template string is not a declaration and every line number
 * survives. The scan then tracks braces to tell a class body from a namespace body, which keeps a
 * method out of the results while a top-level function stays in. Imports ({@code use ...}) are
 * skipped; aliases only matter for references, and this index holds declarations.</p>
 */
public final class PhpSourceParser {

    /** What was declared. Methods and properties are out of scope. */
    public enum Kind {
        CLASS, INTERFACE, TRAIT, ENUM, FUNCTION
    }

    /** One declaration; {@code name} is already fully qualified. */
    public record Declaration(String name, Kind kind, int line) {
    }

    private PhpSourceParser() {
    }

    /** Parses {@code text} and returns its declarations in source order. */
    public static List<Declaration> parse(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String clean = sanitize(text);
        List<Declaration> result = new ArrayList<>();
        Deque<Brace> braces = new ArrayDeque<>();
        String namespace = "";
        boolean pendingType = false;
        boolean pendingNamespaceBrace = false;
        boolean inUseStatement = false;
        int line = 1;
        int i = 0;
        while (i < clean.length()) {
            char c = clean.charAt(i);
            if (c == '\n') {
                line++;
                i++;
            } else if (c == '{') {
                braces.push(new Brace(pendingType, pendingNamespaceBrace));
                pendingType = false;
                pendingNamespaceBrace = false;
                i++;
            } else if (c == '}') {
                if (!braces.isEmpty() && braces.pop().namespaceBody()) {
                    namespace = "";
                }
                inUseStatement = false;
                i++;
            } else if (c == ';') {
                inUseStatement = false;
                i++;
            } else if (isIdentifierStart(c)) {
                int start = i;
                while (i < clean.length() && isIdentifierPart(clean.charAt(i))) {
                    i++;
                }
                String word = clean.substring(start, i);
                switch (word) {
                    case "class", "interface", "trait", "enum" -> {
                        // Imports never contain a type keyword, so one here also ends a broken import.
                        inUseStatement = false;
                        Name name = qualifiedNameAt(clean, i, false);
                        if (name != null && !isModifier(name.text())) {
                            result.add(new Declaration(qualify(namespace, simpleName(name.text())),
                                    kindOf(word), line));
                            pendingType = true;
                        } else if ("class".equals(word) && isAnonymousClass(clean, i)) {
                            // new class { ... } — no declaration, but its methods must not leak out.
                            pendingType = true;
                        }
                    }
                    case "function" -> {
                        if (inUseStatement) {
                            continue;
                        }
                        Name name = qualifiedNameAt(clean, i, true);
                        if (name != null && !insideClassBody(braces)) {
                            result.add(new Declaration(qualify(namespace, simpleName(name.text())),
                                    Kind.FUNCTION, line));
                        }
                    }
                    case "namespace" -> {
                        if (inUseStatement) {
                            continue;
                        }
                        Name name = qualifiedNameAt(clean, i, false);
                        if (name != null) {
                            namespace = name.text();
                            pendingNamespaceBrace = nextSignificantIsBrace(clean, name.end());
                        }
                    }
                    case "use" -> inUseStatement = !insideClassBody(braces)
                            && !followsClosingParen(clean, start);
                    default -> {
                        // Not a declaration keyword.
                    }
                }
            } else {
                i++;
            }
        }
        return List.copyOf(result);
    }

    /** True while a class, interface, trait or enum body is open — methods live there, imports do not. */
    private static boolean insideClassBody(Deque<Brace> braces) {
        for (Brace brace : braces) {
            if (brace.classBody()) {
                return true;
            }
        }
        return false;
    }

    private record Brace(boolean classBody, boolean namespaceBody) {
    }

    /** True when the next significant character after {@code from} opens a braced namespace. */
    private static boolean nextSignificantIsBrace(String text, int from) {
        int i = skipSpace(text, from);
        return i < text.length() && text.charAt(i) == '{';
    }

    /**
     * Replaces comments, quoted strings, heredocs and attributes with spaces, keeping every newline
     * so indices and line numbers still line up with the source.
     */
    private static String sanitize(String text) {
        char[] out = text.toCharArray();
        int i = 0;
        while (i < out.length) {
            char c = out[i];
            if (c == '/' && i + 1 < out.length && out[i + 1] == '/') {
                i = blankUntilLineEnd(out, i);
            } else if (c == '#' && !(i + 1 < out.length && out[i + 1] == '[')) {
                i = blankUntilLineEnd(out, i);
            } else if (c == '/' && i + 1 < out.length && out[i + 1] == '*') {
                i = blankBlockComment(out, i);
            } else if (c == '\'' || c == '"') {
                i = blankString(out, i);
            } else if (c == '[' && i > 0 && out[i - 1] == '#') {
                i = blankAttribute(out, i);
            } else if (c == '<' && i + 2 < out.length && out[i + 1] == '<' && out[i + 2] == '<') {
                i = blankHeredoc(out, i);
            } else {
                i++;
            }
        }
        return new String(out);
    }

    private static int blankUntilLineEnd(char[] out, int from) {
        int i = from;
        while (i < out.length && out[i] != '\n') {
            out[i] = ' ';
            i++;
        }
        return i;
    }

    private static int blankBlockComment(char[] out, int from) {
        int i = from;
        while (i < out.length) {
            if (out[i] == '*' && i + 1 < out.length && out[i + 1] == '/') {
                out[i] = ' ';
                out[i + 1] = ' ';
                return i + 2;
            }
            if (out[i] != '\n') {
                out[i] = ' ';
            }
            i++;
        }
        return i;
    }

    private static int blankString(char[] out, int from) {
        char quote = out[from];
        int i = from + 1;
        while (i < out.length) {
            char c = out[i];
            if (c == '\\' && i + 1 < out.length) {
                blankChar(out, i);
                blankChar(out, i + 1);
                i += 2;
                continue;
            }
            if (c == quote) {
                out[i] = ' ';
                return i + 1;
            }
            blankChar(out, i);
            i++;
        }
        return i;
    }

    /** Blanks {@code #[...]} attributes, including nested brackets. */
    private static int blankAttribute(char[] out, int from) {
        int depth = 1;
        int i = from + 1;
        while (i < out.length && depth > 0) {
            char c = out[i];
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            }
            blankChar(out, i);
            i++;
        }
        return i;
    }

    /**
     * Blanks a heredoc or nowdoc: {@code <<<ID ... ID;} (the closing label may be indented in
     * PHP 7.3+). A marker that is not followed by a label is left alone.
     */
    private static int blankHeredoc(char[] out, int from) {
        int i = from + 3;
        while (i < out.length && (out[i] == ' ' || out[i] == '\t')) {
            i++;
        }
        char quote = i < out.length && (out[i] == '\'' || out[i] == '"') ? out[i] : 0;
        if (quote != 0) {
            i++;
        }
        int labelStart = i;
        while (i < out.length && isIdentifierPart(out[i])) {
            i++;
        }
        if (i == labelStart) {
            return from + 3;
        }
        String label = new String(out, labelStart, i - labelStart);
        if (quote != 0 && i < out.length && out[i] == quote) {
            i++;
        }
        if (i < out.length && out[i] == '\r') {
            i++;
        }
        if (i < out.length && out[i] != '\n') {
            return from + 3;
        }
        for (int j = from; j < i; j++) {
            blankChar(out, j);
        }
        while (i < out.length) {
            int lineStart = i;
            int lineEnd = i;
            while (lineEnd < out.length && out[lineEnd] != '\n') {
                lineEnd++;
            }
            String lineText = new String(out, lineStart, lineEnd - lineStart).strip();
            boolean terminator = lineText.equals(label) || lineText.equals(label + ";");
            for (int j = lineStart; j < lineEnd; j++) {
                blankChar(out, j);
            }
            i = lineEnd;
            if (i < out.length) {
                i++;
            }
            if (terminator) {
                return i;
            }
            if (i >= out.length) {
                return i;
            }
        }
        return i;
    }

    private static void blankChar(char[] out, int index) {
        if (index < out.length && out[index] != '\n') {
            out[index] = ' ';
        }
    }

    /** A name and the index just past it, so a caller can inspect what follows. */
    private record Name(String text, int end) {
    }

    /**
     * Reads a name starting at {@code from}, skipping whitespace and newlines. A function name may
     * be preceded by {@code &} (return by reference).
     */
    private static String qualifiedName(String text, int from, boolean allowReference) {
        Name name = qualifiedNameAt(text, from, allowReference);
        return name == null ? null : name.text();
    }

    private static Name qualifiedNameAt(String text, int from, boolean allowReference) {
        int i = from;
        if (allowReference) {
            i = skipSpace(text, i);
            if (i < text.length() && text.charAt(i) == '&') {
                i = skipSpace(text, i + 1);
            }
        } else {
            i = skipSpace(text, i);
        }
        if (i >= text.length() || !isIdentifierStart(text.charAt(i))) {
            return null;
        }
        StringBuilder name = new StringBuilder();
        while (true) {
            int start = i;
            while (i < text.length() && isIdentifierPart(text.charAt(i))) {
                i++;
            }
            if (start == i) {
                return null;
            }
            name.append(text, start, i);
            int next = skipSpace(text, i);
            if (next < text.length() && text.charAt(next) == '\\') {
                int afterSeparator = skipSpace(text, next + 1);
                if (afterSeparator < text.length() && isIdentifierStart(text.charAt(afterSeparator))) {
                    name.append('\\');
                    i = afterSeparator;
                    continue;
                }
                return new Name(name.toString(), i);
            }
            return new Name(name.toString(), i);
        }
    }

    private static int skipSpace(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isModifier(String name) {
        return "extends".equals(name) || "implements".equals(name);
    }

    /** True when the previous significant character is {@code )} — a closure's {@code use (...)}, not an import. */
    private static boolean followsClosingParen(String text, int from) {
        int i = from - 1;
        while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
            i--;
        }
        return i >= 0 && text.charAt(i) == ')';
    }

    /**
     * True when {@code class} opens an anonymous class: {@code new class { ... }} or
     * {@code new class (args) extends Base { ... }}. A {@code ::class} constant hits a terminator
     * before any brace and stays false.
     */
    private static boolean isAnonymousClass(String text, int from) {
        int i = from;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '{' || c == '(') {
                return true;
            }
            if (c == ';' || c == ')' || c == ',' || c == '.' || c == ']' || c == '}') {
                return false;
            }
            i++;
        }
        return false;
    }

    private static Kind kindOf(String keyword) {
        return switch (keyword) {
            case "interface" -> Kind.INTERFACE;
            case "trait" -> Kind.TRAIT;
            case "enum" -> Kind.ENUM;
            default -> Kind.CLASS;
        };
    }

    private static String simpleName(String name) {
        int separator = name.lastIndexOf('\\');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    private static String qualify(String namespace, String simpleName) {
        return namespace.isEmpty() ? simpleName : namespace + "\\" + simpleName;
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
