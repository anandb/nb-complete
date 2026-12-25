package github.anandb.netbeans.ui.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

class CircularSpinnerTest {

    @Test
    void spinningFlagIsVolatileForCrossThreadReads() throws Exception {
        int modifiers = CircularSpinner.class.getDeclaredField("spinning").getModifiers();
        assertTrue(Modifier.isVolatile(modifiers),
                "isSpinning() is read off the EDT, so the field must be safely published");
    }

    @Test
    void paintToleratesNullAccentColor() throws Exception {
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<ThemeManager> mocked = mockStatic(ThemeManager.class)) {
                    ColorTheme theme = mock(ColorTheme.class);
                    when(theme.accent()).thenReturn(null);
                    mocked.when(ThemeManager::getCurrentTheme).thenReturn(theme);

                    CircularSpinner spinner = new CircularSpinner(26);
                    spinner.setSpinning(true);
                    BufferedImage image = new BufferedImage(26, 26, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D graphics = image.createGraphics();
                    try {
                        assertDoesNotThrow(() -> spinner.paint(graphics));
                    } finally {
                        graphics.dispose();
                    }
                }
            });
        } catch (InvocationTargetException e) {
            throw new AssertionError("paint on the EDT failed", e.getCause());
        }
    }
}
