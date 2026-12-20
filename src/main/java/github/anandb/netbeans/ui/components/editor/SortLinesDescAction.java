package github.anandb.netbeans.ui.components.editor;

import github.anandb.netbeans.ui.common.UIUtils;

import java.util.Comparator;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionRegistration;

@ActionID(category = "Edit", id = "github.anandb.netbeans.ui.SortLinesDescAction")
@ActionRegistration(displayName = "#CTL_SortLinesDescAction", lazy = false)
@ActionReference(path = "Editors/Popup", position = 301)
public class SortLinesDescAction extends BaseSortLinesAction {

    @Override
    protected Comparator<String> getComparator() {
        return Comparator.reverseOrder();
    }

    @Override
    protected String getDisplayName() {
        return UIUtils.msg("CTL_SortLinesDescAction");
    }
}
