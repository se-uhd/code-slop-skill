# The checks of commit messages, Markdown files, and comments

`check-commit`, `check-markdown`, and `check-comments` replace the checks that coffee-kitty, campus-coffee-consumption,
mattermost-plugins, and pi-mail kept in Bash, Kotlin, Go, and Node. Each check reads its table of `code-slop.toml`,
and without the table it uses the defaults below. The general rules are in `plugins/code-slop/rules/commits.toml`,
`markdown.toml`, and `comments.toml`.

## `[commit]`

| Key | Default | Meaning |
| --- | --- | --- |
| `types` | `feat`, `fix`, `docs`, `refactor`, `test`, `build`, `ci`, `chore`, `perf`, `revert` | the allowed types |
| `scopes` | any `[a-z0-9-]+` | the allowed scopes |
| `scope-required` | `false` | whether a subject needs a scope |
| `max-subject`, `max-line` | 72, 72 | the characters of the subject and of a line of the body |
| `max-bullets`, `max-bullet-lines` | 5, 2 | the bullets of the body and the lines of a bullet |
| `count` | code points | `utf16` counts UTF-16 code units |
| `skip-authors` | `*[bot]@users.noreply.github.com` | globs over the author email of the commits that a range leaves out |
| `check-merges` | `false` | whether a message file is checked while Git records a merge |
| `collapse-blank-lines` | `false` | whether leading blank lines go and each run of blank lines counts as one |
| `trailer-pattern` | `^[A-Za-z][A-Za-z0-9-]*: .+` | the pattern of a trailer line |
| `trailers-after-subject` | `false` | whether the paragraph right after the subject can be the trailers |
| `advice`, `example` | none | the lines after the violations, such as the record that describes the format |

A message file loses its comment lines, the diff below the scissors line, and its trailing whitespace before the check,
as Git does. A range keeps every line of a stored message.

## `[markdown]`

| Key | Default | Meaning |
| --- | --- | --- |
| `limits` | `config/markdown/limits.yml` | the limits file; without it and without this key, there is nothing to check |
| `max-lines-advice` | move text verbatim | the advice after the message of a file with too many lines |

The limits file has `lineLength` and a list `files` of entries with `path` or `glob`, `maxLines`, `maxSectionLines`,
`includeUnscopedRules`, `changelog`, `adr`, and `source`, the first matching entry applying to a file. `changelog` is
`true` with `maxBulletLines`, or a map with `maxBulletLines` and `lastReleaseBeforeCap`. `adr` has `template`,
`minOptions`, `maxOptions`, and `maxSectionLines` by section. The check lists the Markdown files that Git tracks or
would track.

`[markdown.rule-index]` turns on the lists of the rule files: `folder` (`.claude/rules`), `targets` (`CLAUDE.md`,
`AGENTS.md`), `tables` (`AGENTS.md`), `table-style` (`compact` or `aligned`), `blank-lines`, and `command`
(`gradle ruleIndex`), which the message of a stale list names. `check-markdown --fix` writes the lists before it checks.

## `[comments]`

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | every language with a comment profile except Kotlin | the languages to check |
| `exclude` | none | globs of files to leave out |
| `adr-directory` | `doc/adr` | the folder of the decision records that a pointer names |
| `pointers` | `adr`, `external` | the forms of CM1: `adr`, `adr-draft`, `doc`, `external` |
| `pointer-lines` | group | `one`: a pointer other than an external constraint has one line |
| `max-pointer-lines` | 3 | the lines of a pointer (CM2) |
| `max-doc-lines`, `max-package-lines` | 5, 5 | the lines of a doc comment and of a package comment (CM3) |
| `count-blank-doc-lines` | `false` | whether a blank line of a doc comment counts |
| `directive-exempts-group` | `false` | whether a directive exempts the lines that follow it in its group |

The comment conventions of each language are in `plugins/code-slop/profiles/<language>/comments/profile.toml`. Kotlin
has the detekt rules of `code-slop-detekt` instead (ADR 003): a consumer loads the jar with `detektPlugins` and
configures the rule set `code-slop-comments` in its `detekt.yml`. A comment that holds `code-slop: allow` passes both.
