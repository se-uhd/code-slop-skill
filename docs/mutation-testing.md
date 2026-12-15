# Mutation testing

ADR 011 sets the minimums of PIT and splits the classes among the jobs of `.github/workflows/pitest.yml`, which runs
over every class once a week (ADR 021). Before its pull request, a change has to reach the minimums over the mutants on
its changed lines (ADR 021). This document covers that check, how a job splits its classes into shards, which report a
run may use, where the jobs get their Gradle dependencies, and how PIT counts a test that times out.

## Mutants on the changed lines

`scripts/pit-lines.sh [<base>]` runs PIT over the mutants on the lines that a change adds or modifies since `<base>`,
by default the merge base of `HEAD` and `origin/main`:

1. It reads `git diff -U0 <base>` of the files below `src/main/kotlin` of each subproject with PIT. The diff compares
   the base with the working tree, so a new file counts once Git tracks it.
2. It writes the ranges of the changed lines of each subproject to `build/pit-lines/<subproject>.lines`. Each line of
   the file holds the package path and the name of a source file and its ranges, such as
   `de/seuhd/codeslop/cli/Main.kt 12-14,40`, because PIT knows a mutant only by its class and the source file of the
   class.
3. It chooses the classes compiled from the changed files by the `SourceFile` attribute of each class file, as `javap`
   prints it, and runs the PIT task of each subproject over these classes with `-PpitLines=<file>`, 2 threads, a daemon
   registry of its own below `build/pit-lines/`, and the thresholds 90 for the mutation score and the test strength.
   Each PIT task checks the thresholds over the mutants of its subproject.
4. It prints a table per class from the report of each subproject: the mutants on the changed lines, the killed, the
   surviving, and the uncovered mutants, the mutation score, and the test strength. It exits 1 when a PIT task fails,
   such as below a threshold.

`-PpitLines=<file>` adds the feature `+CHANGEDLINES(file[<path>])` of the subproject `pit-lines` to PIT, a mutation
interceptor of the type `FILTER` that every subproject with PIT has on the classpath of PIT. The filter keeps only the
mutants on the lines of the file. The property also sets `failWhenNoMutations` to false, since a change of a comment
alone leaves no mutant, and makes the file an input of the task, so that the build cache does not return the result of
other ranges. The filter refuses an input that it cannot map: a line of the file that does not name a file and its
ranges, a file from which no class under test was compiled, and a mutant of a class without a source file. Such an input
fails the run instead of leaving it without mutants, which would pass.

In the table, killed counts what PIT detects: a killed mutant, a mutant that timed out, and a mutant whose minion ended
with an error. A change may stay below 90% only when the surviving mutants that keep it there are equivalent and sit in
inlined Kotlin library code or in class initialization, after the code that they show to be redundant is removed, and
the pull request lists them with their reasons (AGENTS.md). Kotlin gives the code that it inlines from another file
line numbers after the end of the file, so the mutants of such code are never on a changed line.

## Shards of a job

A full run waits for its slowest job, and in the nightly run 47734587603 the jobs took 10, 23, 48, 68, 80, and 86
minutes. Each job therefore runs in shards, each a CI job with `PIT_SHARD=<index>/<count>`. The shards of a job split
its classes by their cost in the last report of the job (`mutation --tool pit --list-shard`):

* The unit of a shard is a top-level class with its nested classes, since one package can hold most of the cost. In
  `cli lang`, the package `de.seuhd.codeslop.cli.lang` holds 2,428 of the 2,735 mutants.
* The cost of a class is the number of tests that its mutants ran, the report attribute `numberOfTestsRun`, plus 234
  for each mutant that timed out. A fit of the times of the mutation analysis of the 14 jobs of that night and of #69 in
  CI gives 0.085 seconds for a test run and 20 seconds for a mutant that timed out. The fit is off by up to 37% for the
  group `catalog`, whose hook tests start Git and `sh` and run longer than the others.
* A class without a mutant in the report costs its size in bytes times the cost per byte of the classes with mutants,
  or its size in bytes without a report.
* The split sorts the classes by falling cost and then by name, and gives each class to the shard with the lowest cost
  and then the lowest number. Each shard therefore computes the same split from the same report and classes.

| Job | Night run | Mutation analysis | Shards | Expected time of a shard |
| --- | --- | --- | --- | --- |
| detekt and models | 10.5 min | 8.7 min | 1 | 10.5 min |
| cli checks | 22.9 min | 17.3 min | 1 | 22.9 min |
| cli other packages | 47.9 min | 43.9 min | 2 | 26.0 min |
| cli tests | 67.9 min | 63.4 min | 3 | 25.6 min |
| cli lang | 79.6 min | 75.5 min | 3 | 29.3 min |
| cli catalog, hook, mutation, and config | 85.6 min | 79.9 min | 3 | 32.3 min |

