# Changelog

Notable changes to code-slop. The project uses CalVer (`YYYY-0M`, then `YYYY-0M_revN` within a month), as described
in the README. Every release is also a Git tag.

## [Unreleased]

### Changed

- The release workflow scans the tagged commit with Qodana and publishes the jars only after the scan has passed.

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
