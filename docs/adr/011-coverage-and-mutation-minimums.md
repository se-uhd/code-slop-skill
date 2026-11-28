# Which minimums do the coverage check and the mutation tests require?

## Decision Metadata

### Status

Accepted

### Date

2026-11-28

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

ADR 007 set each threshold from a measurement on the code of that day, rounded down: 90% of the lines and 65% of the
branches, and PIT at 65% mutation score and 75% test strength over a part of the classes of `cli`. Coffee Kitty and
campus-coffee-consumption, which use code-slop, require more of their own code: 90% of the lines, 80% of the
branches, a covered line in every function, and PIT at 90% mutation score and 90% test strength over every class. A
tool that checks the tests of these repositories should meet their minimums.

The tests that come with this decision reach these minimums. The measurements ran on 2026-11-27 on one machine (16
cores, Apple M4 Max, JDK 25.0.5, Gradle 9.9.2), while builds of other repositories ran on it:

* JaCoCo: `cli` covers 99.2% of its lines and 90.7% of its branches, `detekt` 100% and 90.4%, and `models` 99.3% and
  91.8%. Every function has a covered line, except the methods that the compiler generates for default arguments and
  lambdas, which have no line of their own in the source.
* PIT over every class of `detekt`: 163 mutants, 95% killed, a test strength of 96%.
* PIT over every class of `models`, without `GuideTest`, which compiles its examples with the classpath of Gradle that
  the minions of PIT lack: 680 mutants, 623 killed (92%), 12 without a test, a test strength of 93%, and 178 seconds.
* PIT over every class of `cli`, with 16 threads: 3388 mutants, 3140 killed (93%), 37 without a test, a test strength
  of 94%, and 3517 seconds. A mutant that makes a lexer or a parser loop forever ends at the timeout and counts as
  killed (ADR 007). The packages differ:

  | Packages | Mutants | Score | Test strength |
  | --- | --- | --- | --- |
  | `checks` | 1009 | 92.2% | 93.4% |
  | `tests`, `lang` | 1064 | 93.6% | 94.9% |
  | `catalog`, `hook`, `mutation`, `config` | 775 | 92.3% | 93.2% |
  | the other packages | 540 | 92.4% | 92.8% |

  Alone, `catalog` reaches 86.1%, `vendor` 88.6%, and `lang` 89.4%. Most of the 35 surviving mutants of `catalog` and
  the 30 of `vendor` negate a condition of the catalog check or of the check of the copies, so a test of that case is
  missing. Most of the 33 of `lang` move an offset or the bound of a loop of a lexer by one.

A run of PIT over all of `cli` takes about an hour on this machine, and a runner of GitHub Actions has 4 cores.

## Considered Options

* Keep the thresholds of ADR 007.
* Take over the minimums of Coffee Kitty and campus, with one run of PIT per subproject in CI.
* Take over the minimums of Coffee Kitty and campus, and split the classes of `cli` into parallel jobs of CI, each with
  the thresholds of `gradle.properties`.
* Take over the minimums, and leave the slow classes out of PIT.

## Decision(s)

The third option. The coverage check of `gradle check` requires 90% of the lines, 80% of the branches, and a covered
line in every function of each subproject. PIT fails below a mutation score of 90% or a test strength of 90%
(`gradle.properties`). CI runs PIT in six jobs, as `.github/workflows/pitest.yml` lists them: one for `detekt` and
`models`, and five for the packages of `cli`, which are `checks`, `tests`, `lang`, the group of `catalog`, `hook`,
`mutation`, and `config`, and the other packages. The table above measured `tests` and `lang` together, and the workflow
runs them in jobs of their own. Each job applies the thresholds to its own classes, which is at least as strict as one
run with them over all of `cli`. The last job takes every class that the other jobs leave out (`-PpitExcluded`), so a
new package runs there without a change of the workflow, and a package missing from a list runs twice instead of not at
all.

Each night and before a release, every job runs PIT over all of its classes. The night keeps the report of each job,
without the full mutation matrix. The build of a change runs PIT only over the classes whose score or test strength the
change since that report can lower, as `mutation --tool pit --targets` chooses them and `docs/mutation-testing.md`
describes. These classes have to meet the thresholds. Without the report, after a change that no class explains, such as
a resource or a build file, or with a report that the choice cannot trust, the job runs over all of its classes.

A change uses only a report that a full run on `main` wrote: GitHub restores a cache of the merge ref of a pull request
before one of `main`, and the pull request can write caches of its merge ref. A pull request that changes a workflow, a
script that it runs, or the code of the choice shows that in its diff, which this decision leaves to the review. PIT
allows a test 3 times its normal time plus 4 seconds, and a job runs PIT again after a minion died, so that a busy
machine does not count a surviving mutant as detected. With a test that runs 2.5 times as long with each mutant, the old
settings counted 2 surviving mutants as detected, and the new ones did not (`docs/mutation-testing.md`).

Leaving classes out would hide the code with the most mutants that survive or time out, such as the lexers.

## Consequences

* `gradle pitest` still runs every class of each subproject in one task, as the steps of a release require
  (docs/release.md).
* A change that lowers a group of packages below 90% fails its job, even when all of `cli` stays above 90%.
* A package that grows large or slow gets a job of its own, and the table above records the groups.
* A change of a main class that changes what a test reaches in another class, a change of a helper in a test class that
  other tests call, and a test that reaches a mutant without a test only through another class lower the score of an
  unchanged class only in the run of the night (`docs/mutation-testing.md`, Gaps).
* A pull request downloads the tools of mise in each job, and each job of PIT makes two calls of the REST API. A mutant
  that makes a fast test loop forever takes about 4 seconds instead of 2 before it counts as timed out.
* The values of ADR 007 no longer apply. After a merge, the values are measured again and recorded here, and no
  threshold is lowered (`docs/design.md`, Thresholds after a merge).
