package github.anandb.netbeans.support;

/** Signals a preamble template syntax or evaluation error. */
public final class PreambleTemplateException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PreambleTemplateException(String message, Throwable cause) {
        super(message, cause);
    }
}
