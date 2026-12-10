# The checks of commit messages, Markdown files, comments, and messages

`check-commit`, `check-markdown`, and `check-comments` replace the checks that coffee-kitty, campus-coffee-consumption,
mattermost-plugins, and pi-mail kept in Bash, Kotlin, Go, and Node, and `check-messages` checks the messages of the
code. Each check reads its table of `code-slop.toml`, and without the table it uses the defaults below. A value of
the wrong type, such as `max-line-length = "120"`, is a failure of each command that reads the key, and the message
names the key. The general rules are in `plugins/code-slop/rules/commits.toml`, `markdown.toml`, `comments.toml`, and
`writing.toml`.

## `[commit]`

`check-commit` checks a format only when `code-slop.toml` has a table `[commit]`, and the writing rules of commit
messages only when `[writing] kinds` names `commit`. Without both, it says that it checks nothing, and the hook checks
no commit. A table without keys checks what Conventional Commits 1.0.0 requires:

- the subject `type(scope): description`;
- a blank line between the subject and a body, which is optional and free text;
- the trailers as the last paragraph, such as `Co-Authored-By: ...`, `BREAKING CHANGE: ...`, or `Refs #12`.

A message that Git writes for a revert, a fixup, a squash, or an amend passes, such as `Revert "feat: add the cache"`.
The keys below change each rule. `subject = "plain"` takes the subject of a repository that keeps its own format, such
as `Apply the sixty-fourth review, which ends gate B` of pi-mattermost: a subject without a type and a scope, which must
hold text. The other keys, such as `max-subject`, `subject-period`, `body`, and the trailers, and the writing rules of
commit messages still apply. A table with a plain subject and `types`, `scopes`, `scope-pattern`, `scope-directories`,
or `scope-required` is a failure of the check.

| Key | Default | Meaning |
| --- | --- | --- |
| `subject` | `conventional` | `plain` takes a subject without a type and a scope, which the keys of the type and the scope cannot then set |
| `types` | `feat`, `fix`, `docs`, `refactor`, `test`, `build`, `ci`, `chore`, `perf`, `revert` | the allowed types |
| `scopes` | none | the allowed scopes, in place of `scope-pattern` |
| `scope-pattern` | `[^()\s]+` | the pattern of a scope, any noun without parentheses and blanks |
| `scope-directories` | none | patterns such as `internal/*` or `*/plugin.json`: Each directory at `*` is a scope too |
| `scope-required` | `false` | whether a subject needs a scope |
| `max-subject`, `max-line` | none | the characters of the subject and of a line of the body, such as 72 |
| `subject-period` | `true` | whether the subject may end with a period |
| `body` | `free` | `bullets` allows only bullets and their continuation lines in the body, after an optional summary |
| `body-required` | `false` | whether a body must follow the subject |
| `max-bullets`, `max-bullet-lines` | 5, 2 | with `body = "bullets"`, the bullets of the body and the lines of a bullet |
| `summary` | `true` | with `body = "bullets"`, whether the body may open with a summary |
| `max-summary-sentences`, `max-summary-words`, `max-summary-lines` | 1, 25, 2 | the sentences, the words, and the lines of the summary |
| `count` | code points | `utf16` counts UTF-16 code units |
| `skip-authors` | `*[bot]@users.noreply.github.com` | globs over the author email of the commits that a range leaves out |
| `check-merges` | `false` | whether a message file is checked while Git records a merge |
| `collapse-blank-lines` | `false` | whether leading blank lines are dropped and each run of blank lines counts as one |
| `trailer-pattern` | a token, then a colon and a space or a space and `#`, with `BREAKING CHANGE` as a token | the pattern of a trailer line |
| `trailers-after-subject` | `false` | whether the paragraph right after the subject can be the trailers |
| `advice`, `example` | none | the lines after the violations, such as the record that describes the format |
| `comment-lines` | `message-file` | `always` drops `#` lines from a stored message as well |
| `scissors` | `true` | whether a message file ends at the scissors line |
| `trim-trailing-whitespace` | `true` | whether a line loses its trailing whitespace before the checks |

The commit messages of code-slop itself must have a body of bullets, a scope of lowercase letters, digits, and
hyphens, lines of at most 72 characters, and a subject without a period at the end:

```toml
[commit]
body = "bullets"
body-required = true
scope-pattern = "[a-z0-9-]+"
max-subject = 72
max-line = 72
subject-period = false
```

A body of bullets may open with a summary, one sentence that ends with a period, and a blank line separates it from the
bullets, which the body still needs (`short-summary-sentence`). A first paragraph counts as the summary when its first
line starts with no space, `-`, `*`, or `+`. An abbreviation such as `e.g.` and a version such as 1.6.0 do not end the
sentence, and a code span or a quotation counts as one word, as in the writing rules.

