package github.anandb.netbeans.pattern;

/**
 * fzf-style scoring over contiguous substring occurrences.
 *
 * <p>The jump-to-file search requires the whole query to appear as a substring, so there
 * is no internal gap alignment to compute. Occurrences are found in the cached lower-case
 * text with {@link String#indexOf(String, int)} and each occurrence is scored with fzf's
 * positional bonuses: word boundaries, camel-case transitions, digit transitions,
 * consecutive matches and the first-character boundary multiplier.</p>
 */
final class FuzzyMatcher {

    static final int NO_MATCH = Integer.MIN_VALUE;

    private static final int SCORE_MATCH = 16;
    private static final int BONUS_BOUNDARY = SCORE_MATCH / 2;
    private static final int BONUS_NON_WORD = SCORE_MATCH / 2;
    private static final int BONUS_CAMEL_123 = BONUS_BOUNDARY - 1;
    private static final int BONUS_CONSECUTIVE = 4;
    private static final int BONUS_FIRST_CHAR_MULTIPLIER = 2;

    private FuzzyMatcher() {
    }

    /**
     * Scores the best occurrence of {@code patternLower} inside {@code lowerText}. The
     * original-case {@code text} supplies camel-case and boundary bonus information.
     * Returns {@link #NO_MATCH} when the lower-case text does not contain the pattern.
     */
    static int score(String text, String lowerText, String patternLower) {
        int m = patternLower.length();
        int n = text.length();
        if (m == 0 || m > n) {
            return NO_MATCH;
        }
        int best = NO_MATCH;
        int from = 0;
        while (from <= n - m) {
            int start = lowerText.indexOf(patternLower, from);
            if (start < 0) {
                break;
            }
            int score = scoreOccurrence(text, start, m);
            if (score > best) {
                best = score;
            }
            from = start + 1;
        }
        return best;
    }

    private static int scoreOccurrence(String text, int start, int length) {
        int bonus = bonusAt(text, start);
        int score = SCORE_MATCH + bonus * BONUS_FIRST_CHAR_MULTIPLIER;
        for (int j = 1; j < length; j++) {
            int pos = start + j;
            int positionBonus = bonusAt(text, pos);
            score += SCORE_MATCH + Math.max(BONUS_CONSECUTIVE, positionBonus);
        }
        return score;
    }

    /** fzf's positional bonus: word start, camel-case transition or digit boundary. */
    private static int bonusAt(String text, int i) {
        if (i == 0) {
            return BONUS_BOUNDARY;
        }
        char prev = text.charAt(i - 1);
        char curr = text.charAt(i);
        boolean prevWord = isWordChar(prev);
        boolean currWord = isWordChar(curr);
        if (!currWord) {
            return BONUS_NON_WORD;
        }
        if (!prevWord) {
            return BONUS_BOUNDARY;
        }
        if (Character.isLowerCase(prev) && Character.isUpperCase(curr)) {
            return BONUS_CAMEL_123;
        }
        if (Character.isLetter(prev) && Character.isDigit(curr)) {
            return BONUS_CAMEL_123;
        }
        if (Character.isDigit(prev) && Character.isLetter(curr)) {
            return BONUS_CAMEL_123;
        }
        return 0;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c);
    }
}
