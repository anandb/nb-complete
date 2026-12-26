package github.anandb.netbeans.ui.common;

import javax.swing.Icon;

/**
 * Base for icons that wrap another icon and paint over it: size delegates to
 * the wrapped icon, {@link #paintIcon} stays with the subclass.
 */
public abstract class DelegatingIcon implements Icon {

    protected final Icon base;

    protected DelegatingIcon(Icon base) {
        this.base = base;
    }

    /** The wrapped icon. */
    public Icon baseIcon() {
        return base;
    }

    @Override
    public int getIconWidth() {
        return base.getIconWidth();
    }

    @Override
    public int getIconHeight() {
        return base.getIconHeight();
    }
}
