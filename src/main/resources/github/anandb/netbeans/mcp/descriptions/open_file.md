Open a file in the IDE editor, optionally at a specific line, so the user sees it in NetBeans. Only works for files within the current project (files outside the project are rejected).

When the user says "open X" — "open the pom", "open Foo.java", "open the config" — call this tool to show the file in the IDE. Do not just read the file and quote its contents in chat; the user asked to see it in the editor.

If the user names a file without an absolute path, resolve it first:
- `find_file` locates any file by name and returns the absolute "path"
- `find_java_type` resolves a class, interface, enum, record or annotation
- then pass that "path" here

Two modes, picked with the "focus" argument:

- focus=true - takes the user there: the editor is activated and focused. Use this whenever the USER asked to open or see a location ("open X", "open the file at line X", "show me where X happens", "take me to line 42", "jump to the error").
- focus=false (default) - background navigation. The editor opens at that line, but focus is not taken, so the user keeps working where they are. Use this for every navigation YOU initiate while reading, searching, or writing files. It opens a tab; never use it to get the user's attention.

Use when the user wants to:
- Open a file in the IDE ("open X", "open the file")
- Navigate to a specific location in the code
- See where something is defined or used
- Jump to an error, warning, or referenced location
- Explore code structure visually

More trigger phrases for focus=true:
- "Where is this defined?" / "Where is this implemented?" / "Where is this called?"
- "Find all references to..." / "Where else is this used?"
- "Show me the code for..." / "Show me the implementation of..."
- "Where is this bug occurring?" / "Show me where this is handled" / "Find the code responsible for..."

Behavior:
- Open the relevant file in the editor at the requested line (or line 1 when none was given).
- Focus the cursor on the corresponding code location.
- If multiple locations are relevant, navigate to the most relevant match.
- Do not activate focus=true for general code explanations or modification requests.

Examples:
- 'Open Foo.java' -> find_file('Foo.java') first, then filePath=<returned path>, focus=true
- 'Open pom.xml at line 15' -> filePath='.../pom.xml', line=15, focus=true
- 'Show me the login method in AuthController' -> filePath='.../AuthController.java', line=42, focus=true
- 'Where is ProcessManager used?' -> nb_open_file at each call site, focus=false
