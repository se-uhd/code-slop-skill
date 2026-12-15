# Which mutants does a change have to kill before its pull request?

## Decision Metadata

### Status

Accepted

### Date

2026-12-13

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

Before a pull request, each class that a branch changed had to reach a mutation score of 90%, so PIT mutated every
changed class as a whole. The last local run of this rule took 5.6 hours with 2 threads for 4,380 mutants in 1,014
classes, and 97% of the time went to the mutation analysis. CI also ran PIT over every class each night in 13 shards
([ADR 011](011-coverage-and-mutation-minimums.md)), and for each push over the classes that the push can affect. The
maintainer found this runtime and its cost in runner minutes unacceptable.

## Considered Options

* Keep the minimum per changed class before a pull request and the PIT jobs of CI.
* Run PIT in CI over the mutants on the changed lines of each push, and over every class once a week.
* Run PIT on the machine of the author over the mutants on the changed lines, once before a pull request, and in CI
  over every class once a week.

## Decision(s)

The third option, as the maintainer decided on 2026-12-13. CI costs money, so the check of a change runs on the machine
of its author.

* Over the mutants on the lines that a change adds or modifies, at least 90% must be killed (mutation score), and the
  test strength must be at least 90%. `scripts/pit-lines.sh` measures both with 2 threads, once before the pull
  request, and the check must pass. The base is the merge base with `origin/main`.
* The subproject `pit-lines` holds a PIT plugin, a mutation interceptor of the type `FILTER`, which every subproject
  with PIT loads. The Gradle property `-PpitLines=<file>` turns on its feature `CHANGEDLINES`, which keeps only the
  mutants on the lines that the file lists. Without the property, PIT runs as before.
* The filter maps a mutant to a file by the package of its class and the name of its source file, the form that each
  line of the file of line ranges has, such as `a/b/C.kt 3-5,9`. It fails for a file of the ranges from which no class
  under test was compiled and for a mutant of a class without a source file. A wrong file of line ranges therefore
  fails the run instead of leaving it without mutants, which would pass.
* A change may stay below 90% only when the surviving mutants that keep it there are equivalent and sit in inlined
  Kotlin library code or in class initialization, after the code that they show to be redundant is removed. The pull
  request must list the scores, and each such mutant with its reason.
* `pitest.yml` runs PIT over every class once a week, with the thresholds of `gradle.properties` and the shards of
  ADR 011. The runs for the thresholds stop at the first test that kills a mutant, without the full mutation matrix.
  The PIT jobs of `build.yml` and `release.yml` are removed, and so are the mode `changed` of `scripts/pit-job.sh` and
  the files that the full runs kept only for that mode. The commands of `code-slop mutation`, such as `--targets`,
  stay for the repositories that use them.

## Consequences

* The first run, against 71a1d12c on 2026-12-13 with 2 threads on an Apple M5 Pro with 18 cores, took 4 hours and 45
  minutes for 2,209 mutants on the changed lines of 138 classes. `cli` reached a mutation score of 94.4% and a test
  strength of 95.0% over 2,181 mutants, with 109 surviving and 13 uncovered. The 28 mutants of `detekt`, `models`, and
  `pit-lines` were killed. In `cli`, the coverage stage took 532 seconds and the mutation analysis 4 hours and 35
  minutes for 26,517 test runs, about 1.25 seconds each, because the mutants of the hook and the shell code run tests
  that start Git and `sh`. The last run of the earlier rule had about twice as many mutants and took 18% longer.
* A change can lower the score of a line that it does not change, such as by deleting a test, and a change that only
  deletes lines has no mutant to check. Only the weekly run shows these changes.
* Kotlin gives the code that it inlines from another file line numbers after the end of the file, so the filter never
  counts a mutant of such code as one on a changed line. A class that Kotlin generates for a lambda inlined from a file
  of another package has that file as its source file, so its mutants map to no changed file.
* No CI job checks that the author ran the script, so the review of the pull request must look for its table.
* A release no longer waits for PIT. The newest weekly run on `main` shows whether the classes reach the thresholds.
* PIT counts a mutant as detected when its minion dies. The script does not run PIT again after a lost minion, as
  `scripts/pit-job.sh` does in CI, so such a mutant counts as killed in its table.
