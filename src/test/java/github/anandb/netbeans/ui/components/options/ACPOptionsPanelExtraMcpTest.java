package github.anandb.netbeans.ui.components.options;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

import javax.swing.AbstractButton;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.McpServersStore;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UiTestSupport;
import github.anandb.netbeans.ui.common.UIUtils;

/** Guards the Extra MCP Servers page on the General page: status + Open in Editor only. */
class ACPOptionsPanelExtraMcpTest {

    private String saved;

    @BeforeEach
    void setUp() {
        UiTestSupport.assumeGraphicsStack();
        saved = PluginSettings.getExtraMcpServers();
    }

    @AfterEach
    void tearDown() {
        PluginSettings.setExtraMcpServers(saved);
    }

    @Test
    void loadShowsValidStatusForStoredConfiguration() throws Exception {
        PluginSettings.setExtraMcpServers(ExtraMcpServers.HTTP_EXAMPLE);
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        SwingUtilities.invokeAndWait(panel::load);

        JLabel valid = validationLabel(panel);
        assertTrue(valid.getText().startsWith("Valid TOML"), valid.getText());
        assertTrue(valid.getText().contains("1 server"), valid.getText());
        assertNotNull(valid.getIcon());
    }

    @Test
    void loadShowsInvalidStatusForBrokenStoredConfiguration() throws Exception {
        Path storeFile = McpServersStore.storeFile();
        Files.createDirectories(storeFile.getParent());
        Files.writeString(storeFile, "[[server]\n");
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        SwingUtilities.invokeAndWait(panel::load);

        JLabel invalid = validationLabel(panel);
        assertTrue(invalid.getText().startsWith("Invalid TOML"), invalid.getText());
        assertNotNull(invalid.getIcon());
        assertNotNull(invalid.getToolTipText(), "the full parse error belongs in the tooltip");
    }

    @Test
    void blankStoredConfigurationReportsNoServers() throws Exception {
        PluginSettings.setExtraMcpServers("");
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        SwingUtilities.invokeAndWait(panel::load);

        assertEquals(UIUtils.msg("MSG_McpJsonEmpty"), validationLabel(panel).getText());
    }

    @Test
    void oversizedValidStoredConfigurationIsAccepted() throws Exception {
        String oversized = "[{\"name\":\"x\",\"command\":\"/bin/x\",\"args\":[\""
                + "A".repeat(Preferences.MAX_VALUE_LENGTH) + "\"],\"env\":[]}]";
        PluginSettings.setExtraMcpServers(oversized);
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        SwingUtilities.invokeAndWait(panel::load);

        assertTrue(validationLabel(panel).getText().startsWith("Valid TOML"),
                "the userdir file has no preference length cap: " + validationLabel(panel).getText());
    }

    @Test
    void generalPageOffersOpenInEditorWithoutExampleOrTemplateButtons() {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        List<String> labels = new ArrayList<>();
        collectButtons(panel, labels);

        assertTrue(labels.contains(UIUtils.msg("LBL_OpenMcpServersInEditor")));
        assertFalse(labels.contains(UIUtils.msg("LBL_InsertHttpMcpExample")));
        assertFalse(labels.contains(UIUtils.msg("LBL_InsertStdioMcpExample")));
        assertFalse(labels.contains(UIUtils.msg("LBL_InsertMcpTemplate")));
        assertFalse(labels.contains(UIUtils.msg("LBL_InsertMcpTemplate")));
    }

    @Test
    void sectionIsAnchoredAtTopInsteadOfFillingThePage() {
        ACPOptionsPanel panel = new ACPOptionsPanel(new ACPOptionsPanelController());

        assertTrue(panel.extraMcpEditor().component().getLayout() instanceof BorderLayout,
                "the section sits in the north region at its preferred height, not stretched");
    }

    private static JLabel validationLabel(ACPOptionsPanel panel) {
        JLabel label = panel.extraMcpEditor().validationLabel();
        assertNotNull(label);
        return label;
    }

    private static void collectButtons(Container container, List<String> labels) {
        for (Component child : container.getComponents()) {
            if (child instanceof AbstractButton button) {
                labels.add(button.getText());
            }
            if (child instanceof Container nested) {
                collectButtons(nested, labels);
            }
        }
    }
}
