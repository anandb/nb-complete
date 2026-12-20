package github.anandb.netbeans.ui.components.messagebubble;


import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.function.BiConsumer;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JPopupMenu;
import javax.swing.JMenuItem;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;

import org.openide.util.NbBundle;

import github.anandb.netbeans.pattern.EmbeddedImageLinkPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TimingConstants;

import static github.anandb.netbeans.support.TimingConstants.STREAM_DRIP_MAX_CHARS;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

// DSL-CONTROLLER: not a view — deferredFinalizeTimer + streaming-text accumulation state. Stays imperative; the bubble shell it drives is a DSL-LEAF.
class BubbleStreamer {

    private static final Logger LOG = Logger.from(BubbleStreamer.class);

    interface ContentUpdater {
        void update(ColorTheme theme, boolean expanded);
    }

    /** Single source of truth for the streaming lifecycle. Replaces the old
     *  pair of boolean flags that could drift out of sync with the component tree. */
    private enum StreamingState {
        /** Bubble is finalized and shows rendered HTML. */
        FINALIZED,
        /** Bubble has a streaming JTextArea and accepts new text. */
        STREAMING,
        /** Bubble is waiting for the deferred finalization cooldown. */
        DEFERRED_FINALIZING
    }

    private static final Color TRANSPARENT = new Color(0, 0, 0, 0);

    private final ContentUpdater contentUpdater;
    private final BiConsumer<Boolean, Boolean> postFinalizeCallback;
    private final JPanel segments;
    private final StringBuilder text;

    private JTextArea streamingTextArea;
    private int lastDisplayedLength = 0;
    private volatile boolean hasPendingTextUpdate = false;

    /** When the last chunk arrived, to log how long the bubble waited before finalization. */
    private volatile long lastAppendNanos;

    /** True while an image data URL is still arriving; its payload stays hidden. */
    private boolean imagePending;
    private StreamingState state = StreamingState.FINALIZED;
    private Timer deferredFinalizeTimer;
    private boolean savedCollapseState;

    BubbleStreamer(ContentUpdater contentUpdater, BiConsumer<Boolean, Boolean> postFinalizeCallback, JPanel segments, StringBuilder text) {
        this.contentUpdater = contentUpdater;
        this.postFinalizeCallback = postFinalizeCallback;
        this.segments = segments;
        this.text = text;
    }

    JTextArea createStreamingTextArea(ColorTheme theme, String initialText) {
        JTextArea ta = createWrappingTextArea(theme, initialText);
        ta.setForeground(theme.assistantForeground());
        ta.setCaretPosition(ta.getDocument().getLength());
        state = StreamingState.STREAMING;
        return ta;
    }

    /** Wrapping, auto-sizing plain text area. Does not change streaming state. */
    JTextArea createWrappingTextArea(ColorTheme theme, String initialText) {
        JTextArea ta = new JTextArea(initialText) {
            @Override
            public Dimension getMaximumSize() {
                Dimension pref = getPreferredSize();
                return new Dimension(Short.MAX_VALUE, pref.height);
            }

            @Override
            public float getAlignmentX() {
                return Component.LEFT_ALIGNMENT;
            }

            @Override
            public JPopupMenu getComponentPopupMenu() {
                JPopupMenu menu = new JPopupMenu();
                JMenuItem copyItem = new JMenuItem(NbBundle.getMessage(UIBundle.class, "LBL_Copy"));
                copyItem.setEnabled(getSelectedText() != null);
                copyItem.addActionListener(e -> {
                    String t = getSelectedText();
                    if (t != null && !t.isEmpty()) {
                        Toolkit.getDefaultToolkit().getSystemClipboard()
                                .setContents(new StringSelection(t), null);
                    }
                });
                menu.add(copyItem);
                return menu;
            }
        };
        ta.setEditable(false);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        ta.setOpaque(false);
        ta.setBackground(TRANSPARENT);
        ta.setForeground(theme.foreground());
        ta.setFont(ThemeManager.getFont());
        ta.setBorder(new EmptyBorder(6, 12, 6, 12));
        return ta;
    }

