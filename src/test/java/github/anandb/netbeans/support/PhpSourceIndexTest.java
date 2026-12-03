package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
        String root = temp.toFile().getAbsolutePath();

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build(root,
                List.of(billing.toFile(), helper.toFile(), template.toFile(), readme.toFile()));

        assertEquals(List.of(
                new PhpSourceIndex.Type("App\\Services\\Billing", PhpSourceParser.Kind.CLASS,
                        billing.toFile().getAbsolutePath(), 4, root),
                new PhpSourceIndex.Type("App\\helper", PhpSourceParser.Kind.FUNCTION,
                        helper.toFile().getAbsolutePath(), 3, root),
                new PhpSourceIndex.Type("InBlade", PhpSourceParser.Kind.CLASS,
                        template.toFile().getAbsolutePath(), 2, root)),
                types);
    }

    @Test
    void skipsNullMissingAndUppercaseExtensionEntries(@TempDir Path temp) throws IOException {
        Path upper = write(temp, "app/Legacy.PHP", "<?php\nclass Legacy {}\n");

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build(temp.toFile().getAbsolutePath(),
                Arrays.asList(null, temp.resolve("missing.php").toFile(), upper.toFile()));

        assertEquals(1, types.size());
        assertEquals("Legacy", types.get(0).name());
        assertTrue(PhpSourceIndex.build(temp.toFile().getAbsolutePath(), List.of()).isEmpty());
    }

    @Test
    void vendorCodeIsNeverIndexed(@TempDir Path temp) throws IOException {
        Path composer = write(temp, "vendor/composer/installed.php", "<?php\nclass Installed {}\n");
        Path dependency = write(temp, "vendor/laravel/framework/src/Illuminate/Support/Arr.php",
                "<?php\nnamespace Illuminate\\Support;\nclass Arr {}\n");
        Path nested = write(temp, "app/vendor-ish/Keep.php", "<?php\nclass Keep {}\n");

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build(temp.toFile().getAbsolutePath(),
                List.of(composer.toFile(), dependency.toFile(), nested.toFile()));

        assertEquals(List.of("Keep"), types.stream().map(PhpSourceIndex.Type::name).toList(),
                "only a directory literally named vendor is skipped");
    }

    @Test
    void anEditedFileIsReparsedAndAnUnchangedOneIsNot(@TempDir Path temp) throws IOException {
        Path file = write(temp, "src/Thing.php", "<?php\nclass Thing {}\n");
        String root = temp.toFile().getAbsolutePath();

        assertEquals(1, PhpSourceIndex.build(root, List.of(file.toFile())).size());
        assertEquals(1, PhpSourceIndex.build(root, List.of(file.toFile())).size(),
                "the second build reuses the cached parse");

        Files.writeString(file, "<?php\nclass Thing {}\nclass Extra {}\n");

        List<PhpSourceIndex.Type> types = PhpSourceIndex.build(root, List.of(file.toFile()));
        assertEquals(2, types.size(), "the edit invalidated the cached parse");
    }

    private static Path write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }
}
