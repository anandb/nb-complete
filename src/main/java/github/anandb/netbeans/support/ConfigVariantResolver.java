package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import github.anandb.netbeans.model.ModelRecords.ConfigItem;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;

/**
 * Pure config-option classification and combo-row computation for the session
 * config panel: which option owns the mode/thinking control, which rows a
 * combo lists for a model and its thinking variants, how a fresh model list
 * merges into the previous one, and the tab-label text. Extracted from
 * {@code ConfigPanelController}; the Swing mutation stays with the caller,
 * which applies the returned {@link ComboRows} to its combo boxes.
 *
 * <p>This class is one of the accepted {@code support/ -> model/} debt files
 * listed in {@code docs/agent/architecture.md}: its inputs are {@code model/}
 * records, so it cannot live in {@code support/} without that exception.
 */
public final class ConfigVariantResolver {

    private ConfigVariantResolver() {}

    /** Combo rows plus the row matching the value to select, or {@code null} when none matches. */
    public record ComboRows(List<ConfigItem> items, ConfigItem selected) {}

    /** True for a category naming the thinking/effort control. */
    public static boolean isThinkingCategory(String category) {
        return category != null && (category.contains("thinking") || category.contains("thought"));
    }

    /**
     * The option that owns the mode control when a harness reports several options in the
     * {@code mode} category. Dirac before 0.6.4 placed its boolean Auto-approve and YOLO
     * controls there too, next to the Plan/Act selector; taking the last entry bound the
     * combo to YOLO and sent {@code true}/{@code false} as a mode. Prefer the option
     * identified as {@code mode}, and keep the first entry otherwise.
     */
    public static SessionConfigOption primaryModeOption(List<SessionConfigOption> options) {
        if (options == null) {
            return null;
        }
        SessionConfigOption first = null;
        for (SessionConfigOption opt : options) {
            if (opt.isBoolean() || !"mode".equals(opt.category())) {
                continue;
            }
            if ("mode".equals(opt.id())) {
                return opt;
            }
            if (first == null) {
                first = opt;
            }
        }
        return first;
    }

    /**
     * True for a {@code mode}-category option that is not the selected mode control.
     * Dirac before 0.6.4 reported Auto-approve and YOLO in the same category as
     * Plan/Act; treating them as mode controls sent their option id with the mode
     * value (or vice versa). Matches by id, falling back to identity when the
     * primary option has no usable id.
     */
    public static boolean isSecondaryModeOption(SessionConfigOption opt, SessionConfigOption primaryMode) {
        if (!"mode".equals(opt.category()) || primaryMode == null) {
            return false;
        }
        String primaryId = StringUtils.isNotBlank(primaryMode.id()) ? primaryMode.id() : null;
        return primaryId != null ? !primaryId.equals(opt.id()) : opt != primaryMode;
    }

    /**
     * The option that owns the thinking/effort control when a harness reports several options in
     * a thinking category. Dirac reports both {@code reasoning_effort} and {@code thinking_budget}
     * under {@code thought_level}; keeping the first option binds the combo consistently across
     * full populates and confirm-time refreshes and avoids sending a numeric budget to
     * {@code reasoning_effort}.
     */
    public static SessionConfigOption primaryThinkingOption(List<SessionConfigOption> options) {
        if (options == null) {
            return null;
        }
        for (SessionConfigOption opt : options) {
            if (!opt.isBoolean() && isThinkingCategory(opt.category())) {
                return opt;
            }
        }
        return null;
    }

    /** True for a thinking-category option that is not the primary thinking control. */
    public static boolean isSecondaryThinkingOption(SessionConfigOption opt, SessionConfigOption primaryThinking) {
        if (!isThinkingCategory(opt.category()) || primaryThinking == null) {
            return false;
        }
        String primaryId = StringUtils.isNotBlank(primaryThinking.id()) ? primaryThinking.id() : null;
        return primaryId != null ? !primaryId.equals(opt.id()) : opt != primaryThinking;
    }

