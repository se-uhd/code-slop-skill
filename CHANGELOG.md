# Changelog

Notable changes to code-slop. The project uses CalVer (`YYYY-0M`, then `YYYY-0M_revN` within a month), as described
in the README. Every release is also a Git tag.

## [Unreleased]

## [2026-12_rev9] - 2026-12-30

### Added

- A repository can pin code-slop in `.config/code-slop/mise.toml` (ADR 037).
- A repository that is a plugin of Claude Code or a package of pi needs this place. A pin in its `mise.toml` stops the
  updates of the plugin where mise provides Git.

### Fixed

- Claude Code can add code-slop-skill as a marketplace where mise provides Git. Before, the `mise.toml` of
  code-slop-skill stopped each Git call in the clone.
- The wrapper script finds the root of the repository also when Git fails. Before, its note named a wrong folder when
  the `mise.toml` of the repository was not trusted.
- The notes of the wrapper script and of the push check name the folder in which `mise install` installs the jar.

### Security

- The wrapper script and the push check refuse a pinned version with `..`. Before, such a version of Java or
  code-slop could start a program of the checked repository.

## [2026-12_rev8] - 2026-12-30

### Added

- The skill `review-documents` checks whether each section of an ADR answers the questions in the comments of the ADR
  template, such as why an option was selected.
- The option `--force` of `install-vendored-copy` overwrites and deletes files whose content HEAD does not hold.
- The command `record-changed-files` records the changed files at the start of a session. `check-changed-files` then
  blocks the end of a turn only for findings in files that changed later.
- The setting `[tests.go] exempt-build-tags` names, with a `reason`, the custom build tags of Go test files that may
  sleep and only log. A full scan prints it as the note `build-tag-setting`.
- `check-changed-files` and `scan-commit-tests` also report a Python test file of pytest or unittest that has fewer
  assertions or more skips without a reason after a change.
- `scan-tests --warnings` lists each limit constant of the production code that a Go test takes as a boundary value, as
  `production-logic-in-test`. These findings do not fail a scan.

### Changed

- The documents, the skills, and the messages use the terms of ai-slop, such as *finding* for a result of a check and
  *rule set* for a file of rules.
- The new terms change no command, key, kind of a row, or file name.
- `GLOSSARY.md` has a section of terms that ai-slop-skill and code-slop share. The original of this section is in
  `GLOSSARY.md` of ai-slop-skill.
- The release workflow scans the tagged commit with Qodana and publishes the jars only after the scan has passed.
- Breaking: `code-slop-detekt` is built with detekt 2.0.0-alpha.8, which analyzes code with Kotlin 2.5.0. A build that
  uses `code-slop-detekt` needs this version of detekt.
- The rule `workaround` accepts a limit of a tool as the reason for a workaround or a disabled inspection only when the
  newest release of the tool still has the limit.
- The reviewers of a change test each reason that it gives for a workaround.
- The rule `speculative-generality` asks to delete code for a case that no requirement names.
- A review of a change lists a defect that the base has in the same way outside the diff, where it does not stop a push.
- `review-diff` and `review-rework` ask for the smallest fix of a finding, and stop when a new finding is about code
  that the rework added.
- `review-diff` and `review-rework` ask to compare the version without a fix and the new one before the next review.
- Before a release of code-slop, the skill `review-tests` has to run on all tests of the repository.
- The tests of code-slop run without the Git configuration of the user, also under PIT.
- The documents, the rules, and the skills give the reason for more decisions, and reasons that a check refuted are
  removed.
- `check-files` also checks a file that Git ignores.
- `check-markdown` checks a file that Git ignores when a call names it, as `scan-tests` and `check-comments` do.
- Breaking: `install-vendored-copy` changes nothing and exits with 2 when HEAD does not hold the content of a file that
  it would overwrite or delete. It reports each such file as `uncommitted-file`.
