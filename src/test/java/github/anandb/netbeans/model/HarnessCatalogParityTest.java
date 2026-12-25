package github.anandb.netbeans.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;


/**
 * Guards the YAML catalog against the definitions it replaced. The expected
 * snapshot was generated from the Java catalog before the conversion; any
 * difference in a field, order, activation or binary lookup fails here.
 */
class HarnessCatalogParityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void yamlCatalogMatchesTheJavaDefinitionSnapshot() throws Exception {
        JsonNode expected;
        try (InputStream in = HarnessCatalogParityTest.class.getResourceAsStream("harness-catalog.expected.json")) {
            expected = MAPPER.readTree(in);
        }
        JsonNode actual = MAPPER.valueToTree(snapshot());
        List<String> diffs = new ArrayList<>();
        diffJson("$", expected, actual, diffs);
        assertTrue(diffs.isEmpty(), () -> "Harness catalog differs from snapshot:\n" + String.join("\n", diffs));
    }

    private static void diffJson(String path, JsonNode expected, JsonNode actual, List<String> diffs) {
        if (expected == null && actual == null) {
            return;
        }
        if (expected == null || actual == null || expected.getNodeType() != actual.getNodeType()) {
            diffs.add(path + ": expected " + expected + " but was " + actual);
            return;
        }
        if (expected.isObject()) {
            Set<String> keys = new TreeSet<>();
            expected.fieldNames().forEachRemaining(keys::add);
            actual.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                String childPath = path + "." + key;
                if (!expected.has(key)) {
                    diffs.add(childPath + ": unexpected field " + actual.get(key));
                } else if (!actual.has(key)) {
                    diffs.add(childPath + ": missing field (expected " + expected.get(key) + ")");
                } else {
                    diffJson(childPath, expected.get(key), actual.get(key), diffs);
                }
            }
            return;
        }
        if (expected.isArray()) {
            int max = Math.max(expected.size(), actual.size());
            for (int i = 0; i < max; i++) {
                String itemPath = path + "[" + i + "]";
                if (i >= expected.size()) {
                    diffs.add(itemPath + ": unexpected element " + actual.get(i));
                } else if (i >= actual.size()) {
                    diffs.add(itemPath + ": missing element (expected " + expected.get(i) + ")");
                } else {
                    diffJson(itemPath, expected.get(i), actual.get(i), diffs);
                }
            }
            return;
        }
        if (!expected.equals(actual)) {
            diffs.add(path + ": expected " + expected + " but was " + actual);
        }
    }

    @Test
    void openCodeV2IsDerivedAndNotListed() {
        assertEquals(true, HarnessCatalog.OPENCODE_V2.requiresMessageQueue());
        assertSame(HarnessCatalog.OPENCODE_V2,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "2.0.20", false));
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "2.4.4", true),
                "an advertising build steers again");
        assertSame(HarnessCatalog.OPENCODE,
                HarnessCatalog.forAgentVersion(HarnessCatalog.OPENCODE, "1.27.0", false));
        assertEquals(false, HarnessCatalog.ALL.contains(HarnessCatalog.OPENCODE_V2));
    }

    private static Map<String, Object> snapshot() throws Exception {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> all = new ArrayList<>();
        for (Harness h : HarnessCatalog.ALL) {
            all.add(fields(h));
        }
        root.put("all", all);
        root.put("unknown", fields(HarnessCatalog.UNKNOWN));

        Map<String, Object> activations = new TreeMap<>();
        for (Harness h : HarnessCatalog.ALL) {
            HarnessCatalog.Activation a = HarnessCatalog.activation(h.id());
            Map<String, String> entry = new TreeMap<>();
            entry.put("command", a.command());
            entry.put("hint", a.hint());
            activations.put(h.id(), entry);
        }
        root.put("activations", activations);

        Map<String, Object> binaryLookups = new TreeMap<>();
        for (Harness h : HarnessCatalog.ALL) {
            for (String name : h.binaryNames()) {
                binaryLookups.put(name, HarnessCatalog.byBinaryName(name).id());
            }
        }
        binaryLookups.put("omp.exe", HarnessCatalog.byBinaryName("omp.exe").id());
        binaryLookups.put("OMP.EXE", HarnessCatalog.byBinaryName("OMP.EXE").id());
        binaryLookups.put("missing-agent", HarnessCatalog.byBinaryName("missing-agent").id());
        root.put("binaryLookups", binaryLookups);

        root.put("sortedIds", HarnessCatalog.sortedByName().stream().map(Harness::id).toList());
        return root;
    }

    private static Map<String, Object> fields(Harness h) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        for (RecordComponent rc : Harness.class.getRecordComponents()) {
            Field f = Harness.class.getDeclaredField(rc.getName());
            f.setAccessible(true);
            m.put(rc.getName(), f.get(h));
        }
        return m;
    }
}
