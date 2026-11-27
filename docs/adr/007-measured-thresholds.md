# Which thresholds do the coverage check, the mutation tests, and the duplicate check use?

## Decision Metadata

### Status

Accepted, amended by [ADR-011](011-coverage-and-mutation-minimums.md)

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

ADR 002 takes over the checks of the other repositories and leaves their numbers to a measurement on this code. The
measurements ran on 2026-11-27 on one machine (16 cores, Apple M4 Max, JDK 25.0.5, Gradle 9.9.2), on `main` before the
merge of the branches `checkers` and `models`:

* JaCoCo over the tests of `cli`: 90.9% of the lines and 67.3% of the branches. After the merge of `models`, the tests
  of `models` cover 96.1% of its lines and 80.7% of its branches, and the largest duplicate stays at 44 tokens.
* PIT over the detectors, the exemptions, the baseline, the mutation adapters, and the Stop guard of `cli`, with the
  tests that start no process besides Git, `avoidCallsTo` of `kotlin.jvm.internal`, and the full mutation matrix: 566
  mutants, 378 killed (67%), 85 without a test, a test strength of 79%, and 67 seconds. Over all classes of `cli`, a
  run did not end within 15 minutes, because the lexers and parsers loop forever under many mutants.
* CPD over `src/main` of `cli` and `models`:

  | Limit in tokens | 40  | 45  | 50  |
  | --------------- | --- | --- | --- |
  | Duplicates      | 2   | 0   | 0   |

  The largest duplicate has 44 tokens: the syntax of two language adapters.

## Considered Options

* Take over the numbers of Coffee Kitty: 90% mutation score and test strength, and 70 tokens.
* Set each threshold from the measurement on this code, so that the build passes today and fails when the value drops.

## Decision(s)

Each threshold comes from the measurement, rounded down to a multiple of five (the second option), as campus did in
its ADR 082:

* The coverage check of `gradle check` requires 90% of the lines and 65% of the branches of each subproject.
* PIT fails below a mutation score of 65% or a test strength of 75% (`gradle.properties`). CI runs it, and `gradle
  check` does not, as in campus.
* CPD fails at a duplicate of 45 tokens, the lowest multiple of five above the largest duplicate of today.

## Consequences

* After a merge of `checkers` or `models`, the values are measured again and recorded here, and no threshold is lowered
  below its measurement (`docs/design.md`, Thresholds after a merge).
* A change that lowers the coverage of the lines below 90% fails `gradle check`.
