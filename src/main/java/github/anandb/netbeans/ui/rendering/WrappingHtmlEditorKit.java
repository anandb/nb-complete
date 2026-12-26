package github.anandb.netbeans.ui.rendering;

import java.util.function.Supplier;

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

    /**
     * Maximum horizontal minimum span (in px) preserved inside table cells.
     *
     * <p>A zero minimum inside {@code <th>}/{@code <td>} lets Swing's {@code TableView}
     * crush narrow columns (such as "Harness", "Version", "Protocol") down to 2–3 characters
     * whenever a sibling column holds long prose. Preserving real word widths up to this cap
     * keeps short headers and values intact while still letting long paths, URLs and dotted
     * identifiers wrap.</p>
     */
    static final float MAX_TABLE_CELL_MIN_SPAN = 72f;

    private static final ViewFactory WRAPPING_FACTORY = new HTMLFactory() {
        @Override
        public View create(Element elem) {
            Object name = elem.getAttributes().getAttribute(StyleConstants.NameAttribute);
            if (name instanceof HTML.Tag tag && !isPreformatted(elem)) {
                float maxMinSpan = isInTableCell(elem) ? MAX_TABLE_CELL_MIN_SPAN : 0f;
                if (tag == HTML.Tag.CONTENT) {
                    return new CappedMinimumInlineView(elem, maxMinSpan);
                }
                if (tag == HTML.Tag.IMPLIED || tag == HTML.Tag.P || tag == HTML.Tag.H1
                        || tag == HTML.Tag.H2 || tag == HTML.Tag.H3 || tag == HTML.Tag.H4
                        || tag == HTML.Tag.H5 || tag == HTML.Tag.H6 || tag == HTML.Tag.DT) {
                    return new CappedMinimumParagraphView(elem, maxMinSpan);
                }
            }
            return super.create(elem);
        }
    };

    @Override
    public ViewFactory getViewFactory() {
        return WRAPPING_FACTORY;
    }

    /** True when the element lies inside a table header or data cell. */
    private static boolean isInTableCell(Element elem) {
        for (Element e = elem; e != null; e = e.getParentElement()) {
            Object name = e.getAttributes().getAttribute(StyleConstants.NameAttribute);
            if (name == HTML.Tag.TD || name == HTML.Tag.TH) {
                return true;
            }
        }
        return false;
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

    /** Caps a view's minimum span; the super span is only computed when the cap applies. */
    private static float cappedSpan(Supplier<Float> superSpan, float maxMinSpan) {
        return maxMinSpan <= 0f ? 0f : Math.min(superSpan.get(), maxMinSpan);
    }

    private static final class CappedMinimumInlineView extends InlineView {
        private final float maxMinSpan;

        CappedMinimumInlineView(Element elem, float maxMinSpan) {
            super(elem);
            this.maxMinSpan = maxMinSpan;
        }

        @Override
        public float getMinimumSpan(int axis) {
            if (axis != X_AXIS) {
                return super.getMinimumSpan(axis);
            }
            return cappedSpan(() -> super.getMinimumSpan(axis), maxMinSpan);
        }
    }

    private static final class CappedMinimumParagraphView extends ParagraphView {
        private final float maxMinSpan;

        CappedMinimumParagraphView(Element elem, float maxMinSpan) {
            super(elem);
            this.maxMinSpan = maxMinSpan;
        }

        @Override
        public float getMinimumSpan(int axis) {
            if (axis != X_AXIS) {
                return super.getMinimumSpan(axis);
            }
            return cappedSpan(() -> super.getMinimumSpan(axis), maxMinSpan);
        }
    }
}
