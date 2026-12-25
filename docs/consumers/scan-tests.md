# The command `scan-tests`

`scan-tests` runs the detectors of the test rule set on the test files of a repository.
[detectors.md](../design/detectors.md) says what each detector reads and decides.

## Command and rows

`code-slop scan-tests [--warnings | --list] [<path>...]` scans the given test files and the test files in the given
folders, or every test file in the repository, and prints each error as `path:line: [kind] message`, where the kind of
a finding of a detector is its rule ID or variation ID ([ADR 018](../adr/018-rule-ids-from-established-terms.md)). It
skips a given path that is not a test file. A detector runs on a test file when the profile of the detector applies to
the file and the file is in the language of that profile. The exit codes are those of the checks. `scan-tests` runs
the detectors of `neverfail-test`, `fragile-test`, and `flaky-test` with their variations. It also reports the
suppression comments that are not valid and the decisions of the configuration, such as a rule that `[rules]` turns
off without a reason, which belong to no rule. `untested-requirement` has no detector.

The other rows of `scan-tests` name in their kind what they found:

| Rows | Kinds |
|---|---|
| A suppression comment that is not valid or covers no finding | `misplaced-suppression-comment`, `suppression-comment-without-rule-id`, `suppression-comment-with-unknown-rule-id`, `suppression-comment-without-reason`, `unused-suppression-comment` |
| A setting that removes findings | `exclusion-without-reason`, `setting-without-reason`, `rule-turned-off-without-reason`, `data-glob-without-match`, `unknown-rule-id`, `variation-in-rules-table`, `unknown-setting`, `invalid-setting` |
| The baseline | `stale-baseline-entry`, `malformed-baseline`, `tolerated-error-count` |
| A failure | `unreadable-test-file`, `invalid-root`, `unsafe-path` |
| A note | `exclusion`, `rule-turned-off`, `query-setting`, `rule-setting`, `suppression-comment-example`, `reported-issue-count`, `files-read-outside-git`, `no-test-file`, `skipped-symbolic-link`, `unread-shell-file` |

`--warnings` also prints the findings of the heuristic detectors, which only the review skills judge. Errors go to
stderr and warnings to stdout. `scan-tests --list` scans nothing and prints a row `[test-file] <path>`,
`[support-file] <path>`, or `[data-file] <path>` for each file that the scan reads, among the given files or in the
whole repository. It never exits with 1, and `--list` together with `--warnings` is a usage error.

## Test files and support files

