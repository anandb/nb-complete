package github.anandb.netbeans.ui.components.options;

/**
 * Common contract for options panels hosted by {@link AbstractOptionsPanelController}.
 */
interface OptionsPanel {
    void load();

    void store();

    boolean valid();
}
