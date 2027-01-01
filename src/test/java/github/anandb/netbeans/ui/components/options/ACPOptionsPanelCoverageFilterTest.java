package github.anandb.netbeans.ui.components.options;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JCheckBox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import github.anandb.netbeans.ui.UiTestSupport;
import github.anandb.netbeans.ui.common.UIUtils;

/** The coverage filter feature switch must live on the IDE Extensions > Features page. */
@ExtendWith(EdtTestMethodExtension.class)
class ACPOptionsPanelCoverageFilterTest {

    private boolean original;

    @BeforeEach
    void setUp() {
        UiTestSupport.assumeGraphicsStack();
        original = PluginSettings.isCoverageFilterEnabled();
    }

    @AfterEach
    void tearDown() {
        PluginSettings.setCoverageFilterEnabled(original);
    }

    @Test
    void checkboxRoundTripsThroughTheFeaturesPanel() {
        PluginSettings.setCoverageFilterEnabled(true);
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());
        panel.load();
        JCheckBox box = checkbox(panel, UIUtils.msg("LBL_EnableCoverageFilter"));

        assertTrue(box.isSelected(), "load() must reflect the stored setting");

        box.setSelected(false);
        panel.store();
        assertFalse(PluginSettings.isCoverageFilterEnabled(), "store() must persist the checkbox");

        panel.load();
        assertFalse(box.isSelected());
    }

    private static JCheckBox checkbox(ACPOptionsPanel panel, String label) {
        List<JCheckBox> boxes = new ArrayList<>();
        collect(panel, boxes);
        return boxes.stream()
                .filter(b -> label.equals(b.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing checkbox: " + label));
    }

    private static void collect(Component component, List<JCheckBox> boxes) {
        if (component instanceof JCheckBox box) {
            boxes.add(box);
        }
        for (Component child : component instanceof Container container
                ? container.getComponents() : new Component[0]) {
            collect(child, boxes);
        }
    }
}