A message file loses its comment lines, the diff below the scissors line, and its trailing whitespace before the check,
as Git does. A range keeps every line of a stored message. The keys `comment-lines`, `scissors`, and
`trim-trailing-whitespace` restore the old rules of coffee-kitty, which the parity runs compared with 0
differences over 683 messages and 120 commits.

## `[markdown]`

| Key | Default | Meaning |
| --- | --- | --- |
| `limits` | `config/markdown/limits.yml` | the limits file; without it and without this key, only `no-avoided-words-in-markdown` and the writing rules apply |
| `max-lines-advice` | move text verbatim | the advice after the message of a file with too many lines |
| `exclude` | none | globs of files that `check-markdown` leaves out, also files that Git tracks |
| `changelog-blank-line-ends-bullet` | `false` | whether a blank line ends a bullet of the changelog |
| `adr-bullets` | `"- "`, `"* "` | the markers of a bullet of Involved and Considered Options |
| `adr-status-message` | the generic message | the message of an invalid status of an ADR |
| `preface-is-section` | `false` | whether the lines before the first heading count as a section, reported at line 1 |
| `line-length-skips-single-words` | `false` | whether a long line without two words, such as a link, passes |

The limits file has `lineLength`, 120 by default, and a list `files` of entries with `path` or `glob`, `maxLines`,
`maxSectionLines`, `includeUnscopedRules`, `changelog`, `adr`, and `source`. The first entry that matches a file
applies to it. An entry with `lineLength: false` keeps its long lines, such as a prompt or a test input that a program
reads as it is, and `maxLinesTogether` limits the lines of all files that the entry names, counted together, such as
`{AGENTS,CLAUDE}.md`.
`changelog` is `true` with `maxBulletLines`, or a map with these keys:

| Key | Default | Meaning |
| --- | --- | --- |
| `maxBulletLines` | none | the lines of a bullet |
| `lastReleaseBeforeCap` | none | the last release that may have longer bullets and a paragraph before its sections |
| `sections` | the six of Keep a Changelog | the names of the sections, in their order |
| `sectionOrder` | `fixed` | `any` allows the sections of a version in any order, each once |
| `recordDate` | none | releases up to this date are a record, and the check skips the order of their sections and their sentences |
| `versionText` | `false` | whether a version may hold text before its first section |
| `maxBulletSentences` | none | the sentences of a bullet, as pi-mail counted them |
| `sentencesAfter` | none | the release after which `maxBulletSentences` applies |
| `sentencesInFirstLine` | `false` | whether `maxBulletSentences` counts the first line of a bullet only, as the textcheck of mattermost-plugins did |
| `versionPattern` | SemVer and CalVer | the pattern of the version in a release heading, such as `\d+\.\d+\.\d+` for three numbers |

A release heading is `## [<version>] - YYYY-MM-DD`, and Keep a Changelog allows a space and `[YANKED]` after the date.
The default pattern takes a number, further parts after `.`, `-`, or `_`, and build metadata after `+`, such as
`1.0.0-rc.1`, `2026-11`, and `2026-11_rev1`. Two SemVer versions follow the precedence of SemVer 2.0.0. Other versions
follow their numbers from left to right, and a version that extends another one is newer, such as `2026-11_rev1` after
`2026-11`. When the parts without digits differ, such as in two code names, the dates of the headings set the order. A
heading that the check cannot read gives one violation, and the check still reads its sections.

`adr` has `template`, `minOptions` (0 by default), `maxOptions`, `maxSectionLines` by section, `fileName`, the pattern
of the name of a record, and `numbered`. By default, the name is a number of three or more digits and words in kebab
case, such as `001-name.md` or `0001-name.md`, and the numbers of a folder run from 1 without a gap
(`decision-records-numbered-without-gaps`). `numbered: false` leaves out `decision-records-numbered-without-gaps` for
records named by their date, such as `20260101-name.md` of log4brains. The check reads the structure of a record from
its template:

- the sections in their order. A heading that ends with `(optional)`, or that follows an HTML comment with the word
  optional, as in MADR, may be missing.
- the headings below `## Decision Metadata`, and the people below `### Involved`.
- the status below `## Status` or `### Status`, or in the key `status` of the front matter, as in MADR. A status line
  with values between `/` or `|` lists the statuses, and a placeholder such as `STATUS` allows any status. `Superseded`
  takes a link to its successor, and the form `superseded by ADR-0123` of MADR also passes where the template shows
  it.
