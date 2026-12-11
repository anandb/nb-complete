package github.anandb.netbeans.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One selectable row of a session config option. ACP also groups model rows
 * ({@code {group, name, options: [...]}}), which a group entry carries in
 * {@link #options()}; {@link SessionConfigOption} flattens those groups so the
 * UI only ever sees the leaf rows.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionConfigSelectOption(
    String value,
    String name,
    String description,
    List<SessionConfigSelectOption> options
) {
    /** A leaf row: value, name and description; no nested group. */
    public SessionConfigSelectOption(String value, String name, String description) {
        this(value, name, description, null);
    }
}
