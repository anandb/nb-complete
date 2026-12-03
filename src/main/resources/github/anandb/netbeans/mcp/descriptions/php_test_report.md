Turn a PHPUnit JUnit XML report into a compact summary: totals plus each failing test with its assertion message and the first part of its trace. Use it instead of reading the XML file, and instead of reading hundreds of lines of PHPUnit console output.

The loop it exists for:
1. Run the suite through run_command with a report file: vendor/bin/phpunit --log-junit build/junit.xml (add --filter or a path when you only need part of the suite).
2. Call this tool with path="build/junit.xml". A relative path resolves against the session's working directory — the directory run_command executed in — so it matches where the report was written. An absolute path works too, but must stay inside an open project; when several projects are open, pass an absolute path.
3. Read "failing": each entry has the test name (Class::method), the exception type, the assertion message, the file and line from the report, and the start of the stack trace. Fix the cause in the source file, not the test, unless the test states the intended behaviour.
4. Rerun and call this tool again.

Counts: "tests", "failures" (assertion failures), "errors" (exceptions and fatal errors), "skipped", "time" in seconds. "failingCount" is the total and "truncated": true means "failing" lists only the first "limit" entries (default 20, max 100) — narrow with --filter rather than raising the limit.

Returns status "error" when the path is missing, outside the open projects, ambiguous (relative path with several projects open), larger than the 20 MB report cap, not a file, not yet valid XML (a run that is still writing), or not a JUnit XML report (for example the console output redirected to a file, which is not XML).
