# Checks for commit messages, Markdown files, comments, and messages

`check-commit`, `check-markdown`, and `check-comments` replace the checks that coffee-kitty, campus-coffee-consumption,
mattermost-plugins, and pi-mail kept in Bash, Kotlin, Go, and Node. `check-messages` checks the messages that the code
prints, logs, or throws. Each check reads its own table in `code-slop.toml`, and uses the defaults below when the table
is missing. A value of the wrong type, such as `max-line-length = "120"`, fails every command that reads the key, and
the message holds the key. The general rules are in `plugins/code-slop/rules/commits.toml`, `markdown.toml`,
`comments.toml`, and `writing.toml`.

## `[commit]`

`check-commit` checks the format only when `code-slop.toml` has a `[commit]` table, and it applies the writing rules
to commit messages only when `[writing] kinds` includes `commit`. With neither, it reports that it checks nothing, and
the hook does not check commits. An empty `[commit]` table checks what Conventional Commits 1.0.0 requires:

- the subject `type(scope): description`;
- a blank line between the subject and a body, which is optional and free text;
- the trailers as the last paragraph, such as `Co-Authored-By: ...`, `BREAKING CHANGE: ...`, or `Refs #12`.

A message that Git writes for a revert, a fixup, a squash, or an amend passes, such as `Revert "feat: add the cache"`.
The keys below adjust each rule. `subject = "plain"` accepts the subjects of a repository with its own format, such as
`Apply the sixty-fourth review, which ends gate B` in pi-mattermost: a subject without a type and a scope, which must
not be empty. The other keys, such as `max-subject`, `subject-period`, `body`, and the trailer keys, and the writing
rules for commit messages still apply. A table that combines a plain subject with `types`, `scopes`, `scope-pattern`,
`scope-directories`, or `scope-required` fails the check.

| Key | Default | Meaning |
| --- | --- | --- |
| `subject` | `conventional` | `plain` accepts a subject without a type and a scope, and the type and scope keys cannot then be set |
| `types` | `feat`, `fix`, `docs`, `refactor`, `test`, `build`, `ci`, `chore`, `perf`, `revert` | the allowed types |
| `scopes` | none | the allowed scopes, in place of `scope-pattern` |
| `scope-pattern` | `[^()\s]+` | the pattern of a scope, by default any word without parentheses and whitespace |
| `scope-directories` | none | patterns such as `internal/*` or `*/plugin.json`, where each directory that `*` matches is a scope too |
| `scope-required` | `false` | whether a subject needs a scope |
| `max-subject`, `max-line` | none | the maximum characters of the subject and of a body line, such as 72 |
| `subject-period` | `true` | whether the subject may end with a period |
| `body` | `free` | `bullets` allows only bullets and their continuation lines in the body, after an optional summary |
| `body-required` | `false` | whether a body must follow the subject |
| `max-bullets`, `max-bullet-lines` | 5, 2 | with `body = "bullets"`, the maximum bullets in the body and lines in a bullet |
| `summary` | `true` | with `body = "bullets"`, whether the body may open with a summary |
| `max-summary-sentences`, `max-summary-words`, `max-summary-lines` | 1, 25, 2 | the maximum sentences, words, and lines of the summary |
| `count` | code points | `utf16` counts UTF-16 code units |
| `skip-authors` | `*[bot]@users.noreply.github.com` | globs of author emails whose commits the check of a range skips |
| `check-merges` | `false` | whether a message file is checked while Git records a merge |
| `collapse-blank-lines` | `false` | whether leading blank lines are dropped and each run of blank lines counts as one |
| `trailer-pattern` | a token, then a colon and a space or a space and `#`, with `BREAKING CHANGE` as a token | the pattern of a trailer line |
| `trailers-after-subject` | `false` | whether the paragraph right after the subject can be the trailers |
| `advice`, `example` | none | the lines after the violations, such as a pointer to the record that describes the format |
| `comment-lines` | `message-file` | `always` drops `#` lines from a stored message as well |
| `scissors` | `true` | whether a message file ends at the scissors line |
| `trim-trailing-whitespace` | `true` | whether a line loses its trailing whitespace before the checks |

The commit messages in this repository must have a body of bullets, a scope of lowercase letters, digits, and hyphens,
lines of at most 72 characters, and a subject without a period at the end:

```toml
[commit]
body = "bullets"
body-required = true
scope-pattern = "[a-z0-9-]+"
max-subject = 72
max-line = 72
subject-period = false
```

A body of bullets may open with a summary of one sentence that ends with a period, separated from the bullets by a
blank line. The body still needs its bullets (`short-summary-sentence`). The first paragraph counts as the summary when
its first line does not start with a space, `-`, `*`, or `+`. An abbreviation such as `e.g.` or a version such as
1.6.0 does not end the sentence, and a code span or a quotation counts as one word, as in the writing rules.

