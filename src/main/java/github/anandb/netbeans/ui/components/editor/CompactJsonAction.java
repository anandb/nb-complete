package github.anandb.netbeans.ui.components.editor;

import java.util.Locale;
import org.apache.commons.lang3.exception.ExceptionUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.awt.event.ActionEvent;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;
import org.netbeans.api.editor.EditorRegistry;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionRegistration;
import javax.swing.JMenuItem;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.PluginSettings;
import org.openide.awt.StatusDisplayer;
import github.anandb.netbeans.ui.common.UIUtils;

@ActionID(category = "Edit", id = "github.anandb.netbeans.ui.CompactJsonAction")
@ActionRegistration(displayName = "#CTL_CompactJsonAction", lazy = false)
@ActionReference(path = "Editors/Popup", position = 400)
public class CompactJsonAction extends BaseEditorTextAction {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    @Override
    protected boolean isActionEnabled() {
        return PluginSettings.isCompactJsonEnabled();
    }

    @Override
    protected JMenuItem createMenuItem() {
        return UIUtils.createMenuItem("CTL_CompactJsonAction", this);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (!PluginSettings.isCompactJsonEnabled()) return;
        JTextComponent editor = EditorRegistry.lastFocusedComponent();
        if (editor == null) return;

        Document doc = editor.getDocument();
        Object mimeType = doc.getProperty("mimeType");
        if (mimeType == null || !mimeType.toString().toLowerCase(Locale.ROOT).contains("json")) return;

        Selection selection = selectedTextOrDocument(editor);
        if (selection == null) return;

        try {
            JsonNode node = MAPPER.readTree(selection.text());
            String compacted = MAPPER.writeValueAsString(node);
            if (compacted.equals(selection.text())) return;
            replaceSelection(editor, selection, compacted);
        } catch (Exception ex) {
            StatusDisplayer.getDefault().setStatusText(UIUtils.msg("ERR_InvalidJson", ExceptionUtils.getMessage(ex)));
        }
    }
}