- Breaking: The commands for the hooks, such as `check-files`, print a row `failed-git-call` and exit with 2 outside a
  Git repository, where they exited with 0.
- `check-push` prints the note `missing-setting` when no configuration of the push sets `[review] required`, since it
  then checks nothing. `required = false` turns the note off.
- The rule `uncontrolled-resource-consumption` asks for time and memory that grow slower than the square of the input
  instead of at most linearly, and it cites CWE-407.
- The rule `workaround` requires the link to a report only where the owner of the dependency has a public place for
  reports.
- The rule `incomplete-fix` accepts a later change that a place for open work holds with its scope, when the
  instructions of the repository name this place.
- The skill `review-tests` reads all test files in batches, with one subagent per batch, and names the test files that
  it left out when the user limits the run.
- The skills `review-tests-diff` and `review-comments-diff` compare with the merge base of the default branch, as
  `review-diff` does. The ref `HEAD` selects only the uncommitted changes.
- The skill `review-documents` and the rule `timeless-documentation` also apply to a file that Git ignores when the user
  names the file.
- The skill `review-diff` starts no critic when the reviewers report no finding.
- The final answer of the skills `review-diff` and `review-rework` lists the questions of the report.
- The build of code-slop shows the summary of the deprecation warnings of Gradle.
- `check-comments` and `check-markdown` print a note of the kind `excluded-path` for a given path when `exclude` leaves
  out all of its files.
- `check-markdown` prints a note of the kind `missing-adr-template` for each folder that holds ADRs when it finds no
  template and therefore reads none of them.
- Breaking: `write-review-record` refuses a report whose section 1 lacks the status `complete` (`incomplete-report`),
  the base and target of the plan (`report-of-another-target`), or a rule category that the changed files need
  (`missing-rule-category`).
- The report template of `review-repo` starts section 1 with the items `Status:`, `Target:`, and `Categories:`, which
  `write-review-record` compares with the plan of the review.
- A repository has to update the skills and the jar together, because the skills of an earlier release write reports
  without these items.
- `review-diff` and `review-rework` plan a review again when the code changed during it, because `write-review-record`
  refuses a report of another base or target.
- A changed instruction for an agent or a changed configuration also starts the reviewer of maintainability,
  architecture, and documentation, and `show-review-plan` lists the rule categories of this reviewer.
- `review-documents` gives a judge a batch of at most 17,000 words instead of 24,000, so that the judge fits into a
  context window of 200,000 tokens. A large run starts about 40% more judges.
- A local build of code-slop verifies its dependencies strictly, as CI does. After an update of a library, it fails
  until `gradle/verification-metadata.xml` has the checksum or the key of the new version.
- The detekt rule `UndocumentedFunctionParameter` also accepts a parameter that the KDoc links, such as `[id]` or `[the
  user][id]`. It reports only a parameter that the KDoc neither links nor names with `@param`.
- ADR 012 gives the reason why the mutants on the changed lines are checked only locally: The result is needed before
  the push.
- The CLI reads TOML with the library tomlj and JSON with the library jackson-core instead of parsers of its own.
- Breaking: A configuration file that is not valid TOML, such as one that defines a table twice, fails with
  `invalid-configuration` and the line. Earlier releases read some of these files.
- Breaking: A mutation report that is not valid JSON, such as one with a line break in a string, is refused. Earlier
  releases read some of these reports.
- The configuration file can use all of TOML 1.1.0, such as hexadecimal numbers and inline tables over several lines.
- A date or a time in the configuration file is reported as a value of the wrong type with the name of its key.
- The CLI jar grows from 4.5 MB to 5.8 MB, and `check-shell-command` takes about 40 to 55 ms longer.
- Breaking: `fixed-wait` and the check for a test that only logs also read a Go test file with a custom build tag, such
  as `e2e`, unless `[tests.go] exempt-build-tags` names its tag.
- `check-baseline` and the commands for the hooks report a tag that a change adds to `[tests.go] exempt-build-tags` as
  `loosened-configuration`.