The expected time of a shard is the time of the job without its mutation analysis, which covers the setup and the
coverage stage that each shard repeats, plus the share of the shard in the mutation analysis. The 13 shard jobs fit into
the 60 jobs on standard runners that the Team plan of the organization se-uhd runs at a time for its 167 repositories.
A full run then takes about 36 minutes, including the job that downloads the dependencies, against 89 minutes for that
nightly run. In run #69, the mutation analysis of `cli lang` took 116 minutes, and 3 shards would take about 44 minutes
each.

Before the shards start, the job `find` of `pitest.yml` picks the newest report on `main` for each group, once for all
of its shards, and it fails when GitHub does not answer. Each shard restores exactly that report, in a full run too for
the costs, and fails when it cannot, because shards that split by different reports could leave a class out of every
shard. Each shard of a full run keeps its part of the report as an artifact, with the key of the report and its
classes. The job `reports` downloads the parts of a group, and `scripts/pit-job.sh merge` joins them only when all
parts name the same report and no class ran in two shards. The job keeps the report of the group only when each shard
passed.

## The report that a run may use

The report of the last full run on `main` sets only the costs by which the shards of a group split its classes. Every
class runs in one of the shards whatever the report holds, and the merge of the shard reports fails when the shards
split by different reports or ran a class twice. GitHub scopes caches by ref, according to the documentation of
[dependency caching](https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching): A run
restores a cache of its own ref first, then one of the default branch. A manual run on another branch would therefore
restore a report that a run of its own branch wrote, and only runs of events such as `schedule` and `workflow_dispatch`
on the default branch write the cache of the default branch. So that all shards of a run split by the same report of
`main`, `pitest.yml`:

* keeps a report only from a run on `main` with passing shards;
* looks up the newest cache with the key of the report on `main` through the REST API in the job `find`
  (`scripts/pit-cache.sh`, with `actions: read`), and takes it only when no cache of another ref has the same key. Each
  shard restores exactly that key and checks the scope again after the restore, and it fails when either step fails.
  Without such a cache, the shards split the classes by their sizes;
* installs the tools of mise without a cache, so that no cache of another run replaces Java or Gradle.

## Gradle dependencies

