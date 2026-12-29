# Comment check

`check-comments` applies a comment convention without a published name, which the keys of `[comments]` set, so the
checks of the convention have no rule ID ([ADR 018](../adr/018-rule-ids-from-established-terms.md)). It leaves the
wording of a comment to ai-slop ([ADR 020](../adr/020-prose-left-to-ai-slop.md)). For Kotlin, the detekt rules of
`code-slop-detekt` apply instead ([ADR 006](../adr/006-detekt-rules-for-the-kotlin-comments.md)): A consumer loads
the jar with `detektPlugins` and configures the rule set `code-slop-comments` in its `detekt.yml`. The rule
`UndocumentedFunctionParameter` of this set reports a parameter of a documented public function that the KDoc neither
links, as in `Returns the user with [id], or null.`, nor names in an `@param` line.

## `[comments]`

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | none | the languages for the comment rules. Without the key, the check checks nothing |
| `exclude` | none | globs of files that `check-comments` skips, even a file passed to the check, which gives a note of the kind `excluded-path` |
| `adr-directory` | the first of `docs/adr`, `doc/adr`, `docs/decisions`, `doc/decisions` | the folder of the architecture decision records |
| `references` | `adr`, `external` | the forms of reference that `comment-is-a-reference` accepts: `adr`, `adr-draft`, `doc`, `external` |
| `adr-repositories` | none | the names of other repositories whose architecture decision records a reference of the form `adr` may name |
| `external-prefix` | `"External: "` | the text before the link of a reference to an external constraint |
| `reference-lines` | group | `one`: A reference has one line, unless it points to an external constraint or starts with a suppression comment |
| `max-reference-lines` | 3 | the maximum lines of a reference (`short-reference`), at least 1 |
| `max-doc-lines` | none | the maximum lines of a doc comment, at least 1. `short-doc-comment` applies only with this key or the next one |
| `max-package-lines` | the value of `max-doc-lines` | the maximum lines of a package comment (`short-doc-comment`), at least 1 |
| `max-line-length` | none | the maximum characters of a line with a comment, at least 1. `short-comment-lines` applies only with this key |
| `count-blank-doc-lines` | `false` | whether a blank line of a doc comment counts. A style guide can require such lines, as the [Android Kotlin style guide](https://developer.android.com/kotlin/style-guide) does between paragraphs |
| `directive-exempts-group` | `false` | whether a directive exempts the lines that follow it in its group. With `true`, any sentence below a directive passes without a reference |
| `directives` | none | patterns of further tool directives, such as `'^#\s?tool:'`, besides those of the profiles |
| `rules` | `comment-is-a-reference`, `short-reference`, `short-doc-comment`, `contract-has-doc-comment`, `short-comment-lines` | the rules to apply, such as only `short-comment-lines` where detekt or a review checks the others |

`check-comments` applies every rule of `rules`, so a table that lists one rule runs that rule alone. A problem of the
table fails the check with `invalid-setting`, and without `languages`, the note has the kind `nothing-to-check`.

Without paths, the check reads the files that Git tracks or would track. Outside a Git repository, it reads the files
on disk, except those in `.git`, `build`, `.gradle`, and `node_modules`.

`short-doc-comment` has no default limit, because the length of doc comments differs too much between repositories. A
table that lists `short-doc-comment` in `rules` without a limit fails the check.

## Reference forms

A reference of the form `adr` is `ADR-<number>` or `ADR <number>`. It refers to the record in `adr-directory` with that
number, with or without leading zeros, so `ADR-1` refers to `0001-cache.md`. Without `adr-directory`, the folder is the
first existing folder of the default in the table. With the name of a repository of `adr-repositories` and a space
before it, as in `pi-mattermost ADR-14 <text>`, the reference refers to a record of that repository. The check cannot
read another repository, so it accepts any number there. A reference of the form `doc` refers to a Markdown file of the
repository, with or without the anchor of one of its headings, such as `ARCHITECTURE.md#cache`. A reference of the form
`external` is `External: <link> <reason>`, with the text of `external-prefix` in place of `"External: "`. A reference of
the form `adr-draft`, such as `ADR-calendar-03`, refers to a file `calendar-03-<name>.md` in the folder of the records
or in its subfolder `drafts`.

Each row names its kind after its place, as in `src/a.ts:7: [reference-to-missing-record] <message>`:
`comment-that-is-not-a-reference`, `reference-to-missing-record` for a record that the folder lacks or a folder that
does not exist, `reference-to-missing-document`, `reference-to-missing-heading`, `long-reference`,
`long-doc-comment`, `contract-without-doc-comment`, or `long-comment-line`.

## Comment line length

`short-comment-lines` reports each line with a comment that has more characters than `max-line-length`, once per line,
also when the line has several comments. It counts the code points of the whole line, with its indentation and the
code before the comment but without the line end, so the carriage return of a Windows line end does not count. Without
the key, the rule reports nothing, and a table that lists it in `rules` without the key fails the check. Doc comments,
references, and comments of a program in a string have the same maximum.

In `short-comment-lines`, a license notice passes, and so do a directive and a comment of one word, also after code. A
tool reads some directives on the line of the code, such as `# zizmor: ignore[...]` or the version comment after the
commit of a pinned action, which Dependabot updates there. A comment of one word after code is often such a directive,
such as `# v4`, `/* @__PURE__ */`, `# gitleaks:allow`, or `// NOSONAR`, and no profile can list them all. A link of one
word passes only without code before it, because after code it can move above the code. Without code before it, the
first line of a reference to an external constraint passes as well when it holds only the link and the first word of the
reason, since `comment-is-a-reference` requires these on one line when `references` includes `external`. A line that has
to stay long, such as a table in a comment, takes the suppression comment
`code-slop: allow short-comment-lines <reason>`. [Comment line length](../design/languages.md#comment-line-length)
explains how the check measures the lines, and `cli/src/test/resources/variants/comment-lines/` and
`directives-after-code/` hold such lines.

## Rules and languages

`[comments]` turns on the comment rules `comment-is-a-reference`, `short-reference`, `short-doc-comment`,
`contract-has-doc-comment`, and `short-comment-lines`. `comment-is-a-reference`, `short-reference`, and
`short-doc-comment` require that each comment outside a doc comment points to an architecture decision record, to an
external constraint, or, with `doc` in `references`, to a document, and that doc comments are short. A comment that
states a reason without a reference is therefore a finding. In records of two repositories, the maintainer rejected the
option to keep such comments. A reason then stands in a record or a document that a reviewer reads, and each new reason
needs such a place. The check cannot tell a reason from a sentence that repeats the code, so a check that accepts
reasons would accept both. `contract-has-doc-comment` requires a doc comment above each contract of a library, in a
language whose comment profile has a pattern for contracts (`contract-lead`). Only the shell profile has one. There, a
library is a shell file outside the tests without a shebang, which runs only when a script sources it, such as
`lib/common.sh` with `# shellcheck shell=bash`. Each function of a library outside the bodies of other functions is a
contract, and the suppression comment `code-slop: allow contract-has-doc-comment <reason>` above a function exempts it.

The comment rules apply only to the languages in `languages`. In every check and in `scan-tests`, a file without an
extension has the language of the interpreter that its shebang names, such as `shell` for `#!/usr/bin/env bash`. A
license notice is no comment for the comment rules. A license notice is the first comment of a file when that comment
has a copyright line, or any comment with an SPDX line or the text of a common license, such as "Permission is hereby
granted" of the MIT license. A directive is no comment for the comment rules either, and a shebang is a directive only
on the first line. A file that a generator writes needs an entry of `[comments] exclude`.

`plugins/code-slop/profiles/<language>/comments/profile.toml` holds the comment conventions of each language: the
markers of a doc comment, the start of a function, whose body `check-comments` finds by its brackets, and the
directives of the common tools of the language, such as `# pylint:` and `# fmt: off` in Python, `//go:build` and
`// +build` in Go, and `biome-ignore` in TypeScript. The pattern for the start of a function also matches a function
without a name, such as `func(` in Go. `scan-tests` takes the named functions of the tests from the language adapters
instead, with the files that a test loads, such as `load helper` in Bats
([Test functions](../design/detectors.md#test-functions)).

## Doc comments of each language

In a shell script, a doc comment is the comment after the shebang, or a comment directly above a function or an
assignment at the start of a line, such as `NAME=value` or `readonly NAME`, as a comment above `var` is in Go. A comment
in the body of a function is not a doc comment, even above a function that the body defines, such as a stand-in for a
command in a test. The body of a function can be a subshell, `name() ( ... )`, or start on a later line, and a Bats
test has a body as well. In jq, a doc comment is the comment at the start of a file or directly above a definition
with `def`, and a comment in the body of a definition, from its `:` to the `;` that closes it, is not. A jq comment
continues on the next line after an odd number of backslashes, according to the jq manual. A systemd unit file has the
suffix of a unit type, such as `.service` or `.timer`, and only a line that starts with `#` or `;` is a comment. Its
doc comment is the comment before the first section, and a drop-in file `.conf` has no language.

The formats of configuration files are languages as well, each by the names or the extensions of its files:

| Language | Files |
| --- | --- |
| `toml` | `.toml` |
| `yaml` | `.yml` and `.yaml` |
| `xml` | `.xml`, `.plist`, `.xsd`, `.xsl`, and `.xslt` |
| `dockerfile` | `Dockerfile`, `Containerfile`, and the extensions `.dockerfile` and `.containerfile` |
| `shellcheckrc` | `.shellcheckrc` and `shellcheckrc` |
| `newsyslog` | `newsyslog.conf` and the `.conf` files of a directory `newsyslog.d` |

[Configuration file formats](../design/languages.md#configuration-file-formats) states which comment of each format is
a doc comment and why.

awk, Perl, sed, Lua, and AppleScript have comment profiles too, for their files, such as `.awk`, `.pl`, `.pm`, and
`.sed`. A program in such a language inside a shell script, such as the string argument of `awk` or `jq`, is a string
of the script, and its comments are text of that string. In a shell script, a `#` starts a comment at the start of a
word, and the body of a heredoc is a string ([Shell lexer](../design/languages.md#shell-lexer)). In Perl and sed, a
comment is a line that starts with `#`, because `$#array` and a pattern such as `s#a#b#` contain a `#` too.
