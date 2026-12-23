# Which minimums do the coverage check and the mutation tests require?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

Coffee Kitty and campus-coffee-consumption, which use code-slop, require of their own code 90% line coverage, 80%
branch coverage, a covered line in every function, and for PIT a mutation score of 90% and a test strength of 90% over
every class. A tool that checks the tests of these repositories should meet their minimums. PIT counts a mutant as
detected when a test kills it, when its test times out, and when its minion dies. The mutation score divides the
detected mutants by all mutants, and the test strength divides them by the mutants that a test covers.

PIT over every class takes hours, and GitHub cancels a job on a hosted runner after 6 hours. In the scheduled run of
2026-12-07 on GitHub-hosted runners, the five groups of classes of `cli` took between 22.9 and 85.6 minutes each, about
5 hours together. Many mutants of a lexer or a parser make a loop run forever, and their tests end only at the timeout.
On 2026-11-28, PIT over every class on one machine (16 cores, Apple M4 Max, JDK 25.0.5), while other builds ran,
counted 122 of the 1,538 mutants of the package `lang` as timed out, and with only the killed mutants as detected,
`lang` reached a score of 84.8% instead of 92.7%.

## Considered Options

* Set each minimum from a measurement on this code, rounded down, so that the build passes today and fails when a value
  drops.
* Adopt the minimums of Coffee Kitty and campus-coffee-consumption, with one PIT job per subproject in CI.
* Adopt the minimums, and split the classes of `cli` into parallel CI jobs, each with these minimums.
* Adopt the minimums, and split each of these jobs further into shards of about equal cost.
* Adopt the minimums, and leave the slow classes out of PIT.
* Adopt the minimums, and count only the killed mutants as detected.

## Decision(s)

The third option, as the maintainer decided. A minimum from a measurement follows the code and not the needs of the
consumers. One job over all of `cli` would take about 5 hours, close to the limit of GitHub. Shards would shorten the
wait for the slowest job, but each shard repeats the setup and the coverage stage, and the split needs the costs of the
last report. No one waits for the weekly run, because a change gets its check before its pull request
([ADR 012](012-mutants-on-the-changed-lines.md)). Leaving the slow classes out would hide the lexers, which have the
most timed-out mutants, and counting only the killed mutants would fail `lang` for these timeouts.

* The coverage check in `gradle check` requires 90% line coverage, 80% branch coverage, and a covered line in every
  function of each subproject, except the methods that Kotlin generates for lambdas and default arguments. The
  minimums are in `gradle.properties`.
* PIT fails below a mutation score of 90% or a test strength of 90% over the classes of each PIT task of a job
  (`gradle.properties`). A timed-out mutant counts as detected, because a timeout is how a test detects a mutant that
  makes a lexer or a parser loop forever.
* PIT allows a test 3 times its normal time plus 4 seconds. A busy machine slows a test down by less than that, while
  a loop that never ends still reaches the timeout. On 2026-11-28, with 1.25 times the normal time plus 2 seconds, 5
  mutants that had survived an earlier run timed out in a run with 16 threads on a machine with 16 cores while other
  builds ran.
* `.github/workflows/run-pitest.yml` runs PIT over every class once a week in six jobs: `detekt` with
  `pitest-changed-lines-plugin`, the `cli` packages `checks`, `tests`, and `lang` in one job each, the `cli` packages
  `catalog`, `hook`, `mutation`, and `config` together, and the other packages of `cli`. The last job leaves out only
  the packages of the other jobs (`-PpitestExcluded`), so a new package runs there, and a package that a list misses
  runs twice instead of never. The groups follow the times of the scheduled run of 2026-12-07.
* One job of each run downloads the Gradle dependencies, and the PIT jobs read them from an artifact of the same run
  and run Gradle offline. On 2026-12-02, Maven Central answered 429 when the six PIT jobs of a run downloaded every
  dependency at the same time, and one job in each of two runs failed within 3 minutes.
* The PIT jobs install their tools from scratch, and a pull request restores no cache that an earlier run of its merge
  ref wrote, so that no cache of another run changes what the coverage check and PIT test.
* `scripts/run-pitest-job.sh` runs the PIT tasks with `--rerun`, and once more when PIT lost a minion, since PIT counts
  the mutant of a lost minion as detected. A second lost minion fails the job.

## Consequences

* Without the properties of a job, `gradle pitest` runs every class of a subproject in one task.
* A change that lowers a group of packages below 90% fails its job, even when all of `cli` stays above 90%.
* A full run waits for its slowest job, 85.6 minutes in the run of 2026-12-07.
* Some changes lower the score of an unchanged class, which the weekly run shows and the check of a change does not.
* The score of `lang` with only the killed mutants stays below 90% while its tests detect the mutants of loops by
  timeouts.
* A slowdown of more than 3 times during the runs of the mutants still makes a surviving mutant count as detected.
