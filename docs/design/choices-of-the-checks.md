# Choices of the checks

The tables list choices of the maintainer that neither a published source nor a default of a tool nor a measurement
decides, each with an alternative that code-slop does not use. They cover the checks of tests, comments, and Markdown
files, and [Choices of the reviews and hooks](choices-of-the-reviews-and-hooks.md) covers the reviews, the hooks, and
the build and the releases of code-slop.

## Files that the checks read

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| A scan of a whole repository without a test file exits with 0 and prints the note `no-test-file`. | A failed scan, as in pytest with exit code 5, and an option for a repository without tests, as in Jest. | [scan-tests.md](../consumers/scan-tests.md) |
| A file below a folder with one of 14 names, such as `mocks` or `spec`, or with a dot at the start does not count as production code outside a source set such as `src/main`. A test that copies a text of `.github/scripts/run.sh` therefore gives no finding. | Only the names that a tool documents, such as `testdata` and `__tests__`, and a tested script below `.github/scripts` as production code. | [`TestFiles.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/tests/TestFiles.kt) |
| Python tests have no profile, so only the detectors for every language read them. `assert True` and `time.sleep(5)` give no finding. | A profile for pytest, or a note that names the rules that did not run. | [scan-tests.md](../consumers/scan-tests.md) |
| `scan-tests` does not read Lua tests. | The detectors for every language on Lua tests, as on Python tests. | [scan-tests.md](../consumers/scan-tests.md) |
| The detectors of fixed waits and of clock reads skip each file that a test loads, so `sleep 5` in `tests/helper.bash` gives no finding. | The detector of fixed waits on loaded files, with an exemption only for stubs. | [detectors.md](detectors.md) |
| shfmt may take 60 seconds for a file. | Another limit, such as 15 or 120 seconds. On 2026-12-27, the slowest of 139 files took 0.19 seconds on an Apple M5 Pro. | [ADR 029](../adr/029-files-of-a-language.md) |
| `check-comments` skips each file below `fixtures`, `__fixtures__`, `testdata`, and `test/resources`, also a configuration file of the tests. No key changes these folders. | A check of `test/resources` that leaves test data to `[comments] exclude`, or a setting for the folders. | [`CheckedFiles.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/check/CheckedFiles.kt) |
| No check recognizes a generated file by a marker in it. A repository lists the paths of its generated files. | An exemption for a file with the line `// Code generated ... DO NOT EDIT.`, which Go defines. | [check-comments.md](../consumers/check-comments.md) |
| A systemd drop-in file `*.conf` has no language, so its comments are not checked. | The language by the name of the folder, such as `app.service.d/`. | [`CommentLanguages.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/lang/CommentLanguages.kt) |
| `check-markdown` checks only the `CHANGELOG.md` in the root of a repository. | A check of each tracked `CHANGELOG.md`, such as one for each plugin in a repository. | [check-markdown.md](../consumers/check-markdown.md) |

## Test rules

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| Compared prose and a repeated production text give a finding from 3 words on, the default of `min-words`. | 2, 4, or 5 words. In six repositories on 2026-12-27, 2 words gave 1,505 findings, 3 gave 886, 4 gave 658, and 5 gave 447. | [scan-tests.md](../consumers/scan-tests.md) |
| No detector reports a misleading test name, an assertion on log output, a double in place of a usable real value, randomness without a seed, an external resource, or parallel tests that share state. Only a review does. | Detectors that warn about the forms that the syntax shows, such as a generator without a seed. | [`tests.toml`](../../plugins/code-slop/rules/tests.toml) |
| A test that reads the production source text is an error in Kotlin. `scan-tests` does not find such a test in Go, Swift, Node.js, and Bats. | A warning in Kotlin, since the rule exempts deliberate checks of the source, such as architecture tests. | [Profiles](../../plugins/code-slop/profiles/) |
| `XCTAssertThrowsError` without a check of the error gives no finding. | A finding for a call without the closure that receives the error, as for `assertThrows(Exception::class.java)` in Kotlin. | [Profile of XCTest](../../plugins/code-slop/profiles/swift/xctest/profile.toml) |
| Retries that an Xcode test plan or the option `--test-rerun-failures` of Node.js sets are not found. | A check of the files `*.xctestplan` and of the command lines that run tests. | Profiles of [XCTest](../../plugins/code-slop/profiles/swift/xctest/profile.toml) and [`node:test`](../../plugins/code-slop/profiles/typescript/node-test/profile.toml) |
| A constant counts as a limit when its name has the part `max`, `min`, `maximum`, `minimum`, or `limit`, or ends with a plural unit of time. `PAGE_SIZE` counts only when `prefixes` names it. | Further words, such as `SIZE`, `BYTES`, and `CHARS`. A name with `SIZE` can also hold a value that is no limit, such as a font size. | [`Limits.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/tests/detectors/common/Limits.kt) |
| Acceptance, end-to-end, component, contract, functional, and smoke tests are exempt from `back-door-manipulation`. | The check of system tests also for acceptance, end-to-end, functional, and smoke tests. | [`Levels.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/tests/detectors/kotlin/Levels.kt) |
| The word `gray-box` and a reason in the KDoc declare a gray-box test. A reason made only of listed filler words, such as `the` and `test`, does not count. | The suppression comment of the other rules, with any reason that holds a letter. | [`Levels.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/tests/detectors/kotlin/Levels.kt) |

