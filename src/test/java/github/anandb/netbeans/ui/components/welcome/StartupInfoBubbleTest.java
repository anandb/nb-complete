package github.anandb.netbeans.ui.components.welcome;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.ui.common.RoundedPanel;
import github.anandb.netbeans.ui.common.ScrollablePanel;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.common.WrapLayout;
import github.anandb.netbeans.ui.components.welcome.McpCardView.Kind;
import github.anandb.netbeans.ui.components.welcome.McpCardView.Row;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble.Phase;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble.PromptState;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble.Selection;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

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
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Badge.Ready")));
            assertFalse(labelTexts(card).contains(msg("StartupInfoBubble.Starting")));
            assertTrue(findOfType(card, JProgressBar.class).isEmpty(), "spinner must stop and disappear when ready");
        });
    }

    @Test
    void rendersSelectionMcpChipsPromptAndBannerOnOneCard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setMcpExpanded(true);
            card.setSelection(new Selection("Build", "gpt-5", "High"));
            card.setMcp(new McpCardView(
                    "MCP servers · 6 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukeoff", "svgrepo", "context7", "graymatter", "springinitializr"))),
                    "Accepted at session/new; whether each server connected is not reported."));
            card.markPromptSent();
            card.setBanner("pi v0.84.4\n## Context\n- C:\\repo\\AGENTS.md\n## Extensions\n- mcp-adapter\n");

            List<String> texts = allTexts(card);
            assertTrue(card.hasBanner());
            assertTrue(card.isMcpExpanded());
            assertTrue(texts.contains("pi v0.84.4"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Agent").toUpperCase(Locale.ROOT)));
            assertTrue(texts.contains("Build"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Model").toUpperCase(Locale.ROOT)));
            assertTrue(texts.contains("gpt-5"));
            assertTrue(texts.contains(msg("StartupInfoBubble.Level").toUpperCase(Locale.ROOT)));
            assertTrue(texts.contains("High"));
            assertTrue(texts.contains("MCP servers"));
            assertTrue(texts.contains("6 accepted"));
            assertTrue(texts.contains("Beanbot tools (nb)"));
            assertTrue(texts.contains("Ready"));
            assertTrue(texts.contains("http://127.0.0.1:15090/mcp"));
            assertTrue(texts.contains(msg("StartupInfoBubble.AcceptedServers")));
            assertTrue(texts.contains("dukeoff"));
            assertTrue(texts.contains("springinitializr"));
            assertTrue(texts.contains(msg("StartupInfoBubble.PromptSent")));
            assertTrue(texts.contains(msg("StartupInfoBubble.Badge.Sent")));
            assertTrue(texts.contains("AGENTS.md"), "Windows backslash paths in Context must shorten to basename");
            assertTrue(texts.stream().anyMatch(t -> t.contains("mcp-adapter")));
        });
    }

    @Test
    void customPromptSentShowsCustomisedLabelAndSurvivesSnapshot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.markCustomPromptSent();

            assertEquals(PromptState.CUSTOM_SENT, card.promptState());
            List<String> texts = allTexts(card);
            assertTrue(texts.contains(msg("StartupInfoBubble.PromptCustomSent")));
            assertTrue(texts.contains(msg("StartupInfoBubble.Badge.Sent")));

            StartupInfoBubble.Snapshot snapshot = card.toSnapshot();
            assertTrue(snapshot.promptSent());
            assertEquals(PromptState.CUSTOM_SENT, snapshot.promptState());
            assertEquals(PromptState.CUSTOM_SENT,
                    StartupInfoBubble.fromSnapshot(snapshot).promptState());
        });
    }

    @Test
    void startsCollapsedAndExpandsOnMcpHeaderClick() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setSelection(new Selection("Default", "gemini hydrogen", "High"));
            card.setMcp(new McpCardView(
                    "MCP servers · 8 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukehoff", "svgrepo"))),
                    "Accepted at session/new; whether each server connected is not reported."));
            card.markPromptSent();
            card.markReady();

            assertFalse(card.isMcpExpanded());
            List<String> collapsedTexts = allTexts(card);
            assertTrue(collapsedTexts.contains("Default · gemini hydrogen · High"));
            assertTrue(collapsedTexts.contains("MCP servers"));
            assertTrue(collapsedTexts.contains("8 accepted"));
            assertFalse(collapsedTexts.contains("dukehoff"));
            assertFalse(collapsedTexts.contains(msg("StartupInfoBubble.Agent").toUpperCase(Locale.ROOT)));
            assertTrue(collapsedTexts.contains(msg("StartupInfoBubble.PromptSent")));

            // Right-clicking must not toggle collapse state.
            JPanel mcpHeader = findMcpHeader(card);
            rightClick(mcpHeader);
            assertFalse(card.isMcpExpanded());

            click(mcpHeader);
            assertTrue(card.isMcpExpanded());
            List<String> expandedTexts = allTexts(card);
            assertTrue(expandedTexts.contains("dukehoff"));
            assertTrue(expandedTexts.contains(msg("StartupInfoBubble.Agent").toUpperCase(Locale.ROOT)));
        });
    }

    @Test
    void clickingMcpHeaderCollapsesDetailsAndCompactsSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setMcpExpanded(true);
            card.setSelection(new Selection("Default", "gemini hydrogen", "High"));
            card.setMcp(new McpCardView(
                    "MCP servers · 8 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukehoff", "svgrepo"))),
                    "Accepted at session/new; whether each server connected is not reported."));
            card.markPromptSent();
            card.markReady();

            assertTrue(card.isMcpExpanded());
            assertTrue(allTexts(card).contains("dukehoff"));

            // Right-clicking must not toggle collapse state.
            JPanel mcpHeader = findMcpHeader(card);
            rightClick(mcpHeader);
            assertTrue(card.isMcpExpanded());

            click(mcpHeader);

            assertFalse(card.isMcpExpanded());
            List<String> collapsedTexts = allTexts(card);
            assertTrue(collapsedTexts.contains("Default · gemini hydrogen · High"));
            assertTrue(collapsedTexts.contains("MCP servers"));
            assertTrue(collapsedTexts.contains("8 accepted"));
            assertFalse(collapsedTexts.contains("dukehoff"));
            assertFalse(collapsedTexts.contains(msg("StartupInfoBubble.Agent").toUpperCase(Locale.ROOT)));
            assertTrue(collapsedTexts.contains(msg("StartupInfoBubble.PromptSent")));

            click(findMcpHeader(card));
            assertTrue(card.isMcpExpanded());
            assertTrue(allTexts(card).contains("dukehoff"));
        });
    }

    @Test
    void promptLifecycleStatesRenderDistinctLabelsAndBadges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();

            card.markPromptSending();
            assertEquals(PromptState.SENDING, card.promptState());
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.PromptSending")));
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Badge.Sending")));

            card.markPromptFailed();
            assertEquals(PromptState.FAILED, card.promptState());
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.PromptFailed")));
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Badge.Failed")));

            card.setPromptState(PromptState.NOT_SENT);
            card.markReady();
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.PromptNotSent")));
            assertTrue(labelTexts(card).contains(msg("StartupInfoBubble.Badge.NotSent")));
        });
    }

    @Test
    void semanticBadgeColorsKeepUnverifiedMcpNeutralAndVerifiedStatesColored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setMcp(new McpCardView(
                    "MCP servers · 8 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukehoff", "svgrepo"))),
                    msg("INFO_McpFooterPosted")));
            card.markPromptSent();
            card.markReady();

            // Verified states (Session Ready, embedded Ready, Prompt Sent) must be green.
            Color readyFg = findLabel(card, msg("StartupInfoBubble.Badge.Ready")).getForeground();
            assertTrue(isGreen(readyFg), "Session Ready badge must be green, got " + readyFg);
            Color sentFg = findLabel(card, msg("StartupInfoBubble.Badge.Sent")).getForeground();
            assertTrue(isGreen(sentFg), "Prompt Sent badge must be green, got " + sentFg);

            // Unverified accepted MCP count badge must stay neutral (never green).
            Color acceptedFg = findLabel(card, "8 accepted").getForeground();
            assertFalse(isGreen(acceptedFg), "Accepted MCP count badge must not be green: " + acceptedFg);

            // Starting embedded server with 0 accepted so far must be amber, not red.
            card.setMcp(new McpCardView(
                    "MCP servers · 0 of 1 accepted",
                    List.of(Row.of(Kind.ATTENTION,
                            "Beanbot tools (nb) · " + msg("INFO_McpStateStarting")
                                    + " · " + msg("INFO_McpStartingDetail"))),
                    null));
            Color startingHeaderFg = findLabel(card, "0 of 1 accepted").getForeground();
            assertTrue(isAmber(startingHeaderFg),
                    "Starting MCP badge must be amber (not red), got " + startingHeaderFg);

            // Partial failure (2 of 3 accepted) must be amber.
            card.setMcp(new McpCardView(
                    "MCP servers · 2 of 3 accepted",
                    List.of(
                            Row.of(Kind.ATTENTION, "playwright · " + msg("INFO_McpStateFailed") + " · ENOENT"),
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukehoff"))),
                    msg("INFO_McpFooterPosted")));
            Color partialFg = findLabel(card, "2 of 3 accepted").getForeground();
            assertTrue(isAmber(partialFg), "Partial MCP badge must be amber, got " + partialFg);

            // Rejected / 0 accepted with failed or not-attached rows must be red.
            card.setMcp(new McpCardView(
                    "MCP servers · 0 of 2 accepted",
                    List.of(Row.of(Kind.ATTENTION,
                            "Beanbot tools (nb) · " + msg("INFO_McpStateNotAttached"))),
                    msg("INFO_McpFooterRejected")));
            card.markPromptFailed();
            Color rejectedFg = findLabel(card, "0 of 2 accepted").getForeground();
            assertTrue(isRed(rejectedFg), "Rejected 0-accepted MCP badge must be red, got " + rejectedFg);
            Color failedPromptFg = findLabel(card, msg("StartupInfoBubble.Badge.Failed")).getForeground();
            assertTrue(isRed(failedPromptFg), "Failed prompt badge must be red, got " + failedPromptFg);
        });
    }

    @Test
    void imageToolsShowFoundAndMissingInCollapsedAndExpandedModes() throws Exception {
        ExternalToolAvailability.installToolsForTest(List.of(
                new ExternalToolAvailability.ToolStatus("SVG", "rsvg-convert", true),
                new ExternalToolAvailability.ToolStatus("WebP", "dwebp / ImageMagick", false)));
        try {
            SwingUtilities.invokeAndWait(() -> {
                StartupInfoBubble card = new StartupInfoBubble();
                card.setSelection(new Selection("Default", "gemini hydrogen", "High"));
                card.setMcp(new McpCardView(
                        "MCP servers · 1 accepted",
                        List.of(Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                                Row.chips(List.of("dukehoff"))),
                        "Accepted at session/new."));
                card.markReady();

                assertFalse(card.isMcpExpanded());
                List<String> collapsedTexts = allTexts(card);
                assertTrue(collapsedTexts.contains(
                        msg("StartupInfoBubble.ImageToolsSummary", 1, 2).toUpperCase(Locale.ROOT)));
                assertFalse(collapsedTexts.contains("SVG (rsvg-convert)"),
                        "collapsed card must summarize instead of listing image tools");
                assertFalse(collapsedTexts.contains("WebP (dwebp / ImageMagick)"),
                        "collapsed card must summarize instead of listing image tools");
                assertTrue(isRed(findLabel(card, msg("StartupInfoBubble.ImageToolsSummary", 1, 2)
                        .toUpperCase(Locale.ROOT)).getForeground()),
                        "a summary with missing tools must be red");

                card.setMcpExpanded(true);
                List<String> expandedTexts = allTexts(card);
                assertTrue(expandedTexts.contains(msg("StartupInfoBubble.ImageTools").toUpperCase(Locale.ROOT)));
                assertTrue(expandedTexts.contains(
                        msg("StartupInfoBubble.ImageToolsFound").toUpperCase(Locale.ROOT)));
                assertTrue(expandedTexts.contains(
                        msg("StartupInfoBubble.ImageToolsMissing").toUpperCase(Locale.ROOT)));
                assertTrue(expandedTexts.contains("SVG (rsvg-convert)"));
                assertTrue(expandedTexts.contains("WebP (dwebp / ImageMagick)"));
                assertTrue(isGreen(findLabel(card,
                        msg("StartupInfoBubble.ImageToolsFound").toUpperCase(Locale.ROOT)).getForeground()),
                        "the found group heading must be green");
                assertTrue(isRed(findLabel(card,
                        msg("StartupInfoBubble.ImageToolsMissing").toUpperCase(Locale.ROOT)).getForeground()),
                        "the missing group heading must be red");
                assertFalse(isRed(findLabel(card, "SVG (rsvg-convert)").getForeground()),
                        "a found tool must not be red");
                assertTrue(isRed(findLabel(card, "WebP (dwebp / ImageMagick)").getForeground()),
                        "a missing tool must be red");

                card.setMcpExpanded(false);
                assertFalse(allTexts(card).contains("WebP (dwebp / ImageMagick)"),
                        "collapsing again hides the tool lists");
                assertTrue(allTexts(card).contains(
                        msg("StartupInfoBubble.ImageToolsSummary", 1, 2).toUpperCase(Locale.ROOT)));
            });
        } finally {
            ExternalToolAvailability.installToolsForTest(List.of());
        }
    }

    @Test
    void omitsBlankSelectionFields() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartupInfoBubble card = new StartupInfoBubble();
            card.setSelection(new Selection(null, "claude-sonnet", " "));

            List<String> texts = labelTexts(card);
            assertFalse(texts.contains(msg("StartupInfoBubble.Agent").toUpperCase(Locale.ROOT)));
            assertTrue(texts.contains(msg("StartupInfoBubble.Model").toUpperCase(Locale.ROOT)));
            assertTrue(texts.contains("claude-sonnet"));
            assertFalse(texts.contains(msg("StartupInfoBubble.Level").toUpperCase(Locale.ROOT)));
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
        ExternalToolAvailability.installToolsForTest(List.of(
                new ExternalToolAvailability.ToolStatus("SVG", "rsvg-convert", true),
                new ExternalToolAvailability.ToolStatus("WebP", "dwebp / ImageMagick", false),
                new ExternalToolAvailability.ToolStatus("Graphviz", "dot (Graphviz)", false),
                new ExternalToolAvailability.ToolStatus("gnuplot", "gnuplot", true),
                new ExternalToolAvailability.ToolStatus("LaTeX", "latex + dvipng", false)));
        try {
            SwingUtilities.invokeAndWait(() -> {
                StartupInfoBubble card = new StartupInfoBubble();
                card.setMcpExpanded(true);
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

                for (String text : allTexts(card)) {
                    assertFalse(text.contains("\u25CF") || text.contains("\u25CB"),
                            "geometric circle glyphs render as tofu on fonts without them: " + text);
                    assertTrue(text.codePoints().noneMatch(Character::isSupplementaryCodePoint),
                            "emoji codepoints render as tofu in Swing: " + text);
                }

                List<Icon> icons = findOfType(card, JLabel.class).stream()
                        .map(JLabel::getIcon)
                        .filter(icon -> icon != null)
                        .toList();
                assertEquals(18, icons.size(),
                        "ready header, MCP header+chevron, 2 server rows, 2 chips, "
                                + "context+item, extensions+item, image tools heading+5 rows, "
                                + "and prompt sent must each carry a painted icon");
                for (Icon icon : icons) {
                    assertTrue(ink(icon) > 4, "every marker icon must paint visible ink");
                }
            });
        } finally {
            ExternalToolAvailability.installToolsForTest(List.of());
        }
    }

    @Test
    void fromSnapshotCoercesStartingToReadyPreservesCollapseAndStopsSpinner() throws Exception {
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
            assertFalse(restored.isMcpExpanded(), "legacy 5-arg snapshot must default to collapsed");
            assertTrue(findOfType(restored, JProgressBar.class).isEmpty());
            assertTrue(labelTexts(restored).contains("pi v1.0"));
            assertTrue(labelTexts(restored).contains("gpt-5"));

            // Collapsed state survives toSnapshot -> fromSnapshot round-trip, and single-note MCP
            // keeps the selection grid visible because there is no collapsible MCP header.
            StartupInfoBubble roundTripped = StartupInfoBubble.fromSnapshot(restored.toSnapshot());
            assertFalse(roundTripped.isMcpExpanded());
            assertTrue(labelTexts(roundTripped).contains("gpt-5"));

            // Explicit expansion also survives the round-trip.
            roundTripped.setMcpExpanded(true);
            assertTrue(StartupInfoBubble.fromSnapshot(roundTripped.toSnapshot()).isMcpExpanded());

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

    @Test
    void narrowViewportWrapsChipsAndTextWithoutClippingAndShrinksWhenCollapsed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ScrollablePanel container = new ScrollablePanel();
            container.setLayout(new BoxLayout(container, BoxLayout.Y_AXIS));
            JScrollPane scroll = new JScrollPane(container);
            scroll.setSize(320, 600);

            StartupInfoBubble card = new StartupInfoBubble();
            card.setMcpExpanded(true);
            card.setSelection(new Selection("Default", "gemini hydrogen", "High"));
            container.add(card);
            scroll.validate();
            layoutTree(scroll);

            // Dynamically attach MCP status after the card already has its width (mirrors live sessions).
            String footerText = "Accepted at session/new; whether each server connected is not reported.";
            card.setMcp(new McpCardView(
                    "MCP servers · 8 accepted",
                    List.of(
                            Row.of(Kind.READY, "Beanbot tools (nb) · ready · http://127.0.0.1:15090/mcp"),
                            Row.chips(List.of("dukehoff", "svgrepo", "context7", "graymatter",
                                    "springinitializr", "docker", "obsidian"))),
                    footerText));
            card.markPromptSent();
            card.markReady();

            scroll.validate();
            layoutTree(scroll);
            int expandedHeight = card.getHeight();
            assertTrue(card.getWidth() <= 320, "card width must fit viewport");

            // Every RoundedPanel (card, MCP box, chips, pills) must keep zero outer insets so rounded
            // borders frame inner padding rather than clipping text against corner arcs.
            for (RoundedPanel rp : findOfType(card, RoundedPanel.class)) {
                assertEquals(new Insets(0, 0, 0, 0), rp.getInsets(),
                        "RoundedPanel must use inner child borders for padding, not outer insets");
            }

            // Footer text in a 320px sidebar wraps onto 2+ lines and must not be clipped to 1 line.
            JTextArea footerArea = findOfType(card, JTextArea.class).stream()
                    .filter(a -> footerText.equals(a.getText()))
                    .findFirst()
                    .orElseThrow();
            int singleLineHeight = footerArea.getFontMetrics(footerArea.getFont()).getHeight();
            assertTrue(footerArea.getHeight() >= singleLineHeight * 2,
                    "wrapped footer must allocate multi-line height (height="
                            + footerArea.getHeight() + ", lineHeight=" + singleLineHeight + ")");

            // Painting the laid-out card must succeed and produce visible pixels.
            BufferedImage rendered = new BufferedImage(
                    card.getWidth(), Math.max(1, expandedHeight), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = rendered.createGraphics();
            card.paint(g2);
            g2.dispose();

            card.setMcpExpanded(false);
            scroll.validate();
            layoutTree(scroll);
            int collapsedHeight = card.getHeight();
            assertTrue(collapsedHeight < expandedHeight,
                    "collapsing MCP details must shrink card height (expanded="
                            + expandedHeight + ", collapsed=" + collapsedHeight + ")");
        });
    }

    @Test
    void updateUiRethemesCardBetweenLightAndDarkThemes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ColorTheme.invalidate();
            ColorTheme light = ColorTheme.getNativeTheme(false);
            ColorTheme.invalidate();
            ColorTheme dark = ColorTheme.getNativeTheme(true);
            ColorTheme.invalidate();

            try (MockedStatic<ThemeManager> mocked = Mockito.mockStatic(
                    ThemeManager.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(ThemeManager::getCurrentTheme).thenReturn(light);
                StartupInfoBubble card = new StartupInfoBubble();
                card.markPromptSent();
                card.markReady();
                Color lightReadyFg = findLabel(card, msg("StartupInfoBubble.Badge.Ready")).getForeground();

                mocked.when(ThemeManager::getCurrentTheme).thenReturn(dark);
                card.updateUI();
                Color darkReadyFg = findLabel(card, msg("StartupInfoBubble.Badge.Ready")).getForeground();

                assertFalse(lightReadyFg.equals(darkReadyFg),
                        "updateUI must rebuild with the dark palette (light="
                                + lightReadyFg + ", dark=" + darkReadyFg + ")");
                assertTrue(isGreen(lightReadyFg), "light Ready badge must be green");
                assertTrue(isGreen(darkReadyFg), "dark Ready badge must be green");
            }
        });
    }

    private static boolean isGreen(Color c) {
        return c.getGreen() > c.getRed() + 25 && c.getGreen() > c.getBlue() + 20;
    }

    private static boolean isRed(Color c) {
        return c.getRed() > c.getGreen() + 35 && c.getRed() > c.getBlue() + 35;
    }

    private static boolean isAmber(Color c) {
        return c.getRed() > c.getBlue() + 45
                && c.getGreen() > c.getBlue() + 25
                && c.getRed() >= c.getGreen();
    }

    private static JLabel findLabel(Container root, String text) {
        return findOfType(root, JLabel.class).stream()
                .filter(l -> text.equals(l.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("JLabel not found: " + text));
    }

    private static void layoutTree(Container root) {
        root.doLayout();
        for (Component c : root.getComponents()) {
            if (c instanceof Container child) {
                layoutTree(child);
            }
        }
    }

    private static JPanel findMcpHeader(Container root) {
        for (JPanel panel : findOfType(root, JPanel.class)) {
            if (panel.getMouseListeners().length > 0 && labelTexts(panel).contains("MCP servers")) {
                return panel;
            }
        }
        throw new AssertionError("MCP header panel with mouse listener not found");
    }

    private static void click(Component target) {
        MouseEvent event = new MouseEvent(
                target, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                InputEvent.BUTTON1_DOWN_MASK, 5, 5, 1, false, MouseEvent.BUTTON1);
        for (MouseListener listener : target.getMouseListeners()) {
            listener.mousePressed(event);
        }
    }

    private static void rightClick(Component target) {
        MouseEvent event = new MouseEvent(
                target, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                InputEvent.BUTTON3_DOWN_MASK, 5, 5, 1, true, MouseEvent.BUTTON3);
        for (MouseListener listener : target.getMouseListeners()) {
            listener.mousePressed(event);
        }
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

    private static List<String> allTexts(Container root) {
        List<String> texts = labelTexts(root);
        for (JTextArea area : findOfType(root, JTextArea.class)) {
            if (area.getText() != null) {
                texts.add(area.getText());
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

    private static String msg(String key, Object... args) {
        return UIUtils.msg(key, args);
    }
}