- the date below a heading `Date`, after `Date:` as in the template of Michael Nygard, or in the key `date` of the
  front matter. A key of the front matter may be missing when a comment in the front matter of the template calls the
  keys optional, as MADR does.
- the options below `## Considered Options`.

A part that the template does not have is not checked.

The check reads the Markdown files that Git tracks or would track, without the files of `exclude`, so a file that Git
ignores, such as a local `ai-slop-report.md` or the report of a skill in `build/code-slop/`, whose `.gitignore` ignores
every file in the folder, never fails it. Outside a Git repository, it reads the Markdown files on
disk without those in `.git`, `build`, `.gradle`, and `node_modules`, and without the files of `exclude`. The keys
`files` and `tree-exclude` no longer exist, and a table that sets one of them is a failure of the check that names
`exclude`. The keys `changelog-blank-line-ends-bullet`, `adr-bullets`, and `adr-status-message` restore the old check
of coffee-kitty, and `CoffeeKittyParityTest` compares the result with the output of that check, which also read an
ignored file. `PiMailParityTest` and `MattermostParityTest` do the same for the keys of pi-mail and
mattermost-plugins.

`[markdown.rule-index]` turns on the lists of the rule files: `folder` (`.claude/rules`), `targets` (`CLAUDE.md`,
`AGENTS.md`), `tables` (`AGENTS.md`), `table-style` (`compact`, `spaced` for `| --- |`, or `aligned`), `blank-lines`,
`begin` and `end` (the marker lines around a list), and `command` (`code-slop check-markdown --fix`), which the
message of a stale list names. The default `begin` names the command and the folder, so `command = "gradle ruleIndex"`
gives `<!-- Generated by gradle ruleIndex from the front matter of .claude/rules/*.md. -->`. An entry with
`includeUnscopedRules` counts the rule files of `folder` without `paths`, also without the table. With `check-paths`,
each path of a rule must match a file, except the paths of `absent-paths`.
`check-markdown --fix` writes the lists before it checks, and the hook runs it after an edit of a Markdown file. With
`in-limits = false`, only `check-markdown --only rule-index` reports a stale list, so that a build can run it as a
separate task, and `stale-message` sets one message for all files, with `{targets}` for their names, such as the message
of the task `ruleIndexCheck` of Coffee Kitty.

## `[comments]`

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | none | the languages of the comment rules; without them, only the writing rules of `[writing]` apply |
| `exclude` | none | globs of files that `check-comments` leaves out, for the comment rules and the writing rules, also a file of the request |
| `adr-directory` | the first of `docs/adr`, `doc/adr`, `docs/decisions`, `doc/decisions` | the folder of the records |
| `pointers` | `adr`, `external` | the forms of `comment-is-a-pointer`: `adr`, `adr-draft`, `doc`, `external` |
| `external-prefix` | `"External: "` | the text before the link of a pointer to an external constraint |
| `pointer-lines` | group | `one`: A pointer has one line, unless it is an external constraint or starts with an exemption comment |
| `max-pointer-lines` | 3 | the lines of a pointer (`short-pointer`), at least 1 |
| `max-doc-lines` | none | the lines of a doc comment (`short-doc-comment`), which applies only with this key or the next one, at least 1 |
| `max-package-lines` | the value of `max-doc-lines` | the lines of a package comment (`short-doc-comment`), at least 1 |
| `max-line-length` | none | the characters of a line with a comment (`short-comment-lines`), which applies only with this key, at least 1 |
| `count-blank-doc-lines` | `false` | whether a blank line of a doc comment counts |
| `directive-exempts-group` | `false` | whether a directive exempts the lines that follow it in its group |
| `draft-flag` | `false` | whether `check-comments --drafts` accepts a pointer to a draft ADR, as in `ADR-calendar-03` |
| `directives` | none | patterns of further directives of tools, such as `'^#\s?tool:'`, after those of the profiles |
| `rules` | `comment-is-a-pointer`, `short-pointer`, `short-doc-comment`, `contract-has-doc-comment`, `no-avoided-words-in-comments`, `short-comment-lines` | the rules to apply, such as only `no-avoided-words-in-comments` where detekt or a review checks the others |

A pointer of the form `adr` is `ADR-<number>` or `ADR <number>`, and it names the record of `adr-directory` with that
number, with or without zeros in front, so `ADR-1` names `0001-cache.md`. Without `adr-directory`, the folder is the
first of the folders in the table that exists. A pointer of the form `doc` names a Markdown file of the repository,
with an anchor of one of its headings or without one, such as `ARCHITECTURE.md#cache`. A pointer of the form
`external` is `External: <link> <reason>`, with the text of `external-prefix` in place of `"External: "`.

