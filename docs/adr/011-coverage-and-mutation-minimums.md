# Which minimums do the coverage check and the mutation tests require?

## Decision Metadata

### Status

Accepted

### Date

2026-11-29

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

ADR 007 set each threshold from a measurement on the code of that day, rounded down: 90% of the lines and 65% of the
branches, and PIT at 65% mutation score and 75% test strength over a part of the classes of `cli`. Coffee Kitty and
campus-coffee-consumption, which use code-slop, require more of their own code: 90% of the lines, 80% of the
branches, a covered line in every function, and PIT at 90% mutation score and 90% test strength over every class. A
tool that checks the tests of these repositories should meet their minimums.

JaCoCo on 2026-11-29 over the code of c6c94bc: `cli` covers 99.6% of its lines and 90.3% of its branches, `detekt` 100%
and 90.8%, `models` 99.3% and 91.8%, and every function but those that Kotlin generates has a covered line.

PIT ran over every class on 2026-11-28 at c6c94bc, in the six jobs of `.github/workflows/pitest.yml` with
`scripts/pit-job.sh full`, on one machine (16 cores, Apple M4 Max, JDK 25.0.5, Gradle 9.9.2). Two lanes of three jobs
ran at the same time, each in a worktree of its own with 6 threads of PIT, while other builds ran. The load average
was 5 at the start and 15 to 28 during the runs. The mutation score divides the detected mutants by all mutants, and
the test strength by the mutants with a test. PIT counts a mutant as detected when a test kills it, when it times out,
and when its minion dies (`RUN_ERROR`, `MEMORY_ERROR`), and the strict count takes only the killed ones:

| Job | Mutants | Score | Test strength | Strict score | Strict test strength | Timed out | Errors | Time |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| cli tests | 3035 | 91.7% | 93.0% | 91.1% | 92.3% | 19 | 0 | 6205 s |
| cli lang | 1538 | 92.7% | 94.3% | 84.8% | 86.2% | 122 | 0 | 10329 s |
| cli checks | 1369 | 92.2% | 93.3% | 91.7% | 92.8% | 7 | 0 | 2224 s |
| cli catalog, hook, mutation, and config | 2053 | 94.7% | 95.2% | 91.2% | 91.7% | 71 | 1 | 9368 s |
| cli other packages | 2090 | 91.9% | 93.1% | 91.4% | 92.7% | 9 | 0 | 4889 s |
| detekt and models, `detekt` | 168 | 95.2% | 95.8% | 95.2% | 95.8% | 0 | 0 | 198 s for both |
| detekt and models, `models` | 680 | 91.6% | 93.3% | 88.8% | 90.4% | 14 | 5 | |

`docs/mutation-testing.md` describes the timed-out mutants of this measurement.

## Considered Options

* Keep the thresholds of ADR 007.
* Take over the minimums of Coffee Kitty and campus, with one run of PIT per subproject in CI.
* Take over the minimums, and split the classes of `cli` into parallel jobs of CI, each with these thresholds.
* Take over the minimums, and leave the slow classes out of PIT.
* Count only the killed mutants as detected with these minimums, which `cli lang` and `models` fail.

## Decision(s)

The third option, as the maintainer decided on 2026-11-29. The coverage check of `gradle check` requires 90% of the
lines, 80% of the branches, and a covered line in every function of each subproject. PIT fails below a mutation score of
90% or a test strength of 90% in each shard of the six jobs (`gradle.properties`), counted as PIT counts them, so a
timed-out mutant counts as detected. A timeout is how a test detects a mutant that makes a lexer or a parser loop
forever, and this ADR records the strict count as well, so that a reader sees what it gives.

The jobs are `detekt` with `models`, and the packages `checks`, `tests`, and `lang` of `cli`, the group of `catalog`,
`hook`, `mutation`, and `config`, and the other packages. Each shard of a job has to reach the thresholds over its own
classes, which is at least as strict as one run over the job or over all of `cli`. The last job takes every class that
the other jobs leave out (`-PpitExcluded`), so a new package runs there, and a package missing from a list runs twice
instead of not at all. Each job runs in shards of about the same cost, each a job of CI, which split its classes by the
costs in its last report: the tests that the mutants of a class ran, plus 234 for each mutant that timed out, as a fit
of the times of the jobs of the night run 47734587603 and of #69 gives. A class is the unit, since the package `lang`
holds 2,428 of the 2,735 mutants of its job, and a class without a report costs its bytes. One job of a run names the
report of each job for all of its shards, a shard that cannot restore it fails, and the merge of the reports of the
shards fails unless they split by the same report and ran no class twice. A change chooses its classes from the merged
report.

Each night and before a release, every job runs PIT over all of its classes, and the night keeps the report of each job.
The build of a change runs PIT only over the classes whose score or test strength the change since that report can
lower, as `mutation --tool pit --targets` chooses them (`docs/mutation-testing.md`), and these classes have to meet the
thresholds. Without a report that the choice can trust, or after a change that no class explains, such as a build file,
the shards of the job run over all of its classes. The full runs do not need the full mutation matrix: The report then
names only the first test that killed a mutant, and a change makes a killed mutant survive only if it changes every test
that kills it, the named one included. A timed-out mutant names no test, so the run of PIT for a change of any test
covers its class.

A change uses only a report that a full run on `main` wrote, because GitHub restores a cache of the merge ref of a pull
request before one of `main`, and the pull request can write caches of its merge ref. A pull request that changes a
workflow, a script that it runs, or the code of the choice shows that in its diff, which this decision leaves to the
review. PIT allows a test 3 times its normal time plus 4 seconds, and `pit-job.sh` runs the PIT tasks with `--rerun`,
and once more after a lost minion. Leaving classes out would hide the lexers, which have the most mutants that time out.

## Consequences

* `gradle pitest` still runs every class of each subproject in one task, as a release requires (`docs/release.md`).
* A change that lowers a group of packages below 90% fails its job, even when all of `cli` stays above 90%.
* Some changes lower the score of an unchanged class only in the run of the night (`docs/mutation-testing.md`, Gaps).
* The strict count of `cli lang` and `models` stays below 90% while their tests detect the mutants of loops by timeouts.
* `cli lang` took 10329 s with 6 threads on the busy machine, and GitHub ends a job of a hosted runner after 6 hours.
* `cli tests`, `cli lang`, and the group of `catalog` run in 3 shards and the other packages in 2, 13 jobs in all, with
  about 32 minutes for the slowest shard instead of 86 minutes. Each shard repeats the setup and the coverage stage.
* The values of ADR 007 no longer apply. After a merge, they are measured again here, and no threshold is lowered.