Before the check, a message file loses its comment lines, the diff below the scissors line, and its trailing
whitespace, as Git strips them. The check of a range keeps every line of a stored message. The keys `comment-lines`,
`scissors`, and `trim-trailing-whitespace` restore the old rules of coffee-kitty, and the parity runs found 0
differences from the old check over 683 messages and 120 commits.

## `[markdown]`

| Key | Default | Meaning |
| --- | --- | --- |
| `limits` | `config/markdown/limits.yml` | the limits file. Without the file and without this key, only `no-avoided-words-in-markdown` and the writing rules apply |
| `max-lines-advice` | move text verbatim | the advice after the message about a file with too many lines |
| `exclude` | none | globs of files that `check-markdown` skips, even when Git tracks them |
| `changelog-blank-line-ends-bullet` | `false` | whether a blank line ends a bullet of the changelog |
| `adr-bullets` | `"- "`, `"* "` | the bullet markers in the sections Involved and Considered Options |
| `adr-status-message` | the generic message | the message about an invalid status of an ADR |
| `preface-is-section` | `false` | whether the lines before the first heading count as a section, reported at line 1 |
| `line-length-skips-single-words` | `false` | whether a long line with fewer than two words, such as a link, passes |

The limits file has `lineLength`, 120 by default, and a list `files`, whose entries have `path` or `glob`, `maxLines`,
`maxSectionLines`, `includeUnscopedRules`, `changelog`, `adr`, and `source`. The first entry that matches a file
applies to it. An entry with `lineLength: false` allows long lines, for files such as a prompt or a test input that a
program reads verbatim. `maxLinesTogether` limits the total lines of all files that the entry matches, such as
`{AGENTS,CLAUDE}.md`. `changelog` is either `true`, together with `maxBulletLines`, or a map with these keys:

| Key | Default | Meaning |
| --- | --- | --- |
| `maxBulletLines` | none | the maximum lines of a bullet |
| `lastReleaseBeforeCap` | none | the last release that may have longer bullets and a paragraph before its sections |
| `sections` | the six of Keep a Changelog | the names of the sections, in their order |
| `sectionOrder` | `fixed` | `any` allows the sections of a version in any order, each once |
| `recordDate` | none | releases up to this date are a record, and the check skips their section order and sentence counts |
| `versionText` | `false` | whether a version may hold text before its first section |
| `maxBulletSentences` | none | the maximum sentences of a bullet, counted as pi-mail counted them |
| `sentencesAfter` | none | the release after which `maxBulletSentences` applies |
| `sentencesInFirstLine` | `false` | whether `maxBulletSentences` counts the first line of a bullet only, as the textcheck of mattermost-plugins did |
| `versionPattern` | SemVer and CalVer | the pattern of the version in a release heading, such as `\d+\.\d+\.\d+` for three numbers |

A release heading has the form `## [<version>] - YYYY-MM-DD`, and Keep a Changelog allows a space and `[YANKED]` after
the date. The default pattern accepts a number, further parts after `.`, `-`, or `_`, and build metadata after `+`,
such as `1.0.0-rc.1`, `2026-11`, and `2026-11_rev1`. Two SemVer versions are ordered by the precedence of SemVer
2.0.0. Other versions are compared number by number from left to right, and a version that extends another one is
newer, such as `2026-11_rev1` after `2026-11`. When the parts without digits differ, as with two code names, the dates
of the headings determine the order. A heading that the check cannot parse gives one violation, and the check still
reads its sections.

`adr` has the keys `template`, `minOptions` (0 by default), `maxOptions`, `maxSectionLines` per section, `fileName` (the
pattern of the file name of a record), and `numbered`. By default, a file name is a number of three or more digits
followed by words in kebab case, such as `001-name.md` or `0001-name.md`, and the numbers in a folder run from 1
without gaps (`decision-records-numbered-without-gaps`). `numbered: false` turns off
`decision-records-numbered-without-gaps` for records named by their date, such as `20260101-name.md` in log4brains.
The check reads the structure of a record from the template:

- the sections in their order. A heading that ends with `(optional)`, or that follows an HTML comment with the word
  optional, as in MADR, may be missing.
- the headings below `## Decision Metadata`, and the people below `### Involved`.
- the status below `## Status` or `### Status`, or in the front matter key `status`, as in MADR. A status line with
  values separated by `/` or `|` lists the allowed statuses, and a placeholder such as `STATUS` allows any status.
  `Superseded` needs a link to its successor, and the MADR form `superseded by ADR-0123` also passes where the
  template shows it.
- the date below a heading `Date`, after `Date:` as in the template of Michael Nygard, or in the front matter key
  `date`. A front matter key may be missing when a comment in the front matter of the template calls the keys
  optional, as MADR does.
- the options below `## Considered Options`.

