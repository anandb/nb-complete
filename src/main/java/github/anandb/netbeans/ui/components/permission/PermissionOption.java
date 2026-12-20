package github.anandb.netbeans.ui.components.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.support.JsonFields;

/**
 * Parsed option from a permission request payload.
 */
public record PermissionOption(String id, String name, String kind) {
    static PermissionOption fromJson(JsonNode opt) {
        String optionId = JsonFields.firstText(opt, "optionId");
        if (optionId == null) {
            optionId = "";
        }
        String name = JsonFields.firstText(opt, "name");
        if (name == null) {
            name = optionId;
        }
        String kind = JsonFields.firstText(opt, "kind");
        if (kind == null) {
            kind = "";
        }
        return new PermissionOption(optionId, name, kind);
    }

    /**
     * Keyboard mnemonic for the button that answers this option, or {@code 0} when the
     * option carries an unknown kind and should have none.
     * <p>
     * Giving every allow option {@code 'A'} made Alt+A ambiguous, and Swing only
     * activates the first match, so the <em>always</em> variant takes
     * {@code 'A'} while the once variant takes {@code 'O'} ({@code 'W'} and
     * {@code 'R'} on the reject side).
     * <p>
     * The <em>name</em> is never consulted: it is prose the harness chooses, and
     * Claude names its allow options "Yes" and its reject option "No", none of
     * which contains the verb letter. The id and kind are the machine-readable
     * signal. Devin reports kind {@code allow_always} for all five of its allow
     * options and names them "Allow", "Yes, allow `git reset` commands (this
     * session)", "…in `bridge`", "…in all projects" and "Yes, switch to bypass
     * mode". Only the ids ({@code allow_once}, {@code allow_session},
     * {@code allow_always}, {@code allow_always_global}, {@code switch_bypass})
     * order those scopes. The global variant takes {@code 'P'} from "all projects"
     * rather than {@code 'G'} for global, so its label can underline the letter.
     * <p>
     * {@code 'L'} is deliberately avoided for the always-reject button: the plugin
     * binds Alt+L to toggle the mini assistant, and a destructive "stop asking me"
     * button must not sit on the same keystroke.
     * <p>
     * A reject button labelled "Deny" deliberately keeps {@code 'R'} rather than
     * {@code 'D'}: "Show Diff" sits in the same button row and has always used
     * Alt+D, and the two would collide on every edit request.
     */
    char mnemonic() {
        if (kind == null) {
            return 0;
        }
        String lid = id == null ? "" : id.toLowerCase(Locale.ROOT);
        String lkind = kind.toLowerCase(Locale.ROOT);
        if (lkind.contains("allow")) {
            if (lid.contains("session")) return 'S';
            if (lid.contains("global")) return 'P';
            if (lid.contains("bypass")) return 'B';
            if (lid.contains("always") || lkind.contains("always")) return 'A';
            if (lid.contains("once") || lkind.contains("once")) return 'O';
            return 'A';
        }
        if (lkind.contains("reject") || lkind.contains("deny")) {
            return lid.contains("always") || lkind.contains("always") ? 'W' : 'R';
        }
        return 0;
    }

    /** A parsed option together with the mnemonic its row assigned to it. */
    public record Choice(PermissionOption option, char mnemonic) {
    }

    /**
     * True when an option id names the narrowest allow option, the "once" scope.
     * <p>
     * Harness ids are not a fixed vocabulary ({@code allow_once}, {@code allow-once},
     * {@code allowonce}), so the two words are matched independently. Requiring "allow"
     * keeps {@code reject_once} out; requiring "once" keeps {@code allow_session},
     * {@code allow_always} and {@code switch_bypass} out. Display code uses this instead
     * of comparing the visible option name, which is prose the harness chooses and may
     * be translated.
     */
    public static boolean isAllowOnceId(String optionId) {
        if (optionId == null) {
            return false;
        }
        String lid = optionId.toLowerCase(Locale.ROOT);
        return lid.contains("allow") && lid.contains("once");
    }

    /**
     * Parses an options array and assigns each entry the mnemonic its row gave it.
     * Both button builders iterate this, so neither repeats the parse-and-assign loop.
     */
    public static List<Choice> choices(JsonNode options) {
        List<PermissionOption> parsed = new ArrayList<>(options.size());
        for (JsonNode opt : options) {
            parsed.add(fromJson(opt));
        }
        char[] letters = mnemonics(parsed);
        List<Choice> choices = new ArrayList<>(parsed.size());
        for (int i = 0; i < parsed.size(); i++) {
            choices.add(new Choice(parsed.get(i), letters[i]));
        }
        return choices;
    }

    /** Letters an allow option may fall back to, in preference order. */
    private static final String ALLOW_FALLBACKS = "OSPBFELT";

    /** Letters a reject option may fall back to. {@code 'D'} is excluded: Alt+D is Show Diff. */
    private static final String REJECT_FALLBACKS = "RNEYL";

