# How does code-slop read the files of a language?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`scan-tests` reads the tests of six languages. `check-comments`, `check-files`, and the suppression comments read the
comments and the string literals of 19 languages, among them configuration formats such as TOML and YAML. Up to the
simplification of 2026-12-22, code-slop read shell files with parsers of its own, and each of the 19 languages was a
class of its own. In shell, words, quotes, heredocs, and command substitutions decide where a command ends, so a
detector cannot find the statements of a shell test by matching brackets.

## Considered Options

* A lexer and a parser of code-slop for each language, and one adapter class for each language.
* The syntax tree of an existing tool where a detector needs the structure of a language, the lexer of code-slop for the
  comments and the string literals elsewhere, and a table of comment syntax for the languages without test files.

## Decision(s)

The second option. A tool that the community of a language maintains reads the syntax of that language correctly, and a
language of which code-slop reads only the comments and the strings needs no code. The comment check keeps the lexer for
the shell, which needs no program on the PATH. On 2026-12-27, the lexer found each of the 5,307 comment lines, without
the shebang lines, that shfmt 3.15.0 found in 139 shell files. It misreads the forms that
[Shell lexer](../design/languages.md#shell-lexer) lists, and none of them hid a comment in these files.

* A language with test files is a class and a `java.util.ServiceLoader` service, listed in
  `META-INF/services/de.seuhd.codeslop.cli.lang.LanguageAdapter`: Kotlin, Go, TypeScript with JavaScript, Swift, shell,
  and Python. It has test patterns, names, and an `exampleTestPath`.
* A language without test files is a row of `CommentLanguages`: AppleScript, awk, Dockerfile, jq, Lua, newsyslog, Perl,
  sed, shellcheckrc, systemd, TOML, XML, and YAML. A row holds the extensions, the file names, the interpreters, and the
  `Syntax` of the comments and the strings, and its KDoc names the source of that syntax.
* Groovy, JSON, and properties files have rows of their own (`CommentLanguages.buildFiles`), which only the comparison
  of the thresholds in build files reads ([ADR 034](034-losses-over-all-changed-tests.md)). The comment check leaves
  them out, because no comment profile states which of their comments document a key.
* `Lexer` blanks the comments and the contents of the string literals by the `Syntax` of a language, and it parses
  nothing else. A detector that needs the structure of the code matches brackets in its result.
* `scan-tests` reads the functions, the commands, and the loaded files of a shell file from the syntax tree in JSON that
  shfmt prints (`shfmt --to-json`). `Shfmt` stops shfmt after 60 seconds, and `Shfmt.VERSION` and `mise.toml` pin
  version 3.15.0. A file that shfmt cannot parse gets the note `unread-shell-file`, and the shell detectors read nothing
  in it.
* A scan that needs a syntax tree fails when shfmt is missing, does not finish, or fails for another reason than the
  text of the file. Its exit code is 2, or 1 with a finding
  ([ADR 017](017-commands-without-knowledge-of-the-clients.md)).
* A note alone is the rejected option, because a scan in CI would then pass without a check of any shell test, while the
  same scan can fail on a machine with shfmt.
* Without shfmt, `update-baseline` writes nothing, because the baseline would lose the entries of the shell files, and a
  scan reports no entry of a shell file as stale.
* `check-files`, `check-changed-files`, and `scan-commit-tests` print the failure as a note, so that a missing shfmt
  does not block an agent, as a missing jar does not.
* code-slop leaves each form that ShellCheck reports to ShellCheck, such as a negation at the top level of a Bats test
  that does not end the test (SC2314, SC2315). The Bats profile names these rules in `[[native]]`, and the Bats
  detectors keep only the rules that are specific to tests.
* `ShellLanguage` names jq in `alsoRuns`, so that the jq programs of a shell test count as code that the test runs.

## Consequences

* A new language with only comments is a row of `CommentLanguages`, without a class or a line in a service file.
* A consumer pins shfmt with mise for `scan-tests` ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)). Without shfmt
  on the PATH, `scan-tests` and `update-baseline` fail in a repository with shell tests or with stub scripts in shell,
  and the commands for the hooks scan none of these files.
* `[tests] include` adds only files of the six languages with test files. A stub script whose shebang names awk, Perl,
  sed, jq, or osascript is no support file, and a Lua file is a production file.