- Breaking: `overcoupled-test` fails when an assertion compares a call count in `node:test` with another value than 0 or
  1. It no longer warns on other reads of a call count.
- After `fewer-assertions`, `more-skipped-tests`, or `deleted-test-file`, `check-changed-files` and `scan-commit-tests`
  advise to have a subagent judge whether a check is lost, and to restore only what is lost.
- Only a review reports a system test in Kotlin that checks a result or runs its action through a back door.
- Only a review reports a repeated mock of the timers in `node:test` and compared prose.
- Only a review reports a Bats test that takes its expected value from a jq module of the production code, or that
  compares a jq expression with itself.
- Breaking: A baseline entry for such a finding is no longer needed, and a full scan fails until `update-baseline` has
  removed it.
- Breaking: A suppression comment that covers only such a finding of `fragile-test`, `neverfail-test`, or
  `production-logic-in-test` is an `unused-suppression-comment` and has to be deleted.
- Breaking: `check-changed-files` and `scan-commit-tests` report a change that adds a spy bean, a database, or an
  injected field other than a client to a system test in Kotlin as `new-back-door`.
- `new-back-door` also reports an added call on a name that ends in `Service` or `Repository`.
- The advice on `new-back-door` asks to have a subagent read every changed system test and judge whether a request of a
  client could do the same.
- `scan-tests` no longer reports a test function that JUnit does not run, such as one that returns a value. The profile
  names the setting `junit.platform.discovery.issue.severity.critical = INFO`, with which JUnit 5.13 and later fails.
- `scan-tests` takes a Kotlin test for an integration test only by its name or the name of its superclass.
- The tests of code-slop fail when JUnit does not run one of them.
- `check-changed-files` and `scan-commit-tests` count a skip for `more-skipped-tests` only when `scan-tests` does not
  accept its reason.
- With `record-changed-files`, `check-changed-files` compares the tests and the thresholds with the start of the session
  instead of HEAD, so a loss from before the session does not block.
- Breaking: `check-changed-files` and `scan-commit-tests` report a threshold that a build file no longer holds as
  `lowered-threshold`, unless another build file of the change gains the key with at least the same value.
- Breaking: `check-changed-files` and `scan-commit-tests` report a deleted test file with an assertion as
  `deleted-test-file` when the change deletes no production code and adds no test file.
- Breaking: A hook configuration has to call `record-changed-files` at the event `SessionStart` for the sources
  `startup` and `clear`. Without this call, every changed file blocks the end of a turn, as before.
- Breaking: The hook command for the end of a turn has to pass output that does not block in the field `systemMessage`,
  so that the user sees open findings and checks that did not run.
- `check-changed-files` lists the findings in files that did not change in the session last, below the row
  `issues-outside-the-session`, and gives no advice on them. Each such row names the worktree.
- The finding `moved-baseline` stands at the configuration file and names both paths of the baseline.
- With `[hook] review-documents`, `check-changed-files` asks only about new Markdown files that changed in the session.
- Two design documents list the choices of the maintainer that no published source, no default of a tool, and no
  measurement decides, each with an alternative that code-slop does not use.
- `docs/consumers/check-comments.md` no longer advises a repository to take the limit of a doc comment from its own doc
  comments.

### Fixed

- A scan of a file with a very long comment no longer copies the whole comment for each of its lines. A file of 2 MB
  scans in 0.5 instead of 5.2 seconds.
- `check-markdown` finds the code blocks as CommonMark does, such as a block whose fence is longer than a fence in it.
- `check-markdown` no longer skips the lines after such a block or reads the code as text.
- Breaking: `check-markdown` finds each heading of an ADR as CommonMark does, such as an underlined one. A line of text
  above `---` therefore needs a blank line between them.
- `check-markdown` no longer reads a line in an HTML block or in a code block as a heading of an ADR.
- `check-markdown` no longer reports `wrong-number-of-options` for an ADR without the section `## Considered Options`
  when the template marks this section as optional.
