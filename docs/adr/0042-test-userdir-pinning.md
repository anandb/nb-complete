# ADR 0042: Test NetBeans user directory pinning

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `pom.xml` (Surefire/Failsafe), `manager/SessionManager`,
  `contract/SessionStore`

## Context

`Places.getUserDirectory()` is null outside a real IDE. Code that does
`new File(Places.getUserDirectory(), "beanbot")` then silently builds a
**relative** path, and a test run once created a stats database in the
repository root.

The opposite mistake is also dangerous: a test that resolves the real store from
Lookup writes into the developer's production data.

## Decision

- The build pins `-Dnetbeans.user=target/test-userdir` for the test JVM. Keep
  that pin.
- Never let a test reach the production store. Inject a double through
  `SessionManager.setStoreForTest` or the `SessionStore` seam instead of
  resolving the real one from Lookup.

## Alternatives considered

- **Resolve the real store in tests.** Rejected: pollutes production data and
  makes tests order-dependent.
- **Skip the pin.** Rejected: the relative-path bug returns and files land in
  the repository root.
- **Mock `Places`.** Rejected: fragile and does not catch a real path bug in the
  code under test.
- **Use a temporary directory per test.** Insufficient on its own: the IDE
  platform still needs a user directory for its own files, and the pin is what
  supplies it.

## Consequences

- Tests run without an IDE and without touching the developer's profile.
- The pinned directory is under `target/`, so it is cleaned with the build.
- A test that needs a store must inject it; resolving from Lookup is a review
  failure.
- The pin is part of the build contract, not a local convenience; removing it
  reopens the relative-path bug.
