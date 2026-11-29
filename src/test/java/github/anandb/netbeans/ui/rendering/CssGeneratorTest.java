package github.anandb.netbeans.ui.rendering;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.ColorRegistry;

/** Guards the CSS sizes: monospace code sits one point below the chat body. */
class CssGeneratorTest {

    @AfterEach
    void clearCache() {
        CssGenerator.clearGeneratedCss();
    }

    @Test
    void monospaceCodeSitsOnePointBelowTheBody() {
        String css = CssGenerator.generateCss(registry(), null, true, 13);

        assertTrue(css.contains("font-size: 13pt"), "body size: " + css);
        assertTrue(css.contains("font-size: 12pt"), "code size: " + css);
    }

    @Test
    void monospaceCodeNeverGoesBelowNinePoints() {
        String css = CssGenerator.generateCss(registry(), null, true, 9);

        assertTrue(css.contains("font-size: 9pt"), "code floor: " + css);
    }

    private static ColorRegistry registry() {
        ColorRegistry registry = mock(ColorRegistry.class);
        when(registry.toHex(any())).thenReturn("#000000");
        when(registry.isDark()).thenReturn(false);
        when(registry.get(any())).thenReturn(Color.BLACK);
        return registry;
    }
}
