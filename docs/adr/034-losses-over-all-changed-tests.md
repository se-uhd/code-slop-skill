# When does a change weaken the tests?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.6 (implementation)

## Context

`check-changed-files` compares the changed files with an earlier state, and `scan-commit-tests` compares the files of a
commit with its parent. Both report a change that weakens the tests as a finding of `workaround`, such as a test file
with fewer assertions. A change that removes an assertion from a file often does not weaken the tests, because the
assertion moves to another file, a helper replaces it, or a stricter assertion takes its place. A change can also delete
a whole test file or a threshold. The comparison has to report such a loss, but not a test that goes with its production
code.

## Considered Options

For the state that `check-changed-files` compares with:

* HEAD, with a finding of the session where the file that lost something changed in the session.
* The start of the session.

For the assertions and the skips:

* Compare each changed test file alone.
* Compare the changed test files together.

For the test files and the thresholds that a change removes:

* Compare only what exists before and after the change.
* Report each deleted test file and each removed threshold.
* Report a removed threshold as a lowered one, and a deleted test file only when the change deletes no production code
  and adds no test file.

## Decision(s)

The start of the session, because the changes from before it can hide a loss of the session or look like one. When the
user moved a test to a new file before the session and the agent then removes its assertions, the comparison with HEAD
finds the loss in the old file, which the session left alone. The changed test files together, because a test that moves
to another changed file is no loss, and the last option for the removed files and thresholds, because tests also go with
their code or to a new file.

* With a record of the start (`record-changed-files`), `check-changed-files` compares with HEAD, but takes each file of
  the record as it was then (`StartState.tree`), unless a commit changed the file since and it is no longer as it was
  then. A loss against HEAD in a file that the session left alone appears among the findings that do not block
  ([ADR 016](016-issues-that-the-hook-commands-report.md)). Without a record, the command compares with HEAD.
* `Weakening` adds up the assertions of the changed test files before and after the change. When the sum falls, each
  file that lost assertions gets a finding `fewer-assertions` with its own two numbers, so that a reader finds the
  place. The sum covers the paths of one call of `Weakening.issues`.
* The comparison counts a skip only when `scan-tests` does not accept its reason. A `SkipDetector` decides this for
  both, so the two cannot differ. A skip in a form that no such detector reads counts too. When the sum of these skips
  rises, each file with more of them gets a finding `more-skipped-tests`. The skips of a new test file do not count,
  because they turn off no earlier test, and `scan-tests` reports a skip without a reason there.
* A deleted test file counts with no assertion after the change, and when the sum falls, it gets a finding
  `deleted-test-file`. When the change also deletes a production file or adds a test file, the deleted file does not
  count at all. A production file is a file with source code in a language that code-slop reads, outside the tests,
  their helpers, and their data.
* A threshold that a build file no longer holds is a finding `lowered-threshold`, unless another build file of the
  change gains the same key with at least the same value, because the setting then moved. A deleted build file gives no
  finding when the change deletes production files.
* `BuildFiles` finds the thresholds. The documentation of a tool such as Codecov lists the keys of its file, so the
  profile names those of the thresholds, and no other number of the file counts, such as the drop in coverage that
  Codecov allows. Any other build file can hold names of its own, such as a `gradle.properties` or a configuration in
  TypeScript, so each number counts whose key path holds the word threshold, minimum, or coverage. A path that ends in
  version, concurrency, or slowTestThreshold, or that has `version`, `versions`, or `dependencies` above it, does not
  count. A Groovy map in square brackets adds no part to a path.
* A number in a comment sets no threshold, so a threshold that a change turns into a comment is gone.
* A key can occur several times in a build file. With as many values as before, each value is compared with the one at
  its position. Otherwise each old value takes a new value that is not lower, starting with the largest, and an old
  value without such a partner is lower or gone (`Thresholds`).
* A file that the comparison cannot read gets a finding `failed-comparison`, and the other files are still compared.
* No suppression comment covers these findings ([ADR 005](005-suppressions-and-baseline.md)). A person who agrees with
  the loss keeps the change.

## Consequences

* Git can delete the content that `record-changed-files` stored once it is two weeks old. The comparison of such a file
  then gives `failed-comparison`.
* A loss in one file stays hidden when another changed file gains at least as many assertions. The reviewers ask for the
  reason of each removed assertion under the variation "A change that weakens a check" of `workaround`.
* On 2026-12-27, a comparison of each file alone reported 94 files in 34 of the last 518 commits without merges of four
  repositories, and the comparison of the files together reported 20 files in 15 of these 34 commits. Of twelve files
  that only the first one reported, the assertions of eleven had moved, had been replaced, had repeated another test, or
  had gone with the code that they checked. The twelfth had lost two checks of a message that no other test makes.
* Ten of the 518 commits deleted a test file, and the comparison reported one of them. That commit removed the behavior
  that the test checked but no production file, so the loss was intended. A person has to decide such a case.
* The commands list a renamed file as deleted and added. A renamed test file therefore gives no finding, and a renamed
  production file lets a deleted test file of the same change pass.
* A file in a language that code-slop does not read, such as Java, is no production file. A change that deletes a Java
  class with its Kotlin test gets a finding for the test.
* A threshold that moves below another key of its file, such as into a new block, counts as removed.
* A skip that only a suppression comment covers counts, because a change must not exempt itself from the comparison.
