package github.anandb.netbeans.manager;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.SessionConfigOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadedSessionRegistryTest {

    private final AtomicLong generation = new AtomicLong(1);
    private final LoadedSessionRegistry registry = new LoadedSessionRegistry(generation::get);

    @Test
    void tracksLoadedAndMostRecentSessionsWithinGeneration() {
        registry.markLoaded("s1");
        registry.markLoaded("s2");

        assertTrue(registry.isLoaded("s1"));
        assertTrue(registry.isLoaded("s2"));
        assertFalse(registry.isMostRecent("s1"));
        assertTrue(registry.isMostRecent("s2"));

        registry.forget("s2");
        assertFalse(registry.isLoaded("s2"));
        assertNull(registry.cachedOptions("s2"));
    }

    @Test
    void generationChangeInvalidatesLoadedStateAndOptions() {
        registry.markLoaded("s1");
        registry.rememberOptions("s1", List.of(option("model", "gpt-4")), true);

        generation.set(2);

        assertFalse(registry.isLoaded("s1"));
        assertFalse(registry.isMostRecent("s1"));
        assertNull(registry.cachedOptions("s1"));
        assertTrue(registry.clearIfGenerationChanged());
        assertFalse(registry.clearIfGenerationChanged());
    }

    @Test
    void updatesExactOptionAndMergesLiveConfigUpdate() {
        registry.markLoaded("s1");
        registry.rememberOptions("s1", List.of(
                option("model", "gpt-4"),
                option("temperature", "0.2")), true);

        registry.updateOptionValue("s1", "model", "model", "gpt-5");

        SessionConfigOption model = registry.cachedOptions("s1").options().get(0);
        SessionConfigOption temperature = registry.cachedOptions("s1").options().get(1);
        assertEquals("gpt-5", model.currentValue());
        assertEquals("0.2", temperature.currentValue());

        registry.mergeOptions("s1", List.of(option("temperature", "0.5"), option("mode", "plan")));
        assertEquals("gpt-5", registry.cachedOptions("s1").options().get(0).currentValue());
        assertEquals("0.5", registry.cachedOptions("s1").options().get(1).currentValue());
        assertEquals("plan", registry.cachedOptions("s1").options().get(2).currentValue());
    }

    @Test
    void provisionalSessionsAreConsumedAndCleared() {
        registry.markLoaded("s1");
        registry.markProvisional("s1");

        assertTrue(registry.consumeProvisional("s1"));
        assertFalse(registry.consumeProvisional("s1"));

        registry.markProvisional("s2");
        registry.clearProvisional("s2");
        assertFalse(registry.consumeProvisional("s2"));
    }

    private static SessionConfigOption option(String id, String value) {
        return new SessionConfigOption(id, id, null, id, "select", value, null);
    }
}
