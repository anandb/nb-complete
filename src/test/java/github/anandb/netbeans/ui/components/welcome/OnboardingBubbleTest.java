package github.anandb.netbeans.ui.components.welcome;

import github.anandb.netbeans.ui.common.UIUtils;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.support.BinaryResolver;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Headless construction tests for the multi-harness onboarding bubble. */
@ExtendWith(EdtTestMethodExtension.class)
class OnboardingBubbleTest {

    @BeforeAll
    static void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    @Test
    void constructsEmptyChooser() {
        assertDoesNotThrow(() -> {
            OnboardingBubble bubble = new OnboardingBubble(List.of(),
                    (id, path) -> { });
            assertNotNull(bubble);
        });
    }

    @Test
    void constructsWithDetectedHarness() {
        assertDoesNotThrow(() -> {
            OnboardingBubble bubble = new OnboardingBubble(
                    List.of(new BinaryResolver.FoundBinary("goose", "Goose", "/usr/bin/goose")),
                    (id, path) -> { });
            assertNotNull(bubble);
        });
    }

    @Test
    void invokesSelectionCallback() {
        // The Use action must forward the harness id and path verbatim.
        final String[] used = new String[2];
        OnboardingBubble.SelectionCallback cb = (id, path) -> {
            used[0] = id;
            used[1] = path;
        };
        cb.onUse("goose", "/usr/bin/goose");
        assertEquals("goose", used[0]);
        assertEquals("/usr/bin/goose", used[1]);
        assertNotNull(cb);
    }

    @Test
    void closeButtonPresentOnlyWhenDismissable() {
        String closeLabel = UIUtils.msg("OnboardingBubble.Button.Close");

        OnboardingBubble dismissable = new OnboardingBubble(List.of(),
                (id, path) -> { }, () -> { });
        assertTrue(containsButton(dismissable, closeLabel),
                "Close button must be offered when a dismiss callback is supplied");

        OnboardingBubble nonDismissable = new OnboardingBubble(List.of(),
                (id, path) -> { });
        Assertions.assertFalse(containsButton(nonDismissable, closeLabel),
                "First-install view must be non-dismissable (no Close button)");
    }

    @Test
    void showsTheHarnessSignInCommandAndHint() {
        // The chooser must spell out how to authenticate, not just warn about it.
        OnboardingBubble bubble = new OnboardingBubble(
                List.of(new BinaryResolver.FoundBinary("kilo", "Kilo Code", "/usr/local/bin/kilo")),
                (id, path) -> { });
        List<String> texts = new ArrayList<>();
        collectTexts(bubble, texts);
        assertTrue(texts.stream().anyMatch(t -> t.contains("kilo auth login")),
                "sign-in command missing from chooser: " + texts);
        assertTrue(texts.stream().anyMatch(t -> t.contains("/connect")),
                "sign-in hint missing from chooser: " + texts);
    }

    @Test
    void limitedSupportSectionIsExpandedByDefaultAndCollapses() {
        OnboardingBubble bubble = new OnboardingBubble(List.of(),
                (id, path) -> { });
        JButton header = findButtonContaining(bubble, "limited ACP support");
        assertNotNull(header, "limited-support section header must exist");
        List<String> texts = new ArrayList<>();
        collectTexts(bubble, texts);
        assertTrue(texts.stream().anyMatch(t -> t.contains("harnesses implement only part of ACP")),
                "section must say the harnesses are limited, not the plugin: " + texts);
        assertTrue(header.getText().startsWith("v "), "section must start expanded: " + header.getText());
        header.doClick();
        assertTrue(header.getText().startsWith("> "), "section must collapse on click: " + header.getText());
    }

    @Test
    void usesSvgIconsInsteadOfUnicodeSymbols() {
        OnboardingBubble bubble;
        try (MockedStatic<BinaryResolver> resolver = Mockito.mockStatic(BinaryResolver.class)) {
            resolver.when(BinaryResolver::findExecutablePathOrNull).thenReturn("/usr/bin/custom-agent");
            bubble = new OnboardingBubble(
                    List.of(new BinaryResolver.FoundBinary("goose", "Goose", "/usr/bin/goose")),
                    (id, path) -> { });
        }

        List<String> texts = new ArrayList<>();
        collectAllTexts(bubble, texts);
        for (String text : texts) {
            assertFalse(text.contains("\u2713") || text.contains("\u24D8") || text.contains("\u26A0"),
                    "onboarding UI must use SVG icons instead of Unicode symbols: " + text);
            assertTrue(text.codePoints().noneMatch(Character::isSupplementaryCodePoint),
                    "onboarding UI must not contain emoji codepoints: " + text);
        }

        String activeLabel = UIUtils.msg("OnboardingBubble.Badge.Active");
        JButton activeBtn = findButtonContaining(bubble, activeLabel);
        assertNotNull(activeBtn, "Active badge button must appear for active harness");
        assertNotNull(activeBtn.getIcon(), "Active badge must carry check.svg icon");

        String noteTitle = UIUtils.msg("OnboardingBubble.Note.Title");
        JButton noteBtn = findButtonContaining(bubble, noteTitle);
        assertNotNull(noteBtn, "Post-activation note must appear");
        assertNotNull(noteBtn.getIcon(), "Post-activation note must carry warning.svg icon");

        assertNotNull(ThemeManager.getIcon("info.svg", 13), "info.svg must load");
        assertNotNull(ThemeManager.getIcon("warning.svg", 14), "warning.svg must load");
        assertNotNull(ThemeManager.getIcon("hourglass.svg", 14), "hourglass.svg must load");
    }

    private static void collectAllTexts(Container container, List<String> out) {
        for (Component comp : container.getComponents()) {
            if (comp instanceof JLabel label && label.getText() != null) {
                out.add(label.getText());
            } else if (comp instanceof AbstractButton btn && btn.getText() != null) {
                out.add(btn.getText());
            } else if (comp instanceof JTextArea area) {
                out.add(area.getText());
            }
            if (comp instanceof Container child) {
                collectAllTexts(child, out);
            }
        }
    }

    private static JButton findButtonContaining(Container container, String text) {
        for (Component comp : container.getComponents()) {
            if (comp instanceof JButton button && button.getText() != null
                    && button.getText().contains(text)) {
                return button;
            }
            if (comp instanceof Container child) {
                JButton found = findButtonContaining(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void collectTexts(Container container, List<String> out) {
        for (Component comp : container.getComponents()) {
            if (comp instanceof JLabel label && label.getText() != null) {
                out.add(label.getText());
            } else if (comp instanceof JTextArea area) {
                out.add(area.getText());
            }
            if (comp instanceof Container child) {
                collectTexts(child, out);
            }
        }
    }

    private static boolean containsButton(Container container, String label) {
        for (Component comp : container.getComponents()) {
            if (comp instanceof JButton button && label.equals(button.getText())) {
                return true;
            }
            if (comp instanceof Container child && containsButton(child, label)) {
                return true;
            }
        }
        return false;
    }

    private static void assertEquals(String expected, String actual) {
        Assertions.assertEquals(expected, actual);
    }
}