- `check-markdown` no longer reads a line in a closed comment or a closed code block as a heading of a changelog.
- Breaking: `check-markdown` reports each version heading of a changelog that is not written as
  `## [<version>] - YYYY-MM-DD`, such as an underlined or an indented one or a line of text above `---`.
- Breaking: `check-comments` derives the anchor of a heading from its text without the markup, as GitHub does, such as
  `use-of-git` for `## Use of [git](git.md)`.
- Breaking: `check-comments` leaves the text of an image out of the anchor of a heading, and keeps the hyphen next to an
  emoji, as in `-installation`.
- Breaking: `check-comments` keeps a combining mark and the variation selector of an emoji such as ❤️ in the anchor of a
  heading, and leaves out a superscript such as `²`.
- `check-comments` accepts an anchor with letters outside ASCII, such as `docs/use.md#größe`.
- `write-review-record` reads a field of a finding whose name is in any markup, such as `` `Severity:` major ``,
  `<b>Severity:</b> major`, `**Severity** : major`, `Severity\: major`, or `Severity&#58; major`.
- `write-review-record` reads a severity and a status in `*` or `_`, such as `Status: *open*`.
- `write-review-record` reads a field in an item of a task list, such as `- [ ] Status: open`.
- `write-review-record` refuses each line of an HTML block with a field name before a colon, also after other text.
- `scan-tests --warnings` no longer reports `isNotNull()` and `isNotEmpty()` before another link of the same chain, as
  in `assertThat(items).isNotEmpty().allSatisfy { ... }`.
- `scan-tests --warnings` reports `isNotEmpty()` only after a function such as `assertThat(x)` or after `then(x)` of
  `BDDAssertions`, and no longer on a Kotlin collection, as in `filter { it.isNotEmpty() }`.
- In `scan-tests`, a suppression comment above a Python test also covers a text that ends in the first column and the
  code after it.
- `scan-tests` ends on a Kotlin file in which the brackets of a call and of an annotation in a group are still open.
- Breaking: A suppression comment on a line that `scan-tests` no longer reports is unused, and `scan-tests` fails until
  it is deleted.
- Breaking: A baseline that counts a line that `scan-tests` no longer reports is stale, and a full scan fails until
  `update-baseline` has lowered the count.
- `scan-tests` accepts an AssertJ assertion that the lambda of `also`, `let`, `run`, or `apply` uses in any way other
  than `println(it)`, as in `let { a -> a.isEqualTo(b) }`. Another argument, such as `::verify`, counts as a use.
- In `also` and `let`, the named parameter counts as a use, or each `it` in a lambda without one, also when it is
  another value, as in `also { items.forEach { save(it) } }`.
- In `run` and `apply`, each `this` and each name without a receiver that can be a member, such as the call in
  `run { save(cart) }`, counts as a use.
- In `run` and `apply`, each function reference counts as a use too, also one on another object, as in
  `run { carts.forEach(Cart::pay) }`, and so does a type with type arguments, such as `Array<Cart>`.
- Breaking: `scan-tests` now fails on an AssertJ assertion whose lambda has no such use but another call, as in
  `run { if (paid) { cart.pay() } }` or `also { a -> items.forEach { it.pay() } }`.
- `scan-tests` accepts an AssertJ assertion that the test assigns to a variable with a declared type or to an existing
  variable.
- `scan-tests` accepts an AssertJ assertion that the test returns with a qualifier or a label, or passes to a call with
  type arguments, as in `verify<Cart>(assertThat(cart))`.
- Breaking: `scan-tests` now fails on an AssertJ assertion in a `val` or `var` without a declared type if the variable
  occurs in the rest of the file only in `println(x)`.
