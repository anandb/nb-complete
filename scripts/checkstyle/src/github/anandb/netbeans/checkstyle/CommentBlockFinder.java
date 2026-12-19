package github.anandb.netbeans.checkstyle;

/**
 * Finds the first line of a contiguous comment block directly above a declaration.
 */
final class CommentBlockFinder {

    private CommentBlockFinder() {
    }

    /**
     * Returns the zero-based index of the first line of the comment block ending
     * at {@code lastLineIndex}, or {@code -1} when that line is not the end of
     * a standalone comment.
     */
    static int start(String[] lines, int lastLineIndex) {
        if (lastLineIndex < 0 || lastLineIndex >= lines.length) {
            return -1;
        }
        String trimmed = lines[lastLineIndex].trim();
        int start;
        if (trimmed.startsWith("//")) {
            start = lastLineIndex;
            while (start > 0 && lines[start - 1].trim().startsWith("//")) {
                start--;
            }
        } else if (trimmed.endsWith("*/") && (trimmed.startsWith("/*") || trimmed.startsWith("*"))) {
            start = blockCommentStart(lines, lastLineIndex);
            if (start < 0) {
                return -1;
            }
        } else {
            return -1;
        }
        while (start > 0) {
            String previous = lines[start - 1].trim();
            if (previous.startsWith("//")) {
                start--;
                while (start > 0 && lines[start - 1].trim().startsWith("//")) {
                    start--;
                }
            } else if (previous.endsWith("*/")
                    && (previous.startsWith("/*") || previous.startsWith("*"))) {
                int blockStart = blockCommentStart(lines, start - 1);
                if (blockStart < 0) {
                    break;
                }
                start = blockStart;
            } else {
                break;
            }
        }
        return start;
    }

    private static int blockCommentStart(String[] lines, int endLineIndex) {
        for (int i = endLineIndex; i >= 0; i--) {
            String text = lines[i].trim();
            if (text.startsWith("/*")) {
                return i;
            }
            if (!text.startsWith("*") && !text.isEmpty()) {
                return -1;
            }
        }
        return -1;
    }
}
