# Shell sampler

The shell sampler mutates shell scripts and jq modules one mutation at a time and runs the tests that run the changed
file. No mutation tool for shell exists, so the sampler measures what such a tool would add. Its runner is in the jar of
code-slop (`code-slop mutation --tool shell-sampler --run`), and `mutation-run.sh` calls it.

The lexer of the shell finds the strings, the comments, and the programs of other languages in a script, such as the
program of `awk '...'`, `perl -e '...'`, `sed -e '...'`, or `jq '...'`, and the heredoc on the stdin of such a command.
An operator of the shell changes only the code of the shell. A jq program gets the operators of jq, and a program of
awk, perl, or sed stays as it is.

| Language | Operator | Change |
| --- | --- | --- |
| shell | `nz` | `-n` and `-z` swapped after `[` or `[[` |
| shell | `guard` | `\|\| cmd` turned into `\|\| : cmd`, for a command other than `true` and no assignment, outside `[[ ]]` and `(( ))` |
| shell | `ret` | `return 1` turned into `return 0` |
| shell | `eq` | `-eq` and `-ne` swapped |
| jq | `boundary` | `<` and `<=` swapped, and `>` and `>=` swapped |
| jq | `and` | `or` turned into `and` |
| jq | `select` | `select(...)` turned into `.` |
| jq | `alternative` | `// x` deleted, up to the next `\|`, `,`, `;`, closing bracket, or `then`, `else`, `elif`, `end`, or `as` |
| jq | `unique` | `unique_by(...)` turned into `unique` |
| jq | `limit` | a number that limits a slice, such as `.[0:64]`, or an argument of `range`, plus 1 |
| jq | `anchor` | `\A` or `\z` deleted from a pattern in a string |

## Tests of a file

The sampler runs the test files that run the changed file. A shell file runs another file when a word of its commands
ends with the path of the other file, or with its name with an extension, such as `agent.sh` in `load_mac agent.sh` or
`"$REPO_DIR/bin/mac-check"`. A word with a space, such as a message that names `install.sh`, names no file. A shell
file also runs a file that it loads with the `load` of bats, and a file runs the module that a jq program in it
includes or imports, such as `jq -L lib 'include "mac-report"; report'`. A test file runs each file that such a chain
reaches, such as a module that a script includes that the test file runs. A file that no test file runs has its
mutants `uncovered`.

## Run

```sh
mutation-run.sh <repository> <output directory> <workers> <test command> (<file>... | --since <commit>)
code-slop mutation --tool shell-sampler --run --tests <test command> [--workers <n>] [--timeout <seconds>]
  (--files <file>,... | --since <commit>) [--root <repository>] <output directory>/results.tsv
code-slop mutation --tool shell-sampler --targets --since <commit> [--root <repository>] <output directory>/results.tsv
```

`mutation-run.sh` takes the jar from `CODE_SLOP_JAR`, a file or a directory, or else from
`mise where http:code-slop-cli`. The test command, such as `bats --tap`, runs in a detached worktree of `HEAD` in
`<output directory>/worktrees` with the test files of a mutant as its arguments and prints TAP. The sampler first runs
it once for each test file without a mutant and stops when a test fails, because a test that fails anyway would count
as a kill of every mutant. It also stops when that run exits with a code other than 0 or reports no test, as a command
that does not exist does, and when `git worktree add` fails. A run of a mutant stops after `--timeout` seconds, or
after three times the runs of its test files without a mutant plus 30 seconds. `--since` mutates the shell scripts and
jq modules outside the tests that changed since the commit, which `--targets` prints, separated by commas, or `none`.

The sampler writes `results.tsv` with the file, the line, the operator, the status, the mutated line, and the failing
tests separated by `|`. The status is `killed`, `survived`, `timed-out`, `uncovered` when no test file runs the file,
or `invalid` when the run of the mutant reports no test or fails without a failing test, and the summary leaves an
invalid mutant out of the score. A failing test is `<file>: <name>` when the TAP of bats names its file in the comment
after the test, and `<name>` otherwise. `tests.tsv` holds the file and the name of each test, and `tap/` the output of
each run. The command prints the summary at the end.

## Read

```sh
code-slop mutation --tool shell-sampler <output directory>/results.tsv
```

With `tests.tsv` next to `results.tsv`, the summary lists the tests that kill no mutant as `<file>: <name>`. Without it,
or when a failing test has no file and several files have a test of its name, the summary reports the tests that kill
no mutant as unknown.
