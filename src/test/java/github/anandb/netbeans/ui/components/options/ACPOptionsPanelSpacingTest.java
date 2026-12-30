package github.anandb.netbeans.ui.components.options;







import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.List;

import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import github.anandb.netbeans.ui.UiTestSupport;

/**
 * Guards the Assistant row rhythm: the binary, arguments and harness rows are
 * separated by one gap, so no row runs closer to its neighbour than the rest of the
 * section does.
 */
class ACPOptionsPanelSpacingTest {

    @BeforeEach
    void setUp() {
        UiTestSupport.assumeGraphicsStack();
    }

    @Test
    void serviceSectionRowsAreEvenlySpaced() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);

        List<Integer> gaps = chain(panel, "pathCombo", "argsField", "harnessCombo", "harnessHintRow");
        int min = gaps.stream().mapToInt(Integer::intValue).min().orElseThrow();
        int max = gaps.stream().mapToInt(Integer::intValue).max().orElseThrow();
        assertTrue(max - min <= 2, "the service rows must be evenly spaced, got " + gaps);
        assertTrue(min >= 4, "the service rows must not run together, got " + gaps);
    }

    @Test
    void limitsSpinnersShareWidthAndRightEdge() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);
        Component[] spinners = {
            field(panel, "idleTimeoutSpinner"),
            field(panel, "maxMessagesSpinner"),
            field(panel, "processWarmupSpinner")
        };
        layout(spinners[0].getParent());
        int width = spinners[0].getWidth();
        int rightEdge = spinners[0].getX() + width;
        for (Component spinner : spinners) {
            assertEquals(width, spinner.getWidth(), "limits spinners must share one width");
            assertEquals(rightEdge, spinner.getX() + spinner.getWidth(),
                    "limits spinners must share one right edge");
        }
    }

    @Test
    void emptyPathErrorDoesNotOpenARow() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);
        // The row's height is look-and-feel dependent, so an empty message would change
        // the gap above Process Arguments on some look and feels but not on others.
        assertFalse(field(panel, "pathErrorLabel").isVisible());
    }

    @Test
    void iconPreviewKeepsASquareOfItsOwn() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);
        Component preview = field(panel, "iconPreviewLabel");
        Component box = field(panel, "iconPreviewBox");
        Container appearance = box.getParent().getParent();
        // The width follows the height the box gives the preview, so let that deferred
        // adjustment land before measuring; the section's two columns size the box.
        for (int i = 0; i < 4; i++) {
            layout(appearance);
            SwingUtilities.invokeAndWait(() -> { });
            if (preview.getWidth() == preview.getHeight()) {
                break;
            }
        }
        layout(appearance);

        assertEquals(preview.getWidth(), preview.getHeight(), "the preview area must be square");
        assertTrue(preview.getWidth() >= 80, "the preview needs room, was " + preview.getWidth());
        JPanel previewBox = (JPanel) box;
        int titleWidth = ((TitledBorder) previewBox.getBorder()).getMinimumSize(previewBox).width;
        assertTrue(previewBox.getPreferredSize().width >= titleWidth,
                "the box must be wide enough for the whole title, was "
                        + previewBox.getPreferredSize().width + " vs " + titleWidth);
        Rectangle boxBounds = SwingUtilities.convertRectangle(
                box.getParent(), box.getBounds(), appearance);
        for (String name : new String[]{"toolbarIconCombo", "chatFontCombo"}) {
            Component control = field(panel, name);
            Rectangle bounds = SwingUtilities.convertRectangle(
                    control.getParent(), control.getBounds(), appearance);
            assertTrue(bounds.x + bounds.width <= boxBounds.x,
                    name + " must not reach into the preview column");
        }
        List<Component> rightColumn = List.of(field(panel, "iconBrowseButton"),
                field(panel, "toolbarIconCombo"), field(panel, "chatFontCombo"));
        int rightEdge = rightColumn.get(0).getX() + rightColumn.get(0).getWidth();
        for (Component control : rightColumn) {
            assertEquals(rightEdge, control.getX() + control.getWidth(), 1,
                    "the Browse button and the two size controls must share one right edge");
        }

        Component browse = field(panel, "iconBrowseButton");
        Component pathField = field(panel, "iconPathField");
        assertTrue(browse.isVisible(), "the Browse button must stay visible");
        assertTrue(browse.getWidth() > 0 && browse.getHeight() > 0,
                "the Browse button must be sized, was " + browse.getBounds());
        assertTrue(browse.getX() >= pathField.getX() + pathField.getWidth(),
                "the Browse button must not share the path field's cell");
    }

    @Test
    void preambleButtonsDisableWhileOperationBusy() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);
        Object behavior = panel.behaviorSettings();
        Field busyField = BehaviorSettingsPanel.class.getDeclaredField("templateBusy");
        busyField.setAccessible(true);
        AtomicBoolean busy = (AtomicBoolean) busyField.get(behavior);
        Method update = BehaviorSettingsPanel.class.getDeclaredMethod("updatePreambleControlsEnabled");
        update.setAccessible(true);
        try {
            SwingUtilities.invokeAndWait(() -> {
                panel.behaviorSettings().preambleEnabledCheckbox().setSelected(true);
                busy.set(true);
                invokeUpdate(update, behavior);
            });
            assertFalse(panel.behaviorSettings().editPreambleButton().isEnabled());
            assertFalse(panel.behaviorSettings().copyPreambleButton().isEnabled());
            assertFalse(panel.behaviorSettings().resetPreambleButton().isEnabled());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                busy.set(false);
                invokeUpdate(update, behavior);
            });
        }
        assertTrue(panel.behaviorSettings().editPreambleButton().isEnabled());
        assertTrue(panel.behaviorSettings().copyPreambleButton().isEnabled());
        assertTrue(panel.behaviorSettings().resetPreambleButton().isEnabled());
    }

    private static void invokeUpdate(Method update, Object target) {
        try {
            update.invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void caretPositioningMovesToTop() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JEditorPane pane = new JEditorPane();
            pane.setText("one\ntwo\nthree");
            pane.setCaretPosition(pane.getDocument().getLength());

            BehaviorSettingsPanel.positionCaretAtTop(pane);

            assertEquals(0, pane.getCaretPosition());
        });
    }

    @Test
    void templatePathAbbreviatesInMiddleWhenTooLong() {
        String path = "/home/anand/.netbeans/32/beanbot/preamble/preamble.md";

        assertEquals("/home/anand…/preamble.md", BehaviorSettingsPanel.abbreviateMiddle(path, 24));
        assertEquals(path, BehaviorSettingsPanel.abbreviateMiddle(path, path.length()));
    }

    @Test
    void preambleControlsSitInAGroupBelowChatGroup() throws Exception {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        SwingUtilities.invokeAndWait(panel::load);
        Component root = panel.behaviorSettings().component();
        layout((Container) root);

        int combineBottom = bottomIn(root, field(panel, "combineCheckbox"));
        for (String name : new String[]{"preambleEnabledCheckbox", "editPreambleButton",
                "copyPreambleButton", "resetPreambleButton"}) {
            Component control = field(panel, name);
            assertTrue(control.isVisible(), name + " must be visible");
            int top = SwingUtilities.convertRectangle(
                    control.getParent(), control.getBounds(), root).y;
            assertTrue(top >= combineBottom, name + " must sit below the Chat group");
        }
    }

    private static int bottomIn(Component root, Component control) {
        Rectangle bounds = SwingUtilities.convertRectangle(control.getParent(), control.getBounds(), root);
        return bounds.y + bounds.height;
    }

    /** Sizes a section to its preferred height, lays it out, and lays out its nested containers. */
    private static void layout(Container section) throws Exception {
        SwingUtilities.invokeAndWait(() -> layoutOnEdt(section));
    }

    private static void layoutOnEdt(Container section) {
        Dimension preferred = section.getPreferredSize();
        section.setSize(preferred.width, preferred.height);
        section.doLayout();
        for (Component child : section.getComponents()) {
            if (child instanceof Container nested) {
                layoutChildren(nested);
            }
        }
    }

    /** Lays out a container within the bounds its parent assigned, all the way down. */
    private static void layoutChildren(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) {
                layoutChildren(nested);
            }
        }
    }

    /** Lays out the section and returns the gaps between the consecutive rows. */
    private static List<Integer> chain(ACPOptionsPanel panel, String... names) throws Exception {
        Component[] components = new Component[names.length];
        for (int i = 0; i < names.length; i++) {
            components[i] = field(panel, names[i]);
            layout(components[i].getParent());
        }
        List<Integer> gaps = new ArrayList<>();
        for (int i = 1; i < components.length; i++) {
            gaps.add(components[i].getY()
                    - (components[i - 1].getY() + components[i - 1].getHeight()));
        }
        return gaps;
    }

    private static Component field(ACPOptionsPanel panel, String name) throws Exception {
        Object owner = panel;
        Class<?> type = ACPOptionsPanel.class;
        if (name.equals("pathCombo") || name.equals("argsField")
                || name.equals("harnessCombo") || name.equals("harnessHintRow")
                || name.equals("pathErrorLabel")) {
            owner = panel.harnessSettings();
            type = HarnessSettingsPanel.class;
        } else if (name.equals("idleTimeoutSpinner") || name.equals("maxMessagesSpinner")
                || name.equals("processWarmupSpinner")) {
            owner = panel.limitsSettings();
            type = LimitsSettingsPanel.class;
        } else if (name.equals("iconPreviewLabel") || name.equals("iconPreviewBox")
                || name.equals("iconBrowseButton") || name.equals("iconPathField")
                || name.equals("toolbarIconCombo") || name.equals("chatFontCombo")) {
            owner = panel.appearanceSettings();
            type = AppearanceSettingsPanel.class;
        } else if (name.equals("scrollSpeedCombo") || name.equals("combineCheckbox")
                || name.equals("preambleEnabledCheckbox") || name.equals("editPreambleButton")
                || name.equals("copyPreambleButton") || name.equals("resetPreambleButton")) {
            owner = panel.behaviorSettings();
            type = BehaviorSettingsPanel.class;
        }
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return (Component) f.get(owner);
    }
}
