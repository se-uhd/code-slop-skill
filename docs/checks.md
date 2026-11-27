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
| `scope-directories` | none | patterns such as `internal/*` or `*/plugin.json`: each directory at `*` is a scope too |
| `scope-required` | `false` | whether a subject needs a scope |
| `max-subject`, `max-line` | 72, 72 | the characters of the subject and of a line of the body |
| `max-bullets`, `max-bullet-lines` | 5, 2 | the bullets of the body and the lines of a bullet |
| `count` | code points | `utf16` counts UTF-16 code units |
| `skip-authors` | `*[bot]@users.noreply.github.com` | globs over the author email of the commits that a range leaves out |
| `check-merges` | `false` | whether a message file is checked while Git records a merge |
| `collapse-blank-lines` | `false` | whether leading blank lines are dropped and each run of blank lines counts as one |
| `trailer-pattern` | `^[A-Za-z][A-Za-z0-9-]*: .+` | the pattern of a trailer line |
| `trailers-after-subject` | `false` | whether the paragraph right after the subject can be the trailers |
| `advice`, `example` | none | the lines after the violations, such as the record that describes the format |
| `comment-lines` | `message-file` | `always` drops `#` lines from a stored message as well |
| `scissors` | `true` | whether a message file ends at the scissors line |
| `trim-trailing-whitespace` | `true` | whether a line loses its trailing whitespace before the checks |

A message file loses its comment lines, the diff below the scissors line, and its trailing whitespace before the check,
as Git does. A range keeps every line of a stored message. The keys `comment-lines`, `scissors`, and
`trim-trailing-whitespace` restore the old rules of coffee-kitty, which the parity runs compared with 0
differences over 683 messages and 120 commits.

## `[markdown]`

| Key | Default | Meaning |
| --- | --- | --- |
| `limits` | `config/markdown/limits.yml` | the limits file; without it and without this key, there is nothing to check |
| `max-lines-advice` | move text verbatim | the advice after the message of a file with too many lines |
| `files` | `git` | `tree` reads every Markdown file of the working tree, also an ignored one, outside `tree-exclude` |
| `tree-exclude` | build, `.gradle`, `.git`, `.claude/worktrees`, `node_modules`, `.idea` | globs that `tree` leaves out |
| `changelog-blank-line-ends-bullet` | `false` | whether a blank line ends a bullet of the changelog |
| `adr-bullets` | `- `, `* ` | the markers of a bullet of Involved and Considered Options |
| `adr-status-message` | the generic message | the message of an invalid status of an ADR |
| `preface-is-section` | `false` | whether the lines before the first heading count as a section, reported at line 1 |
| `line-length-skips-single-words` | `false` | whether a long line without two words, such as a link, passes |

The limits file has `lineLength` and a list `files` of entries with `path` or `glob`, `maxLines`, `maxSectionLines`,
`includeUnscopedRules`, `changelog`, `adr`, and `source`. The first entry that matches a file applies to it. An entry
with `lineLength: false` keeps its long lines, such as a prompt or a test input that a program reads as it is, and
`maxLinesTogether` limits the lines of all files that the entry names, counted together, such as `{AGENTS,CLAUDE}.md`.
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

`adr` has `template`, `minOptions`, `maxOptions`, and `maxSectionLines` by section. The check lists the Markdown files
that Git tracks or would track. The keys `files`, `changelog-blank-line-ends-bullet`, `adr-bullets`, and
`adr-status-message` restore the old check of coffee-kitty, and `CoffeeKittyParityTest` compares the result with the
output of that check. `PiMailParityTest` and `MattermostParityTest` do the same for the keys of pi-mail and
mattermost-plugins.

`[markdown.rule-index]` turns on the lists of the rule files: `folder` (`.claude/rules`), `targets` (`CLAUDE.md`,
`AGENTS.md`), `tables` (`AGENTS.md`), `table-style` (`compact`, `spaced` for `| --- |`, or `aligned`), `blank-lines`,
`begin` and `end` (the marker lines around a list), and `command` (`gradle ruleIndex`), which the message of a stale
list names. With `check-paths`, each path of a rule must match a file, except the paths of `absent-paths`.
`check-markdown --fix` writes the lists before it checks, and the hook runs it after an edit of a Markdown file. With
`in-limits = false`, only `check-markdown --only rule-index` reports a stale list, so that a build can run it as a
separate task, and `stale-message` sets one message for all files, with `{targets}` for their names, such as the message
of the task `ruleIndexCheck` of Coffee Kitty.