    /** Lowercase values the server accepts for the thinking/effort option, or an empty set when it declares none. */
    public static Set<String> thinkingOptionValues(SessionConfigOption thinkingOption) {
        if (thinkingOption == null || thinkingOption.options() == null) {
            return Set.of();
        }
        Set<String> values = new HashSet<>();
        for (SessionConfigSelectOption o : thinkingOption.options()) {
            if (o.value() != null && !o.value().isBlank()) {
                values.add(o.value().toLowerCase(Locale.ROOT));
            }
        }
        return values;
    }

    /** True when the option value is meaningless for models that need a real thinking level. */
    public static boolean isDefaultOrEmptyOption(SessionConfigSelectOption o) {
        if (o.value() == null || o.value().isBlank()) return true;
        String v = o.value().toLowerCase(Locale.ROOT);
        return "default".equals(v) || "none".equals(v);
    }

    /**
     * The model combo rows for parsed {@code variants} (base id to its variant items):
     * one row per base model, display name lowercased from the first variant's base
     * name, sorted by name. The selected row is the one whose variants carry
     * {@code valueToSelect}.
     */
    public static ComboRows modelRows(Map<String, List<ConfigItem>> variants, String valueToSelect) {
        List<ConfigItem> rows = new ArrayList<>(variants.size());
        ConfigItem selected = null;
        for (Map.Entry<String, List<ConfigItem>> entry : variants.entrySet()) {
            List<ConfigItem> entryVariants = entry.getValue();
            ConfigItem item = new ConfigItem(entryVariants.get(0).baseName().toLowerCase(Locale.ROOT), entry.getKey());
            rows.add(item);
            for (ConfigItem v : entryVariants) {
                if (v.value() != null && v.value().equalsIgnoreCase(valueToSelect)) {
                    selected = item;
                    break;
                }
            }
        }
        rows.sort(Comparator.comparing(ConfigItem::name));
        return new ComboRows(rows, selected);
    }

    /**
     * The thinking combo rows for {@code modelValue}: the effort levels its model
     * variants encode, restricted to values the server's thinking option accepts, so
     * a level the server would reject ("effort not found: X") is never offered. When
     * no variant name maps to an accepted level, falls back to the server-declared
     * effort options (skipping {@code default}) so the combo is never empty.
     *
     * @return the rows and the row matching {@code previousValue}, or {@code null}
     *         when no thinking control applies (no variants, or the model is unknown)
     *         and the caller must leave its combo untouched
     */
    public static ComboRows thinkingRows(Map<String, List<ConfigItem>> variants, String modelValue,
                                         SessionConfigOption thinkingOption, String previousValue) {
        if (thinkingOption == null || variants.isEmpty()) {
            return null;
        }
        String baseId = null;
        for (Map.Entry<String, List<ConfigItem>> entry : variants.entrySet()) {
            for (ConfigItem v : entry.getValue()) {
                if (v.value() != null && v.value().equalsIgnoreCase(modelValue)) {
                    baseId = entry.getKey();
                    break;
                }
            }
            if (baseId != null) break;
        }
        if (baseId == null) {
            return null;
        }
        List<ConfigItem> modelVariants = variants.get(baseId);
        if (modelVariants == null || modelVariants.isEmpty()) {
            return null;
        }

        Set<String> validEffort = new HashSet<>();
        if (thinkingOption.options() != null) {
            for (SessionConfigSelectOption o : thinkingOption.options()) {
                if (o.value() != null && !o.value().isEmpty()) {
                    validEffort.add(o.value().toLowerCase(Locale.ROOT));
                }
            }
        }

        List<ConfigItem> rows = new ArrayList<>();
        ConfigItem selected = null;
        for (ConfigItem v : modelVariants) {
            if ("default".equalsIgnoreCase(v.name()) || v.name().isEmpty()) continue;
            String level = v.name();
            if (validEffort.isEmpty() || !validEffort.contains(level.toLowerCase(Locale.ROOT))) {
                continue;
            }
            ConfigItem item = new ConfigItem(level, level);
            rows.add(item);
            if (previousValue != null && level.equalsIgnoreCase(previousValue)) {
                selected = item;
            }
        }

        if (rows.isEmpty() && thinkingOption.options() != null) {
            for (SessionConfigSelectOption o : thinkingOption.options()) {
                String val = o.value();
                if (val == null || val.isEmpty() || "default".equalsIgnoreCase(val)) continue;
                ConfigItem item = new ConfigItem(o.name(), val);
                rows.add(item);
                if (previousValue != null && val.equalsIgnoreCase(previousValue)) {
                    selected = item;
                }
            }
        }
        return new ComboRows(rows, selected);
    }

