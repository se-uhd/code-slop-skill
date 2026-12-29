# The command `scan-tests`

`scan-tests` runs the detectors of the test rule set on the test files of a repository.
[detectors.md](../design/detectors.md) says what each detector reads and decides.

## Command and rows

`code-slop scan-tests [--warnings | --list] [<path>...]` scans the given test files and the test files in the given
folders, or every test file in the repository, and prints each error as `path:line: [kind] message`, where the kind of
a finding of a detector is its rule ID or variation ID ([ADR 018](../adr/018-rule-ids-from-established-terms.md)). It
skips a given file that is neither a test file nor a support file, and it prints the note `no-test-file` when it skips
every given file. A given path that does not exist is a failure. A detector runs on a test file when the profile of the
detector applies to the file and the file is in the language of that profile. The exit codes are those of the checks.
`scan-tests` runs the detectors of `neverfail-test`, `fragile-test`, and `flaky-test` with their variations. It also
reports the suppression comments that are not valid and the decisions of the configuration, such as a rule that
`[rules]` turns off without a reason, which belong to no rule. `untested-requirement` has no detector.

The other rows of `scan-tests` name in their kind what they found:

| Rows | Kinds |
|---|---|
| A suppression comment that is not valid or covers no finding | `misplaced-suppression-comment`, `suppression-comment-without-rule-id`, `suppression-comment-with-unknown-rule-id`, `suppression-comment-without-reason`, `unused-suppression-comment` |
| A setting that removes findings | `exclusion-without-reason`, `setting-without-reason`, `rule-turned-off-without-reason`, `data-glob-without-match`, `unknown-rule-id`, `variation-in-rules-table`, `unknown-setting`, `invalid-setting` |
| The baseline | `stale-baseline-entry`, `malformed-baseline`, `tolerated-error-count` |
| A failure | `unreadable-test-file`, `missing-file` for another given path that does not exist, `invalid-root`, `unsafe-path`, `unread-shell-file` when shfmt is missing or fails |
| A note | `exclusion`, `rule-turned-off`, `query-setting`, `build-tag-setting`, `rule-setting`, `suppression-comment-example`, `reported-issue-count`, `files-read-outside-git`, `no-test-file`, `skipped-symbolic-link`, `glob-without-match`, `missing-bash-version`, `unread-shell-file` for a file that shfmt cannot parse |

`--warnings` also prints the findings of the heuristic detectors, which only the review skills judge. Errors go to
stderr and warnings to stdout. `scan-tests --list` scans nothing and prints a row `[test-file] <path>`,
`[support-file] <path>`, or `[data-file] <path>` for each file that the scan reads, among the given files or in the
whole repository. It never exits with 1, and `--list` together with `--warnings` is a usage error. `--list` accepts a
path that does not exist, because a list of changed files can name a deleted file.

A scan that needs to read a shell file fails when shfmt is missing, does not finish within 60 seconds, or fails for
another reason than the text of the file ([ADR 029](../adr/029-files-of-a-language.md)). The exit code is 2, or 1 when
the scan also has a finding. One row stands for all shell files when shfmt is missing. The scan then reports no
`stale-baseline-entry` for a shell file. The commands for the hooks print these rows as notes.

## Test files and support files

`scan-tests` reads test files in Kotlin, Go, TypeScript and JavaScript, Swift, shell, and Python. Each test file gets
the detectors for every language, which belong to `fragile-test`, and the detectors of the profiles that apply to it.
Python has no test profile, so Python tests get only the detectors for every language, which read the `assert`
statement, docstrings, and indented blocks of Python. The Bats profile applies to a file with `@test` or with a `bats`
shebang, so a shunit2 test, such as `files_test.sh`, also gets only the detectors for every language. These six
languages have test patterns, and `[tests] include` adds files only in them. `scan-tests` does not read Lua tests,
because Lua is a row of `CommentLanguages` without test patterns. [scan-tests-limits.md](scan-tests-limits.md) lists
the frameworks that no profile covers, and the forms that the profiles miss.

A support file is a file that the tests use and that does not hold a test, such as a stub script that a test puts on
its path or a file that a test loads. `scan-tests` treats a script without an extension in a test directory, such as
a stub in `tests/nas-acme/`, as a support file when its shebang names the interpreter of a language that `scan-tests`
reads (`TestFiles.supportOf`). On such a stub, it runs only the detectors that read stubs (`SupportDetector`), with the
profiles of the stub language regardless of their markers. These are `fragile-test` for Bats and Node.js, which also
finds `args.slice(4)`, and `neverfail-test` for Node.js, which finds a parameter with a leading underscore in a member
of a fake class that implements an interface of the production code.

## Skipped files

A scan of the whole repository or of a folder leaves out the files that Git ignores. A clone lacks these files, so their
findings would fail the scan on one machine and not in CI. `scan-tests` checks an ignored file when a call names it. It
skips the generated files and third-party code that a language adapter declares as globs relative to the root:
`build/**` and `.gradle` for Kotlin, `vendor/**` for Go, `.build/**` for Swift, `node_modules`, `dist/**`, `*.d.ts`, and
`*.min.js` for TypeScript, and the vendored and installed Python packages, such as `_vendor`, `site-packages`, `.venv`,
and `.tox`. A directory named `build` or `vendor` deeper in the tree, such as a Go package, holds sources and is
scanned. Another generated test file needs an entry of `[tests] exclude` with its reason, since nobody can fix a finding
there. Outside a Git working tree, or without Git, `scan-tests` walks the files on disk without the generated ones and
reports this. A root that does not exist is a failure.