- Breaking: `scan-tests` now fails on an AssertJ assertion in an unused `val` or `var` also in a function on one line.
- Breaking: `scan-tests` now fails on an AssertJ assertion without a check on the line after a `return` without a value.
- `scan-tests` reads a trailing lambda with a label, as in `also check@{ ... }`, as part of its call.
- Breaking: `scan-tests` now fails on `runCatching` with an argument in parentheses or with type arguments in
  `assertTrue(... .isFailure)` and `assertFalse(... .isSuccess)`, as in `assertTrue(runCatching(::pay).isFailure)`.
- `scan-tests` no longer fails on a constant when another check of the chain has a computed value or a lambda, as in
  `assertThat(300).also { it.isEqualTo(cart.total()) }`.
- `scan-tests` no longer fails on a result of `catchThrowable` that the test checks for null in a chain with a lambda
  that uses the assertion, as in `isNotNull().also { log(it) }`.
- The check of the AssertJ assertions takes time linear in the depth of nested scope functions such as `also`.
- Breaking: `scan-tests` reads an argument with a comma in its type arguments as one argument, so it now fails on a
  comparison of such a value with itself, as in `assertThat(x as Map<String, Any>).isEqualTo(x as Map<String, Any>)`.
- Breaking: `scan-tests` reads a call with a union, an array, an object, or a function type without type parameters in
  its type arguments, so it now fails on `expect<string | null>(name).toBe(name)`.
- Breaking: `scan-tests` no longer overlooks a call on the line after a variable or a member with the name of a keyword,
  as in `val kind = cart.type`.
- The checks of fixed waits, of tests that read source text, of broad expected exceptions, and of skips take time linear
  in the depth of the calls and variables around them.
- `scan-tests` runs no detector on a shell file with the note `unread-shell-file`, such as one that shfmt cannot parse,
  and no longer reports a suppression comment of such a file as unused.
- Breaking: `scan-tests` now fails on an integration test that mocks its subject with `mock()` or `mockk()` in a
  property with a declared type, as in `val orders: OrderService = mock()`.
- `scan-tests` reads a loaded helper and the Kotlin production code in a folder that only another language declares as
  generated, such as a Bash helper in `build/` or `vendor/`.
- `check-push` writes "1 changed line" for a push that changes one line.
- A review of the working tree holds each staged file, such as one that `git mv` renamed or that Git ignores.
- `install-vendored-copy` also applies an ignore file that a sparse checkout leaves out, except to a path with `*`,
  `?`, `[`, or a backslash.
- A review of the working tree holds each file outside a sparse checkout, and each untracked file beside a link or a
  nested repository.
- `show-review-plan` and `write-review-record` fail with the message of Git when Git cannot add a file of the working
  tree.
- A record of the working tree leaves out the secret files in a folder that replaced a staged file.
- A follow-up review of the working tree no longer counts every untracked file again when one of them is a link.
- `scan-tests` exits with 2 when the memory does not hold the syntax tree of a shell file.
- Breaking: `scan-tests` fails when it needs to read a shell file and shfmt is missing, does not finish, or fails. A
  repository with shell tests must pin shfmt.
- `update-baseline` fails without a write when shfmt does not read a shell file, so that the baseline keeps the entries
  of the shell files.
- `check-files`, `check-changed-files`, and `scan-commit-tests` print one note for a missing shfmt and not one note per
  shell file.
- The commands for the hooks print the message of Git and exit with 2 when Git fails or is missing.
- `check-changed-files` reports when Git cannot list the changed files, such as with a damaged index.
- `check-files` and `check-changed-files` print a row `unreadable-configuration-file` when Git cannot read the
  configuration of HEAD.
- The push guard also applies when HEAD is damaged, such as on a branch with an empty ref file.
- `check-changed-files --session` blocks the end of a turn again when the fix of one finding moves another finding to
  another line.
- A review of the working tree includes an untracked Markdown or source file with `secret` or `credential` in its name,
  such as `secret-store.kt`. Shell scripts and configuration files with such a name stay excluded.
- `scripts/check-mutation-score.sh` runs a mutant whose minion ended with an error again, as it does a timed-out one,
  and counts it as killed only when PIT detects it again.
