# Mutation testing in CI

ADR 011 sets the minimums of PIT and splits its classes into the jobs of `.github/workflows/pitest.yml`. This document
describes how the build of a change chooses the classes of a job, which report of a full run it may use, where the
jobs get the dependencies of Gradle, and how PIT counts a test that runs out of time.

## The classes of a change

Each night and before a release, every job runs PIT over all of its classes, and the night keeps the report of each job.
The build of a change runs PIT only over the classes whose score or test strength the change since that report can
lower, as `mutation --tool pit --targets` chooses them:

* the classes of each changed main file, with the classes that Kotlin generates there for a lambda that it inlines from
  another file, because their source file is that of the inline function;
* the classes in which a changed or deleted test class killed a mutant. A test class counts by its name, so a class
  that moves to another file counts as changed, and a change of a test class also changes the test classes that extend
  or implement it, because they run its test methods;
* the classes with a mutant that no test covers in the report, when a changed or new test class names them, because
  such a test can turn the mutant into a survivor and lower the test strength.

These classes have to meet the thresholds. Without the report, or after a change that no class explains, such as a
resource, a build file, or a test file with a class that other tests can use, the job runs over all of its classes.
A change of `mise.toml` counts unless it changes only comment lines, blank lines, and the pins in the table `[tools]`
of the tools that no build or test starts: the checks of the workflows and the release of code-slop that
`.githooks/pre-push` runs. The full run keeps its `mise.toml` next to the report for this comparison, so the new pin of
that release after each release keeps the report. A change of a file with a multi-line string always counts, since a
line in the string can look like a comment or a pin.

PIT runs without the full mutation matrix, so the report names only the first test that killed a mutant. This test is
enough for the choice: A change makes a killed mutant survive only if it changes every test that kills the mutant, and
the test that the report names is one of them. This holds while the tests do not depend on each other. A mutant that
timed out names no test, so the run of PIT for a change of any test covers its class.

## The report that a change may use

The author of a pull request must not choose its report. GitHub scopes the cache by ref, as the documentation of
[dependency caching](https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching) states: A
run restores a cache of its own ref first, then one of the base branch of a pull request, then one of the default
branch. A pull request writes its caches to its merge ref `refs/pull/<n>/merge`, and such a cache "cannot be restored by
the base branch or other pull requests targeting that base branch". The documentation says that only re-runs of the pull
request restore it, but the name of the ref is the same for every push of the pull request, and the decision does not
depend on which of its runs restores it. Only runs of events such as `push`, `schedule`, and `workflow_dispatch` on the
default branch write its cache, and only people with write access start them there. So a pull request can write a report
to its merge ref in one commit and remove the step that wrote it in the next, and its later runs restore that report
first. Therefore `pitest.yml`:

* keeps a report only from a full run on `main` that passes, started by the night or by hand;
* looks up the newest cache of the key of the report on `main` through the REST API (`scripts/pit-cache.sh`, with
  `actions: read`), restores exactly that key, and uses the report only when no cache of another ref has the same key,
  before and after the restore. Otherwise the job runs over all of its classes;
* installs the tools of mise in a pull request without a cache, and `build.yml` does the same, so that no cache of the
  merge ref replaces Java or Gradle.

The artifact of the newest night run would come from `main` too, but the cache keeps the key over the settings of PIT
and needs no search over the runs. The choice also checks the report, and it runs over all classes of
the job unless each of these holds:

* the commit of the full run is an ancestor of the base branch of the pull request (`--base`), or of `HEAD` for a push;
* the report holds a mutant;
* each class of the job whose file did not change has a mutant in the report or stands in the list of the classes
  without a mutant, which the full run writes next to the report (`--list-unmutated`), because PIT makes no mutant in
  some classes, such as an enum.

These checks find an empty report, a cut one, and one of another job. A report that someone writes to pass them passes,
so the scope of the cache is what keeps it out. A pull request that changes a workflow, a script that it runs, or the
code of the choice in `cli` runs its own code with the token of its run, and its diff shows that change to a reviewer,
so this decision leaves it out.

## The dependencies of Gradle