`scan-tests` and the comparison of a change with its base do not read a file with a symbolic link on its path, such as a
linked helper, a linked test, or a production file in a linked folder. A test file with a link on its path and a linked
file that a test loads get the note `skipped-symbolic-link` (`ScanContext.link`, `SupportFiles.links`), since
`neverfail-test` can report a test whose checks are in the linked file. A loaded file in a linked folder gets no note.

## `[tests]`

The table `[tests]` in `code-slop.toml` sets `include` globs for the test files and `exclude` entries of the form
`{ path = "<glob>", reason = "<reason>" }`. Its `data` globs name the data files of the production code that no string
literal names, such as a file that a Go directive embeds or a path that the code builds from parts. A scan fails on a
`data` glob that does not match such a file, and a full scan prints the note `glob-without-match` for a glob of
`include` or `exclude` that does not match a test file or a support file. `baseline` sets the path of the
[baseline](#baseline), and `heuristics` the treatment of the [heuristic rules](#heuristic-rules). `[tests.queries]`
declares the queries of the tests with `calls`, `present`, and a `reason`, so that `fragile-test` leaves out the texts
that a query finds. A scan fails on any other key, on a value of the wrong type, and on a pattern that is not a regular
expression, as `QuerySettings` checks.

`[tests.bats] bash` names the Bash that runs the Bats tests. `neverfail-test` flags a `[[ ]]` or `(( ))` in the middle
of a test only when that Bash is older than 4.1, because such a Bash ignores the failed check.
`[tests.bats.bash-files]` maps a glob to the oldest Bash that runs the files of the glob, such as
`"tests/mac-agent.bats" = "3.2"` for a file that also runs on macOS. A file runs with the Bash of the first glob that
matches it, and the other files run with the Bash of `[tests.bats] bash`. Without a setting for a file, the rule
flags no such check in it, and a full scan prints the note `missing-bash-version` for the first one.

`[tests.go] exempt-build-tags = ["probe"]` exempts Go test files from `fixed-wait` and from the check for a test that
only logs. It covers a file that plain `go test` never builds and that a run with some of these tags builds. By
default, no tag is exempt.

## Options of a rule

`[rules.<rule ID>]` turns a rule on or off with `enabled`, together with its variations
([ADR 021](../adr/021-one-table-that-switches-the-rules.md)), and it sets `exclude` and the options of the detectors of
the rule and its variations, such as `min-words` of `fragile-test` or `prefixes` of `neverfail-test`. `prefixes` adds
the prefixes of the limit constants in a repository to the limit names that the detectors of `production-logic-in-test`
find (`Limits`): a name with the word `MAX`, `MIN`, or `LIMIT`, or a name of two or more parts that ends with a plural
unit of time, such as `CACHE_SECONDS` or `SHOW_DELAY_MS`.

Each key that removes findings needs a reason. An entry of `[tests] exclude` needs its own `reason`. A rule that
`exclude` narrows, or whose `min-words` is raised above the default, needs the `reason` of its table, as a rule that
`enabled = false` turns off does ([`[rules]`](configuration.md#rules)). The queries in `[tests.queries]` and the tags in
`[tests.go]` need the `reason` of their table. A scan fails without the reason, a plain glob in `[tests] exclude`
excludes nothing, and a full scan prints each of these decisions with its reason.

## Heuristic rules

`heuristics = "report"` prints the findings of the heuristic rules that have a baseline (`fragile-test`,
`overcoupled-test`, and `order-dependent-test`) as notes, which neither fail a scan nor count against the baseline, and
`check-changed-files` blocks only on the other findings. The default `"baseline"` counts them as errors, which the
baseline tolerates up to its counts.

## Baseline

The baseline `code-slop-baseline.csv` (`[tests] baseline` sets another path, such as `config/code-slop-baseline.csv`)
holds the number of errors per rule and file that the repository tolerates. It is a CSV file (RFC 4180,
[ADR 005](../adr/005-suppressions-and-baseline.md)) with the header `rule,file,count` and one record per entry. A scan
fails when a file has more errors than its count, and a full scan fails when a file has fewer, so the baseline can only
fall. A line that is not an entry is a failure that names the line, and `update-baseline` then leaves the file
unchanged. `update-baseline` writes the baseline when no file exists at its path, and otherwise lowers it and refuses
to raise it, and it sorts the entries by file and rule. It prints each failure of the scan, such as a test file that
it cannot read or a missing shfmt, and then fails without a write. A file that Git detects as renamed keeps the counts
of its old path: The scan and `update-baseline` follow renames since the commit that last changed the baseline.

`check-baseline <rev>` fails when the baseline allows more than at the revision or the configuration checks less than at
the revision, and CI runs it against the base of a pull request. The command reads the baseline of the revision at the
path in the configuration of the revision, so moving the baseline does not change the result. A revision without a
baseline allows no errors, and a revision that does not resolve, such as a base that CI did not fetch, fails with exit
code 2. A baseline or a configuration of the revision that Git cannot read, such as after a failed fetch in a partial
clone, also fails with exit code 2 and the kind `unreadable-file`. A revision without a baseline and a configuration
file is the state before adoption, where no code-slop check ran, so the first baseline of a change against it passes.
The commands for the hooks run the same check (`BaselineGuard`,
[ADR 008](../adr/008-baseline-counts-that-only-fall.md)), which follows renames since the revision.
The rows of these commands have the kinds `written-baseline`, `updated-baseline`, `foreign-baseline`,
`raised-baseline-count` with a row of the kind `advice`, `unknown-commit`, `adoption-of-code-slop`, and
`setup-without-baseline`, and the hooks report a baseline at another path as `moved-baseline`.