- Breaking: `scan-tests` exits with 2 and prints `missing-file` for a given path that does not exist. It prints the note
  `no-test-file` when the given files hold neither a test nor a support file.
- `scan-tests` prints the note `skipped-symbolic-link` also for a linked file that a test loads, such as a Bats helper,
  since it does not count the checks in that file.
- Breaking: `neverfail-test` accepts a `skip` or `todo` with a condition in `node:test`, as in Vitest and XCTest. A
  suppression comment for such a skip is now an `unused-suppression-comment`.
- A full scan prints the note `glob-without-match` for a glob of `[tests] include` or `exclude` that matches no test
  file or support file, and no `exclusion` note for it.
- A full scan prints the note `missing-bash-version` for the first `[[ ]]` or `(( ))` that `neverfail-test` leaves out
  because `[tests.bats]` names no Bash for its file.
- `scan-commit-tests` prints the note `different-working-tree` with the test files of the commit that differ in the
  working tree, from which the scan reads them.
- Without `adrDirectory`, the detekt rule `LineComment` looks for the ADRs in `docs/adr`, `doc/adr`, `docs/decisions`,
  and `doc/decisions`, in the order of `check-comments`, instead of only in `doc/adr`.
- Breaking: `check-comments` without paths reads the files on disk outside a Git repository, except those in `.git`,
  `build`, `.gradle`, and `node_modules`. It checked nothing there and exited with 0.
- `check-baseline` exits with 2 when Git cannot read the baseline or the configuration of the revision, such as after a
  failed fetch in a partial clone, where a raised count could pass.
- Breaking: A hook command of Claude Code for the start of a session or the end of a turn has to pass the project and
  the worktree of `cwd` in one call, each with `--root`.
- `check-changed-files` and `scan-commit-tests` still compare the other files with the base when they cannot read one of
  them, and `failed-comparison` names each file that they could not read.
- The comparison of thresholds no longer reads a type argument in a Gradle script, such as `<Detekt>`, as an XML
  element, so an unrelated line does not change the key of a threshold.
- The comparison of thresholds leaves out the comments of a build file, so a change that turns a threshold into a
  comment gives a finding.
- The comparison of thresholds leaves out numbers that set no minimum, such as `precision` in `codecov.yml`,
  `slowTestThreshold` of Jest, a key that ends in `version`, or a version below `dependencies`.
- The comparison of thresholds reads each coverage target in `codecov.yml`, also below `flag_management`, and the files
  `.codecov.yml`, `.c8rc.json`, `nyc.config.js`, and `stryker.conf.json`.
- `check-baseline` and `check-changed-files` read the last entry of a committed baseline with CRLF line ends.
- The commands for the hooks print `invalid-configuration` and exit with 2 when the configuration of HEAD is not valid
  TOML. They used the default settings without a message.
- `check-changed-files` blocks the end of a turn again after a fix also when a malformed entry of the baseline moved to
  another line.
- Breaking: `scan-tests` now fails on a skip without a reason, such as `t.skip()`, also in a file with
  `import test from 'node:test'`.
- Outside a Git repository, `scan-tests`, `check-comments`, and `check-markdown` print `unreadable-file` with the path
  of a folder that they cannot read, and pass by a folder that they leave out.
- `fragile-test` does not report the text of a key, such as `row["total in euros"]` or `{"total in euros": 3}`, because
  a test has to name the value that it checks.
- `fragile-test` does not report an f-string that a Python test passes to a call, such as the query in
  `assert db.run(f"select the total from {table}") == 3`. An f-string in `dedent` or `re.search` stays
  expected text.

## [2026-12_rev7] - 2026-12-23

### Added

- `code-slop-cli`, a self-contained jar for Java 25 or later, whose commands exit with 0 without an issue, 1 for issues
  or a refusal, and 2 for a usage error.
