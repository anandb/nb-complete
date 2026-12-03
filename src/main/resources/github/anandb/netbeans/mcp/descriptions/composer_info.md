Read a PHP project's Composer manifest and return the packages it declares, the installed versions from composer.lock, the required PHP version, the PSR-4 namespace map, and the executables in vendor/bin.

Call this FIRST for any PHP question about dependencies, versions, framework packages, namespaces, or which tool to run — instead of reading composer.json or composer.lock yourself, and instead of assuming Maven or Gradle commands. It is one read of two files instead of a guessing loop.

Fields: "project", "name", "php" (the require.php constraint), "lock", "packages" ([{name, constraint, installed, dev}]), "psr4" and "psr4Dev" (namespace to directories), "vendorBin" (executable names). "installed" appears only when composer.lock exists and locks that package; "constraint" is what composer.json declares. "dev": true means require-dev.

Pass "path" when several projects are open or when the project you mean is not the only open one; a blank path works only when exactly one project is open. The path must lie inside an open project.

Use it like this: psr4 maps namespaces to directories relative to the project root ("App\\": ["app/"]), so the file for App\Services\Foo is generally app/Services/Foo.php. vendorBin lists the executables to invoke as vendor/bin/<name> through run_command (for example vendor/bin/phpunit, vendor/bin/phpstan). Do not run composer install or edit composer.json from here; this tool only reads.

Returns status "error" when the path is not a directory, lies outside your open projects, has no readable composer.json, or several projects are open and path is missing.
