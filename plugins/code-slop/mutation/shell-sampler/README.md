# Shell sampler

The shell sampler mutates shell scripts and jq modules one mutation at a time and runs the tests that run the changed
file. No mutation tool for shell exists, so the sampler measures what such a tool would add. The sampler is part of the
code-slop jar (`code-slop mutation --tool shell-sampler --run`), and `mutation-run.sh` starts it (see "Run").

The shell lexer finds the strings, the comments, and the programs of other languages in a script, such as the program
of `awk '...'`, `perl -e '...'`, `sed -e '...'`, or `jq '...'`, and the heredoc on the stdin of such a command. A
shell operator changes only shell code. A jq program gets the jq operators, and a program of awk, Perl, or sed stays as
it is.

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

## Tests that run a file

The sampler runs the test files that run the changed file. A shell file runs another file when a word in its commands
ends with the path of the other file, or with its file name and extension, such as `agent.sh` in `load_mac agent.sh` or
`"$REPO_DIR/bin/mac-check"`. A word with a space outside its expansions, such as a message about `install.sh`, does not
name a file, while `"$(dirname "$0")/install.sh"` does.

A shell file also runs the files that it loads with the Bats `load`, `source`, `.`, or `bats_load_library`, which the
sampler resolves as the test scanner does. `load` resolves a path from the directory of the test, and an expansion such
as `$REPO_DIR` stands for any folder, also one with a leading dot, such as `.github/scripts/`. `load` resolves an
absolute path, or a path that leaves the root, to no file, while `source` and `.` read a leading `/` or `..` as any
folders. For these commands, the sampler does not match a path with another file by its file name, so
`load /opt/x/helper.bash` does not run a test for `tests/helper.bash`.

A file also runs the module that a jq program in it includes or imports, such as
`jq -L lib 'include "mac-report"; report'`. A test file runs each file that such a chain reaches, such as a module that
a script includes when the test file runs that script. When no test file runs a file, its mutants are `uncovered`.

## Run

```sh
mutation-run.sh <repository> <output directory> <workers> <test command> (<file>... | --since <commit>)
code-slop mutation --tool shell-sampler --run --tests <test command> [--workers <n>] [--timeout <seconds>]
  (--files <file>,... | --since <commit>) [--root <repository>] <output directory>/results.tsv
code-slop mutation --tool shell-sampler --targets --since <commit> [--root <repository>] <output directory>/results.tsv
```

`mutation-run.sh` starts the command line through the runner `code-slop.sh` of code-slop, which takes the jar from
`CODE_SLOP_JAR`, a file or a directory, or else from the mise configuration of `<repository>`. The sampler creates the
output directory. The test command, such as `bats --tap`, runs in a detached worktree of `HEAD` in
`<output directory>/worktrees`, gets the test files of a mutant as its arguments, and prints TAP. The sampler first runs
it once for each test file without a mutant, and stops when a test fails, because a test that fails anyway would count
as a kill of every mutant. It also stops when that run exits with a code other than 0 or does not report a test, as a
command that does not exist does, and when `git worktree add` fails. The run of a mutant stops after `--timeout`
seconds, or without that option after three times the duration of the runs of its test files without a mutant plus 30
seconds. `--since` mutates the shell scripts and jq modules outside the tests that changed since the commit, and
`--targets` prints these files, separated by commas, or `none`.

The sampler writes `results.tsv` with the file, the line, the operator, the status, the mutated line, and the failing
tests separated by `|`. The status is `killed`, `survived`, `timed-out`, `uncovered` when no test file runs the file, or
`invalid` when the run of the mutant does not report a test or fails without a failing test. The summary leaves an
invalid mutant out of the score. A failing test is `<file>: <name>` when the TAP output of Bats names its file in the
comment after the test, and `<name>` otherwise. `tests.tsv` holds the file and the name of each test, and `tap/` the
output of each run. The command prints the summary at the end.

## Read

```sh
code-slop mutation --tool shell-sampler <output directory>/results.tsv
```

With `tests.tsv` next to `results.tsv`, the summary lists the tests that do not kill a mutant as `<file>: <name>`.
Without `tests.tsv`, or when a failing test has no file and several files have a test of its name, the summary prints
`Tests that do not kill a mutant: unknown`.
