Run NetBeans' Fix Imports on a Java file that is open in the editor: adds imports for unresolved names and removes unused ones, exactly like the editor's Fix Imports menu item (Ctrl+Shift+I).

Pass `filePath` for a specific file, or omit it to run on the editor that currently has focus. If the named file is not open yet, it is opened in a background tab first (without taking focus) and then fixed.

Behavior:
- Temporarily unavailable in break mode: ambiguous imports need a dialog nobody will answer, so the tool refuses instead of stalling.
- Java files only: other file types have no Java source and return an error.
- The call returns once the fix is scheduled; NetBeans runs the analysis in the background (progress in the status line) and may open the import-resolution dialog for ambiguous imports.
- The action edits the file in the editor, so make sure the file is saved (or save afterwards) before building or running tests that depend on the new imports.

Use when:
- Code you wrote or edited references a type without an import
- Unused imports pile up after refactors
- The user asks to "fix imports", "organize imports", or clean up import statements

Examples:
- 'Fix the imports in Foo.java' -> filePath=<absolute path of the open Foo.java>
- 'Clean up imports' -> omit filePath (operates on the focused editor)
