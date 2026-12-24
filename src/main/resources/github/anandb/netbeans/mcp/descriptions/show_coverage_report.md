Opens NetBeans' Code Coverage report window (`Code Coverage -> Show Report`) for an open project and refreshes its coverage results and editor highlights. This is a UI action for the user: it does not run builds or tests, and it does not return coverage percentages or file metrics to the model.

When to use:
- After a build or test run finishes with code coverage enabled (for example Maven with JaCoCo `jacoco.xml` or Cobertura `coverage.xml`, Gradle with JaCoCo `.exec`, PHP Clover XML from PHPUnit, Codeception, atoum, or Nette Tester, or JavaScript/HTML5 Karma Clover XML): do not call this tool automatically. Ask the user in chat if they want to open the NetBeans Code Coverage report, then call it if they confirm.
- When the user explicitly asks to open or view the code coverage report in NetBeans: call this tool directly.

Omit `path` when a single project is open or the active session directory identifies the project. When multiple projects are open, pass an absolute project root (or file inside it); use `list_projects` to discover open project paths.

Returns `status: "ok"` with the resolved project display name and path once the report window is opened, or `status: "error"` when no matching open project is found, multiple open projects make the target ambiguous, or the project has no NetBeans Code Coverage provider.
