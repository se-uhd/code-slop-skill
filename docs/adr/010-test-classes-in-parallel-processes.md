# Do the test classes run one after another or in parallel?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The `test` task of a subproject runs its test classes one after another in one JVM unless the build sets otherwise.
Many test classes of `cli` start Git and `sh` in temporary repositories, so their run time depends on processes outside
the JVM. On 2026-12-06, on a laptop with 16 processors while the builds of other agents ran, the tests of the three
subprojects took 35.6 minutes in one JVM per `test` task, and 9 minutes and 15 seconds with compilation in 8 parallel
JVMs at a load average between 10 and 15.

## Considered Options

* Keep one JVM per `test` task.
* Run the test methods in parallel threads of one JVM, with the parallel execution of JUnit.
* Run the test classes in parallel JVMs, with `maxParallelForks` of Gradle.

## Decision(s)

The third option. Threads in one JVM share the static state of the code and the tests, such as the caches of the rule
sets and the lazy values of a companion object. Parallel JVMs share only the file system, and each test writes below its
own temporary folder.

* The `test` task of each subproject runs one JVM per two processors of the machine, and at least one, so that a build
  on a shared machine leaves processors to other builds. `-PtestForks=<n>` sets the number.
* The `test` tasks of the subprojects share a build service with one slot (`TestSlot`), so that only one of them runs
  at a time. Without the slot, Gradle would run the tasks of independent subprojects at the same time
  (`org.gradle.parallel`), and their JVMs would add up.

## Consequences

* Each JVM loads the test classes again, and JaCoCo writes the coverage of every JVM into the same file.
* A test that writes outside its temporary folder, or changes a file in the checkout, can fail when another class reads
  that file at the same time. A new test must keep its files in its `@TempDir` folder.
* A CI runner with 4 processors runs 2 JVMs.
* Parallel JVMs lengthen the wall-clock time of each test. In a CI run with 2 JVMs on 2026-12-06, two scans of
  `LongFileTest` took more than 5 seconds, against less than 2 seconds on a laptop. A test that bounds the work of the
  code must therefore bound the CPU time of its thread (`withCpuTime`), or for code that starts Git, the number of
  processes that the JVM starts (`withProcessStarts`). Its wall-clock limit of 120 seconds (`HANG_SECONDS`) must only
  end a hang. Only a test of a time limit of the code depends on the wall-clock time, such as the test that `Shfmt`
  stops a run of shfmt that does not finish.
* PIT starts processes of its own, with the number of threads that `-PpitestThreads` sets.
  `scripts/check-mutation-score.sh` passes one thread per two processors
  ([ADR 024](024-reuse-of-results-in-check-mutation-score.md)).