    /**
     * Merges the models a fresh config update omitted back into the incoming rows,
     * then re-sorts. The dropdown must never shrink while a session is open:
     * {@code config_option_update} (SSE) can carry a subset of what
     * {@code session/load} reported, and replacing the list wholesale made models
     * vanish until a manual reload.
     *
     * @return the union, sorted, and the item to select: the incoming pick when the
     *         fresh options contained it, otherwise the merged entry matching
     *         {@code valueToSelect}, otherwise {@code null} so the caller falls back
     *         to the first row
     */
    public static ComboRows mergeModelItems(List<ConfigItem> current, List<ConfigItem> previous,
                                            ConfigItem incomingPick, String valueToSelect) {
        List<ConfigItem> all = new ArrayList<>(current.size() + previous.size());
        all.addAll(current);
        for (ConfigItem old : previous) {
            boolean known = old.value() != null && all.stream()
                    .anyMatch(c -> old.value().equals(c.value()));
            if (!known) {
                all.add(old);
            }
        }
        all.sort(Comparator.comparing(ConfigItem::name));
        ConfigItem pick = incomingPick;
        if (pick == null && valueToSelect != null) {
            for (ConfigItem c : all) {
                if (valueToSelect.equals(c.value())) {
                    pick = c;
                    break;
                }
            }
        }
        return new ComboRows(all, pick);
    }

    /**
     * Builds the tab label from the selected model and agent. Format:
     * {@code "model - agent"} without the provider name, the agent rendered in bold
     * blue HTML. A placeholder model (empty value, selection unavailable) yields
     * {@code null} so it never surfaces as the tab's model name.
     */
    public static String tabLabel(String modelName, String modelValue, String agentName) {
        String model = (modelValue == null || modelValue.isEmpty()) ? null : modelName;
        if (model != null) {
            boolean openRouter = (modelValue != null && modelValue.toLowerCase(Locale.ROOT).startsWith("openrouter:")) ||
                                  model.toLowerCase(Locale.ROOT).startsWith("openrouter:");
            int colonIdx = model.indexOf(':');
            // A formatted "Provider: name" display name keeps the colon-strip path
            // even for an OpenRouter value; the slash path is only for a raw id
            // (bare or namespaced), whose variant colon suffix must survive.
            if (openRouter && !model.contains(": ")) {
                // OpenRouter ids carry the variant after a colon
                // ("openrouter:~z-ai/glm-latest:free"); stripping at that colon would
                // leave just "free". Strip the namespace at the slash instead.
                int slashIdx = model.indexOf('/');
                if (slashIdx != -1 && slashIdx < model.length() - 1) {
                    model = model.substring(slashIdx + 1).trim();
                }
            } else if (colonIdx != -1 && colonIdx < model.length() - 1) {
                model = model.substring(colonIdx + 1).trim();
            } else {
                int slashIdx = model.indexOf('/');
                if (slashIdx != -1 && slashIdx < model.length() - 1) {
                    model = model.substring(slashIdx + 1).trim();
                }
            }
        }
        if (model == null) return null;
        String agentDisplay = agentName != null ? capitalize(agentName) : null;
        if (agentDisplay != null) {
            // Model and agent names are server-supplied; escape them before they
            // enter the Swing HTML label (the plain-text branch below stays raw).
            return "<html>" + XmlUtils.escapeHtml(model) + " - <font color='#3A7FBF'><b>"
                    + XmlUtils.escapeHtml(agentDisplay) + "</b></font>";
        }
        return model;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).toLowerCase(Locale.ROOT);
    }
}
