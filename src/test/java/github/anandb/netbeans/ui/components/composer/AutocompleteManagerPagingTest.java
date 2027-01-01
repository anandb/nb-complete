package github.anandb.netbeans.ui.components.composer;



import java.awt.event.KeyEvent;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import javax.swing.DefaultListModel;
import javax.swing.JList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SlashCommandInterceptor;
import github.anandb.netbeans.model.ModelRecords.CommandInfo;
import github.anandb.netbeans.model.SessionUpdate.AvailableCommand;
import github.anandb.netbeans.support.CommandNames;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.ProcessService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Page Up/Down behaviour of the slash-command list. The popup itself cannot be shown headless, so the
 * paging logic is driven directly and the closed-popup contract through {@code handleKeyPressed}.
 */
@ExtendWith(EdtTestMethodExtension.class)
class AutocompleteManagerPagingTest {

    private static KeyEvent key(PlaceholderTextArea source, int keyCode) {
        return new KeyEvent(source, KeyEvent.KEY_PRESSED, 0L, 0, keyCode, KeyEvent.CHAR_UNDEFINED);
    }

    @SuppressWarnings("unchecked")
    private static JList<AvailableCommand> commandList(AutocompleteManager manager) throws ReflectiveOperationException {
        Field f = AutocompleteManager.class.getDeclaredField("commandList");
        f.setAccessible(true);
        return (JList<AvailableCommand>) f.get(manager);
    }

    private static AutocompleteManager newManager(PlaceholderTextArea input) {
        return new AutocompleteManager(input, () -> { });
    }

    private static MockedStatic<PlatformBridge> stubBridge() {
        MockedStatic<PlatformBridge> bridge = Mockito.mockStatic(PlatformBridge.class, Mockito.CALLS_REAL_METHODS);
        bridge.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> Mockito.mock(ProcessControl.class));
        return bridge;
    }

    @Test
    void pageListMovesSelectionAndClampsAtBothEnds() throws Exception {
        try (MockedStatic<PlatformBridge> bridge = stubBridge()) {
            AutocompleteManager manager = newManager(new PlaceholderTextArea(""));
            JList<AvailableCommand> list = commandList(manager);
            DefaultListModel<AvailableCommand> model = new DefaultListModel<>();
            for (int i = 0; i < 40; i++) {
                model.addElement(new AvailableCommand("cmd" + i, "d", null));
            }
            list.setModel(model);
            list.setSelectedIndex(0);

            manager.pageList(1);
            assertTrue(list.getSelectedIndex() >= 1, "page down moves the selection");
            int afterDown = list.getSelectedIndex();

            manager.pageList(-1);
            assertTrue(list.getSelectedIndex() < afterDown, "page up moves the selection back");

            for (int i = 0; i < 100; i++) {
                manager.pageList(1);
            }
            assertEquals(39, list.getSelectedIndex(), "page down clamps at the last row");
            for (int i = 0; i < 100; i++) {
                manager.pageList(-1);
            }
            assertEquals(0, list.getSelectedIndex(), "page up clamps at the first row");
        }
    }

    @Test
    void pageKeysAreIgnoredWhenPopupIsClosed() {
        try (MockedStatic<PlatformBridge> bridge = stubBridge()) {
            PlaceholderTextArea input = new PlaceholderTextArea("");
            AutocompleteManager manager = newManager(input);
            KeyEvent down = key(input, KeyEvent.VK_PAGE_DOWN);
            assertFalse(manager.handleKeyPressed(down));
            assertFalse(down.isConsumed());
        }
    }

    @Test
    void harnessAvailableCommandsWinOverLocalCommandsOnSameName() {
        Map<String, CommandInfo> local = new LinkedHashMap<>();
        local.put("/title", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true),
                "Local title"));
        local.put("/archive", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true),
                "Local archive"));
        local.put("/new", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true),
                "Local new"));
        SlashCommandInterceptor interceptor = Mockito.mock(SlashCommandInterceptor.class);
        Mockito.when(interceptor.getCommands()).thenReturn(local);

        var merged = AutocompleteManager.mergeCommands(interceptor,
                List.of(new AvailableCommand("title", "Harness title", null),
                        new AvailableCommand("archive", "Harness archive", null)),
                Set.of(), "");

        assertEquals(3, merged.size());
        assertEquals("Harness archive", merged.get(0).description());
        assertEquals("Local new", merged.get(1).description());
        assertEquals("Harness title", merged.get(2).description());
    }

    @Test
    void slashPrefixedHarnessCommandWinsOverLocalCommandOnSameName() {
        Map<String, CommandInfo> local = new LinkedHashMap<>();
        local.put("/model", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true),
                "Local model"));
        SlashCommandInterceptor interceptor = Mockito.mock(SlashCommandInterceptor.class);
        Mockito.when(interceptor.getCommands()).thenReturn(local);

        var merged = AutocompleteManager.mergeCommands(interceptor,
                List.of(new AvailableCommand("/model", "Harness model", null)),
                Set.of(), "mod");

        assertEquals(1, merged.size());
        assertEquals("model", merged.get(0).name());
        assertEquals("Harness model", merged.get(0).description());
    }

    @Test
    void mergedCommandsAreSortedByName() {
        Map<String, CommandInfo> local = new LinkedHashMap<>();
        local.put("/new", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true), "Local new"));
        local.put("/archive", new CommandInfo((a, c) -> CompletableFuture.completedFuture(true),
                "Local archive"));
        SlashCommandInterceptor interceptor = Mockito.mock(SlashCommandInterceptor.class);
        Mockito.when(interceptor.getCommands()).thenReturn(local);

        var merged = AutocompleteManager.mergeCommands(interceptor,
                List.of(new AvailableCommand("Title", "Harness title", null),
                        new AvailableCommand("compact", "Harness compact", null)),
                Set.of(), "");

        assertEquals(List.of("archive", "compact", "new", "title"),
                merged.stream().map(c -> CommandNames.key(c.name())).toList());
    }
}
