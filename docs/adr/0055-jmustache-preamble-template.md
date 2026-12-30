# ADR 0055: JMustache evaluation for the Markdown preamble template

- **Status:** Accepted
- **Date:** 2026-12-30
- **Deciders:** Anand Balasubramanian
- **Related:** `support/PreambleTemplateRenderer`, `support/PreambleTemplateStore`,
  `support/preamble.md`

## Context

The startup preamble template is a single Markdown file in the NetBeans userdir.
Its conditional blocks were invented HTML comments (`<!-- harness = "claude" -->`,
`<!-- has(x) -->`, `variable contains "value"`), parsed by hand-written Java in
`PreambleTemplateRenderer`. Two replacements were considered before the feature
releases:

- **AsciiDoc with AsciidoctorJ.** The pure-Java `asciidoctorj-java` artifact exists
  only as `4.0.0-SNAPSHOT` in the snapshot repository; Maven Central releases stop
  at the JRuby-based 3.1.0 line. A shipped plugin cannot depend on a mutable
  snapshot, and the JRuby runtime is too heavy for a NetBeans plugin evaluated
  once per IDE run.
- **A hand-written AsciiDoc preprocessor.** Correct but ~250 lines of parser to
  maintain for a fixed, tiny directive grammar.

## Decision

- Evaluate the Markdown template with **JMustache** (`com.samskivert:jmustache`
  1.17, zero dependencies, ~85 KB), compiled with HTML escaping disabled,
  `strictSections`, and empty-string-is-false, so a section on a variable is
  true exactly when the variable is non-blank.
- Equality is expressed with derived boolean sections computed by a static
  pre-scan: `{{#harness_claude}}`, `{{#wsl_hosted}}`, `{{#platform_linux}}`
  (and `{{^…}}` inversions). The pre-scan also rejects unknown variable names
  in every branch, including excluded ones, and rejects partial tags.
- Partials are refused twice: by the pre-scan and by a template loader that
  always throws. No file inclusion, no environment access, no lambdas are
  supplied in the context map (strings and booleans only).
- The `contains` operator is dropped: Mustache has no comparison operators,
  and it was unused in the bundled template. The feature is unreleased, so
  the syntax change is a clean break with no dual-format support.
- The template stays **Markdown** (`preamble.md`, `#` headings, `---` chunk
  separator), emitted unchanged apart from conditional inclusion and variable
  substitution. AsciiDoc is not used anywhere in this path.

## Consequences

- `PreambleTemplateRenderer` shrinks to a thin JMustache wrapper plus the
  pre-scan and blank-line cleanup; the public API is unchanged.
- Template authors learn Mustache derived-section names instead of native
  AsciiDoc conditionals; the catalog-id guard test validates `harness_*`
  section names against `HarnessCatalog`.
- If `asciidoctorj-java` 4.0.0 releases later, evaluation can be swapped
  behind the same renderer API without template or caller changes, except
  for the section syntax itself.
