package github.anandb.netbeans.ui.components.diffviewer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.openide.nodes.Node;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link StashDiffAction} stash node detection, layer migration off the main
 * toolbar and {@code Ctrl+Shift+L} shortcut, and diff content sanitization.
 */
class StashDiffActionTest {

    @Test
    void findSelectedStashNodeMatchesOnlyStashRefs() {
        assertNull(StashDiffAction.findSelectedStashNode(Lookup.EMPTY));

        Node branchNode = mock(Node.class);
        when(branchNode.getDisplayName()).thenReturn("main");
        assertNull(StashDiffAction.findSelectedStashNode(Lookups.singleton(branchNode)));

        Node stashNode = mock(Node.class);
        when(stashNode.getDisplayName()).thenReturn("stash@{0}: WIP on main");
        assertSame(stashNode, StashDiffAction.findSelectedStashNode(Lookups.singleton(stashNode)));
    }

    @Test
    void layerNoLongerRegistersMainToolbarOrShortcutForStashDiff() throws Exception {
        Path layer = Paths.get("src/main/resources/github/anandb/netbeans/ui/layer.xml");
        String xml = Files.readString(layer, StandardCharsets.UTF_8);

        assertFalse(xml.contains("StashDiffAction"),
                "Stash Diff moved to GitRepositoryToolbarHook; main toolbar/shortcut entries must be removed");
        assertFalse(xml.contains("DS-L.shadow"),
                "Ctrl+Shift+L shortcut must be removed");
    }

    @Test
    void sanitizeDiffContentReplacesLoneSurrogatesOnly() {
        assertEquals("plain text", StashDiffAction.sanitizeDiffContent("plain text"));
        assertEquals("a\uFFFDb", StashDiffAction.sanitizeDiffContent("a\uD800b"));
    }
}
