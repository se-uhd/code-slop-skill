# Build, hooks, and CI of a code-slop checkout

In a checkout of code-slop, the hooks check each change with the jar that the checkout builds, while the push check
runs the jar of a pinned release. [AGENTS.md](../../AGENTS.md) lists the steps of the build and the rules for a change
in this repository, and the check of the mutants on the changed lines of a change is in
[mutation-testing.md](mutation-testing.md).

## Thresholds

Each number of a rule, a check, a limit, a threshold, or a default has its source next to it, in a comment of the
form that [ADR 023](../adr/023-a-source-for-each-number.md) sets, and detekt `MagicNumber` requires a named constant
for a number in the Kotlin production code. `gradle.properties` holds the minimums of the coverage check and the
thresholds of PIT, whose source is [ADR 007](../adr/007-coverage-and-mutation-minimums.md). The CPD limit of 100 tokens
in `build-logic/src/main/kotlin/de/seuhd/codeslop/checks-conventions.gradle.kts` is the default of the
maven-pmd-plugin ([ADR 002](../adr/002-checks-of-the-build.md)). A threshold must not be lowered, and a new
measurement can raise it.

## Tests of the running time

A test of the running time bounds a measure that the load of the machine cannot change, and a wall-clock limit only
ends a hang ([ADR 010](../adr/010-test-classes-in-parallel-processes.md)). For code in the JVM, the test bounds the CPU
time of its thread (`withCpuTime`), which does not grow while the thread waits for a CPU. For code that starts Git, such
as the push check in `PushCheckTimeTest`, it bounds the number of processes that the JVM starts, which the JFR event
`jdk.ProcessStart` records (`withProcessStarts`). Each such test runs in a thread of its own with a wall-clock limit of
120 seconds (`HANG_SECONDS`), so that a loop ends the test. Only a test of a time limit of the code measures the
wall-clock time, such as the test that `Shfmt` stops a run of shfmt that does not finish.

## Weekly PIT run

`.github/workflows/run-pitest.yml` runs PIT over every class each Monday and on a manual run, in the six jobs that
ADR 007 lists, each with the thresholds of `gradle.properties`. `scripts/run-pitest-job.sh "<tasks>" ["<packages>"]
["<excluded packages>"]` runs one job, also on a laptop, and with `CI` set it verifies the dependencies strictly. Each
job uploads its PIT reports as an artifact of the run.

### Gradle dependencies

A run installs its tools from scratch, without the cache of mise, so that no cache of another run changes what PIT
tests, and each PIT job starts with an empty Gradle home. One job of each run downloads the dependencies, and the PIT
jobs read them from an artifact of the same run:

* `scripts/download-pitest-dependencies.sh <archive>` runs the tasks that a PIT job runs before PIT itself, resolves
  both classpaths of the task `pitest` (`downloadPitestDependencies`), and packs the folder `modules-2` of the Gradle
  home without its lock files.
* The job `download-pitest-dependencies` of `run-pitest.yml` runs this script and uploads the archive. The PIT jobs
  start after it, and they do not run when it fails.
* Each PIT job unpacks the archive as the read-only dependency cache of Gradle (`GRADLE_RO_DEP_CACHE`) and runs Gradle
  offline. It does not send a request to Maven Central, and a dependency that the archive lacks fails the job at once.

Maven Central then gets the requests of one job per run, and no job reads a cache that another run wrote (ADR 007).
The script runs the build twice, the second time in a new daemon and with a new project cache, because after one build
an offline build cannot verify the signatures of some POM and module files.

### Timeouts on a busy machine

PIT counts a mutant as detected when its test times out, and also when its minion dies (`RUN_ERROR`). When a busy
machine slows a test down during the runs of the mutants, but not during the run without mutants that measures its
normal time, the test times out although the mutant survives. PIT therefore allows a test 3 times its normal time plus
4 seconds (`build-logic/src/main/kotlin/de/seuhd/codeslop/pitest-conventions.gradle.kts`). A test may then run 3 times
as slowly as without load before its mutant counts as detected, and a greater slowdown still makes a surviving mutant
count as detected.