    /**
     * Returns true if the streaming JTextArea still exists in the component
     * tree. This is the physical source of truth — unlike {@link #isStreaming()}
     * it cannot lie if the state enum drifts out of sync with the component tree.
     */
    boolean hasStreamingTextArea() {
        return streamingTextArea != null && streamingTextArea.getParent() != null;
    }

    void setStreamingTextArea(JTextArea ta) {
        this.streamingTextArea = ta;
    }

    int getLastDisplayedLength() {
        return lastDisplayedLength;
    }

    void setLastDisplayedLength(int len) {
        this.lastDisplayedLength = len;
    }

    void appendText(String newText) {
        if (newText == null || newText.isEmpty()) {
            return;
        }
        text.append(newText);
        lastAppendNanos = System.nanoTime();
        hasPendingTextUpdate = true;
        if (state == StreamingState.DEFERRED_FINALIZING && deferredFinalizeTimer != null) {
            deferredFinalizeTimer.restart();
        }
    }

    boolean flushUpdate(boolean force) {
        if (!hasPendingTextUpdate && !force) {
            return false;
        }

        if (state != StreamingState.FINALIZED) {
            int totalLen = text.length();
            if (streamingTextArea != null && totalLen > lastDisplayedLength) {
                // A base64 image must never crawl through the pane, and a sanitized
                // prefix cannot take the completion as an incremental insert: set the
                // whole visible text until the payload has fully arrived.
                if (imagePending || text.indexOf("data:image/", lastDisplayedLength) >= 0) {
                    streamingTextArea.setText(visibleStreamingText());
                    lastDisplayedLength = totalLen;
                    imagePending = EmbeddedImageLinkPattern.hasIncompleteDataUrl(text);
                    hasPendingTextUpdate = false;
                    return true;
                }
                // Drip-feed: insert at most STREAM_DRIP_MAX_CHARS per tick so
                // large chunks render progressively across multiple ticks,
                // producing a smooth typewriter effect. Force flush bypasses
                // the cap to dump everything at once (stopStreaming/finalize).
                int insertLen = force
                        ? totalLen - lastDisplayedLength
                        : Math.min(totalLen - lastDisplayedLength, STREAM_DRIP_MAX_CHARS);
                String delta = text.substring(lastDisplayedLength, lastDisplayedLength + insertLen);
                int offset = lastDisplayedLength;
                try {
                    Document doc = streamingTextArea.getDocument();
                    doc.insertString(doc.getLength(), delta, null);
                } catch (BadLocationException ignored) {
                    // Fallback: append swallows its own BadLocationException
                    // internally, but could still fail with an unchecked
                    // exception (NPE if text area disposed mid-flight).
                    try {
                        streamingTextArea.append(delta);
                    } catch (RuntimeException ex) {
                        // Insertion failed — leave lastDisplayedLength and
                        // hasPendingTextUpdate untouched so the next tick
                        // retries the same delta instead of losing it.
                        LOG.warn("Streaming flush failed, will retry next tick", ex);
                        return true;
                    }
                } catch (RuntimeException ex) {
                    // Same defensive retry for unexpected failures.
                    LOG.warn("Streaming flush failed, will retry next tick", ex);
                    return true;
                }
                // Only advance state after successful insertion.
                lastDisplayedLength = offset + insertLen;
                hasPendingTextUpdate = lastDisplayedLength < totalLen;
                return true;
            }
            // Tool/thought streaming: no streaming text area — update via
            // contentUpdater so new text chunks are flushed to the pane.
            if (totalLen > lastDisplayedLength) {
                contentUpdater.update(ThemeManager.getCurrentTheme(), true);
                lastDisplayedLength = totalLen;
                hasPendingTextUpdate = false;
                return true;
            }
            hasPendingTextUpdate = false;
            return false;
        }

        contentUpdater.update(ThemeManager.getCurrentTheme(), true);
        // Clear only after successful update — if update() throws, the flag
        // stays true so the next flushUpdate() retries instead of losing data.
        hasPendingTextUpdate = false;
        return true;
    }

    /** Streaming text with image payloads collapsed to their placeholder. */
    private String visibleStreamingText() {
        return EmbeddedImageLinkPattern.stripIncompleteTail(
                BubbleContentRenderer.imageAttachmentMetadata(text.toString()));
    }