- Each row of a command has the form `<place>: [<kind>] <message>`, and each refusal of the push guard the form
  `[<kind>] <reason>`.
- The configuration file `code-slop.toml`, `.code-slop.toml`, or `config/code-slop.toml`, in which `[rules]` turns
  each rule on or off, and in which a key that the commands and the skills do not read fails with exit code 2.
- The test catalog with the rules `neverfail-test`, `fragile-test`, `flaky-test`, and `untested-requirement`, whose
  rule IDs are established terms with a source.
- The review catalog with 20 rules in seven rule categories, and the Markdown rules `keep-a-changelog` and
  `architecture-decision-record`.
- Profiles for frameworks such as JUnit 5, Jest, and Bats, with a bad and a good example of each rule and the linters
  that decide a variation of a rule.
- `scan-tests` with detectors for Kotlin, Go, TypeScript and JavaScript, Swift, and Bats, and `scan-tests --list`,
  which lists the test files, the support files, and the data files that the scan reads.
- `[tests] include` for test files in Kotlin, Go, TypeScript and JavaScript, Swift, shell, and Python, where a glob of
  another language adds nothing.
- Support files of the tests in these languages only, so a stub script whose shebang names awk, Perl, sed, jq, or
  osascript is none.
- The reading of shell files through the syntax tree of shfmt 3.15.0, which leaves the forms that ShellCheck reports to
  it.
- A CSV baseline of the existing errors of the test scan, which `update-baseline` writes and lowers and
  `check-baseline <rev>` guards against a raised count or a loosened configuration.
- `check-markdown` for the changelog and the architecture decision records, Vale rules for the word limits of Markdown
  files, and `check-comments` for the comment convention.
- `suggest-tools`, which names the linters of the profiles that apply to a repository and that it neither runs nor
  declines in `[tools] declined`.
- The skills `review-repo` and `review-diff`, in which up to four reviewers try to break the code, each with the rule
  categories whose evidence it produces, and critics check their issues.
- The skill `review-rework`, in which a verifier checks the rework after a review of `review-diff`.
- The skills `review-tests` and `review-tests-diff` for the test catalog, and `review-comments` and
  `review-comments-diff` for the comment convention.
- The skill `review-documents`, whose judge subagents decide for each record of past events in the Markdown documents
  whether it stays.
- `install-vendored-copy`, which copies the plugin and the listed skills into a repository without the plugin, and
  `check-vendored-copy`, which fails on an edited copy and on another file in a directory of the copy.
- The hook commands `check-files` and `check-changed-files`, which the client configurations of Claude Code,
  Codex, and pi call after an edit and at the end of a turn.
- The Git hook `pre-push` with `check-push`, which a repository with `[review] required = true` adds itself as one
  line that runs the copy of `hooks/pre-push`.
- The Git hook `post-commit` with `scan-commit-tests HEAD`, which a repository adds itself.
- The push guard of `check-shell-command` and `check-git-directory-paths`, which refuses `git push --no-verify`, a
  change of `core.hooksPath`, and a write into the code-slop folder by the text of a command or the path of an edit.
- `show-review-plan` and `write-review-record`, which plan a review and store its record with the issues in the Git
  directory, in which a follow-up of fewer than `[review] short-lines` changed lines closes or accepts an issue.
- The refusal of a report by `write-review-record` for a heading in section 3 other than `### I<n>.`, a field line
  outside an issue or twice in one, or an unclosed code fence, each with its line.
- The reading of a report through commonmark-java 0.33.0, so that `write-review-record` finds the headings, the lists,
  and the code blocks that CommonMark finds, also after a quoted diff with an indented fence.
- `check-push`, which refuses a push or a range `<base>..<head>` unless a review record without an open issue leads to
  its tip.
- `code-slop-detekt`, a jar with the detekt rule set `code-slop-comments`, which applies the comment convention to
  Kotlin code.
- `summarize-mutants` for the reports of PIT, Stryker, and Gremlins.
