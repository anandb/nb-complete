package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComposerManifestTest {

    @Test
    void readsDeclaredPackagesAndInstalledVersions(@TempDir Path temp) throws IOException {
        writeManifest(temp, """
                {
                  "name": "acme/shop",
                  "require": {
                    "php": "^8.2",
                    "laravel/framework": "^10.0",
                    "ext-mbstring": "*"
                  },
                  "require-dev": {
                    "phpunit/phpunit": "^10.5"
                  }
                }
                """);
        writeLock(temp, """
                {
                  "packages": [{"name": "laravel/framework", "version": "v10.48.2"}],
                  "packages-dev": [{"name": "phpunit/phpunit", "version": "10.5.20"}]
                }
                """);

        ComposerManifest manifest = ComposerManifest.read(temp.toFile()).orElseThrow();

        assertEquals("acme/shop", manifest.name());
        assertEquals("^8.2", manifest.phpConstraint());
        assertTrue(manifest.lockPresent());
        assertEquals(List.of("ext-mbstring", "laravel/framework", "phpunit/phpunit"),
                manifest.packages().stream().map(ComposerManifest.Package::name).toList());

        ComposerManifest.Package laravel = declaredPackage(manifest, "laravel/framework");
        assertEquals("^10.0", laravel.constraint());
        assertEquals("v10.48.2", laravel.installed());
        assertFalse(laravel.dev());

        ComposerManifest.Package phpunit = declaredPackage(manifest, "phpunit/phpunit");
        assertEquals("10.5.20", phpunit.installed());
        assertTrue(phpunit.dev(), "require-dev packages are dev");

        assertNull(declaredPackage(manifest, "ext-mbstring").installed(),
                "an extension has no installed version");
    }

    @Test
    void readsPsr4MapsInStringAndArrayForm(@TempDir Path temp) throws IOException {
        writeManifest(temp, """
                {
                  "autoload": {
                    "psr-4": {
                      "App\\\\": "app/",
                      "Database\\\\Factories\\\\": ["database/factories/", "database/seeders/"]
                    }
                  },
                  "autoload-dev": {
                    "psr-4": {"Tests\\\\": "tests/"}
                  }
                }
                """);

        ComposerManifest manifest = ComposerManifest.read(temp.toFile()).orElseThrow();

        assertEquals(Map.of(
                "App\\", List.of("app/"),
                "Database\\Factories\\", List.of("database/factories/", "database/seeders/")),
                manifest.psr4());
        assertEquals(Map.of("Tests\\", List.of("tests/")), manifest.psr4Dev());
    }

    @Test
    void listsVendorBinOncePerToolIncludingWindowsLaunchers(@TempDir Path temp) throws IOException {
        writeManifest(temp, "{}");
        writeFile(temp, "vendor/bin/phpunit");
        writeFile(temp, "vendor/bin/phpunit.bat");
        writeFile(temp, "vendor/bin/phpstan");
        writeFile(temp, "vendor/bin/.gitignore");

        ComposerManifest manifest = ComposerManifest.read(temp.toFile()).orElseThrow();

        assertEquals(List.of("phpstan", "phpunit"), manifest.vendorBin());
    }

    @Test
    void withoutALockTheDeclaredConstraintStandsAlone(@TempDir Path temp) throws IOException {
        writeManifest(temp, """
                {"require": {"monolog/monolog": "^3.0"}}
                """);

        ComposerManifest manifest = ComposerManifest.read(temp.toFile()).orElseThrow();

        assertFalse(manifest.lockPresent());
        assertEquals("", manifest.phpConstraint());
        assertEquals("", manifest.name());
        assertNull(declaredPackage(manifest, "monolog/monolog").installed());
        assertFalse(declaredPackage(manifest, "monolog/monolog").dev());
    }

    @Test
    void malformedManifestIsEmptyInsteadOfFailing(@TempDir Path temp) throws IOException {
        writeManifest(temp, "{ not json");

        assertEquals(Optional.empty(), ComposerManifest.read(temp.toFile()));
    }

    @Test
    void malformedLockKeepsTheDeclaredPackageData(@TempDir Path temp) throws IOException {
        writeManifest(temp, """
                {"require": {"monolog/monolog": "^3.0"}}
                """);
        writeFile(temp, ComposerManifest.LOCK_NAME);

        ComposerManifest manifest = ComposerManifest.read(temp.toFile()).orElseThrow();

        assertFalse(manifest.lockPresent());
        assertEquals("^3.0", declaredPackage(manifest, "monolog/monolog").constraint());
        assertNull(declaredPackage(manifest, "monolog/monolog").installed());
    }

    @Test
    void missingManifestOrADirectoryNamedLikeOneIsNotAProject(@TempDir Path temp) throws IOException {
        assertTrue(ComposerManifest.read(temp.toFile()).isEmpty());
        assertFalse(ComposerManifest.isComposerProject(temp.toFile()));

        Files.createDirectories(temp.resolve(ComposerManifest.MANIFEST_NAME));

        assertTrue(ComposerManifest.read(temp.toFile()).isEmpty());
        assertFalse(ComposerManifest.isComposerProject(temp.toFile()));
    }

    @Test
    void nullRootIsNotAProject() {
        assertFalse(ComposerManifest.isComposerProject(null));
        assertTrue(ComposerManifest.read(null).isEmpty());
    }

    private static ComposerManifest.Package declaredPackage(ComposerManifest manifest, String name) {
        return manifest.packages().stream()
                .filter(pkg -> pkg.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing package " + name));
    }

    private static void writeManifest(Path temp, String json) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.MANIFEST_NAME), json);
    }

    private static void writeLock(Path temp, String json) throws IOException {
        Files.writeString(temp.resolve(ComposerManifest.LOCK_NAME), json);
    }

    private static void writeFile(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "#!/bin/sh\n");
    }
}