When a run passes and its log shows that a minion died, `scripts/run-pitest-job.sh` runs PIT once more, and it fails
when a minion dies again, because the mutant of that minion counts as detected. Each run passes `--rerun` to the PIT
tasks. Otherwise Gradle skips the task of the second run as up to date, or takes the result of an earlier run from its
build cache, and the log does not show a lost minion. PIT 1.30 cannot run a single mutant again, and its history of
earlier results needs a plugin, so running only the timed-out mutants again would run their classes again, which hold
the slowest tests. Counting every `RUN_ERROR` as surviving would be wrong as well, because a mutant whose code ends the
JVM, such as through `exitProcess`, ends its minion in every run.

## Hooks in a code-slop checkout

In a code-slop checkout, the hook configurations and the Git hook `post-commit` run the jar that the checkout builds in
`cli/build/libs`, so that code-slop checks its own changes with its own code. Each hook command of these configurations
reads the event with jq, which `mise.toml` pins, and runs the wrapper script `plugins/code-slop/hooks/run-code-slop.sh`
with `CODE_SLOP_JAR` set to `cli/build/libs`, also when the variable names another jar, because the code of another
release can pass a change that the checks of the checkout refuse. Each hook command passes the folder of the project
with `--root`: `$CLAUDE_PROJECT_DIR` in `.claude/settings.json`, and in `.codex/hooks.json` the top level of the folder
that the event names as `cwd`, or of the folder of the hook for an event without `cwd` (`(.cwd // ".")`), in which the
hook command also resolves the paths of a patch. In `.claude/settings.json`, the hook commands at the start of a session
and at the end of a turn also pass the worktree of `cwd`, when it is another one of the project. They run the wrapper
script and the jar of `$CLAUDE_PROJECT_DIR`, so they also check a linked worktree without a jar. Without jq, each hook
command prints a note and lets the call run. At the end of a turn, the user sees this note and every other output that
does not block ([ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md)). The hook command before a shell
command starts the JVM only for a command that holds a string of a refusal ([push guard](../reviews/push-guard.md)), so
the other commands do not start it. At the start of a session of Claude Code, the hook command also sets `CODE_SLOP_JAR`
to the folder of this jar for the skills, in the file that `CLAUDE_ENV_FILE` names. `post-commit` builds the jar with
`gradle :cli:shadowJar` before each scan and runs it through the wrapper script with `CODE_SLOP_JAR=cli/build/libs`.
`commit-msg` runs git-sumi without `exec`, so that a line that another tool appends to the hook, such as
`install-lint-hooks` of ai-slop, runs after a passed check.

`gradle :cli:shadowJar` writes the jar to `cli/build/shadow`, and the task `installJar` installs it into
`cli/build/libs`. [ADR 011](../adr/011-one-jar-per-run.md) states how the task installs the jar and deletes the jars of
other versions, and why the wrapper script starts a jar from a `CODE_SLOP_JAR` folder through a hard link of its own.
`installJar` never comes from the build cache, because Gradle would unpack a cached jar straight into the folder. The
hook configurations never build, so they run the jar of the last build. After a pull that adds a command or an
option, that jar can lack it. The command then exits with 2, and every call runs, so run `gradle :cli:shadowJar` as for
a missing jar.

The `postinstall` hook of `.config/code-slop/mise.toml` ([ADR
037](../adr/037-tools-that-mise-trusts-only-on-request.md)) builds this jar outside CI, that is, when `CI` is empty, as
in the scripts in `scripts/`, so a fresh clone has the jar after the first step in AGENTS.md. mise reports a failed
build only as a warning, and its command `install` still exits 0. Without the jar, such as after `gradle clean` or in a
new worktree, each command exits with 2 and the note of the wrapper script, which holds the folder in `CODE_SLOP_JAR`
and only the advice to put a jar there, and every call runs. The wrapper script takes a value of `CODE_SLOP_JAR` for a
folder when it is a directory, or when it is not a file and its name does not end in `.jar`, as `cli/build/libs` before
the first build. The wrapper script never falls back to a pinned release while `CODE_SLOP_JAR` is set, so a hook in the
checkout does not run the code of another release. A `pre-push` hook never runs the jar of the checkout, since it runs
the wrapper script without `CODE_SLOP_JAR` ([the pre-push hook](../consumers/agent-clients.md#the-pre-push-hook)). The
hook `.githooks/pre-push` of this repository runs the push check of the release that the repository pins, as step 8 of
[release.md](../release.md#steps) describes.