A run of `pitest.yml` installs the tools from scratch, so each PIT job started with an empty Gradle home and downloaded
every dependency of its build. On 2026-12-02, the tasks of one PIT job sent 923 requests from an
empty Gradle home: 688 to Maven Central and 235 to the Gradle Plugin Portal, which redirects a request for a library of
Maven Central there. Strict dependency verification also fetches the signature of each file, so 328 of the 712 files
were signatures. The six jobs of a run started at the same time. On 2026-12-02, one job each of the nightly run and of
a manual run failed within 3 minutes, because Gradle could not resolve the classpath of the plugins. In the manual
run, Maven Central still answered 429 after the 6 attempts that `gradle.properties` sets, and Gradle then disabled the
repository for the rest of the build. Sonatype [explains](https://central.sonatype.org/faq/429-error/) such an answer
with the aggregate traffic of an organization, a network, or a provider. It names repeated downloads from clean or
ephemeral environments as a cause and states that more retries usually make the problem worse.

One job of each run downloads the dependencies, and the PIT jobs read them from an artifact of the same run:

* `scripts/pit-job.sh dependencies` runs the tasks that a PIT job runs before PIT itself, resolves both classpaths of
  the task `pitest` (`downloadPitDependencies`), and packs the folder `modules-2` of the Gradle home without its lock
  files.
* The job `dependencies` of `pitest.yml` runs this mode and uploads the archive, and the PIT jobs start after it.
* Each PIT job unpacks the archive as the read-only dependency cache of Gradle (`GRADLE_RO_DEP_CACHE`) and runs Gradle
  offline. It does not send a request to Maven Central, and a dependency that the archive lacks fails the job at once.

Maven Central then gets the requests of one job per run, and no job reads a cache that another run wrote (ADR 011).
The mode `dependencies` runs the build twice, because a single build did not fill the cache for an offline build.
After one build, an offline build could not verify the signatures of 28 POM and module files on the classpath of
build-logic. Gradle reported that their checksums were missing from the verification metadata, and an online build
from the same cache requested about 200 signature files again. After a second build, in a new daemon and with a new
project cache, an offline build from a copy of the cache passed, and an online build did not send a request.

## Timed-out mutants in the measurement of ADR 011

Each of the 122 timed-out mutants of `cli lang` changes the step of a loop over the text or the tokens, as its source
line shows. 44 mutants remove the call that moves the position, such as `pos++` or `quoted(form)` in `CLexer`,
`ShellLexer`, and `Tokenizer`. 31 turn an addition into a subtraction or an increment into a decrement. 17 return 0 or
an empty text for a position or a length, or `true` for whether a function read a token. 30 negate or move the bound
of the condition that chooses the branch with the step. The loop then never reaches the end of its input, and PIT ends
the test at its timeout, as ADR 007 found for the lexers. 73 of these mutants also timed out in the run of this job on
2026-11-27, with a timeout of 1.25 times the normal time plus 2 seconds, and 35 have no counterpart there. Most
timed-out mutants of the other jobs are of the same kind, such as those in the parsers of shell lines and of TOML in
`hook` and `config`. The errors of `models` are in the section "Timeouts on a busy machine". On their own, the root
package of `cli` reaches a score of 83.2%, `glossary` 87.9%, `catalog` 88.6%, and `vendor` 89.9%, and
`docs/measurements.md` lists the equivalent mutants.

## Timeouts on a busy machine

PIT counts a mutant as detected when its test times out, and also when its minion dies (`RUN_ERROR`). When a busy
machine slows a test down during the runs of the mutants, but not during the run without mutants that measures its
normal time, the test times out although the mutant survives. The review of 4afda3c found this in two full runs of
`detekt` and `models` on one machine. With 16 minions while other builds ran, 5 mutants of `models` that had survived
in an earlier run timed out, and a surviving mutant of `detekt` ended in a `RUN_ERROR` after PIT lost its minion.
`models` rose from 623 to 628 detected mutants of 680. With 4 minions under the load of other builds, a load average of
27 on 16 cores, a full run of both took 795 seconds and gave the same 160 of 168 and 623 of 680 as the earlier run.
Confined to the 4 efficiency cores of the machine (`taskpolicy -c background`), `detekt` alone counted 2 surviving
mutants as timed out and lost a minion, which gave 162 of 168.

PIT allows a test 3 times its normal time plus 4 seconds, instead of 1.25 times plus 2 seconds, so a test may run 3
times as slowly as without load before its mutant counts as detected. When a run passes and its log shows that a minion
died, `scripts/pit-job.sh` runs PIT once more, and it fails when a minion dies again, because the mutant of that minion
counts as detected. Each run passes `--rerun` to the PIT tasks. Otherwise Gradle skips the task of the second run as up
to date, or takes the result of an earlier run from its build cache, and the log does not show a lost minion. In the
measurement of ADR 011, PIT lost a minion in two jobs, and without `--rerun` the second run of each took 1 second. PIT
1.30 cannot run a single mutant again, and its history of earlier results needs a plugin, so running only the
timed-out mutants again would run their classes again, which hold the slowest tests. Counting every `RUN_ERROR` as
surviving would be wrong here: 4 mutants of `models` make the code call `exitProcess`, which ends their minion in every
run. With the full mutation matrix, which runs every test that covers a mutant, 13 mutants do.

A test that sleeps 2 seconds in the run that measures the normal times and 5 seconds with each mutant stands for a
machine that slows it down 2.5 times. With 1.25 times plus 2 seconds, PIT counted both surviving mutants that the test
covers as timed out, and the run took 35 seconds. With 3 times plus 4 seconds, both mutants survived, in 27 seconds,
and a mutant that makes a loop run forever timed out with both settings. ADR 011 records the run times of the full jobs
with these settings.

## Gaps

The check of the changed lines has these gaps, and the weekly run shows a class that falls below a threshold through
one of them:

* A change can lower the score of a line that it does not change, such as by deleting a test or by changing the code
  that a test reaches through another class, and a change that only deletes lines has no mutant to check.
* A class that Kotlin generates for a lambda inlined from a file of another package carries the name of that file, so
  the script does not choose it for a change of the file, and the filter does not map its mutants to the file.
* `scripts/pit-lines.sh` does not run PIT again after a lost minion, so the mutant of that minion counts as killed in
  its table.
* No CI job checks that the author ran `scripts/pit-lines.sh`, so the review of a pull request must look for its table.

The weekly run has these gaps:

* A person who can delete caches (`actions: write`) can remove a cache of another ref between the restore and the
  second check. Such a person can also push branches and start workflows, which ADR 011 does not guard against.
* A slowdown of more than 3 times during the runs of the mutants still makes a surviving mutant count as detected.

## Costs

* Each shard installs the tools, builds the classes, and runs the coverage stage of PIT with all tests of the
  subproject, which took about 4 to 6 minutes in the nightly run, so 13 shards spend about 35 runner minutes more than
  6 jobs.
* Each PIT job makes three calls of the REST API and downloads the archive of the dependencies. The PIT jobs start only
  after the job that downloads the dependencies, and they do not run when it fails.
* `scripts/pit-lines.sh` runs the coverage stage of PIT with all tests of each subproject that a change touches, as a
  full run does, so a change of one line of `cli` still runs all tests of `cli` once.
* A mutant that makes a fast test loop forever takes about 4 seconds instead of 2 before it counts as timed out. The
  122 timed-out mutants of the job `cli lang` in the measurement of ADR 011 add about 250 seconds of minion time, about
  40 seconds with 6 threads, to a run of 10329 seconds.
