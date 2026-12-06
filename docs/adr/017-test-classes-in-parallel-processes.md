# Do the test classes run one after another or in parallel?

## Decision Metadata

### Status

Accepted

### Date

2026-12-06

### Involved

* Sebastian Baltes (request for shorter checks)
* Claude Code (analysis, decision, and implementation)

## Context

The task `test` of each subproject ran its test classes one after another in one JVM. On 2026-12-06, the 4,070 tests of
`cli` took 34 minutes on a laptop with 16 processors while the builds of other agents ran, and a `gradle build` took
about 35 minutes. Twelve test classes of the hooks took 28 of these minutes, because they start Git and `sh` in
temporary repositories. On a runner of CI with 4 processors, the job `build` took 7 minutes.

## Considered Options

* Keep one JVM per task `test`.
* Run the test methods in parallel threads of one JVM, with the parallel execution of JUnit.
* Run the test classes in parallel JVMs, with `maxParallelForks` of Gradle.

## Decision(s)

The third option. Threads of one JVM share the static state of the code and of the tests, such as the caches of the
catalogs and the lazy values of a companion object. Parallel JVMs share only the file system, and each test writes
below its temporary folder.

* The task `test` of each subproject runs one JVM for every second processor of the machine, and at least one, so that
  a build on a shared machine leaves processors to the other builds. `-PtestForks=<n>` sets the number.
* The tasks `test` of the subprojects share a build service with one slot (`TestSlot`), so that one of them runs at a
  time. Gradle runs the tasks of independent subprojects at the same time (`org.gradle.parallel`), which would add the
  JVMs of each task.
* On the same laptop, with 8 JVMs and a load average between 10 and 15, the tests of the three subprojects took 9
  minutes and 15 seconds, compilation included, against 35.6 minutes of test time.

## Consequences

* Each JVM loads the classes of the tests again, and JaCoCo writes the coverage of each JVM into the same file.
* A test that writes outside its temporary folder, or changes a file of the checkout, can fail when another class reads
  that file at the same time. A new test keeps its files in its folder of `@TempDir`.
* A runner of CI with 4 processors runs 2 JVMs.
* The other JVMs lengthen the time on the clock. In the first run of CI with 2 JVMs, two scans of `LongFileTest` took
  more than 5 seconds, which they take less than 2 seconds for on a laptop. A test that bounds the work of the code
  therefore measures the CPU time of its thread (`withCpuTime`), and keeps a wide limit on the clock against a hang. A
  test of a timeout, such as the end of a Git call that runs too long, keeps the time on the clock.
* PIT keeps its own processes and the number of threads of `-PpitThreads` (ADR 011).