A full run, a release, and a pull request install the tools afresh, so each job of PIT started with an empty Gradle home
and downloaded every dependency of its build. On 2026-12-02, the tasks of a job of PIT sent 923 requests from an empty
Gradle home. Of these, 688 went to Maven Central and 235 to the Gradle Plugin Portal, which redirects a request for a
library of Maven Central there. Strict dependency verification also fetches the signature of each file, so 328 of the
712 files were signatures. The six jobs of a run started at the same time. On 2026-12-02, one job each of the run of the
night and of a manual run failed within 3 minutes, because Gradle could not resolve the classpath of the plugins. In the
manual run, Maven Central still answered 429 after the 6 attempts of `gradle.properties`, and Gradle then disabled the
repository for the rest of the build. Sonatype [explains](https://central.sonatype.org/faq/429-error/) such an answer
with the aggregate traffic of an organization, a network, or a provider. It names repeated downloads from clean or
ephemeral environments as a cause and states that more retries usually make the problem worse.

One job of each run downloads the dependencies, and the jobs of PIT read them from an artifact of the same run:

* `scripts/pit-job.sh dependencies` runs the tasks that a job of PIT runs before PIT, resolves both classpaths of the
  task `pitest` (`downloadPitDependencies`), and packs the folder `modules-2` of the Gradle home without its lock files.
* In `build.yml` and `release.yml`, the job `build` runs it after the build and uploads the archive, and the jobs of PIT
  start after the job `build`. A run of the night or a manual run of `pitest.yml` has the job `dependencies` for it.
* Each job of PIT unpacks the archive as the read-only dependency cache of Gradle (`GRADLE_RO_DEP_CACHE`) and runs
  Gradle offline. It sends no request to Maven Central, and a dependency that the archive lacks fails the job at once.

Maven Central then gets the requests of one job per run, and no job reads a cache that another run wrote (ADR 011). A
single build did not fill the cache for a build offline. After one build, a build offline could not verify the
signatures of 28 POM and module files of the classpath of build-logic. Gradle reported that their checksums were
missing from the verification metadata, and a build online from the same cache requested about 200 signature files
again. After a second build, in a new daemon and with a new cache of the project, a build offline from a copy of the
cache passed, and a build online sent no request. So the mode `dependencies` runs the build twice.

## Timeouts on a busy machine

PIT counts a mutant whose test runs out of time as detected, and also one whose minion dies (`RUN_ERROR`). A test that a
busy machine slows down during the mutants, but not during the run without mutants that measures its normal time, runs
out of time although the mutant survives. The review of 4afda3c found this in two full runs of `detekt` and `models` on
one machine: With 16 minions while other builds ran, 5 mutants of `models` that had survived in an earlier run timed
out, and a surviving mutant of `detekt` ended in a `RUN_ERROR` after PIT lost its minion. `models` rose from 623 to 628
detected mutants of 680. With 4 minions under the load of other builds, a load average of 27 on 16 cores, a full run of
both took 795 seconds and gave the same 160 of 168 and 623 of 680 as the earlier run. Confined to the 4 efficiency cores
of the machine (`taskpolicy -c background`), `detekt` alone counted 2 surviving mutants as timed out and lost a minion,
which gave 162 of 168.

PIT allows a test 3 times its normal time plus 4 seconds, instead of 1.25 times plus 2 seconds, so a test may run 3
times as slowly as without load before its mutant counts as detected. `scripts/pit-job.sh` runs PIT once more when a run
passes and its log says that a minion died, and fails when a minion dies again, because the mutant of that minion counts
as detected. Each run passes `--rerun` to the PIT tasks, because Gradle otherwise skips the task of the second run as up
to date, or takes the result of an earlier run from its build cache, and the log does not show a lost minion. In the
measurement of ADR 011, PIT lost a minion in two jobs, and without `--rerun` the second run of each took 1 second. PIT
1.30 cannot run a single mutant again, and its history of earlier results needs a plugin, so running the timed-out
mutants once more alone would run their classes again, which hold the slowest tests. Counting every `RUN_ERROR` as
surviving would be wrong here: 4 mutants of `models` make the code call `exitProcess`, which ends their minion in every
run. With the full mutation matrix, which runs every test that covers a mutant, 13 do.

A test that sleeps 2 seconds in the run that measures the normal times and 5 seconds with each mutant stands for a
machine that slows it down 2.5 times. With 1.25 times plus 2 seconds, PIT counted both surviving mutants that the test
covers as timed out, and the run took 35 seconds. With 3 times plus 4 seconds, both survived, in 27 seconds, and a
mutant that makes a loop run forever timed out with both settings. ADR 011 records the run times of the full jobs with
these settings.

## Gaps

The checks of a change miss these cases, and the run of the night finds the changes among them:

* A change of a main class that changes what a test reaches in another class, and a change of a helper in a test class
  that other tests call, lower the score of an unchanged class only in the run of the night.
* A changed or new test that reaches a mutant without a test only through another class lowers the test strength of
  that class only in the run of the night too. The choice reads only the classes that a test names. Running all classes
  after every change of a test would run each job in full, since each group has such mutants (1 in `detekt`, 12 in
  `models`, and 123 in `cli` in the measurement of ADR 011).
* A person who can delete caches (`actions: write`) can remove a cache of the merge ref between the restore and the
  second check. Such a person can also push branches and start workflows, which ADR 011 does not guard against.
* A slowdown of more than 3 times during the mutants still counts a surviving mutant as detected.

## Costs

* A pull request downloads the tools of mise in each job, and each job of PIT makes two calls of the REST API.
* The jobs of PIT start only after the job that downloads the dependencies, in `build.yml` and `release.yml` after the
  job `build`, and do not run when it fails. Each of them downloads the archive of the dependencies.
* A mutant that makes a fast test loop forever takes about 4 seconds instead of 2 before it counts as timed out. The
  122 timed-out mutants of the job `cli lang` in the measurement of ADR 011 add about 250 seconds of the time of the
  minions, about 40 seconds with 6 threads, to a run of 10329 seconds.
