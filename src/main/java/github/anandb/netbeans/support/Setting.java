package github.anandb.netbeans.support;

import java.util.function.UnaryOperator;
import java.util.prefs.Preferences;

import org.openide.util.NbPreferences;

/** One volatile cached preference; the listener reloads it by key. */
final class Setting<T> {
    enum Kind { BOOLEAN, INT, STRING, POLICY }

    private final Kind kind;
    private final String key;
    private final T defaultValue;
    private final UnaryOperator<T> normalize;
    private volatile T value;

    Setting(Kind kind, String key, T defaultValue, UnaryOperator<T> normalize) {
        this.kind = kind;
        this.key = key;
        this.defaultValue = defaultValue;
        this.normalize = normalize;
        this.value = normalize.apply(defaultValue);
    }

    String key() {
        return key;
    }

    @SuppressWarnings("unchecked")
    T read(Preferences prefs) {
        try {
            return switch (kind) {
                case BOOLEAN -> (T) Boolean.valueOf(prefs.getBoolean(key, (Boolean) defaultValue));
                case INT -> (T) Integer.valueOf(prefs.getInt(key, (Integer) defaultValue));
                case STRING -> (T) prefs.get(key, (String) defaultValue);
                case POLICY -> (T) AcpFsPolicy.fromStoredValue(prefs.get(key, ((AcpFsPolicy) defaultValue).storedValue()));
            };
        } catch (IllegalArgumentException e) {
            return defaultValue;
        }
    }

    @SuppressWarnings("unchecked")
    void write(Preferences prefs, T newValue) {
        switch (kind) {
            case BOOLEAN -> prefs.putBoolean(key, (Boolean) newValue);
            case INT -> prefs.putInt(key, (Integer) newValue);
            case STRING -> prefs.put(key, (String) newValue);
            case POLICY -> prefs.put(key, ((AcpFsPolicy) newValue).storedValue());
        }
    }

    void reload() {
        value = normalize.apply(read(prefs()));
    }

    T get() {
        String locked = AdminPrefs.current().lockedValue(key);
        if (locked != null) {
            return normalize.apply(parseLocked(locked));
        }
        return value;
    }

    /** Writes the raw value and caches its normalized form (matches legacy setters). */
    void set(T newValue) {
        if (AdminPrefs.current().isLocked(key)) {
            return;
        }
        write(prefs(), newValue);
        value = normalize.apply(newValue);
    }

    /** Writes the normalized value and caches it. */
    void setNormalized(T newValue) {
        if (AdminPrefs.current().isLocked(key)) {
            return;
        }
        T safe = normalize.apply(newValue);
        write(prefs(), safe);
        value = safe;
    }

    @SuppressWarnings("unchecked")
    private T parseLocked(String raw) {
        return switch (kind) {
            case BOOLEAN -> (T) Boolean.valueOf(raw);
            case INT -> {
                try {
                    yield (T) Integer.valueOf(raw.trim());
                } catch (NumberFormatException ex) {
                    yield defaultValue;
                }
            }
            case STRING -> (T) raw;
            case POLICY -> (T) AcpFsPolicy.fromStoredValue(raw);
        };
    }

    private static Preferences prefs() {
        return NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
    }
}
