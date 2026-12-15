# Which minimums do the coverage check and the mutation tests require?

## Decision Metadata

### Status

Accepted, amended by [ADR-021](021-mutants-on-the-changed-lines.md)

### Date

2026-11-29

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

ADR 007 set each threshold from a measurement on the code of that day, rounded down: 90% line and 65% branch coverage,
and for PIT a mutation score of 65% and a test strength of 75% over some of the classes of `cli`. Coffee Kitty and
campus-coffee-consumption, which use code-slop, require more of their own code: 90% line and 80% branch coverage, a
covered line in every function, and for PIT 90% mutation score and 90% test strength over every class. A tool that
checks the tests of these repositories should meet their minimums.

JaCoCo on 2026-11-29 at c6c94bc: `cli` covers 99.6% of its lines and 90.3% of its branches, `detekt` 100% and 90.8%,
and `models` 99.3% and 91.8%. Every function except those that Kotlin generates has a covered line.

PIT ran over every class on 2026-11-28 at c6c94bc, in the six jobs of `.github/workflows/pitest.yml` with
`scripts/pit-job.sh full`, on one machine (16 cores, Apple M4 Max, JDK 25.0.5, Gradle 9.9.2). Two lanes of three jobs
ran at the same time, each in its own worktree with 6 PIT threads, while other builds ran. The load average was 5 at
the start and 15 to 28 during the runs. The mutation score divides the detected mutants by all mutants, and the test
strength divides them by the mutants that a test covers. PIT counts a mutant as detected when a test kills it, when it
times out, and when its minion dies (`RUN_ERROR`, `MEMORY_ERROR`). The strict count takes only the killed mutants:

| Job | Mutants | Score | Test strength | Strict score | Strict test strength | Timed out | Errors | Time |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| cli tests | 3035 | 91.7% | 93.0% | 91.1% | 92.3% | 19 | 0 | 6205 s |
| cli lang | 1538 | 92.7% | 94.3% | 84.8% | 86.2% | 122 | 0 | 10329 s |
| cli checks | 1369 | 92.2% | 93.3% | 91.7% | 92.8% | 7 | 0 | 2224 s |
| cli catalog, hook, mutation, and config | 2053 | 94.7% | 95.2% | 91.2% | 91.7% | 71 | 1 | 9368 s |
| cli other packages | 2090 | 91.9% | 93.1% | 91.4% | 92.7% | 9 | 0 | 4889 s |
| detekt and models, `detekt` | 168 | 95.2% | 95.8% | 95.2% | 95.8% | 0 | 0 | 198 s for both |
| detekt and models, `models` | 680 | 91.6% | 93.3% | 88.8% | 90.4% | 14 | 5 | |

The timed-out mutants of this measurement are described in `docs/mutation-testing.md`.

## Considered Options

* Keep the thresholds of ADR 007.
* Adopt the minimums of Coffee Kitty and campus, with one PIT run per subproject in CI.
* Adopt the minimums, and split the classes of `cli` into parallel CI jobs, each with these thresholds.
* Adopt the minimums, and leave the slow classes out of PIT.
* Adopt the minimums, and count only the killed mutants as detected, which `cli lang` and `models` fail.

## Decision(s)

The third option, as the maintainer decided on 2026-11-29. The coverage check in `gradle check` requires 90% line
coverage, 80% branch coverage, and a covered line in every function of each subproject. PIT fails below a mutation
score of 90% or a test strength of 90% in each shard of the six jobs (`gradle.properties`). The thresholds use the
count of PIT, in which a timed-out mutant counts as detected, because a timeout is how a test detects a mutant that
makes a lexer or a parser loop forever. This ADR records the strict count as well, so that a reader can compare.

The six jobs are `detekt` with `models` and `pit-lines`, the `cli` packages `checks`, `tests`, and `lang` with one job
each, the group of `catalog`, `hook`, `mutation`, and `config`, and the other packages of `cli`. Each shard of a job has
to reach the thresholds over its own classes, which is at least as strict as one run over the job or over all of `cli`.
The last job takes every class that the other jobs leave out (`-PpitExcluded`), so a new package runs there, and a
package that a list misses runs twice instead of never. Each job runs in shards of about equal cost, each a CI job of
its own. The shards split the classes of their job by the cost in its last report: the tests that the mutants of a class
ran, plus 234 for each mutant that timed out, a weight from a fit to the job times of the night run 47734587603 and of
#69. The unit is a class, because the package `lang` holds 2,428 of the 2,735 mutants of its job, and a class without a
report costs its size in bytes. In each run, one job picks the report of each job for all of its shards, and a shard
that cannot restore that report fails. Merging the shard reports fails unless the shards split by the same report and
ran no class twice. The next full run splits its classes by the merged report.

Since ADR 021, every job runs PIT over all of its classes once a week, and a change has to reach the thresholds over the
mutants on its changed lines before its pull request. PIT allows a test 3 times its normal time plus 4 seconds.
`pit-job.sh` runs the PIT tasks with `--rerun` and once more after a lost minion. Leaving classes out would hide the
lexers, which have the most timed-out mutants.

## Consequences

* `gradle pitest` still runs every class of each subproject in one task.
* A change that lowers a group of packages below 90% fails its job, even when all of `cli` stays above 90%.
* Some changes lower the score of an unchanged class, which only the weekly run shows (ADR 021).
* The strict count of `cli lang` and `models` stays below 90% as long as their tests detect loop mutants by timeouts.
* `cli lang` took 10329 s with 6 threads on the busy machine, and GitHub cancels a hosted runner job after 6 hours.
* `cli tests`, `cli lang`, and the `catalog` group run in 3 shards each and the other packages in 2, so 13 jobs in all.
  The slowest shard takes about 32 minutes instead of 86. Each shard repeats the setup and the coverage stage.
* The values of ADR 007 no longer apply. After a merge, they are measured again here, and no threshold is lowered.
