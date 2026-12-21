package github.anandb.netbeans.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionConfigOption(
    @JsonAlias("configId") String id,
    String name,
    String description,
    String category,
    String type,
    String currentValue,
    List<SessionConfigSelectOption> options
) {
    /** Some agents omit {@code category} on a standard option; the id still names it
     *  (Junie reports its agent mode as a category-less {@code mode} option). */
    public SessionConfigOption {
        if ((category == null || category.isBlank())
                && ("mode".equals(id) || "model".equals(id))) {
            category = id;
        }
        if (options != null) {
            List<SessionConfigSelectOption> flat = new ArrayList<>(options.size());
            for (SessionConfigSelectOption option : options) {
                flatten(option, flat);
            }
            options = List.copyOf(flat);
        }
    }

    /** True when this option is an on/off toggle ({@code type: "boolean"}). */
    public boolean isBoolean() {
        return "boolean".equalsIgnoreCase(type);
    }

    /** Current value of a boolean option; false when absent or malformed. */
    public boolean currentBooleanValue() {
        return "true".equalsIgnoreCase(currentValue);
    }

    /** ACP groups model rows by provider; the combos need the leaf rows only. */
    private static void flatten(SessionConfigSelectOption option,
                                List<SessionConfigSelectOption> out) {
        if (option == null) {
            return;
        }
        if (option.options() != null && !option.options().isEmpty()) {
            for (SessionConfigSelectOption child : option.options()) {
                flatten(child, out);
            }
        } else if (option.value() != null) {
            out.add(new SessionConfigSelectOption(option.value(), option.name(),
                    option.description()));
        }
    }
}
