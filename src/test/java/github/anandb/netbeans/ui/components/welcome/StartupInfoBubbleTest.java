package github.anandb.netbeans.ui.components.welcome;



import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.welcome.McpCardView.Kind;
import github.anandb.netbeans.ui.components.welcome.McpCardView.Row;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble.Phase;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble.Selection;
import github.anandb.netbeans.ui.common.WrapLayout;

class StartupInfoBubbleTest {

    @Test
    void newSessionStartsWithSpinnerAndSettlesToReady() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();

            assertEquals(Phase.STARTING, card.phase());
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Starting")));
            assertEquals(1, findOfType(card, JProgressBar.class).size());

            card.markReady();

            assertEquals(Phase.READY, card.phase());
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Ready")));
            assertFalse(labelTexts(card).contains(msg("StartupInfoBubble.Starting")));
            assertTrue(findOfType(card, JProgressBar.class).isEmpty(), "spinner must stop and disappear when ready");
        });
    }

    @Test
    void rendersSelectionMcpChipsPromptAndBannerOnOneCard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setSelection(new Selection("Build", "gpt-5", "High"));
            card.setMcp(new McpCardView(
                    "MCP servers · 6 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukeoff", "svgrepo", "context7", "graymatter", "springinitializr"))),
                    "Accepted at session/new; whether each server connected is not reported."));
            card.markPromptSent();
            card.setBanner("pi v0.84.4\n## Context\n- /repo/AGENTS.md\n## Extensions\n- mcp-adapter\n");

            List<String> texts = labelTexts(card);
            assertTrue(card.hasBanner());
            assertTrue(texts.contains("pi v0.84.4"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Agent")));
            assertTrue(texts.contains("Build"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Model")));
            assertTrue(texts.contains("gpt-5"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Level")));
            assertTrue(texts.contains("High"));
            assertTrue(texts.contains("MCP servers · 6 accepted"));
            assertTrue(texts.contains("dukeoff"));
            assertTrue(texts.contains("springinitializr"));
            assertTrue(texts.contains(msg("StartupInfoBubble.PromptSent")));
            assertTrue(texts.stream().anyMatch(t -> t.contains("AGENTS.md")));
            assertTrue(texts.stream().anyMatch(t -> t.contains("mcp-adapter")));
        });
    }

    @Test
    void omitsBlankSelectionFields() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setSelection(new Selection(null, "claude-sonnet", " "));

            List<String> texts = labelTexts(card);
            assertFalse(texts.contains(msg("StartupInfoBubble.Agent")));
            assertTrue(texts.contains(msg("StartupInfoBubble.Model")));
            assertTrue(texts.contains("claude-sonnet"));
            assertFalse(texts.contains(msg("StartupInfoBubble.Level")));
        });
    }

    @Test
    void bannerOnlyCardUpgradesToSessionCardWhenSessionBegins() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble(
                    "pi v0.84.4\n## Context\n- AGENTS.md\n## Extensions\n- ext1\n");

            assertEquals(Phase.NONE, card.phase());
            assertTrue(findOfType(card, JProgressBar.class).isEmpty());
            assertTrue(labelTexts(card).contains("pi v0.84.4"));

            card.beginSession();

            assertEquals(Phase.STARTING, card.phase());
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Starting")));
            assertTrue(labelTexts(card).contains("pi v0.84.4"));
            assertEquals(1, findOfType(card, JProgressBar.class).size());
        });
    }

    @Test
    void wrapLayoutWrapsChipsAcrossRowsWhenWidthIsNarrow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 2));
            List<String> names = List.of("dukeoff", "svgrepo", "context7", "graymatter", "springinitializr");
            for (String name : names) {
                JLabel chip = new JLabel(name);
                chip.setPreferredSize(new Dimension(110, 20));
                panel.add(chip);
            }

            panel.setSize(new Dimension(800, 100));
            int wideHeight = panel.getPreferredSize().height;

            panel.setSize(new Dimension(260, 100));
            int narrowHeight = panel.getPreferredSize().height;

            assertTrue(narrowHeight > wideHeight * 2,
                    "5 x 110px chips in 260px must wrap onto 3 rows instead of clipping (wide="
                            + wideHeight + ", narrow=" + narrowHeight + ")");
        });
    }

    @Test
    void usesPaintedIconsInsteadOfUnicodeMarkerGlyphs() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setMcp(new McpCardView(
                    "MCP servers · 2 of 3 accepted",
                    List.of(
                            Row.of(Kind.ATTENTION, "broken · failed"),
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukeoff", "svgrepo"))),
                    null));
            card.markPromptSent();
            card.setBanner("pi v0.84.4\n## Context\n- /repo/AGENTS.md\n## Extensions\n- mcp-adapter\n");
            card.markReady();

            for (String text : labelTexts(card)) {
                assertFalse(text.contains("\u25CF") || text.contains("\u25CB"),
                        "geometric circle glyphs render as tofu on fonts without them: " + text);
                assertTrue(text.codePoints().noneMatch(Character::isSupplementaryCodePoint),
                        "emoji codepoints render as tofu in Swing: " + text);
            }

            List<Icon> icons = findOfType(card, JLabel.class).stream()
                    .map(JLabel::getIcon)
                    .filter(icon -> icon != null)
                    .toList();
            assertEquals(7, icons.size(),
                    "ready header, 3 MCP rows, prompt sent, context and extensions must each carry a painted icon");
            for (Icon icon : icons) {
                assertTrue(ink(icon) > 4, "every marker icon must paint visible ink");
            }
        });
    }

    @Test
    void fromSnapshotCoercesStartingToReadyAndStopsSpinnerOnRebuildAndRemoveNotify() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble starting = new StartupInfoBubble();
            List<JProgressBar> bars = findOfType(starting, JProgressBar.class);
            assertEquals(1, bars.size());
            JProgressBar firstBar = bars.get(0);
            assertTrue(firstBar.isIndeterminate());

            // Snapshot taken while STARTING must restore settled as READY without a live spinner.
            StartupInfoBubble restored = StartupInfoBubble.fromSnapshot(new StartupInfoBubble.Snapshot(
                    Phase.STARTING,
                    "pi v1.0",
                    McpCardView.note("MCP ready"),
                    new Selection("Build", "gpt-5", "high"),
                    true));
            assertEquals(Phase.READY, restored.phase());
            assertTrue(findOfType(restored, JProgressBar.class).isEmpty());
            assertTrue(labelTexts(restored).contains("pi v1.0"));
            assertTrue(labelTexts(restored).contains("gpt-5"));

            // Detaching a STARTING card must stop the indeterminate progress bar timer,
            // and re-attaching while still STARTING must restart it.
            starting.removeNotify();
            assertFalse(firstBar.isIndeterminate(), "removeNotify must stop indeterminate spinner");
            starting.addNotify();
            assertTrue(firstBar.isIndeterminate(), "addNotify while STARTING must restart indeterminate spinner");
            starting.removeNotify();

            // Rebuilding on markReady must also stop the previous spinner before removing it.
            StartupInfoBubble another = new StartupInfoBubble();
            JProgressBar anotherBar = findOfType(another, JProgressBar.class).get(0);
            assertTrue(anotherBar.isIndeterminate());
            another.markReady();
            assertFalse(anotherBar.isIndeterminate(), "rebuild must stop previous indeterminate spinner");
        });
    }

    private static int ink(Icon icon) {
        BufferedImage img = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        icon.paintIcon(null, g, 0, 0);
        g.dispose();
        int n = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) >>> 24) != 0) {
                    n++;
                }
            }
        }
        return n;
    }

    private static List<String> labelTexts(Container root) {
        List<String> texts = new ArrayList<>();
        for (JLabel label : findOfType(root, JLabel.class)) {
            if (label.getText() != null) {
                texts.add(label.getText());
            }
        }
        return texts;
    }

    private static <T extends Component> List<T> findOfType(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(root, type, found);
        return found;
    }

    private static <T extends Component> void collect(Container root, Class<T> type, List<T> out) {
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) {
                out.add(type.cast(c));
            }
            if (c instanceof Container child) {
                collect(child, type, out);
            }
        }
    }

    private static String msg(String key) {
        return NbBundle.getMessage(UIBundle.class, key);
    }
}
