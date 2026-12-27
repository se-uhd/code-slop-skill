# Changelog

Notable changes to code-slop. The project uses CalVer (`YYYY-0M`, then `YYYY-0M_revN` within a month), as described
in the README. Every release is also a Git tag.

## [Unreleased]

### Added

- The skill `review-documents` checks whether each section of an ADR answers the questions in the comments of the ADR
  template, such as why an option was selected.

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
- Before a release of code-slop, the skill `review-tests` has to run on all tests of the repository.
- The tests of code-slop run without the Git configuration of the user, also under PIT.

### Fixed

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
- `scan-tests` follows a value through each destructuring of Kotlin 2.5, such as `val [row, count] = read()` and
  `(val row) = read()`.
- `scan-tests --warnings` no longer reports `isNotNull()` and `isNotEmpty()` before another link of the same chain, as
  in `assertThat(items).isNotEmpty().allSatisfy { ... }`.
- `scan-tests --warnings` reports `isNotEmpty()` only after a function such as `assertThat(x)` or after `then(x)` of
  `BDDAssertions`, and no longer on a Kotlin collection, as in `filter { it.isNotEmpty() }`.
- A suppression comment on a line that `scan-tests` no longer reports is unused, and `scan-tests` fails until it is
  deleted.
- `scan-tests` accepts an AssertJ assertion that the lambda of `also`, `let`, `run`, or `apply` uses in any way other
  than `println(it)`, as in `let { a -> a.isEqualTo(b) }`. Another argument, such as `::verify`, counts as a use.
- In `also` and `let`, the named parameter counts as a use, or each `it` in a lambda without one, also when it is
  another value, as in `also { items.forEach { save(it) } }`.
- In `run` and `apply`, each `this` and each name without a receiver that can be a member, such as the call in
  `run { save(cart) }`, counts as a use.
- In `run` and `apply`, each function reference counts as a use too, also one on another object, as in
  `run { carts.forEach(Cart::pay) }`, and so does a type with type arguments, such as `Array<Cart>`.
- `scan-tests` now fails on an AssertJ assertion whose lambda has no such use but another call, as in
  `run { if (paid) { cart.pay() } }` or `also { a -> items.forEach { it.pay() } }`.
- `scan-tests` accepts an AssertJ assertion that the test assigns to a variable with a declared type or to an existing
  variable.
- `scan-tests` accepts an AssertJ assertion that the test returns with a qualifier or a label, or passes to a call with
  type arguments, as in `verify<Cart>(assertThat(cart))`.
- `scan-tests` now fails on an AssertJ assertion in a `val` or `var` without a declared type if the variable occurs in
  the rest of the file only in `println(x)`.
- `scan-tests` now fails on an AssertJ assertion in an unused `val` or `var` also in a function on one line.
- `scan-tests` now fails on an AssertJ assertion without a check on the line after a `return` without a value.
- `scan-tests` reads a trailing lambda with a label, as in `also check@{ ... }`, as part of its call.
- `scan-tests` now fails on `runCatching` with an argument in parentheses or with type arguments in
  `assertTrue(... .isFailure)` and `assertFalse(... .isSuccess)`, as in `assertTrue(runCatching(::pay).isFailure)`.
- `scan-tests` no longer fails on a constant when another check of the chain has a computed value or a lambda, as in
  `assertThat(300).also { it.isEqualTo(cart.total()) }`.
- `scan-tests` no longer fails on a result of `catchThrowable` that the test checks for null in a chain with a lambda
  that uses the assertion, as in `isNotNull().also { log(it) }`.
- The check of the AssertJ assertions takes time linear in the depth of nested scope functions such as `also`.
- `scan-tests` reads an argument with a comma in its type arguments as one argument, so it now fails on
  `assertThat(body as Map<String, Any>)` without a check.
- `scan-tests` reads a call with a union, an array, an object, or a function type without type parameters in its type
  arguments, so it now fails on `expect<string | null>(name).toBe(name)`.
- `scan-tests` no longer overlooks a call on the line after a variable or a member with the name of a keyword, as in
  `val kind = cart.type`.
- The checks of fixed waits, of tests that read source text, of broad expected exceptions, and of skips take time linear
  in the depth of the calls and variables around them.
- `scan-tests` runs no detector on a shell file with the note `unread-shell-file`, such as one that shfmt cannot parse,
  and no longer reports a suppression comment of such a file as unused.
- `scan-tests` now fails on an integration test that mocks its subject with `mock()` or `mockk()` in a property with a
  declared type, as in `val orders: OrderService = mock()`.
- `scan-tests` reads a loaded helper and the Kotlin production code in a folder that only another language declares as
  generated, such as a Bash helper in `build/` or `vendor/`.
- `check-push` writes "1 changed line" for a push that changes one line.
- A review of the working tree holds each staged file, such as one that `git mv` renamed or that Git ignores.
- A review of the working tree holds each file outside a sparse checkout, and each untracked file beside a link or a
  nested repository.
- `show-review-plan` and `write-review-record` fail with the message of Git when Git cannot add a file of the working
  tree.
- A record of the working tree leaves out the secret files in a folder that replaced a staged file.
- A follow-up review of the working tree no longer counts every untracked file again when one of them is a link.
- `scan-tests` exits with 2 when the memory does not hold the syntax tree of a shell file.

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
