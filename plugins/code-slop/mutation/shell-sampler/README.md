# Shell sampler

`mutation-run.sh` mutates shell scripts with four operators, one line at a time, and runs the tests that load the
changed file. No mutation tool for shell exists, so the sampler measures what such a tool would add.

| Operator | Change |
| --- | --- |
| `nz` | `-n` and `-z` swapped after `[` or `[[` |
| `guard` | `\|\| cmd` turned into `\|\| : cmd`, for the first command after `\|\|` on the line other than `true` |
| `ret` | `return 1` turned into `return 0` |
| `eq` | `-eq` and `-ne` swapped |

## Run

```sh
mutation-run.sh <repository> <output directory> <workers> <test command> <files...>
```

The test command, such as `bats --tap tests`, runs in a detached worktree of `HEAD` with the worktree as its argument
and prints TAP. The script first runs it without a mutant and stops when a test fails, because a test that fails anyway
would count as a kill of every mutant. It also stops when that run exits with a code other than 0 or reports no test,
as a command that does not exist does, and when `git worktree add` fails. It then writes `results.tsv` with the file,
the line, the operator, the status, the mutated line, and the failing tests separated by `|`. The status is `killed`,
`survived`, `unchanged` when the operator changed nothing, or `invalid` when the run of the mutant reports no test or
fails without a failing test, and the summary leaves an invalid mutant out of the score. A failing test is
`<file>: <name>` when the TAP of bats names its file in the comment after the test, and `<name>` otherwise. A sample of
151 mutants of a repository with 187 bats tests took about 20 minutes with four workers.

## Read

```sh
code-slop mutation --tool shell-sampler <output directory>/results.tsv
```

With `tests.tsv` next to `results.tsv` (the file and the name of every test, separated by a tab), the summary lists the
tests that kill no mutant as `<file>: <name>`. Without it, or when a failing test has no file and several files have a
test of its name, the summary reports the tests that kill no mutant as unknown.