`short-doc-comment` has no default limit, because the doc comments of other repositories differ too much
([measurements.md](measurements.md#comment-rules-on-third-party-code)). A repository should set the limits from the
distribution of its own doc comments, and a table that names `short-doc-comment` in `rules` without a limit is a failure
of the check.

`short-comment-lines` reports once each line with a comment that has more characters than `max-line-length`, also a line
with several comments. It counts the code points of the whole line with its indentation and the code before the comment,
without the line end, so the carriage return of a Windows line end does not count. Without the key, it reports nothing,
and a table that names it in `rules` without the key is a failure of the check. A doc comment, a pointer, and a comment
of a program in a string follow the same maximum. A license notice passes, and so do a directive and a comment text of
one word, also after code. A tool reads its directive on the line of the code, such as `# zizmor: ignore[...]` or the
version after the commit of a pinned action, which Dependabot updates there. A comment of one word after code is often
such a marker of a tool that no profile can list in full, such as `# v4`, `/* @__PURE__ */`, `# gitleaks:allow`, or `//
NOSONAR`. A link of one word passes only without code before it, because after code it can move above the code. The
first line of a pointer to an external constraint that holds only the link and the first word of the reason, which
`comment-is-a-pointer` requires on one line where `pointers` names `external`, passes as well without code before it. An
exemption comment `code-slop: allow short-comment-lines <reason>` exempts a line that has to stay long, such as a table
in a comment ([design.md](design.md#line-length-of-comments)).


The table turns on the comment rules `comment-is-a-pointer`, `short-pointer`, `short-doc-comment`,
`contract-has-doc-comment`, `no-avoided-words-in-comments`, and `short-comment-lines`, and `[writing] kinds` turns on
the writing rules of comments. Each table turns on only its own rules. `comment-is-a-pointer`, `short-pointer`, and
`short-doc-comment` require that a comment outside a doc comment points to a decision record, a document, or an external
constraint, and that doc comments are short. `contract-has-doc-comment` requires a doc comment above each contract of a
library in a language whose comment profile names one, which only the profile of the shell does: A library is a shell
file without a shebang outside the tests, which runs only in a script that sources it, such as `lib/common.sh` with
`# shellcheck shell=bash`. Each function outside the function bodies of a library is a contract, and an exemption
comment `code-slop: allow contract-has-doc-comment <reason>` above a function exempts it. A repository without this
convention should set only `[writing] kinds = ["comment"]`,
and then `check-comments` applies only the writing rules, to the
comments of every language that code-slop reads. The comment rules apply only to the languages of `languages`. A file
without an extension has the language whose interpreter its shebang names, such as `shell` for `#!/usr/bin/env bash`, in
every check, in `code-slop writing`, and in the test scanner. Without both tables, `check-comments` checks nothing and
says so. A license notice is no comment for the comment rules and no prose for the writing rules: the first comment of a
file with a copyright line, and a comment with an SPDX line or the text of a common license, such as "Permission is
hereby granted" of the MIT license.

The comment conventions of each language are in `plugins/code-slop/profiles/<language>/comments/profile.toml`, such as
the markers of a doc comment, the start of a function, whose body `check-comments` finds by its brackets, and the
directives of the common tools of the language, such as `# pylint:` and `# fmt: off` of Python, `//go:build` and
`// +build` of Go, and `biome-ignore` of TypeScript. The start of a function there also matches a function without a
name, such as `func(` of Go. The test scanner reads the named functions of the tests from the language adapters instead,
with the files that a test loads, such as `load helper` of bats ([design.md](design.md#functions-of-the-tests)). A doc
comment of a shell script is the comment after the shebang
or directly above a function or an assignment at the start of a line, such as `NAME=value` or `readonly NAME`, as a
comment above `var` is in Go, and a comment in the body of a function is none, also above a function that the body
defines, such as a stand-in of a command in a test. The body of a function can be a subshell, `name() ( ... )`, or
start on a later line, and a test of Bats has a body as well. A doc comment of jq is the comment at
the start of a file or directly above a definition with `def`, and a comment in the body of a definition, from its `:`
to the `;` that closes it, is none. A comment of jq goes on in the next line after an odd number of backslashes, as the
manual of jq says. A unit file of systemd has the suffix of a unit type, such as `.service` or `.timer`, and only a line
that starts with `#` or `;` is a comment. Its doc comment is the comment before the first section, and a drop-in file
`.conf` has no language. The formats of configuration files are languages as well: `toml`, `yaml` for `.yml` and
`.yaml`, `xml` for `.xml`, `.plist`, `.xsd`, `.xsl`, and `.xslt`, `dockerfile` for `Dockerfile`, `Containerfile`, and
the extensions `.dockerfile` and `.containerfile`, `shellcheckrc` for `.shellcheckrc` and `shellcheckrc`, and
`newsyslog` for `newsyslog.conf` and the files of a directory `newsyslog.d`. A doc comment of TOML, YAML, and XML is the
comment at the start of a file or directly above a table, a key, or an element, and one of a Dockerfile the comment at
the start of a file or directly above `FROM`. A file of shellcheckrc or newsyslog.conf has only its first comment as a
doc comment, as a unit of systemd has. Any other comment of these formats, such as one after a value, is a pointer, and
[design.md](design.md#formats-of-configuration-files) gives the reasons. A comment of YAML opens only at the start of a
line or after white space, and a `#` in a block scalar after `|` or `>` or in a quoted value is text. A comment of a
Dockerfile is a line that starts with `#`, and a line in the body of a heredoc is none. awk, Perl, and sed have profiles
too, for their files (`.awk`, `.pl`, `.pm`, `.sed`) and for their programs in a shell script: the string argument of
`awk`, `perl -e`, `sed -e`, `sed` with one script, and `jq`, and the heredoc from which such a command reads its
program. A comment of a program follows the conventions of the language of the program, such as a doc comment above a
function of awk or a `def` of jq, and the rules of the language of the file, and it never documents the file. A comment
of Perl and of sed is a line that starts with `#`, because `$#array` and a pattern such as `s#a#b#` hold a `#` too. A
directive is no comment for the comment rules and no prose for the writing rules, also in `code-slop writing`. A shebang
is a directive only on the first line. A file that a
generator marks, with the line `// Code generated ... DO NOT EDIT.` of Go or `@generated` in its first comments, stays
out of `check-comments`, as it stays out of the test scanner. Kotlin has the detekt rules of `code-slop-detekt` instead
(ADR 006): A consumer loads the jar with `detektPlugins` and configures the rule set `code-slop-comments` in its
`detekt.yml`.

## `[vocabulary]`

`[vocabulary.avoid]` maps each word or phrase that the prose of a repository avoids to the text to use instead, such as
`"escape hatch" = "exemption"` (rules `no-avoided-words-in-markdown` and `no-avoided-words-in-comments`).
`check-markdown` refuses such a word in a line of a Markdown file outside the front matter and the code blocks,
`check-comments` in a comment outside a directive, and `catalog --check` in a catalog or a profile of this repository. A
word or a phrase matches as a whole word in any case, so a plural needs an entry of its own, and the words of a phrase
match across any space or hyphen on one line, in the writing rules also across the lines of a paragraph. Code spans,
code blocks, link targets, and URLs are not prose, so a quoted name must stay in a code span. The message names the text
to use instead.

| Key | Default | Meaning |
| --- | --- | --- |
| `avoid` | none | the table of the avoided words and phrases, each with the text to use instead |
| `glossary` | none | the glossary whose table of vocabulary to avoid joins `avoid` |
| `glossary-scope` | `^Retired\b` | the pattern of the scope of a row that avoids its words in every sense |

The format of a glossary in `rules/ai-slop/glossary-format.md` names the sense of an avoided word in the column Scope
and reason, and it has no value for a word that is avoided in every sense. code-slop takes `Retired` for it, the word
that ai-slop uses for such vocabulary: `scan_glossary.py` of ai-slop reads a table headed Retired as vocabulary to
avoid, and its review skills call these words retired vocabulary.

Only an exemption comment exempts a use, in the form of `[exemptions]`:
`code-slop: allow no-avoided-words-in-comments <reason>` in a comment, and
`<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` in a Markdown file. In Markdown, the comment covers
its own lines, or, on lines of its own, the lines up to the next blank line, and `allow-file` covers the file.
`check-markdown` reports an exemption comment that exempts nothing, such as one without a reason.

A row of the glossary joins the avoided words only when its scope matches `glossary-scope` and names no spelling of
capitals, because a row of another scope avoids a word in one sense, which only a review judges. A word that is also a
term of the glossary never joins. The glossary defines the words of its table of vocabulary to avoid, so
`no-avoided-words-in-markdown` leaves these words to it in its own text, such as a note that names an old term. A word
of `[vocabulary.avoid]` that the table does not list still needs the exemption comment
`<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` on the line above the table.
`no-avoided-words-in-messages` of `rules/writing.toml` applies the same words to commit messages, messages, and the
texts of a session when `[writing] kinds` names these kinds.

## `[writing]`

The writing rules of `plugins/code-slop/rules/writing.toml` apply to the kinds of text that `kinds` names. A
deterministic rule fails the check of its kind of text, and a heuristic rule only gives candidates to
`code-slop writing --candidates` and the review skills. `check-comments` applies the rules of `comment` to the
comments of every language, also without `[comments]`, `check-markdown` those of `doc`, `check-commit` those of
`commit`, and `check-messages` those of `message`. `check-markdown` also applies the rules of `instruction` to the
instructions among the Markdown files: a `SKILL.md`, the files under the `references/` of a skill, `AGENTS.md`,
`CLAUDE.md`, and the files of `.claude/rules/`, `.claude/agents/`, and `.claude/commands/`. In a checkout of code-slop,
`catalog --check` applies them to the prose fields of the catalogs. Without the table, nothing of it fails.

| Key | Default | Meaning |
| --- | --- | --- |
| `kinds` | none | the kinds of text to check: `comment`, `doc`, `commit`, `message`, and `instruction` |
| `exclude` | none | vendored or generated files that keep their wording, as `{ path = "<glob>", reason = "<reason>" }` |
| `max-sentence-words` | 35 | the words of a sentence of `sentence-within-word-limit`; above 35 as `{ words = <n>, reason = "<reason>" }` |
| `conventions` | none | the rules of a convention that the repository follows, such as `sentence-case-headings`, which then fail |
| `rules.<key>.enabled` | true | false turns the rule off, with a `reason` of at least two words |
| `things`, `acts`, `programs`, `texts` | none | the nouns of things, acts, programs, and texts for `no-personification` |

Each entry of `exclude` names a path of vendored or generated text, such as a copy of the rules of ai-slop, with the
reason why its wording stays, and `code-slop writing` names each of them on stderr. An entry without a reason of two
words is a problem of the configuration, and so is an unknown key, a value of the wrong type, such
as `kinds` as a string, and a `max-sentence-words` above 35 without a reason of two words. Inside a file, an exemption
comment stays the only exemption. The copies that `vendor` manages, test data in a directory `fixtures`, `__fixtures__`,
`testdata`, or `test/resources`, and the generated files of a language adapter, such as `dist/**` of TypeScript, keep
their wording, also in `code-slop writing` and in the comment rules of `check-comments`, which read the same files as
the writing rules. A code span, a code block, a quoted passage of a Markdown file, and a quotation in straight, single,
or typographic quotes are no prose of the writer, also when they span lines of a paragraph, but
`no-typographic-characters` still finds the typographic quotes. An apostrophe, as in `it's` or `'90s`, opens no
quotation, and an HTML element of code, such as `<kbd>`, is code. The rules read only English: A line or a passage is in
another language when most of its letters are of another script than Latin, or when it holds two or more words of
another language and more of them than function words of English. Such a word is a function word of German, French,
Spanish, Italian, Portuguese, or Dutch, an elision of French as in `s'appelle`, or a word with a letter such as `ß` or
`é`. A line with fewer such words takes the language of its passage. A GitHub alert such as `> [!NOTE]` and the text of
an HTML line are prose of the writer. In a comment or a Markdown file, an exemption comment with the key of a writing
rule exempts the lines that `[exemptions]` describes.

`no-personification` reports a subject only when its head noun is in a list: the closed lists of things, such as
`header`, `value`, `binding`, or `hello`, and of acts, such as `run` or `retry`, the list of programs, and the list of
texts, with the nouns of `things`, `acts`, `programs`, and `texts`, as in `things = ["bucket"]`. A thing that knows,
decides, or names fails, such as `the footer names the price`. A program or an act that knows or wants fails, and so
does a text that knows or decides. A noun of no list gives no finding, and neither does a code span, a name, or a path.
A noun of these keys takes their classes in place of those of the rule. The rule gives no candidates.

`sentence-case-headings`, the sentence case of headings, and `no-stock-phrases`, the plain forms of the phrases of
ai-slop, state conventions, not marks of generated text: People who write title case or `need not` follow another style
guide. These rules give candidates until `conventions` names them, and then they fail as the other deterministic rules
do.

The rules cannot see a quotation or a mention without a mark. A transcript after a colon, or a style guide that lists
the words that it restricts in running text, needs quotes, a code span, or `[writing] exclude`, as the copy of the rules
of ai-slop in this repository does. A sentence of another language with fewer than two words of that language counts
as English.

The catalog also names the texts of a session, `post`, `brief`, `report`, and `reply`, which the hooks of the texts
check outside the files of a repository. A rule gives only candidates in the kinds of its `candidate-kinds`, and a
rule of words gives only candidates for the words of its `candidate-words`, which also have a literal or a technical
sense, such as `quietly` for the volume of speech. `candidate-reason` says why. `code-slop writing --as <kind>
<file>...` reads files as texts of a kind, such as the description of a pull request as a post. With
`--as instruction`, it reads a catalog in `rules/<catalog>.toml` by its prose fields and any other file as Markdown.

To check one text before it goes out, such as a brief before an agent starts a subagent with it, write the text to a
file and run `code-slop check-text --kind brief <file>`, or pass it on stdin. The command exits with 2 and lists the
findings of the rules that refuse a brief, and it prints the other findings as notes.
`code-slop writing --as brief --candidates <file>` also prints the candidates of the heuristic rules, such as
`one-point-per-long-sentence` for a sentence of 26 to 35 words.

## `[messages]`

`check-messages` reads the messages of the source files of `languages`, or of `[comments] languages`, outside the tests,
also of a script without an extension in the language of its shebang. A message is a string literal in the arguments or
the trailing lambda of a call that the table `[messages]` of the comment profile of its language names, such as
`println` or `error` in Kotlin, or a string after a command such as `echo` in a shell script, up to the end of the
command, which in a substitution is the bracket that closes it. A command of the shell starts at the start of a line,
after an operator, and after the pattern of a clause of a `case` statement, such as `usage) printf '%s' 'Usage: ...' ;;`
in the table of messages of a function of the Bash 3.2 of macOS, and a command in a substitution of a message gives
messages of its own, such as `'Done'` in `log "$(printf 'Done')"`. A template is one message as written, with the code
of its interpolations. `calls` adds the patterns of the calls of a repository, such as the constructor of a violation,
whose simple or qualified name a pattern matches in full, to the calls of every profile. The qualified name of a call
through `this` or `super` starts with the word, so `notify` and `this\.host\.notify` match `this.host.notify(...)`, and
`host\.notify` matches only `host.notify(...)`. `this(...)` and `super(...)` of a constructor are no calls. `commands`
adds the commands of a repository, such as the shell functions `log` and `die` that print its messages, to the commands
of each profile that has commands, as the profiles of the shell and AppleScript have. The messages of jq are the strings
in the calls of `error` and `debug`, and a unit of systemd has none.

A repository that keeps its messages in one place, so that a test compares a message by its name and not by its
wording, should name that place.
`variables` names the variables whose values are messages: the string literals of the value
that `=` or `+=` assigns, also to an element such as `MESSAGES[key]=`, up to the bracket that closes the value or else
up to the end of its line. seuhd-infra keeps the messages of a script in the table `MESSAGES+=([usage]='Usage: ...')`.
`files` names the files whose string literals are all messages, such as `src/extension/texts.ts` of pi-mattermost,
which holds its texts as constants and as functions that return a template.

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | `[comments] languages` | the languages whose messages the check reads |
| `calls` | none | patterns of further calls whose string literals are messages |
| `commands` | none | further commands whose strings are messages, such as `log` in `log "Backing up the data"` |
| `variables` | none | patterns of the names of the variables whose values are messages, such as `MESSAGES` |
| `files` | none | globs of the files of `languages` whose string literals are all messages, such as `src/*/texts.ts` |

An unknown key, a value that is no array of strings, and a pattern of `calls` or `variables` that is
no regular expression are failures of `check-messages`.

## `[review]`

`check-review` refuses a push whose commits no review record covers, as ADR 016 and
[design.md](design.md#review-records-and-the-check-of-a-push) describe, and `review-record` writes the records. Both
read the tables of the commit of the remote and of the default branch of the remote for a push, with the stricter value
of each key, and the table of HEAD for a record. Without `required = true`, the check
passes each push, and `review-record` writes no record. An unknown key, a value of the wrong type, and a limit below 0
are a failure of both commands.

| Key | Default | Meaning |
| --- | --- | --- |
| `required` | `false` | whether each push needs a review record, and `vendor` writes the hook `pre-push`, or `code-slop-pre-push` for an own `pre-push` to call |
| `exempt` | none | paths whose changes need no review, as globs or as `{ path = "<glob>", lines = "<pattern>" }` |
| `remotes` | none | the remotes whose commits count as pushed, besides the remote of the push, such as the origin of a mirror |
| `witnessed` | `false` | whether a record without the witness of the subagents of its review is refused |
| `verify-lines` | 200 | the changed lines of production files that the fixes since the last full review may have in a verification pass |
| `short-lines` | 30 | the changed lines since the last full review, without the exempt changes, below which a short review suffices |
| `remind-commits`, `remind-hours` | 5, 24 | the unpushed commits and the hours of the oldest one after which the reminder of ADR 016 names the review |

An entry of `exempt` with `lines` exempts a change of the file only when each removed and added line matches the
pattern, such as `{ path = "gradle.properties", lines = "^version=" }` for the version without the thresholds of PIT.
A change of the configuration of code-slop, of the manifest of `vendor`, or of a Git hook is never exempt, and neither
is a file that an entry does not name. Where the configuration of the turn or of the upstream commit of the branch
requires records, the Stop hook reminds of the unpushed commits after `remind-commits` and `remind-hours`
([design.md](design.md#reminder-of-a-push)).

## Writing report, glossary, and tropes

`code-slop writing [--kinds <kinds>] [--range <range>] [--max-count <n>] [--candidates] [<path>...]` prints the
findings of every writing rule in the comments and messages of every language, the Markdown files, and the commits of a
range, in the given files and the files of the given folders or in the whole repository, whatever `[writing] kinds`
names. A line that ends with `[candidate]` comes from a heuristic rule. The review skills and the measurements of
`docs/measurements.md` use it.

`code-slop glossary [--check] [--glossary <file>] [--exclude <globs>] [--min-uses <n>]` reads the comments, the
Markdown files, the string literals with prose, and the identifiers of a repository through the language adapters.
Without `--check`, it prints a table of the terms of the glossary and the compounds of the identifiers that the prose
uses. With `--check`, it fails on an avoided word that is also a term and on a use of a word that a row avoids in every
sense, and it prints the candidates of the review, as `GlossaryCheck` describes them. `[glossary] exclude` keeps
records and data out. The glossary reads the concept tables whose first header is `Term`, `Preferred term`, or
`Concept`, a table with the column `Accepted form` as the variants of its terms, the value tables, and the table of
vocabulary to avoid. Both commands name each other table of the glossary on stderr, with its line and its header.

`code-slop tropes [--file <file>...]` prints the trope catalog of tropes.fyi, which it fetches and checks as
`fetch_tropes.py` of ai-slop does, and it prints the size, the count of trope headings, and the start of the SHA-256 on
stderr. With `--file`, it reads local copies instead, concatenated in the order given, and checks them as a download. A
copy must also be valid UTF-8, so the hash is that of the bytes of the files, as `fetch_tropes.py --file` prints it. It
exits with 1 when the download fails, a file cannot be read, or the text holds no catalog. The build never runs it.

## `[exemptions]`

The exemption comment `code-slop: allow <key>[,<key>...] <reason>` exempts the lines that `docs/design.md` describes
from the rules that the comment names, and `allow-file` exempts the whole file. In `check-comments`, it covers its own
line after code, the rest of its comment, or, as the last line of its comment, the comment or the declaration right
below it, and never a comment inside the body of that declaration. In `check-messages` and the test scanner, it covers
its own line, or the statement after its comment and the block that the statement opens. It needs known rule keys and
a reason of at least two words, and it must start the text of its comment line. The catalog gives the comment rules
`comment-is-a-pointer`, `short-pointer`, and `short-doc-comment` exemptions of their own, so an exemption comment
exempts none of them. In `check-comments`, the lines of a valid exemption comment or a `code-slop: follows` marker do
not count as comment text, and the rest of its comment still counts.

An exemption comment without code before it continues on the next lines of the same comment, up to three lines in
all, so that it fits the line limit of its file:

```kotlin
// ADR-039 code-slop: allow checks-calls-not-outcome the loser of the race retries once
// in a fresh transaction
```

The keys stand on the first line, and the reason is the text after them on all lines, so the reason can start on the
second line, and its two words can be on different lines. The exemption comment stops at an empty comment line, at a
line with another directive of code-slop, and at the end of the comment. Line comments on consecutive lines without
code before them are one comment, and in Markdown the exemption comment continues up to the end of its HTML comment.

| Key | Default | Meaning |
| --- | --- | --- |
| `after` | none | patterns that come right before `code-slop:`, such as `'ADR-\d{3} '` |

A repository with comment rules that allow only some forms of comment should set `after`,
so that the exemption comment stands
inside such a comment, as in `// ADR-024 code-slop: allow skip-without-reason <reason>`. A bare exemption comment is
then invalid, and the comment rules check it as any other comment. `LineComment` of `code-slop-detekt` has no exception
for exemption comments, because the comment forms of Kotlin already accept one inside a pointer. A pointer whose first
line holds an exemption comment has up to three lines in `LineComment`, and in `check-comments` with
`pointer-lines = "one"` up to `max-pointer-lines`, as a pointer to an external constraint has.