## Suppression comments and settings

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| A suppression comment above a class or a `describe` block does not cover the tests inside. | A comment that covers the tests of the class, as `allow-file` covers those of the file. | [configuration.md](../consumers/configuration.md) |
| No suppression comment covers a finding of `comment-is-a-reference`, `short-reference`, or `short-doc-comment`. | A suppression comment for `short-doc-comment`. | [configuration.md](../consumers/configuration.md) |
| `check-comments` does not report a suppression comment that covers no finding. Such a comment can hide a later finding. | A finding for it, as `scan-tests` gives with `unused-suppression-comment`. | [ADR 005](../adr/005-suppressions-and-baseline.md) |
| No suppression comment covers a finding in a Markdown file. An exception needs the rule turned off or the file excluded. | A suppression comment in an HTML comment, as in markdownlint. | [ADR 005](../adr/005-suppressions-and-baseline.md) |
| Each entry of `[tests] exclude` needs a reason. The `exclude` of a rule needs one reason for all its globs. | An entry with its own reason in both places. | [configuration.md](../consumers/configuration.md) |
| `[comments] exclude` and `[markdown] exclude` take globs without a reason, and `check-baseline` does not report a new one. | Entries with a path and a reason, which `check-baseline` reports, as for `[tests] exclude`. | [check-comments.md](../consumers/check-comments.md), [check-markdown.md](../consumers/check-markdown.md) |
| The hooks do not run `suggest-tools`. | A hook that prints the suggested tools as a note. | [ADR 022](../adr/022-tools-that-the-profiles-name.md) |
| A rule ID holds no number word other than `one`. | A rule ID that names the number of its rule, such as `three-line-reference`. | [ADR 018](../adr/018-rule-ids-from-established-terms.md) |

## Comments

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| A reference has at most 3 lines by default. | A setting without a default, which each repository has to give. | [check-comments.md](../consumers/check-comments.md) |
| `short-doc-comment` has no default limit, so a repository that lists the rule has to set one. | A default for every language, such as the 6 and 3 lines of the Kotlin rule. | [check-comments.md](../consumers/check-comments.md) |
| In Kotlin, a reference to an ADR needs text after the number and has one line, or up to 3 lines with a suppression comment. In the other languages, it can have 3 lines by default, and `# ADR-1` alone passes. | One form for all languages. | [`LineComment.kt`](../../detekt/src/main/kotlin/de/seuhd/codeslop/detekt/LineComment.kt), [`CommentPolicy.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/checks/comments/CommentPolicy.kt) |
| A comment that points to a document of the repository is a finding by default, since `references` holds only `adr` and `external`. | `doc` in the default of `references`. | [check-comments.md](../consumers/check-comments.md) |
| A private Kotlin declaration must not have a KDoc, also when it is a class or an object. An internal one may have one by default. | A rule only for private functions and properties, as in detekt. | [`PrivateKDoc.kt`](../../detekt/src/main/kotlin/de/seuhd/codeslop/detekt/PrivateKDoc.kt) |
| In Kotlin, each interface that is neither private nor internal, each function that it declares without `override`, and each class with `@ConfigurationProperties` needs a KDoc. | A KDoc only for the supported entry points of a library, or the rule off by default. | [`UndocumentedContract.kt`](../../detekt/src/main/kotlin/de/seuhd/codeslop/detekt/UndocumentedContract.kt) |
| By default, a KDoc has at most 6 lines on a type and 3 on another declaration. | No default limit, as for the doc comments of the other languages. | [ADR 023](../adr/023-a-source-for-each-number.md) |
| A KDoc tag, such as `@param`, has one line. | Continuation lines, as in the Kotlin style guide of Android. | [`KDocLength.kt`](../../detekt/src/main/kotlin/de/seuhd/codeslop/detekt/KDocLength.kt) |
| A comment above a setting is a doc comment in TOML and YAML. In systemd units, `.shellcheckrc`, and `newsyslog.conf`, it must be a reference. | A doc comment in these three formats too, as in the example of the ShellCheck manual. | [languages.md](languages.md) |
| The limits of doc comments do not apply to Python docstrings, and no note says so. | A note for a repository that sets such a limit for Python. | [Python profile](../../plugins/code-slop/profiles/python/comments/profile.toml) |

## Changelog and ADRs

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| The sections of a release have the order Added, Changed, Deprecated, Removed, Fixed, Security. | Any order, or an order that starts with Security. | [check-markdown.md](../consumers/check-markdown.md) |
| Apart from section headings and link targets, a release holds only bullets that start with a hyphen and a space, and continuation lines with an indentation of two spaces. | A summary above the first section, as Keep a Changelog 2.0.0 allows, and markdownlint for the form of the bullets. | [check-markdown.md](../consumers/check-markdown.md) |
| The numbers of the ADRs in a folder run from 1 without a gap, so `0000` is a finding. No key turns off only this check. | Findings only for duplicate numbers, and `0000` as a first number, as in MADR. | [check-markdown.md](../consumers/check-markdown.md) |
| `min-options` is 0 by default, so an ADR with an empty list of options passes. | A default of 2, the value that code-slop sets for its own ADRs. | [check-markdown.md](../consumers/check-markdown.md) |

## Lengths

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| An ADR has at most 1,190 words, a reading time of 5 minutes. | The 1,666 words of another document, a reading time of 7 minutes. | [ADR 013](../adr/013-word-limits-for-markdown-files.md) |
| The limit of 35 words in a table cell applies only to ADRs. A table in another document has no limit. | The same limit for the tables in `README.md` and `docs/`. | [ADR 013](../adr/013-word-limits-for-markdown-files.md) |
| A Markdown line of code-slop has at most 120 characters. | 80 characters, the default of markdownlint. | [`.markdownlint-cli2.yaml`](../../.markdownlint-cli2.yaml) |
| One `max-line-length` applies to the comments of every language in a repository. | A maximum for each language, such as 110 characters for TypeScript and 120 for Kotlin. | [languages.md](languages.md) |
| `short-comment-lines` counts a tab as one character. | A width of 4 characters, as in the rule `line-length-limit` of revive. | [languages.md](languages.md) |