The check skips each part that the template does not have.

The check reads the Markdown files that Git tracks or would track, except the files of `exclude`. A file that Git
ignores therefore never fails it, such as a local `ai-slop-report.md` or a skill report in `build/code-slop/`, where a
`.gitignore` ignores every file. Outside a Git repository, the check reads the Markdown files on disk, except those in
`.git`, `build`, `.gradle`, and `node_modules` and the files of `exclude`. The keys `files` and `tree-exclude` were
removed, and a table that sets either of them fails the check with a message that names `exclude`. The keys
`changelog-blank-line-ends-bullet`, `adr-bullets`, and `adr-status-message` restore the old check of coffee-kitty.
`CoffeeKittyParityTest` compares the result with the output of that old check, which also read ignored files.
`PiMailParityTest` and `MattermostParityTest` do the same for the keys of pi-mail and mattermost-plugins.

`[markdown.rule-index]` turns on generated lists of the rule files in target files. Its keys are `folder`
(`.claude/rules`), `targets` (`CLAUDE.md`, `AGENTS.md`), `tables` (`AGENTS.md`), `table-style` (`compact`, `spaced` for
`| --- |`, or `aligned`), `blank-lines`, `begin` and `end` (the marker lines around a list), and `command`
(`code-slop check-markdown --fix`), which the message about a stale list names. The default `begin` names the command
and the folder, so `command = "gradle ruleIndex"` gives
`<!-- Generated by gradle ruleIndex from the front matter of .claude/rules/*.md. -->`. An entry of the limits file with
`includeUnscopedRules` counts the rule files in `folder` without `paths` toward its `maxLines`, also without this table.
With `check-paths`, each path of a rule must match a file, except the paths in `absent-paths`.

`check-markdown --fix` writes the lists before it checks, and the hook runs it after each edit of a Markdown file. With
`in-limits = false`, only `check-markdown --only rule-index` reports a stale list, so that a build can run that check
as a separate task. `stale-message` sets one message for all files, with `{targets}` for their names, such as the
message of the task `ruleIndexCheck` of Coffee Kitty.

## `[comments]`

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | none | the languages for the comment rules. Without the key, only the writing rules of `[writing]` apply |
| `exclude` | none | globs of files that `check-comments` skips for the comment rules and the writing rules, even a file passed to the check |
| `adr-directory` | the first of `docs/adr`, `doc/adr`, `docs/decisions`, `doc/decisions` | the folder of the decision records |
| `pointers` | `adr`, `external` | the forms of pointer that `comment-is-a-pointer` accepts: `adr`, `adr-draft`, `doc`, `external` |
| `external-prefix` | `"External: "` | the text before the link of a pointer to an external constraint |
| `pointer-lines` | group | `one`: A pointer has one line, unless it points to an external constraint or starts with an exemption comment |
| `max-pointer-lines` | 3 | the maximum lines of a pointer (`short-pointer`), at least 1 |
| `max-doc-lines` | none | the maximum lines of a doc comment, at least 1. `short-doc-comment` applies only with this key or the next one |
| `max-package-lines` | the value of `max-doc-lines` | the maximum lines of a package comment (`short-doc-comment`), at least 1 |
| `max-line-length` | none | the maximum characters of a line with a comment, at least 1. `short-comment-lines` applies only with this key |
| `count-blank-doc-lines` | `false` | whether a blank line of a doc comment counts |
| `directive-exempts-group` | `false` | whether a directive exempts the lines that follow it in its group |
| `draft-flag` | `false` | whether `check-comments --drafts` accepts a pointer to a draft ADR, as in `ADR-calendar-03` |
| `directives` | none | patterns of further tool directives, such as `'^#\s?tool:'`, besides those of the profiles |
| `rules` | `comment-is-a-pointer`, `short-pointer`, `short-doc-comment`, `contract-has-doc-comment`, `no-avoided-words-in-comments`, `short-comment-lines` | the rules to apply, such as only `no-avoided-words-in-comments` where detekt or a review checks the others |

A pointer of the form `adr` is `ADR-<number>` or `ADR <number>`. It refers to the record in `adr-directory` with that
number, with or without leading zeros, so `ADR-1` refers to `0001-cache.md`. Without `adr-directory`, the folder is
the first existing folder of the default in the table. A pointer of the form `doc` refers to a Markdown file of the
repository, with or without the anchor of one of its headings, such as `ARCHITECTURE.md#cache`. A pointer of the form
`external` is `External: <link> <reason>`, with the text of `external-prefix` in place of `"External: "`.