`scan-tests` reads test files in Kotlin, Go, TypeScript and JavaScript, Swift, shell, and Python. Each test file gets
the detectors for every language, which belong to `fragile-test`, and the detectors of the profiles that apply to it.
Python has no test profile, so Python tests get only the detectors for every language, which read the `assert`
statement, docstrings, and indented blocks of Python. The Bats profile applies to a file with `@test` or with a `bats`
shebang, so a shunit2 test, such as `files_test.sh`, also gets only the detectors for every language. These six
languages have test patterns, and `[tests] include` adds files only in them. `scan-tests` does not read Lua tests,
because Lua is a row of `CommentLanguages` without test patterns. No profile covers busted, the Lua test framework, so
`fragile-test` cannot read its assertions, and a scan of Lua tests would apply `fragile-test` to only some of them.
[Frameworks without a profile](#frameworks-without-a-profile) lists the other frameworks that no profile covers.

A support file is a file that the tests use and that does not hold a test, such as a stub script that a test puts on
its path or a file that a test loads. `scan-tests` treats a script without an extension in a test directory, such as
a stub in `tests/nas-acme/`, as a support file when its shebang names the interpreter of a language that `scan-tests`
reads (`TestFiles.supportOf`). On such a stub, it runs only the detectors that read stubs (`SupportDetector`), with the
profiles of the stub language regardless of their markers. These are `fragile-test` for Bats and Node.js, which also
finds `args.slice(4)`, and `neverfail-test` for Node.js, which finds a parameter with a leading underscore in a member
of a fake class that implements an interface of the production code.

## Skipped files

`scan-tests` skips the files that Git ignores. It also skips the generated files and third-party code that a language
adapter declares as globs relative to the root: `build/**` and `.gradle` for Kotlin, `vendor/**` for Go, `.build/**`
for Swift, `node_modules`, `dist/**`, `*.d.ts`, and `*.min.js` for TypeScript, and the vendored and installed Python
packages, such as `_vendor`, `site-packages`, `.venv`, and `.tox`. A directory named `build` or `vendor` deeper in the
tree, such as a Go package, holds sources and is scanned. Another generated test file needs an entry of
`[tests] exclude` with its reason, since nobody can fix a finding there. Outside a Git working tree, or without Git,
`scan-tests` walks the files on disk without the generated ones and reports this. A root that does not exist is a
failure.

`scan-tests` and the comparison with HEAD do not read a file with a symbolic link on its path, such as a linked helper,
a linked test, or a production file in a linked folder. A test file with a link on its path gets the note
`skipped-symbolic-link` (`ScanContext.link`).

## `[tests]`

The table `[tests]` in `code-slop.toml` sets `include` globs for the test files and `exclude` entries of the form
`{ path = "<glob>", reason = "<reason>" }`. Its `data` globs name the data files of the production code that no string
literal names, such as a file that a Go directive embeds or a path that the code builds from parts. A scan fails on a
`data` glob that does not match such a file. `baseline` sets the path of the [baseline](#baseline), and `heuristics`
the treatment of the [heuristic rules](#heuristic-rules). `[tests.queries]` declares the queries of the tests with
`calls`, `present`, and a `reason`, so that `fragile-test` leaves out the texts that a query finds. A scan fails on any
other key, on a value of the wrong type, and on a pattern that is not a regular expression, as `QuerySettings` checks.

`[tests.bats] bash` names the Bash that runs the Bats tests. `neverfail-test` flags a `[[ ]]` or `(( ))` in the middle
of a test only when that Bash is older than 4.1, because such a Bash ignores the failed check.
`[tests.bats.bash-files]` maps a glob to the oldest Bash that runs the files of the glob, such as
`"tests/mac-agent.bats" = "3.2"` for a file that also runs on macOS. A file runs with the Bash of the first glob that
matches it, and the other files run with the Bash of `[tests.bats] bash`.

## Options of a rule

`[rules.<rule ID>]` turns a rule on or off with `enabled`, together with its variations
([ADR 021](../adr/021-one-table-that-switches-the-rules.md)), and it sets `exclude` and the options of the detectors of
the rule and its variations, such as `min-words` of `fragile-test` or `prefixes` of `neverfail-test`. `prefixes` adds
the prefixes of the limit constants in a repository to the limit names that the detectors of `production-logic-in-test`
find (`Limits`): a name with the word `MAX`, `MIN`, or `LIMIT`, or a name of two or more parts that ends with a plural
unit of time, such as `CACHE_SECONDS` or `SHOW_DELAY_MS`.

Each key that removes findings needs a reason. An entry of `[tests] exclude` needs its own `reason`. A rule that
`exclude` narrows, or whose `min-words` is raised above the default, needs the `reason` of its table, as a rule that
`enabled = false` turns off does ([`[rules]`](configuration.md#rules)), and the queries in `[tests.queries]` need the
`reason` of that table. A scan fails without the reason, a plain glob in `[tests] exclude` excludes nothing, and a full
scan prints each excluded path, each rule decision, and the queries, with their reasons.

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
it cannot read, and then fails without a write. A file that Git detects as renamed keeps the counts of its old path:
The scan and `update-baseline` follow renames since the commit that last changed the baseline.

`check-baseline <rev>` fails when the baseline allows more than at the revision or the configuration checks less than at
the revision, and CI runs it against the base of a pull request. The command reads the baseline of the revision at the
path in the configuration of the revision, so moving the baseline does not change the result. A revision without a
baseline allows no errors, and a revision that does not resolve, such as a base that CI did not fetch, fails with exit
code 2. A revision without a baseline and a configuration file is the state before adoption, where no code-slop check
ran, so the first baseline of a change against it passes. The commands for the hooks run the same check
(`BaselineGuard`, [ADR 008](../adr/008-baseline-counts-that-only-fall.md)), which follows renames since the revision.
The rows of these commands have the kinds `written-baseline`, `updated-baseline`, `foreign-baseline`,
`raised-baseline-count` with a row of the kind `advice`, `unknown-commit`, `adoption-of-code-slop`, and
`setup-without-baseline`, and the hooks report a baseline at another path as `moved-baseline`.

## Frameworks without a profile

The frameworks below have no profile, so `scan-tests` applies only the detectors for every language and the profiles
that do apply, such as the JVM or Node.js profile.

| Framework | What `scan-tests` does with its tests |
| --- | --- |
| pytest and unittest | `fragile-test`, with the Python `assert` and the unittest assertions. No rule finds `assert True`, `time.sleep`, `pytest.mark.skip`, `pytest.raises(Exception)`, or `match=`, and `neverfail-test` does not count a Python assertion. Django `tests.py` and unittest `test*.py` without `_` are not test files. |
| Kotest | The JVM rules, such as `fixed-wait` for `Thread.sleep`. `neverfail-test` and `fragile-test` miss `shouldBe`, `xtest`, and `shouldThrow`, and `neverfail-test` does not count a Kotest assertion. |
| Hamcrest and Truth | The JVM rules. `neverfail-test` misses `assertThat(1, equalTo(1))` and `assertThat(true).isTrue()` of Truth. |
| JUnit 4 | The JVM rules and the JUnit 5 rules that read `org.junit.`. `neverfail-test` misses `@Test(expected = Exception::class)` and `ExpectedException`, and a test with `org.junit.Test` in a project with only the Jupiter engine. |
| Mocha, Chai, Jasmine, and `require('assert')` | The Node.js rules. `neverfail-test` and `flaky-test` miss `describe.only`, `this.retries`, `expect(1).to.equal(1)`, `fdescribe`, and `assert.equal(1, 1)` without a `node:test` marker. |
| Cypress | No test files, because Cypress names its tests `*.cy.ts`. |
| The default names of `node:test` | `order-test.js`, `order_test.mjs`, `test-order.js`, and the files under `test/` are not test files. |
| gotest.tools, is, quicktest, and gomock | The rules of the `testing` package. `neverfail-test` misses their assertions and `cmp.Diff` of a value with itself, and `overcoupled-test` misses `.Times(3)` and `gomock.InOrder`. The gomock profile lists only the expectations of its mocks, which are not test inputs. |
| swift-testing | `fragile-test`. `neverfail-test` and `fixed-wait` miss `#expect(true)`, `@Test(.disabled())`, and `Task.sleep` in a file without `import XCTest`. |
| shunit2 and other shell tests | `fragile-test`, with the first two arguments of an assertion such as `assertEquals`, although in shunit2 one of them may be the message. |
| busted for Lua | No test files ([Test files and support files](#test-files-and-support-files)). |

The existing profiles also miss these forms:

- `testing-implementation-details` misses `Whitebox.setInternalState` of PowerMock, `ReflectionHelpers.setField` of
  Robolectric, and the private calls of a MockK spy. It also misses Kotlin Multiplatform source sets, such as
  `src/commonMain`.
- `overcoupled-test` misses Sinon call counts, such as `sinon.assert.callCount`.
