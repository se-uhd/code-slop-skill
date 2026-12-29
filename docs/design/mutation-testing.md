# Mutation testing of a change

[ADR 007](../adr/007-coverage-and-mutation-minimums.md) sets the minimums of PIT, and
[ADR 012](../adr/012-mutants-on-the-changed-lines.md) requires a change to reach them over the mutants on its changed
lines before its pull request. `scripts/check-mutation-score.sh` runs that check on the machine of the author, and
[ADR 024](../adr/024-reuse-of-results-in-check-mutation-score.md) gives the reasons for its threads, its results of the
run before, and its rerun of the mutants that timed out or whose minion ended with an error. The weekly run over every
class is in [checkout.md](checkout.md#weekly-pit-run).

## Mutants on the changed lines

`scripts/check-mutation-score.sh [<base>]` runs PIT over the mutants on the lines that a change adds or modifies since
`<base>`, by default the merge base of `HEAD` and `origin/main`:

1. It reads `git diff -U0 <base>` of the Kotlin files below `src/main/kotlin` of each subproject with PIT. The diff
   compares the base with the working tree, so a new file counts once Git tracks it.
2. It writes the ranges of the changed lines of each subproject to `build/pitest-lines/<subproject>.lines`. Each line of
   the file holds the package path and the name of a source file and its ranges, such as
   `de/seuhd/codeslop/cli/Main.kt 12-14,40`, because PIT identifies a mutant only by its class and the source file of
   the class.
3. It chooses the classes compiled from the changed files by the `SourceFile` attribute of each class file, as `javap`
   prints it, and runs the PIT task of each subproject over these classes with `-PpitestLines=<file>`, one thread per
   two processors, a daemon registry of its own below `build/pitest-lines/`, the history file
   `build/pitest-lines/history/<subproject>.history`, and the thresholds 90 for the mutation score and the test
   strength. Each PIT task checks the thresholds over the mutants of its subproject.
4. When mutants time out or end their minion with an error (`RUN_ERROR`), it runs the PIT task again with `--rerun` over
   the classes of these mutants, with a file of their lines in `build/pitest-lines/<subproject>.rerun`, without the
   history, and with the thresholds 0, because step 5 checks the thresholds over the whole report. Each of these mutants
   takes the status of the rerun in the report, so that it counts as killed only when PIT detects it again, and a mutant
   that survives the rerun counts as surviving. The HTML report stays that of the first run.
5. It prints a table per class from the report of each subproject: the mutants on the changed lines, the killed, the
   surviving, and the uncovered mutants, the mutation score, and the test strength. It checks the thresholds over the
   statuses of the table, and it exits 1 when a PIT task fails or writes no report, when the rerun writes no report or
   lacks one of the mutants of step 4, or when the table stays below a threshold. After a failed rerun, the report
   keeps the statuses of the first run.

`-PpitestLines=<file>` adds the feature `+CHANGEDLINES(file[<path>])` of the subproject `pitest-changed-lines-plugin`
to PIT, sets `failWhenNoMutations` to false, and makes the file an input of the task (ADR 012). PIT splits its features
at brackets, parentheses, and commas, so the path must not hold them. The filter (`ChangedLinesFilter`) refuses an
input that it cannot map: a line of the file that does not name a file and its ranges, a file from which no class under
test was compiled, and a mutant of a class without a source file. Such an input fails the run instead of leaving it
without mutants, which would pass.

In the table, killed counts what PIT detects: a killed mutant, and a mutant that timed out or whose minion ended with an
error and that the rerun detected again. A change may stay below 90% only when the surviving mutants that keep it there
are equivalent and sit in inlined Kotlin library code or in class initialization, after the code that they show
to be redundant is removed, and the pull request lists them with their reasons (AGENTS.md). Kotlin gives the code that
it inlines from another file line numbers after the end of the file, so the mutants of such code are never on a changed
line.

## Results of the run before

The incremental analysis of pitest-history-plugin keeps a killed result after a change of a class that the killing test
calls, of a helper of the test, or of a resource, although such a change can let the mutant survive (ADR 024). The
subproject `pitest-changed-lines-plugin` therefore holds a history of its own, the feature `CHANGEDLINES_HISTORY` of
`ChangedLinesHistory`, which `-PpitestHistory=<file>` turns on:

1. At the end of a run, the history writes into the file the fingerprint that `-PpitestFingerprint=<hash>` names, the
   SHA-256 of each class file in the class folders of the class path, the test classes that ran each class with a
   mutant, and the result of each mutant. A run that ends before its mutation analysis, such as when a test fails
   without a mutant, leaves the file as it was.
2. The next run takes the result of a mutant from the file only when the fingerprint is the same, the class file of the
   mutant is the same, and each test class that ran the class in either run still exists, reaches the class in the
   class graph, and reaches no class file that changed. It analyzes every other mutant again, and also each mutant that
   timed out or whose minion ended with an error.
3. In the class graph (`ClassGraph`), a class reaches each class that a text of its constant pool names: a class, a
   descriptor, a signature, or a string constant, such as the name that `Class.forName` loads. A class that names
   `ServiceLoader` reaches the implementations of the services that it names, or of every service when it names none,
   and every class reaches the implementations of a service whose interface comes from a library.
4. When a test ran a class that it does not reach in the graph, PIT warns, and the run analyzes the mutants of that
   class again.

`scripts/check-mutation-score.sh` computes the fingerprint from the files that Git does not ignore, except the Kotlin
sources of the subproject, together with the Java version and `PITEST_GRADLE_ARGS`. A change of a resource, a document,
a script, or a build file therefore makes the next run analyze every mutant of the subproject again, and
`rm -r build/pitest-lines/history` does the same. The history file is an output of the task `pitest`, so a run with the
same inputs as an earlier run takes the report and the history file of that run from the build cache of Gradle.

## Gaps

The consequences of ADR 012 and ADR 024 list the gaps of the check, such as a change that lowers the score of an
unchanged line by deleting a test or by changing the code that a test reaches through another class, a class that
Kotlin generates for a lambda inlined from a file of another package, and a test that reads a file outside the
fingerprint, such as a Kotlin source of its own subproject. The weekly run shows a class that falls below a threshold
through one of them. No CI job checks that the author ran the script, so the review of a pull request must
look for its table.

## Costs

* The script runs the coverage stage of PIT with all tests of each subproject with a changed file, as a full run does,
  so a change of one line of `cli` still runs all tests of `cli` once.
* Each mutant that times out in the run and in the rerun runs its tests until the timeout twice. A run over the same
  lines in a worktree without the history of the run takes the whole time again, which is the reason for the rule of one
  run on each branch in AGENTS.md. ADR 012 records the time of such a run.
* A mutant that makes a fast test loop forever takes about 4 seconds before it counts as timed out, the constant part
  of the timeout of PIT ([checkout.md](checkout.md#timeouts-on-a-busy-machine)).
