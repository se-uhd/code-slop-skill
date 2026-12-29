# Which mutants does a change have to kill before its pull request?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

CI runs PIT over every class once a week ([ADR 007](007-coverage-and-mutation-minimums.md)), which takes hours. A change
still needs a check of its mutants before it merges, because the weekly run shows a fall of the mutation score only
after the merge.

## Considered Options

* PIT over every class that a change touches, on the machine of its author before the pull request.
* PIT in CI over the mutants on the changed lines of each push or pull request.
* PIT on the machine of the author over the mutants on the changed lines, once before a pull request.

## Decision(s)

The third option, as the maintainer decided. The check of a change runs on the machine of its author, because the
maintainer needs its result before the push, and a CI job gives a result only after the push. The price of CI does not
decide this, since GitHub runs the standard runners of a public repository
[for free](https://docs.github.com/en/billing/concepts/product-billing/github-actions). The weekly run finds a surviving
mutant that this check missed, up to a week later. A check of whole classes would also analyze the mutants on the lines
that the change does not touch, which the weekly run covers.

* Over the mutants on the lines that a change adds or modifies, at least 90% must be killed (mutation score), and the
  test strength must be at least 90%. `scripts/check-mutation-score.sh` measures both once before the pull request,
  and the check must pass. The base is the merge base with `origin/main`. The threads of the script, its results of
  the run before, and its rerun of the mutants that timed out or whose minion ended with an error are in
  [ADR 024](024-reuse-of-results-in-check-mutation-score.md).
* The subproject `pitest-changed-lines-plugin` holds a PIT plugin, a mutation interceptor of the type `FILTER`, which
  every subproject with PIT has on the classpath of PIT. The Gradle property `-PpitestLines=<file>` turns on its
  feature `CHANGEDLINES`, which keeps only the mutants on the lines that the file lists. The property also makes the
  file an input of the task, so that the build cache does not return the result of other ranges, and it lets a change
  of a comment alone pass without a mutant.
* The filter maps a mutant to a file by the package of its class and the name of its source file, the form of each
  line of the file of line ranges, such as `a/b/C.kt 3-5,9`. It fails for a file of the ranges from which no class
  under test was compiled and for a mutant of a class without a source file. A wrong file of line ranges therefore
  fails the run instead of leaving it without mutants, which would pass.
* A change may stay below 90% only when the surviving mutants that keep it there are equivalent and sit in inlined
  Kotlin library code or in class initialization, after the code that they show to be redundant is removed. The pull
  request must list the scores, and each such mutant with its reason.
* The runs of merged branches count as the run of the branch that they merge into when they cover each of its changed
  lines, and its pull request lists each of them. The run of a branch covers its lines in a merge when the other
  merged branches change none of these lines, none of the tests or test data that cover them, and none of the code
  that they call, and when the merge resolves no conflict in a Kotlin file. A run of the merged head would analyze the
  same mutants again. On 2026-12-21, a run over 143 changed lines with 578 mutants took 71 minutes with 9 threads.
* `.github/workflows/run-pitest.yml` runs PIT over every class once a week in the six jobs of ADR 007, with the
  thresholds of `gradle.properties`. These runs stop at the first test that kills a mutant, and
  `-PpitestFullMatrix=true` runs every covering test for the summary of `summarize-mutants`.

## Consequences

* A change can lower the score of a line that it does not change, such as by deleting a test, and a change that only
  deletes lines has no mutant to check. Only the weekly run shows these changes.
* Kotlin gives the code that it inlines from another file line numbers after the end of the file, so the filter never
  counts a mutant of such code as one on a changed line. A class that Kotlin generates for a lambda inlined from a file
  of another package has that file as its source file, so its mutants map to no changed file.
* No CI job checks that the author ran the script, so the reviewer of the pull request must look for its table.
* A release runs no PIT, and the newest weekly run on `main` must have passed before it.