    void finalizeStreaming(boolean expanded, boolean immediate) {
        finalizeStreaming(expanded, immediate, TimingConstants.STREAM_FLUSH_MS);
    }

    void finalizeStreaming(boolean expanded, boolean immediate, int delayMs) {
        if (state == StreamingState.FINALIZED) {
            if (hasPendingTextUpdate) {
                flushUpdate(true);
            }
            postFinalizeCallback.accept(expanded, false);
            return;
        }

        savedCollapseState = expanded;

        if (immediate) {
            // Stop any pending deferred timer to prevent a double
            // finalization when the stale timer eventually fires.
            if (deferredFinalizeTimer != null && deferredFinalizeTimer.isRunning()) {
                deferredFinalizeTimer.stop();
            }
            performFinalization();
        } else {
            state = StreamingState.DEFERRED_FINALIZING;
            if (deferredFinalizeTimer == null) {
                deferredFinalizeTimer = new Timer(delayMs, e -> performFinalization());
                deferredFinalizeTimer.setRepeats(false);
            } else {
                deferredFinalizeTimer.setDelay(delayMs);
            }
            deferredFinalizeTimer.restart();
        }
    }

    private void performFinalization() {
        state = StreamingState.FINALIZED;
        if (deferredFinalizeTimer != null) {
            deferredFinalizeTimer.stop();
        }
        long last = lastAppendNanos;
        LOG.info("Stream: finalizing {0} chars, {1} ms after the last chunk",
                text.length(), last == 0 ? -1 : (System.nanoTime() - last) / 1_000_000L);
        // Build the final HTML BEFORE removing the streaming text area, so if
        // the HTML rendering fails we still have the JTextArea as fallback.
        JTextArea savedTextArea = streamingTextArea;
        try {
            contentUpdater.update(ThemeManager.getCurrentTheme(), savedCollapseState);
            // HTML built successfully — safe to remove the JTextArea now.
            if (savedTextArea != null) {
                segments.remove(savedTextArea);
                streamingTextArea = null;
            }
            postFinalizeCallback.accept(savedCollapseState, false);
        } catch (Exception ex) {
            LOG.warn("Failed to build final HTML content during streaming finalization", ex);
            // HTML rendering failed. If the JTextArea was already removed by
            // contentUpdater.update() mid-flight, add a minimal fallback so
            // the bubble is not left blank.
            if (segments.getComponentCount() == 0 && text.length() > 0) {
                JTextArea fallback = new JTextArea(text.toString());
                fallback.setEditable(false);
                fallback.setLineWrap(true);
                fallback.setWrapStyleWord(true);
                fallback.setOpaque(false);
                fallback.setBackground(new Color(0, 0, 0, 0));
                fallback.setFont(ThemeManager.getFont());
                segments.add(fallback);
                streamingTextArea = null;
            } else if (savedTextArea != null && savedTextArea.getParent() == null) {
                // TextArea was removed but content update failed — re-add it.
                segments.add(savedTextArea);
                streamingTextArea = savedTextArea;
            }
        }
        segments.revalidate();
        segments.repaint();
    }

    boolean isStreaming() {
        // Physical check covers state drift: if any text area is still in
        // the component tree, we are still streaming regardless of enum state.
        return streamingTextArea != null || state != StreamingState.FINALIZED;
    }

    /** Returns true unless the state machine is in the FINALIZED state.
     *  Used by the sweep failsafe to decide whether normal finalization will
     *  work or whether force-finalization is needed. */
    boolean streamingFlagsSet() {
        return state != StreamingState.FINALIZED;
    }

    /**
     * Force-finalizes streaming without checking the state enum. Used by the
     * sweep failsafe ({@link ChatThreadPanel#sweepStreamingBubbles()}) when
     * a bubble's streaming JTextArea is still in the component tree but the
     * state was left inconsistent (exception midway through finalization,
     * double-finalize short-circuit, etc.).
     */
    void forceFinalize(boolean expanded) {
        if (streamingTextArea != null) {
            savedCollapseState = expanded;
            performFinalization();
        }
    }

    void stopTimer() {
        if (deferredFinalizeTimer != null && deferredFinalizeTimer.isRunning()) {
            deferredFinalizeTimer.stop();
        }
    }
}
