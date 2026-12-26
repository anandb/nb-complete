package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.ModelRecords.ConfigItem;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;

class ConfigVariantResolverTest {

    private static SessionConfigOption option(String id, String category, String type,
                                              SessionConfigSelectOption... rows) {
        return new SessionConfigOption(id, id, null, category, type, null, List.of(rows));
    }

    private static SessionConfigSelectOption row(String value, String name) {
        return new SessionConfigSelectOption(value, name, null);
    }

    @Test
    void thinkingCategory() {
        assertTrue(ConfigVariantResolver.isThinkingCategory("thinking"));
        assertTrue(ConfigVariantResolver.isThinkingCategory("thought_level"));
        assertFalse(ConfigVariantResolver.isThinkingCategory("model"));
        assertFalse(ConfigVariantResolver.isThinkingCategory(null));
    }

    @Test
    void primaryModeOptionPrefersModeIdAndSkipsBooleans() {
        SessionConfigOption bool = option("auto", "mode", "boolean", row("true", "Auto"));
        SessionConfigOption other = option("agent", "mode", "select", row("plan", "Plan"));
        SessionConfigOption mode = option("mode", "mode", "select", row("build", "Build"));

        assertSame(mode, ConfigVariantResolver.primaryModeOption(List.of(bool, other, mode)));
        assertSame(other, ConfigVariantResolver.primaryModeOption(List.of(bool, other)),
                "without a mode-id option the first non-boolean entry owns the control");
        assertNull(ConfigVariantResolver.primaryModeOption(null));
        assertNull(ConfigVariantResolver.primaryModeOption(List.of(bool)));
    }

    @Test
    void secondaryModeAndThinkingOptionsMatchByIdThenIdentity() {
        SessionConfigOption primaryMode = option("mode", "mode", "select", row("build", "Build"));
        SessionConfigOption secondary = option("yolo", "mode", "select", row("true", "YOLO"));
        assertTrue(ConfigVariantResolver.isSecondaryModeOption(secondary, primaryMode));
        assertFalse(ConfigVariantResolver.isSecondaryModeOption(primaryMode, primaryMode));
        assertFalse(ConfigVariantResolver.isSecondaryModeOption(primaryMode, null));

        SessionConfigOption anonymous = option(" ", "mode", "select", row("plan", "Plan"));
        assertTrue(ConfigVariantResolver.isSecondaryModeOption(anonymous, option(null, "mode", "select")),
                "an id-less primary falls back to identity");
        assertFalse(ConfigVariantResolver.isSecondaryModeOption(anonymous, anonymous));

        SessionConfigOption primaryThinking = option("reasoning_effort", "thought_level", "select",
                row("high", "High"));
        SessionConfigOption budget = option("thinking_budget", "thought_level", "select",
                row("100", "100"));
        assertTrue(ConfigVariantResolver.isSecondaryThinkingOption(budget, primaryThinking));
        assertFalse(ConfigVariantResolver.isSecondaryThinkingOption(primaryThinking, primaryThinking));
    }

    @Test
    void primaryThinkingOptionTakesFirstNonBooleanThinkingEntry() {
        SessionConfigOption bool = option("deep", "thinking", "boolean", row("true", "Deep"));
        SessionConfigOption effort = option("reasoning_effort", "thought_level", "select",
                row("high", "High"));
        SessionConfigOption later = option("thinking_budget", "thought_level", "select",
                row("100", "100"));

        assertSame(effort, ConfigVariantResolver.primaryThinkingOption(List.of(bool, effort, later)));
        assertNull(ConfigVariantResolver.primaryThinkingOption(List.of(bool)));
        assertNull(ConfigVariantResolver.primaryThinkingOption(null));
    }

    @Test
    void thinkingOptionValuesLowercasesAndSkipsBlankRows() {
        SessionConfigOption thinking = option("reasoning_effort", "thought_level", "select",
                row("High", "High"), row(" ", "Blank"), row(null, "None"));

        assertEquals(Set.of("high"), ConfigVariantResolver.thinkingOptionValues(thinking));
        assertEquals(Set.of(), ConfigVariantResolver.thinkingOptionValues(null));
    }

    @Test
    void defaultOrEmptyOption() {
        assertTrue(ConfigVariantResolver.isDefaultOrEmptyOption(row(null, "x")));
        assertTrue(ConfigVariantResolver.isDefaultOrEmptyOption(row(" ", "x")));
        assertTrue(ConfigVariantResolver.isDefaultOrEmptyOption(row("Default", "x")));
        assertTrue(ConfigVariantResolver.isDefaultOrEmptyOption(row("none", "x")));
        assertFalse(ConfigVariantResolver.isDefaultOrEmptyOption(row("high", "High")));
    }

    @Test
    void modelRowsAreSortedLowercasedAndSelectByVariantValue() {
        Map<String, List<ConfigItem>> variants = Map.of(
                "prov/zeta", List.of(new ConfigItem("default", "prov/zeta/high", "Zeta Display")),
                "prov/alpha", List.of(new ConfigItem("default", "prov/alpha", "Alpha Display")));

        ConfigVariantResolver.ComboRows rows = ConfigVariantResolver.modelRows(variants, "PROV/ZETA/HIGH");

        assertEquals(List.of("alpha display", "zeta display"),
                rows.items().stream().map(ConfigItem::name).toList());
        assertEquals("prov/zeta", rows.selected().value(),
                "the row value stays the server's base model id");
        assertNull(ConfigVariantResolver.modelRows(variants, "missing").selected());
    }

