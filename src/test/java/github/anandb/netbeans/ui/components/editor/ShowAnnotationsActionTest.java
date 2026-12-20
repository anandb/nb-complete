package github.anandb.netbeans.ui.components.editor;

import github.anandb.netbeans.ui.common.UIUtils;

import javax.swing.Action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The Keymap dialog drops actions whose {@code NAME} is empty, which made
 * Toggle Annotations impossible to bind.
 */
class ShowAnnotationsActionTest {

    @Test
    void exposesDisplayNameSoKeymapCanListIt() {
        ShowAnnotationsAction action = new ShowAnnotationsAction();

        assertEquals(UIUtils.msg("CTL_ShowAnnotationsAction"),
                action.getValue(Action.NAME));
        assertFalse(((String) action.getValue(Action.NAME)).isBlank());
    }
}