`short-doc-comment` has no default limit, because the length of doc comments differs too much between repositories
([measurements.md](measurements.md#comment-rules-on-third-party-code)). A repository should set the limits from the
distribution of its own doc comments. A table that lists `short-doc-comment` in `rules` without a limit fails the check.

`short-comment-lines` reports each line with a comment that has more characters than `max-line-length`, once per line,
also when the line has several comments. It counts the code points of the whole line, with its indentation and the
code before the comment but without the line end, so the carriage return of a Windows line end does not count. Without
the key, the rule reports nothing, and a table that lists it in `rules` without the key fails the check. Doc comments,
pointers, and comments of a program in a string have the same maximum.

In `short-comment-lines`, a license notice passes, and so do a directive and a comment of one word, also after code.
A tool reads some directives on the line of the code, such as `# zizmor: ignore[...]` or the version comment after the
commit of a pinned action, which Dependabot updates there. A comment of one word after code is often such a tool
marker, such as `# v4`, `/* @__PURE__ */`, `# gitleaks:allow`, or `// NOSONAR`, and no profile can list them all. A
link of one word passes only without code before it, because after code it can move above the code. Without code
before it, the first line of a pointer to an external constraint passes as well when it holds only the link and the
first word of the reason, since `comment-is-a-pointer` requires these on one line when `pointers` includes `external`.
A line that has to stay long, such as a table in a comment, takes the exemption comment
`code-slop: allow short-comment-lines <reason>` ([design.md](design.md#comment-line-length)).

`[comments]` turns on the comment rules `comment-is-a-pointer`, `short-pointer`, `short-doc-comment`,
`contract-has-doc-comment`, `no-avoided-words-in-comments`, and `short-comment-lines`, and `[writing] kinds` turns on
the writing rules for comments. Each table turns on only its own rules. `comment-is-a-pointer`, `short-pointer`, and
`short-doc-comment` require that each comment outside a doc comment points to a decision record, a document, or an
external constraint, and that doc comments are short. `contract-has-doc-comment` requires a doc comment above each
contract of a library, in a language whose comment profile has a pattern for contracts (`contract-lead`). Only the
shell profile has one. There, a library is a shell file outside the tests without a shebang, which runs only when a
script sources it, such as `lib/common.sh` with `# shellcheck shell=bash`. Each function of a library outside the
bodies of other functions is a contract, and the exemption comment `code-slop: allow contract-has-doc-comment <reason>`
above a function exempts it.

A repository without the pointer convention should set only `[writing] kinds = ["comment"]`. `check-comments` then
applies only the writing rules, to the comments of every language that code-slop reads. The comment rules apply only to
the languages in `languages`. In every check, in `code-slop writing`, and in the test scanner, a file without an
extension has the language of the interpreter that its shebang names, such as `shell` for `#!/usr/bin/env bash`. With
neither table, `check-comments` checks nothing and reports this. A license notice is neither a comment for the comment
rules nor prose for the writing rules. A license notice is the first comment of a file when that comment has a copyright
line, or any comment with an SPDX line or the text of a common license, such as "Permission is hereby granted" of the
MIT license.

`plugins/code-slop/profiles/<language>/comments/profile.toml` holds the comment conventions of each language: the
markers of a doc comment, the start of a function, whose body `check-comments` finds by its brackets, and the
directives of the common tools of the language, such as `# pylint:` and `# fmt: off` in Python, `//go:build` and
`// +build` in Go, and `biome-ignore` in TypeScript. The pattern for the start of a function also matches a function
without a name, such as `func(` in Go. The test scanner takes the named functions of the tests from the language
adapters instead, with the files that a test loads, such as `load helper` in Bats
([design.md](design.md#test-functions)).

In a shell script, a doc comment is the comment after the shebang, or a comment directly above a function or an
assignment at the start of a line, such as `NAME=value` or `readonly NAME`, as a comment above `var` is in Go. A comment
in the body of a function is not a doc comment, even above a function that the body defines, such as a stand-in for a
command in a test. The body of a function can be a subshell, `name() ( ... )`, or start on a later line, and a Bats
test has a body as well. In jq, a doc comment is the comment at the start of a file or directly above a definition
with `def`, and a comment in the body of a definition, from its `:` to the `;` that closes it, is not. A jq comment
continues on the next line after an odd number of backslashes, according to the jq manual. A systemd unit file has the
suffix of a unit type, such as `.service` or `.timer`, and only a line that starts with `#` or `;` is a comment. Its
doc comment is the comment before the first section, and a drop-in file `.conf` has no language.

The formats of configuration files are languages as well: `toml`; `yaml` for `.yml` and `.yaml`; `xml` for `.xml`,
`.plist`, `.xsd`, `.xsl`, and `.xslt`; `dockerfile` for `Dockerfile`, `Containerfile`, and the extensions `.dockerfile`
and `.containerfile`; `shellcheckrc` for `.shellcheckrc` and `shellcheckrc`; and `newsyslog` for `newsyslog.conf` and
the files of a directory `newsyslog.d`. In TOML, YAML, and XML, a doc comment is the comment at the start of a file or
directly above a table, a key, or an element. In a Dockerfile, it is the comment at the start of the file or directly
above `FROM`. A shellcheckrc or newsyslog.conf file has only its first comment as a doc comment, as a systemd unit
has. Any other comment in these formats, such as one after a value, is a pointer, and
[design.md](design.md#configuration-file-formats) gives the reasons. A YAML comment starts only at the start of a
line or after white space, and a `#` in a block scalar after `|` or `>` or in a quoted value is text. A Dockerfile
comment is a line that starts with `#`, and a line in the body of a heredoc is not a comment.

awk, Perl, and sed have profiles too, for their files (`.awk`, `.pl`, `.pm`, `.sed`) and for their programs in a shell
script: the string argument of `awk`, `perl -e`, `sed -e`, `sed` with one script, and `jq`, and the heredoc from which
such a command reads its program. A comment in such a program follows the conventions of the language of the program,
such as a doc comment above an awk function or a jq `def`, and the rules for the language of the file, and it never
documents the file. In Perl and sed, a comment is a line that starts with `#`, because `$#array` and a pattern such as
`s#a#b#` contain a `#` too. A directive is neither a comment for the comment rules nor prose for the writing rules,
also in `code-slop writing`. A shebang is a directive only on the first line. `check-comments` leaves out a file that
a generator marks with the Go line `// Code generated ... DO NOT EDIT.` or with `@generated` in its first comments, as
the test scanner does. For Kotlin, the detekt rules of `code-slop-detekt` apply instead (ADR 006): A consumer loads the
jar with `detektPlugins` and configures the rule set `code-slop-comments` in its `detekt.yml`.

## `[vocabulary]`

`[vocabulary.avoid]` maps each word or phrase that a repository avoids in its prose to the text to use instead, such as
`"escape hatch" = "exemption"` (rules `no-avoided-words-in-markdown` and `no-avoided-words-in-comments`).
`check-markdown` refuses such a word in a Markdown file outside the front matter and the code blocks, `check-comments`
in a comment outside a directive, and `catalog --check` in a catalog or a profile of this repository. A word or a
phrase matches as a whole word in any case, so a plural needs its own entry. The words of a phrase match across any
space or hyphen on one line, and in the writing rules also across the lines of a paragraph. Code spans, code blocks,
link targets, and URLs are not prose, so a quoted name must stay in a code span. The message holds the text to use
instead.

| Key | Default | Meaning |
| --- | --- | --- |
| `avoid` | none | the table of the avoided words and phrases, each with the text to use instead |
| `glossary` | none | the glossary whose table of vocabulary to avoid joins `avoid` |
| `glossary-scope` | `^Retired\b` | the pattern that the scope of a row matches when the row avoids its words in every sense |

In the glossary format of `rules/ai-slop/glossary-format.md`, the column Scope and reason holds the sense of an
avoided word, and the format has no value for a word that is avoided in every sense. code-slop uses `Retired` for such a
word, the word that ai-slop uses for such vocabulary: `scan_glossary.py` of ai-slop reads a table headed Retired as
vocabulary to avoid, and its review skills call these words retired vocabulary.

Only an exemption comment in the form of `[exemptions]` exempts a use:
`code-slop: allow no-avoided-words-in-comments <reason>` in a comment, and
`<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` in a Markdown file. In Markdown, the exemption
comment covers its own lines, or, when it stands on lines of its own, the lines up to the next blank line. `allow-file`
covers the whole file. `check-markdown` reports an exemption comment that exempts nothing, such as one without a reason.

A row of the glossary adds its words to the avoided words only when its scope matches `glossary-scope` and does not
name a spelling of capitals, because a row with another scope avoids a word in one sense, which only a reviewer can
judge. A word that is also a term of the glossary is never added. The glossary defines the words of its table of
vocabulary to avoid, so `no-avoided-words-in-markdown` allows these words in the text of the glossary, such as in a
note that names an old term. A word of `[vocabulary.avoid]` that the table does not list still needs the exemption
comment `<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` on the line above the table.
`no-avoided-words-in-messages` of `rules/writing.toml` applies the same words to commit messages, messages, and the
texts of a session when `[writing] kinds` includes these kinds.

## `[writing]`

The writing rules in `plugins/code-slop/rules/writing.toml` apply to the kinds of text that `kinds` lists. A
deterministic rule fails the check for its kind of text, and a heuristic rule only gives candidates to
`code-slop writing --candidates` and the review skills. `check-comments` applies the rules of `comment` to the
comments of every language, also without `[comments]`. `check-markdown` applies the rules of `doc`, `check-commit` those
of `commit`, and `check-messages` those of `message`. `check-markdown` also applies the rules of `instruction` to the
Markdown files that are instructions: a `SKILL.md`, the files under the `references/` of a skill, `AGENTS.md`,
`CLAUDE.md`, and the files in `.claude/rules/`, `.claude/agents/`, and `.claude/commands/`. In a checkout of code-slop,
`catalog --check` applies the rules of `instruction` to the prose fields of the catalogs. Without the `[writing]`
table, no writing rule fails a check.

| Key | Default | Meaning |
| --- | --- | --- |
| `kinds` | none | the kinds of text to check: `comment`, `doc`, `commit`, `message`, and `instruction` |
| `exclude` | none | vendored or generated files that keep their wording, as `{ path = "<glob>", reason = "<reason>" }` |
| `max-sentence-words` | 35 | the maximum words of a sentence for `sentence-within-word-limit`. A value above 35 takes the form `{ words = <n>, reason = "<reason>" }` |
| `conventions` | none | the rules of conventions that the repository follows, such as `sentence-case-headings`, which then fail instead of giving candidates |
| `rules.<key>.enabled` | true | false turns the rule off, with a `reason` of at least two words |
| `things`, `acts`, `programs`, `texts` | none | further nouns of things, acts, programs, and texts for `no-personification` |

Each entry of `exclude` names a path of vendored or generated text, such as a copy of the rules of ai-slop, with the
reason why its wording stays, and `code-slop writing` prints each entry on stderr. The configuration is invalid when an
entry lacks a reason of two words, when a key is unknown, when a value has the wrong type, such as `kinds` as a string,
or when `max-sentence-words` is above 35 without a reason of two words. Inside a file, an exemption comment remains the
only exemption: In a comment or a Markdown file, an exemption comment with the key of a writing rule exempts the lines
that `[exemptions]` describes.

The writing rules leave out, without configuration, the copies that `vendor` manages, test data in a directory
`fixtures`, `__fixtures__`, `testdata`, or `test/resources`, and the generated files of a language adapter, such as
`dist/**` in TypeScript. So do `code-slop writing` and the comment rules of `check-comments`, which read the same files
as the writing rules.

A code span, a code block, a quoted passage in Markdown, and a quotation in straight, single, or typographic quotes
are not prose of the writer, also when they span lines of a paragraph, but `no-typographic-characters` still finds the
typographic quotes. An apostrophe, as in `it's` or `'90s`, does not open a quotation, and an HTML element for code,
such as `<kbd>`, is code. A GitHub alert such as `> [!NOTE]` and the text of an HTML line are prose of the writer.

The rules read only English. A line or a passage counts as another language when most of its letters are in another
script than Latin, or when it holds two or more words of another language and more of them than English function
words. Such a word is a function word of German, French, Spanish, Italian, Portuguese, or Dutch, a French elision as
in `s'appelle`, or a word with a letter such as `ß` or `é`. A line with fewer such words takes the language of its
passage. A sentence of another language with fewer than two words of that language counts as English.

`no-personification` reports a subject only when its head noun is in one of its lists: the closed lists of things,
such as `header`, `value`, `binding`, or `hello`, and of acts, such as `run` or `retry`, and the lists of programs and
of texts. The keys `things`, `acts`, `programs`, and `texts` add nouns to these lists, as in `things = ["bucket"]`. A
thing or a text that knows, decides, names, or says fails, such as `the footer names the price` or `the decision record
says`. A program or an act that knows or wants fails. The rule does not report a noun that is in no list, a code span,
a name, or a path. A noun in one of these keys takes the class of the key in place of its class in the rule. The
rule does not give candidates.

`sentence-case-headings`, the sentence case of headings, and `no-stock-phrases`, the plain forms of the phrases of
ai-slop, state conventions rather than marks of generated text, because people who write title case or `need not`
follow another style guide. These rules give candidates until `conventions` lists them, and then they fail as the other
deterministic rules do.

The rules cannot recognize a quotation or a mention without a mark. A transcript after a colon, or a style guide that
lists its restricted words in running text, needs quotes, code spans, or an entry in `[writing] exclude`, as the copy
of the rules of ai-slop in this repository has.

The catalog also defines the kinds of the texts of a session, `post`, `brief`, `report`, and `reply`, which the hooks
check outside the files of a repository. A rule gives only candidates for the kinds in its `candidate-kinds`, and a
rule with a word list gives only candidates for the words in its `candidate-words`, which also have a literal or a
technical sense, such as `quietly` for the volume of speech. `candidate-reason` gives the reason.
`code-slop writing --as <kind> <file>...` reads files as texts of that kind, such as the description of a pull request
as a post. With `--as instruction`, it reads a catalog in `rules/<catalog>.toml` by its prose fields, and any other
file as Markdown.

To check a text before it goes out, such as a brief before an agent starts a subagent with it, write the text to a
file and run `code-slop check-text --kind brief <file>`, or pass the text on stdin. The command exits with 2 and lists
the findings of the rules that refuse a brief, and it prints the other findings as notes.
`code-slop writing --as brief --candidates <file>` also prints the candidates of the heuristic rules, such as
`one-point-per-long-sentence` for a sentence of 26 to 35 words.

## `[messages]`

`check-messages` reads the messages in the source files of the languages in `languages`, or else in
`[comments] languages`, outside the tests, also in a script without an extension in the language of its shebang. A
message is a string literal in the arguments or the trailing lambda of a call that the `[messages]` table of the
comment profile of its language names, such as `println` or `error` in Kotlin. In a shell script, a message is a string
after a command such as `echo`, up to the end of the command, which in a substitution is the bracket that closes it. A
shell command starts at the start of a line, after an operator, and after the pattern of a clause of a `case`
statement, such as `usage) printf '%s' 'Usage: ...' ;;` in a function that holds the messages of a script for the Bash
3.2 of macOS. A command in a substitution inside a message gives messages of its own, such as `'Done'` in
`log "$(printf 'Done')"`. A template is one message as written, with the code of its interpolations.

`calls` adds the call patterns of a repository, such as the constructor of a violation, to the calls of every profile.
A pattern matches the simple or the qualified name of a call in full. The qualified name of a call through `this` or
`super` starts with that word, so `notify` and `this\.host\.notify` match `this.host.notify(...)`, and `host\.notify`
matches only `host.notify(...)`. The calls `this(...)` and `super(...)` of a constructor are not calls for this check.
`commands` adds the commands of a repository, such as the shell functions `log` and `die` that print its messages, to
the commands of each profile that has commands, as the profiles of the shell and AppleScript have. In jq, the messages
are the strings in the calls of `error` and `debug`, and a systemd unit has none.

A repository that keeps its messages in one place, so that a test compares a message by its name and not by its
wording, should configure that place. `variables` names the variables whose values are messages: the string literals
of the value that `=` or `+=` assigns, also to an element such as `MESSAGES[key]=`, up to the bracket that closes the
value or else up to the end of its line. seuhd-infra keeps the messages of a script in the table
`MESSAGES+=([usage]='Usage: ...')`. `files` names the files whose string literals are all messages, such as
`src/extension/texts.ts` in pi-mattermost, which holds its texts as constants and as functions that return a template.

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | `[comments] languages` | the languages whose messages the check reads |
| `calls` | none | patterns of further calls whose string literals are messages |
| `commands` | none | further commands whose strings are messages, such as `log` in `log "Backing up the data"` |
| `variables` | none | name patterns of the variables whose values are messages, such as `MESSAGES` |
| `files` | none | globs of the files of `languages` whose string literals are all messages, such as `src/*/texts.ts` |

`check-messages` fails on an unknown key, on a value that is not an array of strings, and on a pattern in `calls` or
`variables` that is not a regular expression.

## `[review]`

`check-review` refuses a push whose commits no review record covers, as described in ADR 016
and [design.md](design.md#review-records-and-the-push-check), and `review-record` writes the records. For a
push, `check-review` reads the tables of the remote commit and of the default branch of the remote, and takes the
stricter value of each key. Without `required = true` in either table, it passes the push. `review-record` writes a
record where the push guard applies, that is, where the configuration at HEAD or at the upstream commit of a
worktree, or that of the default branch of a remote, requires records ([design.md](design.md#push-guard)). On a branch
that is older than `required = true` of the default branch, it therefore writes the record that the push needs.
Elsewhere it writes no record. For a record, it takes the other keys, such as `exempt` and `short-lines`, from the
table at HEAD. An unknown key, a value of the wrong type, and a limit below 0 fail both commands.

| Key | Default | Meaning |
| --- | --- | --- |
| `required` | `false` | whether each push needs a review record. `vendor` then writes the hook `pre-push`, or `code-slop-pre-push` for an existing `pre-push` to call, and the push guard checks each shell command and edit tool of an agent before the call runs. The push guard adds 0.3 to 0.6 s to each shell command, and it asks the user about each form of a push or of a change to the check that it cannot read, which Codex and pi without a UI refuse ([review-before-a-push.md, "Hooks"](review-before-a-push.md#hooks)) |
| `exempt` | none | paths whose changes do not need a review, as globs or as `{ path = "<glob>", lines = "<pattern>" }` |
| `remotes` | none | the remotes whose commits count as pushed, besides the remote of the push, such as the origin of a mirror. Each entry must name a configured remote, because `check-review` reads it with `git ls-remote` and the hooks read `refs/remotes/<remote>/` |
| `witnessed` | `false` | whether a record without the witness of the subagents of its review is refused |
| `verify-lines` | 200 | the maximum changed lines in the tests, test data, and production files of the fixes since the last full review for a verification pass |
| `short-lines` | 30 | the changed lines since the last full review, without the exempt changes, below which a short review suffices |
| `remind-commits`, `remind-hours` | 5, 24 | the number of unpushed commits and the age in hours of the oldest one after which the Stop hook names the review in the reminder of ADR 016 |

An entry of `exempt` with `lines` exempts a change to the file only when each removed and added line matches the
pattern, such as `{ path = "gradle.properties", lines = "^version=" }` for the version without the thresholds of PIT.
A change to the configuration of code-slop, to the manifest of `vendor`, or to a Git hook is never exempt, and neither
is a change to a file that no entry names. Where the push guard applies, as when the configuration of the turn, of the
upstream commit of the branch, or of the default branch of a remote requires records, the Stop hook adds a reminder
about the unpushed commits after `remind-commits` and `remind-hours` ([design.md](design.md#push-reminder)).

## Writing report, glossary, and tropes

`code-slop writing [--kinds <kinds>] [--range <range>] [--max-count <n>] [--candidates] [<path>...]` prints the
findings of every writing rule, whatever `[writing] kinds` lists. It reads the comments and messages of every language,
the Markdown files, and the commits of a range, in the given files and folders or in the whole repository. A line that
ends with `[candidate]` comes from a heuristic rule. The review skills and the measurements in `docs/measurements.md`
use this command.

`code-slop glossary [--check] [--glossary <file>] [--exclude <globs>] [--min-uses <n>]` reads the comments, the
Markdown files, the string literals with prose, and the identifiers of a repository through the language adapters.
Without `--check`, it prints a table of the glossary terms and of the compounds in identifiers that the prose uses.
With `--check`, it fails on an avoided word that is also a term and on any use of a word that a row avoids in every
sense, and it prints candidates for a review, as `GlossaryCheck` describes them. `[glossary] exclude` keeps records and
data out. The command reads the concept tables whose first header is `Term`, `Preferred term`, or `Concept`, a table
with the column `Accepted form` as the variants of its terms, the value tables, and the table of vocabulary to avoid.
With and without `--check`, it prints each other table of the glossary on stderr, with its line and its header.

`code-slop tropes [--file <file>...]` downloads the trope catalog of tropes.fyi, checks it as `fetch_tropes.py` of
ai-slop does, and prints it. On stderr, it prints the size, the number of trope headings, and the start of the SHA-256
hash. With `--file`, it reads local copies instead, concatenated in the given order, and checks them as it checks a
download. A copy must also be valid UTF-8, so that the hash is that of the bytes of the files, as
`fetch_tropes.py --file` prints it. The command exits with 1 when the download fails, a file cannot be read, or the
text does not hold a catalog. The build never runs it.

## `[exemptions]`

The exemption comment `code-slop: allow <key>[,<key>...] <reason>` exempts the lines described in `docs/design.md`
from the rules that the comment names, and `allow-file` exempts the whole file. In `check-comments`, it covers its own
line when it follows code. Otherwise it covers the rest of its comment, or, as the last line of its comment, the comment
or the declaration directly below, but never a comment inside the body of that declaration. In `check-messages` and the
test scanner, it covers its own line, or the statement after its comment and the block that the statement opens. It
needs known rule keys and a reason of at least two words, and it must start the text of its comment line. The catalog
gives the comment rules `comment-is-a-pointer`, `short-pointer`, and `short-doc-comment` exemptions of their own, so an
exemption comment cannot exempt them. In `check-comments`, the lines of a valid exemption comment or of a
`code-slop: follows` marker do not count as comment text, and the rest of its comment still counts.

An exemption comment without code before it continues on the next lines of the same comment, up to three lines in
total, so that it fits the line length limit of its file:

```kotlin
// ADR-039 code-slop: allow checks-calls-not-outcome the loser of the race retries once
// in a fresh transaction
```

The keys are on the first line, and the reason is the text after them on all lines, so the reason can start on the
second line, and its two words can be on different lines. The exemption comment ends at an empty comment line, at a
line with another code-slop directive, and at the end of the comment. Line comments on consecutive lines without code
before them form one comment. In Markdown, the exemption comment continues up to the end of its HTML comment.

| Key | Default | Meaning |
| --- | --- | --- |
| `after` | none | patterns of the text that may come right before `code-slop:`, such as `'ADR-\d{3} '` |

A repository whose comment rules allow only some forms of comment should set `after`, so that the exemption comment
stands inside such a comment, as in `// ADR-024 code-slop: allow skip-without-reason <reason>`. A bare exemption
comment is then invalid, and the comment rules check it as any other comment. The detekt rule `LineComment` of
`code-slop-detekt` does not make an exception for exemption comments, because the comment forms of Kotlin already
accept one inside a pointer. A pointer whose first line holds an exemption comment may have up to three lines in
`LineComment`, and up to `max-pointer-lines` in `check-comments` with `pointer-lines = "one"`, as a pointer to an
external constraint may.
