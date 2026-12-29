# Which rules for tests does a reviewer judge instead of a detector?

## Decision Metadata

### Status

Accepted

### Date

2026-12-29

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.6 (implementation)

## Context

Some checks of `scan-tests` needed much code or gave few useful findings. The check of system tests followed each
checked value through the functions and the types of a Kotlin repository, to see whether it came from a request or
from a component of the application. The check of integration tests used the same code to find the level of a test. A
reader for programs in jq served two checks of Bats tests. The other checks reported a repeated mock of the timers in
`node:test`, a test that JUnit does not run, and an assertion that compares prose.

## Considered Options

* Keep the detectors, and extend them for each form that they miss.
* Leave each of these checks to a reviewer.
* Leave a check to a tool that decides it, keep a detector where names in one file decide the case, and leave the rest
  to a reviewer.

## Decision(s)

The last option. The detectors cannot decide the question of the reviewer in three of the checks: whether a request
could show a result, whether a timer outlives its test, and whether a document defines a text. The second option would
also give up two checks that need no reviewer, and [ADR 014](014-timeless-documentation.md) lets a judge decide only
what no tool decides.

* A reviewer judges both variations of `back-door-manipulation`, `order-dependent-test`, compared prose, an expected
  value that a jq module of the production code computes, and a jq expression that a test compares with itself.
* JUnit reports a test that it does not run. The profile `kotlin/junit5` names the setting
  `junit.platform.discovery.issue.severity.critical` as a tool ([ADR 022](022-tools-that-the-profiles-name.md)). With
  the value `INFO`, a run with JUnit 5.13 or later fails on a private test function, on one that returns a value, and
  on a test in an inner class without `@Nested`.
* A detector reports an integration test that mocks the class in its own name. It reads only the names in one file,
  among them the name of the superclass.
* `Weakening` counts the places where a system test gets a component of the application or a database, such as a field
  with `@Autowired` that holds no client for requests. It also counts the calls on a name that ends in `Service` or
  `Repository`, because a base class often injects the component. A file name that ends in `SystemTest` or a folder
  such as `systemtest` or `tests/system` marks a system test. A package `system` marks none, because production code
  can have a package of this name too. When a change adds such a place, the comparison reports `new-back-door`, and
  the output advises to have a subagent judge it ([ADR 034](034-changes-that-weaken-tests.md)). Without this finding,
  only a review would find the change, and a review is optional.

## Consequences

* A build no longer fails on these smells, apart from the tests that JUnit does not run and the mocks in integration
  tests.
* A repository without the setting of JUnit gets no finding for a test that JUnit does not run. `suggest-tools` names
  the setting there.
* A change that adds one test file and deletes another gives no finding `new-back-door` for the added one, because a
  renamed test file looks the same.
* The finding `new-back-door` also appears when the system test needs the component. The doc comment of the test then
  gives the reason with the word gray-box.
* It also appears for a call that only prepares the state or waits for a state. The rule exempts both, so the advice
  asks to keep such a call.
* On 2026-12-29, `scan-tests` of 2026-12_rev7 read thirteen repositories as they were before they used code-slop. The
  check of system tests gave 92 findings, all in one repository. The mocks of the timers gave 6, all in one file, and
  the prose 500 warnings. The other checks gave none.
* In the last 300 commits of the repository with system tests, 20 commits give the finding `new-back-door`. The check
  of 2026-12_rev7 has a new finding in 12 commits, and one of them only moves a test to a new file.
* The finding `new-back-door` appears in 10 of the other 11 commits. In 2 of the 10, it names only another file of the
  commit, so the advice asks to read every changed system test.
* The comparison adds up the injected components and the calls. A change that replaces calls with requests and adds a
  component therefore gives no finding when the sum does not rise.
* On the same day, a subagent judged a sample of these findings. Of 16 findings in system tests, 3 were useful, and of
  16 findings on prose, 2 were useful and 5 wrong.
