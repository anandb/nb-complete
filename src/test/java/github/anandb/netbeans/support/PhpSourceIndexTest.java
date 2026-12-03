package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PhpSourceIndexTest {

    @Test
    void indexesPhpFilesAndSkipsEverythingElse(@TempDir Path temp) throws IOException {
        Path billing = write(temp, "app/Services/Billing.php",
                "<?php\nnamespace App\\Services;\n\nclass Billing {}\n");
        Path helper = write(temp, "app/helpers.php", "<?php\nnamespace App;\nfunction helper() {}\n");
        Path template = write(temp, "resources/views/home.blade.php", "<?php\nclass InBlade {}\n");
        Path readme = write(temp, "README.md", "class NotPhp {}");

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build("shop",
                List.of(billing.toFile(), helper.toFile(), template.toFile(), readme.toFile()));

        assertEquals(List.of(
                new PhpSourceIndex.Type("App\\Services\\Billing", PhpSourceParser.Kind.CLASS,
                        billing.toFile().getAbsolutePath(), 4, "shop"),
                new PhpSourceIndex.Type("App\\helper", PhpSourceParser.Kind.FUNCTION,
                        helper.toFile().getAbsolutePath(), 3, "shop"),
                new PhpSourceIndex.Type("InBlade", PhpSourceParser.Kind.CLASS,
                        template.toFile().getAbsolutePath(), 2, "shop")),
                types);
    }

    @Test
    void skipsNullMissingAndUppercaseExtensionEntries(@TempDir Path temp) throws IOException {
        Path upper = write(temp, "app/Legacy.PHP", "<?php\nclass Legacy {}\n");

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build("shop",
                java.util.Arrays.asList(null, temp.resolve("missing.php").toFile(), upper.toFile()));

        assertEquals(1, types.size());
        assertEquals("Legacy", types.get(0).name());
        assertTrue(PhpSourceIndex.build("shop", List.of()).isEmpty());
    }

    private static Path write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }
}
