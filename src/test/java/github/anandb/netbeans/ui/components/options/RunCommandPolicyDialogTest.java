package github.anandb.netbeans.ui.components.options;


import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.RunCommandPolicy;

/**
 * The preset button's pure merge step, without constructing the dialog: the handler itself is two
 * Swing calls around {@link RunCommandPolicyDialog#phpPresetLines}.
 */
class RunCommandPolicyDialogTest {

    @Test
    void emptyTextBecomesThePresetOnePerLine() {
        assertEquals(String.join("\n", RunCommandPolicy.PHP_PRESET),
                RunCommandPolicyDialog.phpPresetLines(""));
    }

    @Test
    void existingEntriesKeepTheirTextAndPosition() {
        String merged = RunCommandPolicyDialog.phpPresetLines("mvn, ./mvnw, PHP");

        assertEquals("mvn\n./mvnw\nPHP\n" + String.join("\n",
                        RunCommandPolicy.PHP_PRESET.stream()
                                .filter(name -> !"php".equals(name))
                                .toList()),
                merged);
    }

    @Test
    void aSecondClickChangesNothing() {
        String once = RunCommandPolicyDialog.phpPresetLines("mvn");

        assertEquals(once, RunCommandPolicyDialog.phpPresetLines(once));
    }

    @Test
    void phpPresetMatchesThePolicyConstant() {
        assertEquals(List.of("php", "composer", "phpunit", "phpstan", "psalm", "pint",
                        "artisan", "phpcs", "php-cs-fixer"),
                RunCommandPolicy.PHP_PRESET);
    }
}
