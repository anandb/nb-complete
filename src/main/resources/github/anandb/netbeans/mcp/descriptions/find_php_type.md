Find a PHP type or function declaration by name and return its fully qualified name, kind, file path and line. It answers "where is App\Services\Billing declared" without grepping, and without confusing a declaration with its call sites.

Call this before search_project or find_file when you know a PHP name: class, interface, trait, enum or function. It covers the project's own sources — vendor/ is already hidden by the file index in Composer projects, and vendor directories are skipped in every project — so composer packages are not indexed; read their files under vendor/ when you need them. The file index must have finished building: the tool says so when it has not, and lists projects it does not know yet under "unindexedProjects".

A plain query matches camel-case initials ("HC" finds HomeController) or the start of the simple name ("billing" finds Billing). kind=camel (default), prefix, exact (simple or fully qualified name) or regexp on the FQN (up to 200 characters). type=all (default), class, interface, trait, enum or function narrows the kind of declaration.

Matching is case-insensitive, as PHP names are. Every match carries "name" (FQN), "type" (class, interface, trait, enum or function), "path" (absolute file), "line" (the declaration line) and "project" (the project's root path). Duplicate simple names in different namespaces are all returned — pick by the FQN. "truncated": true means more than "limit" (default 50, max 200) matched; narrow with kind=exact or type.

Pass projectPath when several projects are open. Methods and properties are not indexed: this finds declarations of types and top-level functions only. It reads project files, never edits them.