    /**
     * Mnemonics for a whole button row, one letter per option ({@code 0} for none).
     * <p>
     * {@link #mnemonic()} is per option, so it cannot see the rest of the row. Devin's
     * request carries six options — "Allow", "Yes, allow `git reset` commands (this
     * session)", "…in `bridge`", "…in all projects", "Yes, switch to bypass mode",
     * "Reject" — and any two that resolve to the same letter make the later button
     * unreachable: Swing activates only the first mnemonic match.
     * <p>
     * The always-variants therefore claim their letter first, and every remaining
     * option then takes the first free letter that appears in its own label. Devin's
     * row reads Alt+O (allow), Alt+S (this session), Alt+A (this project), Alt+P (all
     * projects), Alt+B (bypass mode), Alt+R (reject).
     */
    static char[] mnemonics(List<PermissionOption> options) {
        char[] letters = new char[options.size()];
        boolean[] taken = new boolean[26];
        List<Integer> order = new ArrayList<>(options.size());
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < options.size(); i++) {
                if (isAlways(options.get(i)) == (pass == 0)) {
                    order.add(i);
                }
            }
        }
        for (int i : order) {
            char letter = pick(options.get(i), taken);
            letters[i] = letter;
            if (letter != 0) {
                taken[letter - 'A'] = true;
            }
        }
        return letters;
    }

    private static boolean isAlways(PermissionOption option) {
        // The id is the only scope signal: Devin reports kind allow_always for
        // every allow option, so a kind/name test puts the whole row in one pass
        // and the priority below becomes array order.
        String lid = option.id() == null ? "" : option.id().toLowerCase(Locale.ROOT);
        if (lid.contains("always") || lid.contains("global") || lid.contains("bypass")) {
            return true;
        }
        String lname = option.name() == null ? "" : option.name().toLowerCase(Locale.ROOT);
        return lid.isEmpty() && lname.contains("always");
    }

    private static char pick(PermissionOption option, boolean[] taken) {
        char preferred = option.mnemonic();
        if (preferred == 0) {
            return 0;
        }
        if (!taken[preferred - 'A']) {
            return preferred;
        }
        // Only the fallbacks have to be visible in the label: a preferred letter is
        // the documented keystroke even when the label cannot underline it ("Deny").
        String fallbacks = fallbacks(option);
        String lname = option.name() == null ? "" : option.name().toLowerCase(Locale.ROOT);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < fallbacks.length(); i++) {
                char candidate = fallbacks.charAt(i);
                if (taken[candidate - 'A']) {
                    continue;
                }
                if (pass == 0 && lname.indexOf(Character.toLowerCase(candidate)) < 0) {
                    continue;
                }
                return candidate;
            }
        }
        return 0;
    }

    private static String fallbacks(PermissionOption option) {
        String kind = option.kind() == null ? "" : option.kind();
        if (kind.contains("allow")) {
            return ALLOW_FALLBACKS;
        }
        if (kind.contains("reject") || kind.contains("deny")) {
            return REJECT_FALLBACKS;
        }
        return "";
    }

    /**
     * Option id that break mode answers with: the narrowest allow option in the row.
     * <p>
     * Scope stays at "once" on purpose. A request that only offers always/global/bypass
     * variants returns {@code null} — the caller rejects it rather than silently turning a
     * temporary toggle into a lasting policy change. Harnesses that send no options at all
     * keep the legacy answer {@code "allow"}, which {@code AcpRequestRouter} maps to the ACP
     * {@code once} outcome.
     */
    static String autoAllowId(JsonNode options) {
        if (options == null || !options.isArray() || options.isEmpty()) {
            return "allow";
        }
        PermissionOption once = null;
        PermissionOption allow = null;
        for (JsonNode node : options) {
            PermissionOption option = fromJson(node);
            if (!isAllow(option)) {
                continue;
            }
            String lid = option.id() == null ? "" : option.id().toLowerCase(Locale.ROOT);
            if (once == null && isAllowOnceId(option.id())) {
                once = option;
            }
            if (allow == null && !scopeWiderThanOnce(option, lid)) {
                allow = option;
            }
        }
        if (once != null) {
            return once.id();
        }
        return allow == null ? null : allow.id();
    }

    /**
     * True when the option grants more than one request. {@code session} is a scope of its own
     * for the button row's mnemonics, so it is excluded here separately rather than folded into
     * {@link #isAlways}.
     */
    private static boolean scopeWiderThanOnce(PermissionOption option, String lowerId) {
        if (isAlways(option)) {
            return true;
        }
        if (lowerId.contains("session")) {
            return true;
        }
        String lname = option.name() == null ? "" : option.name().toLowerCase(Locale.ROOT);
        return lowerId.isEmpty() && lname.contains("session");
    }

    /** Label of the option id {@link #autoAllowId} selected, or {@code null} when unknown. */
    static String autoAllowName(JsonNode options, String id) {
        if (options == null || !options.isArray() || id == null) {
            return null;
        }
        for (JsonNode node : options) {
            PermissionOption option = fromJson(node);
            if (id.equals(option.id())) {
                return option.name();
            }
        }
        return null;
    }

    private static boolean isAllow(PermissionOption option) {
        return option.kind() != null && option.kind().toLowerCase(Locale.ROOT).contains("allow");
    }
}
