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

ADR 002 adopts the checks of the other repositories and leaves their thresholds to a measurement on this code. The
measurements ran on 2026-11-27 on one machine (16 cores, Apple M4 Max, JDK 25.0.5, Gradle 9.9.2), on `main` before the
branches `checkers` and `models` were merged:

* JaCoCo over the tests of `cli`: 90.9% line coverage and 67.3% branch coverage. After `models` was merged, its tests
  cover 96.1% of its lines and 80.7% of its branches, and the largest duplicate stays at 44 tokens.
* PIT over the detectors, the exemptions, the baseline, the mutation adapters, and the Stop guard of `cli`, with the
  tests that do not start a process other than Git, `avoidCallsTo` of `kotlin.jvm.internal`, and the full mutation
  matrix: 566 mutants, 378 killed (67%), 85 without a test, a test strength of 79%, in 67 seconds. A run over all
  classes of `cli` did not finish within 15 minutes, because many mutants make the lexers and parsers loop forever.
* CPD over `src/main` of `cli` and `models`:

  | Limit in tokens | 40  | 45  | 50  |
  | --------------- | --- | --- | --- |
  | Duplicates      | 2   | 0   | 0   |

  The largest duplicate has 44 tokens and is in the syntax of two language adapters.

## Considered Options

* Adopt the numbers of Coffee Kitty: 90% mutation score and test strength, and a duplicate limit of 70 tokens.
* Set each threshold from the measurement on this code, so that the build passes today and fails when the value drops.

## Decision(s)

Each threshold comes from the measurement, rounded down to a multiple of five (the second option), as campus did in
its ADR 082:

* The coverage check in `gradle check` requires 90% line coverage and 65% branch coverage in each subproject.
* PIT fails below a mutation score of 65% or a test strength of 75% (`gradle.properties`). CI runs PIT, and
  `gradle check` does not, as in campus.
* CPD fails at a duplicate of 45 tokens, the lowest multiple of five above today's largest duplicate.

## Consequences

* After `checkers` or `models` is merged, the values are measured again and recorded here, and no threshold is lowered
  below its measurement (`docs/design.md`, Thresholds after a merge).
* A change that lowers line coverage below 90% fails `gradle check`.
