package github.anandb.netbeans.ui.rendering;

import javax.swing.text.Element;
import javax.swing.text.StyleConstants;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;
import javax.swing.text.html.CSS;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.InlineView;
import javax.swing.text.html.ParagraphView;

/**
 * HTML kit whose text views may shrink below the width of their longest word.
 *
 * <p>Swing's HTML renderer allocates a view at least its minimum span, and a text run's
 * minimum is the width of its longest unbreakable segment. A long path, launch option or
 * URL therefore makes the paragraph, or every table column containing it, wider than the
 * bubble, so the content hangs off the sidebar's right edge. Swing supports neither
 * {@code max-width} nor {@code overflow-wrap}, so the user guide's CSS fix does not carry
 * over. A zero minimum lets the layout assign the bubble width; {@code GlyphView} then
 * breaks the run between characters, like {@code overflow-wrap: anywhere}.
 */
public final class WrappingHtmlEditorKit extends HTMLEditorKit {
    private static final long serialVersionUID = 1L;

    private static final ViewFactory WRAPPING_FACTORY = new HTMLFactory() {
        @Override
        public View create(Element elem) {
            Object name = elem.getAttributes().getAttribute(StyleConstants.NameAttribute);
            if (name instanceof HTML.Tag tag && !isPreformatted(elem)) {
                if (tag == HTML.Tag.CONTENT) {
                    return new ZeroMinimumInlineView(elem);
                }
                if (tag == HTML.Tag.IMPLIED || tag == HTML.Tag.P || tag == HTML.Tag.H1
                        || tag == HTML.Tag.H2 || tag == HTML.Tag.H3 || tag == HTML.Tag.H4
                        || tag == HTML.Tag.H5 || tag == HTML.Tag.H6 || tag == HTML.Tag.DT) {
                    return new ZeroMinimumParagraphView(elem);
                }
            }
            return super.create(elem);
        }
    };

    @Override
    public ViewFactory getViewFactory() {
        return WRAPPING_FACTORY;
    }

    /** Preformatted runs keep whole lines unwrapped, so they keep the stock views. */
    private static boolean isPreformatted(Element elem) {
        for (Element e = elem; e != null; e = e.getParentElement()) {
            Object name = e.getAttributes().getAttribute(StyleConstants.NameAttribute);
            if (name == HTML.Tag.PRE) {
                return true;
            }
            if ("pre".equals(e.getAttributes().getAttribute(CSS.Attribute.WHITE_SPACE))) {
                return true;
            }
        }
        return false;
    }

    private static final class ZeroMinimumInlineView extends InlineView {
        ZeroMinimumInlineView(Element elem) {
            super(elem);
        }

        @Override
        public float getMinimumSpan(int axis) {
            return axis == X_AXIS ? 0f : super.getMinimumSpan(axis);
        }
    }

    private static final class ZeroMinimumParagraphView extends ParagraphView {
        ZeroMinimumParagraphView(Element elem) {
            super(elem);
        }

        @Override
        public float getMinimumSpan(int axis) {
            return axis == X_AXIS ? 0f : super.getMinimumSpan(axis);
        }
    }
}