## `[comments]`

| Key | Default | Meaning |
| --- | --- | --- |
| `languages` | none | the languages to check; without them, `check-comments` checks nothing and says so |
| `exclude` | none | globs of files to leave out |
| `adr-directory` | `doc/adr` | the folder of the decision records that a pointer names |
| `pointers` | `adr`, `external` | the forms of CM1: `adr`, `adr-draft`, `doc`, `external` |
| `pointer-lines` | group | `one`: a pointer other than an external constraint has one line |
| `max-pointer-lines` | 3 | the lines of a pointer (CM2) |
| `max-doc-lines`, `max-package-lines` | 5, 5 | the lines of a doc comment and of a package comment (CM3) |
| `count-blank-doc-lines` | `false` | whether a blank line of a doc comment counts |
| `directive-exempts-group` | `false` | whether a directive exempts the lines that follow it in its group |
| `draft-flag` | `false` | whether `check-comments --drafts` accepts a pointer to a draft ADR, as in `ADR-calendar-03` |
| `rules` | `CM1`, `CM2`, `CM3`, `CM13` | the rules to apply, such as only `CM13` where detekt or a review checks the others |

The comment conventions of each language are in `plugins/code-slop/profiles/<language>/comments/profile.toml`, such as
the markers of a doc comment and the keyword of a function, whose body `check-comments` finds by its brackets. A shebang
is a directive only on the first line. Kotlin has the detekt rules of `code-slop-detekt` instead (ADR 006): A consumer
loads the jar with `detektPlugins` and configures the rule set `code-slop-comments` in its `detekt.yml`.

## `[vocabulary]`

`[vocabulary.avoid]` maps each word or phrase that the prose of a repository avoids to the text to use instead, such as
`"escape hatch" = "exemption"` (rules MD9 and CM13). `check-markdown` refuses such a word in a line of a Markdown file
outside the front matter and the code blocks, `check-comments` in a comment outside a directive, and `catalog --check`
in a catalog or a profile of this repository. A word or a phrase matches as a whole word in any case, so a plural needs
an entry of its own, and the words of a phrase match across any space on one line. Code spans, link targets, and URLs
are not prose, so a quoted name stays in a code span. The message names the text to use instead.

| Key | Default | Meaning |
| --- | --- | --- |
| `avoid` | none | the table of the avoided words and phrases, each with the text to use instead |

Only an exemption comment exempts a use, in the form of `[exemptions]`: `code-slop: allow CM13 <reason>` in a comment,
and `<!-- code-slop: allow MD9 <reason> -->` in a Markdown file. In Markdown, the comment covers its own line, or, on a
line of its own, the lines up to the next blank line, and `allow-file` covers the file. `check-markdown` reports an
exemption comment that exempts nothing, such as one without a reason.

## `[exemptions]`

The exemption comment `code-slop: allow <ID>[,<ID>...] <reason>` exempts the lines that `docs/design.md` describes from
the rules that the comment names, and `allow-file` exempts the whole file. It needs known rule IDs and a reason of at
least two words, and it starts the text of its comment line. The catalog gives the comment rules CM1 to CM3 exemptions
of their own, so an exemption comment exempts none of them. In `check-comments`, a line that holds only a valid
exemption comment or a `code-slop: follows` marker does not count as comment text, and the rest of its comment still
counts.

| Key | Default | Meaning |
| --- | --- | --- |
| `after` | none | patterns that come right before `code-slop:`, such as `'ADR-\d{3} '` |

A repository with comment rules that allow only some forms of comment sets `after`, so that the exemption comment stands
inside such a comment, as in `// ADR-024 code-slop: allow N5 <reason>`. A bare exemption comment is then invalid, and
the comment rules check it as any other comment. `LineComment` of `code-slop-detekt` has no exception for exemption
comments, because the comment forms of Kotlin already accept one inside a pointer.
