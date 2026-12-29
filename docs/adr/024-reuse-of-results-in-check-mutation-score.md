# How does `check-mutation-score.sh` reuse results and choose its threads?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (request for a more targeted and efficient check, decision on the timed-out mutants)
* Claude Opus 5.5 (implementation)

## Context

`scripts/check-mutation-score.sh` runs PIT over the mutants on the changed lines before a pull request
([ADR 012](012-mutants-on-the-changed-lines.md)). Without the results of an earlier run, each run analyzes every mutant
on the changed lines, after a coverage stage that runs all tests of the subproject. On 2026-12-19, the script took 26
minutes with 2 threads for 338 mutants of `cli`, on an Apple M5 Pro with 18 processors, JDK 25.0.5, and Gradle 9.9.3,
while other builds ran on the machine. A run after a change of one line of a test took as long. The maintainer asked for
a more targeted and efficient check.

PIT 1.30 has no incremental analysis of its own. Since PIT 1.23.0, pitest-history-plugin holds it, and the
[PIT documentation](https://pitest.org/quickstart/incremental_analysis/) lists its rules. They keep a timed-out result
while the class stays the same, and a killed result while the class and the killing test stay the same. The
documentation states: "With the exception of 4), all these optimisations introduce a degree of potential error into the
analysis."

## Considered Options

* No history, so that each run analyzes every mutant again.
* pitest-history-plugin with a history file per subproject.
* A history in `pitest-changed-lines-plugin` that takes a result only when no change reaches the class of the mutant or
  the tests of that class.
* 2, 4, or 8 threads, or one thread per two processors, as for the test JVMs
  ([ADR 010](010-test-classes-in-parallel-processes.md)).
* A coverage stage with all tests, or only with the test classes that reach a class with a mutant.
* Each timeout and each lost minion counts as detected, as a timeout does in the weekly run of
  [ADR 007](007-coverage-and-mutation-minimums.md), or only a mutant that a rerun detects again.

## Decision(s)

The history in `pitest-changed-lines-plugin`, one thread per two processors, the coverage stage with all tests, and a
rerun of the mutants that timed out or whose minion ended with an error. The runs of 2026-12-19 on the machine of the
context support each choice.

* The feature `CHANGEDLINES_HISTORY` of `ChangedLinesHistory`, which `-PpitestHistory=<file>` turns on, takes the result
  of a mutant from the run before only when the fingerprint is the same and the class file of the mutant is the same.
  Each test class that ran the class in this run or in the run before must also still exist, reach the class in the
  class graph, and reach no class file that changed. pitest-history-plugin keeps a killed result after a change of a
  helper of the test, of a class that the test calls, or of a resource, although such a change can let the mutant
  survive.
* In the class graph, a class reaches each class that a text of its constant pool names: a class, a descriptor, a
  signature, or a string constant. A class that names `java.util.ServiceLoader` reaches the implementations of the
  services that it names, or of every service when it names none. When a test ran a class that it does not reach in the
  graph, PIT warns, and the run analyzes the mutants of that class again.
* The history takes no timed-out result and no result of a minion that ended with an error, because the load of the
  machine can cause both. A mutant that every other run let survive timed out at a load of 64.
* The script keeps the history in `build/pitest-lines/history/<subproject>.history`. Its fingerprint hashes the files
  that Git does not ignore, except the Kotlin sources of the subproject, together with the Java version and
  `PITEST_GRADLE_ARGS`, since a test may read any of them.
* The script runs one PIT thread per two processors, 9 on the machine of the measurement. The runs with 2, 4, and 8
  threads gave the same status for each mutant, apart from one minion that ended with an error with 2 threads. With 8
  threads, the mutation analysis took 23 minutes at a mean load of 19, against 36 minutes with 4 threads at 11.
* The coverage stage keeps all tests. A run with only the test classes that reach a class with a mutant recorded the
  same covering test classes for each of the 54 classes with mutants. It took longer at a higher load, however, one
  status differed by a timeout, and the test classes that it left out took only 5% of the test time of `cli`.
* The script runs the classes of the mutants that timed out or whose minion ended with an error again over their lines,
  without the history, and each of these mutants takes the status of the rerun. Such a mutant therefore counts as killed
  only when PIT detects it again, and a mutant that ends the JVM in every run stays killed. The script then checks the
  thresholds over these statuses.

## Consequences

* A run after a change of one line of a test analyzes only the mutants of the classes that the changed test runs, and
  the timed-out mutants. After one line of `LayoutTest`, the run analyzed 42 of the 338 mutants and took 40 minutes at a
  mean load of 19, against 51 minutes for the first run at a mean load of 30.
* A run reports the mutant that a change of its tests lets survive. After a change of the two tests that alone killed a
  mutant, the next run reported it as surviving. A run without the history on the same code gave the same status for
  each of the 249 results that this run had taken from the history.
* A change of a test that runs a class that many tests reach, such as `Config`, costs most of the mutation analysis
  again. After the change of one line of `LayoutTest`, the mutation analysis took 21 minutes, about as long as without
  the history, because a mutant of `Config` runs up to 1,194 tests.
* The coverage stage runs all tests of the subproject in each run, which took 4 to 25 minutes, depending on the load of
  the machine.
* A test that reads a Kotlin source of its own subproject as text, or that depends on a tool outside the checkout, such
  as Git, can change a result without a change of the fingerprint or of a class file.
* `rm -r build/pitest-lines/history` removes the history, and the next run analyzes every mutant again.
* A run with timed-out mutants or lost minions runs a second coverage stage and the classes of these mutants. On
  2026-12-21, a run with 9 threads over 578 mutants of 143 changed lines took 40 minutes, and the rerun of the 151
  mutants on the 56 lines with a timed-out mutant took 30 more, with 70 timeouts again. The weekly run of ADR 007 counts
  each timeout as detected.
