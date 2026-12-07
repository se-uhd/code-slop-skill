# Which classes of PIT does a change of a file outside the sources affect?

## Decision Metadata

### Status

Accepted

### Date

2026-12-07

### Involved

* Sebastian Baltes (design)
* Claude Code (measurement and implementation)

## Context

The build of a change runs PIT only over the classes that the change can affect (ADR 011). A changed file outside the
sources, such as a rule file of `plugins/code-slop/rules/`, made every job run over all of its classes. The pull request
#69 changed rule files, and its slowest job of PIT took 2 hours. `scripts/pit-job.sh` also ignored the changes of
`docs/**` and `scripts/**`, and its comment said that no build or test reads them. The tests read `docs/design.md`,
`docs/catalog/`, and three scripts, for example, and the task `test` of `cli` lists these files as inputs.

A test can change its result only through its code or through the files that it reads. A changed file therefore has the
same effect as a change of each test class that reads it, and a record of the files that each test class reads replaces
both the full run and the list of the unread files.

## Considered Options

* Keep the full run after a change outside the sources, and the list of the unread files.
* Write by hand which files each test class reads.
* Record the reads in one run of all test classes, with a stack trace for each read to find its test class.
* Record the reads in a JVM for each test class, with JFR, in the full runs.

## Decision(s)

The fourth option. A list by hand goes out of date without a failure, as the list of the unread files did. In a run of
all test classes, a cache of an earlier class hides a read: The catalog of the rules is read once per JVM, so only the
first test class that loads it reads the rule files. A read in another thread has no test class in its stack trace.

* While the shards of a full run on `main` run PIT (ADR 011), its job `reads` runs the tests of each subproject once
  more, in the task `testReads`, with a JVM for each test class. Each JVM records the events `jdk.ClassLoad`,
  `jdk.FileRead`, and `jdk.ProcessStart` of JFR without a threshold and without the limit of 100 reads per second of
  the default settings of JDK 25. The job `reports` adds the record to the report of each group.
* `mutation --tool pit --list-reads` makes the record of the reads from the recordings, and `--targets --reads` counts a
  changed file outside the sources as a change of the test classes that read it. `docs/mutation-testing.md` gives the
  rules of the record and of the choice.
* A test class that starts a process can depend on each file that the process reads, so the record gives it the line
  `*`, which adds it to the test classes of each such changed file that a test reads or that `--ignore` names. A file
  that only this line would cover, such as `build.gradle.kts`, still starts a full run, because the build reads it.
* A file of `build/resources` counts as its source. The task `catalogData` copies `plugins/code-slop/` into the
  resources of the jar, so its files have no source in `src/main/resources`, and the record takes the file of the
  checkout with the same content and the same path below the resources instead.
* The record also names the top-level main classes that each test class loaded. A test class that does not load a
  class cannot cover a mutant of it, and one that loads no changed class and reads no changed file loads the classes of
  the full run. So PIT runs only the changed and new test classes, the test classes that load a chosen class or a class
  of a changed or deleted main file, and the test classes that read a changed file (`-PpitTests`).
* A mutant that timed out names no test (ADR 011). With the record, a change chooses its class only when a changed or
  reading test class loads that class, instead of after a change of any test.

## Consequences

The measurement of 2026-12-07 made the record at 44d2e55 of `main` and chose the classes with the reports of the full
run of the night at that commit, on a laptop with 16 processors while other builds ran (load average 7 to 13):

* `testReads` of `cli` took 10 minutes for 430 JVMs and wrote 210 MB of recordings, and that of `detekt` and `models`
  took 20 seconds. The record of `cli` has 6,201 reads and 21,727 loaded classes of 288 test classes, 2.9 MB.
* The catalog loads all rule files, so 104 test classes of `cli` read each of them. 95 test classes of `cli` start a
  process, mostly Git in a temporary repository.
* For the files of #69, the jobs of `cli` chose 68 of 81, 310 of 329, 102 of 120, 173 of 207, and 273 of 286 classes
  instead of all (`checks`, `tests`, `lang`, the group of `catalog`, and the other packages). A change of
  `plugins/code-slop/rules/writing.toml` alone chose 67, 308, 101, 160, and 250 classes. The jobs of `detekt` and
  `models` still run every class, since no test of theirs reads `plugins/code-slop/` and `--ignore` does not name it.
* A change of `docs/design.md`, which only `PinSpellingsTest` reads, chose no class before. It now chooses 65, 231, 96,
  160, and 242 classes of `cli` and 40 of `models`, and without the lines `*` it would choose 2, 85, 85, 37, and 38.
* The rule of the timed-out mutants keeps the classes and tests for #69 and for the rule file, and lowers those of
  the document only in `tests` and `lang` to 223 and 90 classes. Of the 57 classes of `cli` with a timed-out mutant
  without a test, the readers of a rule file load 55 and the test classes that start a process load 52. A change of
  `LanguagesTest.kt` alone chooses 75 classes of `lang` instead of 271 classes of `cli`.
* Of the 290 test classes of `cli`, PIT runs 243, 239, 239, 254, and 261 for #69 in the five jobs, 154 to 216 for the
  rule file, and 4 for a change of `PitTargets.kt` alone, whose job runs 12 classes. In the run of #69 in CI, the
  coverage stage took 141 to 193 seconds of each job of `cli` with all tests, and the slowest job took 2 hours.
* `docs/mutation-testing.md` lists the reads that the record misses, such as a test that only lists a folder.
