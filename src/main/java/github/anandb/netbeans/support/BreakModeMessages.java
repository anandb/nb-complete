package github.anandb.netbeans.support;

/**
 * Bundle keys for the break-mode confirmation copy, per {@link AcpFsPolicy}.
 * Pure key selection: callers resolve the keys through their own bundle
 * accessor and compose the message.
 */
public final class BreakModeMessages {

    private BreakModeMessages() {}

    /** Short policy label key and outside-project effect key for {@code policy} (null means the default). */
    public record Keys(String labelKey, String effectKey) {}

    /** The label and effect bundle keys describing {@code policy}; null falls back to the default policy. */
    public static Keys keysFor(AcpFsPolicy policy) {
        AcpFsPolicy effective = policy != null ? policy : AcpFsPolicy.DEFAULT;
        String labelKey = switch (effective) {
            case ALLOW -> "LBL_FsAllowShort";
            case READ_ANY_WRITE_PROJECT -> "LBL_FsReadExternalShort";
            case READ_ONLY -> "LBL_FsReadOnlyShort";
        };
        String effectKey = switch (effective) {
            case ALLOW -> "MSG_ConfirmBreakModeFsAllow";
            case READ_ANY_WRITE_PROJECT -> "MSG_ConfirmBreakModeFsReadExternal";
            case READ_ONLY -> "MSG_ConfirmBreakModeFsReadOnly";
        };
        return new Keys(labelKey, effectKey);
    }
}