    @Test
    void thinkingRowsOfferOnlyServerAcceptedVariantLevels() {
        Map<String, List<ConfigItem>> variants = Map.of("prov/model", List.of(
                new ConfigItem("default", "prov/model"),
                new ConfigItem("High", "prov/model/high"),
                new ConfigItem("medium", "prov/model/medium")));
        SessionConfigOption thinking = option("reasoning_effort", "thought_level", "select",
                row("default", "Default"), row("high", "High"));

        ConfigVariantResolver.ComboRows rows = ConfigVariantResolver.thinkingRows(
                variants, "prov/model/high", thinking, "HIGH");

        assertEquals(List.of("High"), rows.items().stream().map(ConfigItem::name).toList(),
                "levels the server does not declare must not be offered");
        assertEquals("High", rows.selected().value());
    }

    @Test
    void thinkingRowsFallBackToServerOptionsWhenNoVariantMaps() {
        Map<String, List<ConfigItem>> variants = Map.of("prov/model", List.of(
                new ConfigItem("turbo", "prov/model/turbo")));
        SessionConfigOption thinking = option("reasoning_effort", "thought_level", "select",
                row("default", "Default"), row("low", "Low"), row("high", "High"));

        ConfigVariantResolver.ComboRows rows = ConfigVariantResolver.thinkingRows(
                variants, "prov/model/turbo", thinking, "low");

        assertEquals(List.of("Low", "High"), rows.items().stream().map(ConfigItem::name).toList());
        assertEquals("low", rows.selected().value());
    }

    @Test
    void thinkingRowsAreNullWhenNoThinkingControlApplies() {
        Map<String, List<ConfigItem>> variants = Map.of("prov/model", List.of(
                new ConfigItem("high", "prov/model/high")));
        SessionConfigOption thinking = option("reasoning_effort", "thought_level", "select",
                row("high", "High"));

        assertNull(ConfigVariantResolver.thinkingRows(variants, "prov/other", thinking, null));
        assertNull(ConfigVariantResolver.thinkingRows(Map.of(), "prov/model", thinking, null));
        assertNull(ConfigVariantResolver.thinkingRows(variants, "prov/model/high", null, null));
    }

    @Test
    void mergeModelItemsUnionsSortsAndPicks() {
        ConfigItem alpha = new ConfigItem("alpha", "alpha");
        ConfigItem beta = new ConfigItem("beta", "beta");
        ConfigItem gamma = new ConfigItem("gamma", "gamma");

        ConfigVariantResolver.ComboRows merged = ConfigVariantResolver.mergeModelItems(
                List.of(beta), List.of(alpha, beta), null, "alpha");
        assertEquals(List.of("alpha", "beta"), merged.items().stream().map(ConfigItem::name).toList());
        assertSame(alpha, merged.selected());

        ConfigVariantResolver.ComboRows incomingKept = ConfigVariantResolver.mergeModelItems(
                List.of(gamma), List.of(alpha), gamma, "gamma");
        assertSame(gamma, incomingKept.selected());
        assertNull(ConfigVariantResolver.mergeModelItems(List.of(beta), List.of(alpha), null, "missing").selected());
    }

    @Test
    void tabLabelStripsProviderAndFormatsAgent() {
        assertEquals("<html>gemini-pro - <font color='#3A7FBF'><b>Plan</b></font>",
                ConfigVariantResolver.tabLabel("Google: gemini-pro", "google/gemini-pro", "plan"));
        assertEquals("model", ConfigVariantResolver.tabLabel("prov/model", "prov/model", null));
        assertEquals("<html>model - <font color='#3A7FBF'><b></b></font>",
                ConfigVariantResolver.tabLabel("prov/model", "prov/model", ""),
                "an empty agent name keeps the original empty-bold formatting");
        assertNull(ConfigVariantResolver.tabLabel("unavailable", "", "plan"),
                "a placeholder model must not surface as the tab name");
        assertNull(ConfigVariantResolver.tabLabel(null, null, "plan"));

        // OpenRouter variant ids must not collapse to the variant suffix.
        assertEquals("glm-latest:free",
                ConfigVariantResolver.tabLabel("glm-latest:free", "openrouter:~z-ai/glm-latest:free", null));
        assertEquals("<html>glm-latest:free - <font color='#3A7FBF'><b>Plan</b></font>",
                ConfigVariantResolver.tabLabel("~z-ai/glm-latest:free", "openrouter:~z-ai/glm-latest:free", "plan"));
    }

    @Test
    void tabLabelKeepsColonStripForFormattedOpenRouterNames() {
        // A formatted "Provider: name" display name is not a raw OpenRouter id:
        // the provider prefix is stripped exactly as for any other harness.
        assertEquals("gemini-pro",
                ConfigVariantResolver.tabLabel("Google: gemini-pro", "openrouter:google/gemini-pro", null));
    }

    @Test
    void tabLabelEscapesServerSuppliedNamesInHtmlBranch() {
        assertEquals("<html>&lt;script> - <font color='#3A7FBF'><b>Pl&lt;an</b></font>",
                ConfigVariantResolver.tabLabel("<script>", "prov/<script>", "pl<an"));
    }
}
