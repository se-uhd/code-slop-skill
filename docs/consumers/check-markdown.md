# Markdown check

`check-markdown` checks the changelog with the rule `keep-a-changelog` and the architecture decision records with the
rule `architecture-decision-record`, both in `plugins/code-slop/rules/markdown.toml`. `[rules]` turns each rule on or
off ([`[rules]`](configuration.md#rules)), and Vale limits the words of the Markdown files
([Word limits](#word-limits)).

## `[markdown]`

| Key | Default | Meaning |
| --- | --- | --- |
| `exclude` | none | globs of files that `check-markdown` skips, even when Git tracks them |

`check-markdown` applies `keep-a-changelog` to `CHANGELOG.md` at the root and `architecture-decision-record` to the
records of the folder of the ADR template. Each rule takes its options only in its own table of `[rules]`:

| Key | Default | Meaning |
| --- | --- | --- |
| `[rules.keep-a-changelog] last-unchecked-release` | none | the last release whose sections and lines the check skips, because the entries of a published release stay as they are |
| `[rules.architecture-decision-record] template` | the first `template.md` in `docs/adr`, `doc/adr`, `docs/decisions`, and `doc/decisions` | the path of the template, whose folder holds the records |
| `[rules.architecture-decision-record] min-options` | 0 | the fewest considered options of a record |
| `[rules.architecture-decision-record] max-options` | none | the most considered options of a record |

A `template` that names no file fails the check with `invalid-setting`, and one outside the repository with
`unsafe-path`. Without a template, the check reads no record. A record is a Markdown file in the folder of the template
whose name starts with a digit.

Given files, the check reports their findings, the findings of the folder of a given file, such as the numbers of its
records, and the findings of every record when the template is among them. It reads the Markdown files that Git tracks
or would track, except the files of `exclude`. A file that Git ignores therefore never fails it. Outside a Git
repository, the check reads the Markdown files on disk, except those in `.git`, `build`, `.gradle`, and
`node_modules` and the files of `exclude`.

## Word limits

`check-markdown` checks no length. Vale checks the word limits with the rules of `plugins/code-slop/vale/CodeSlop`,
which the vendored copy holds, and markdownlint checks the length of a line with its rule MD013, as
`.markdownlint-cli2.yaml` of code-slop configures it for lines of at most 120 characters outside tables and code blocks.
Each rule of Vale names the source of its limit in a comment:

| Rule | Limit | Source |
| --- | --- | --- |
| `CodeSlop.DocumentWords` | 1,666 words in a README or another document | a reading time of 7 minutes, as the maintainer decided, at 238 words per minute ([ADR 013](../adr/013-word-limits-for-markdown-files.md)) |
| `CodeSlop.AdrWords` | 1,190 words | a reading time of 5 minutes at 238 words per minute ([ADR 013](../adr/013-word-limits-for-markdown-files.md)) |
| `CodeSlop.TableCellWords` | 35 words in a table cell | the longest sentence that the Federal Plain Language Guidelines allow |
| `CodeSlop.ListItemWords` | 35 words in a list item, without its nested items | the same sentence, which fits two lines of 120 characters |

Vale counts the words of the paragraphs, the list items, and the quotes of a file, and it leaves out the headings, the
tables, the code, and the targets of links, so a word count of `wc -w` is higher. A repository turns the rules on for
its files in `.vale.ini`, as code-slop does:

```ini
StylesPath = plugins/code-slop/vale
MinAlertLevel = error

[{README.md,docs/*.md,docs/**/*.md}]
CodeSlop.DocumentWords = YES

[docs/adr/[0-9][0-9][0-9]-*.md]
CodeSlop.DocumentWords = NO
CodeSlop.AdrWords = YES
CodeSlop.TableCellWords = YES

[CHANGELOG.md]
CodeSlop.ListItemWords = YES
```

`StylesPath` names the folder of the rules: `plugins/code-slop/vale` in code-slop, and the folder `vale` of the
vendored copy in another repository. A repository with other limits writes its own rules of the kinds `metric` and
`occurrence`, each with the source of its limit. A limit must cite a source outside the files that it limits, such as
a reading time converted at a published reading rate, and never a measurement of the files
([ADR 013](../adr/013-word-limits-for-markdown-files.md)).

## Changelog

A release heading has the form `## [<version>] - YYYY-MM-DD`, and Keep a Changelog allows a space and `[YANKED]` after
the date. Each heading of the second level outside a list and a quote is a release heading, also an underlined one, and
so is each other line `## <text>` outside a closed comment and a closed code block. A code block with a line that starts
with its own fence counts as open, so a template with a nested code block needs a longer outer fence. A version is a
number, further parts after `.`, `-`, or `_`, and build metadata after `+`, such as `1.0.0-rc.1`, `2026-11`, and
`2026-11_rev1`. Two SemVer versions are ordered by the precedence of SemVer 2.0.0. Other versions are
compared number by number from left to right, and a version that extends another one is newer, such as `2026-11_rev1`
after `2026-11`. When the parts without digits differ, the dates of the headings determine the order. A heading that the
check cannot parse gives one finding, and the check still reads its sections. In the releases up to
`last-unchecked-release`, an underlined or an indented heading gives none. A version holds the sections of Keep a
Changelog in their order, Added, Changed, Deprecated, Removed, Fixed, and Security, each once and with at least one
bullet.

The rows of a changelog have the kinds `wrong-title`, `malformed-version-heading`, `version-out-of-order`,
`misplaced-section`, `empty-section`, and `line-outside-bullet`. While `keep-a-changelog` is enabled, a check of the
whole repository with a configuration file and without a changelog gives `missing-changelog`.

## Architecture decision records

A file name of a record is a number of three or more digits followed by words in kebab case, such as `001-name.md` or
`0001-name.md`, and the numbers in a folder run from 1 without gaps, a variation of `architecture-decision-record`.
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
- the options below `## Considered Options`. Where the template marks this section as optional, a record without the
  section needs no options.

The check finds the headings as CommonMark does, outside lists and quotes. A line of text directly above `---` or `===`
is a heading, and a blank line above `---` keeps the text a paragraph.

The check skips each part that the template does not have. The rows of a record have the kinds `wrong-file-name`,
`wrong-title`, `section-out-of-order`, `wrong-metadata-heading`, `missing-status` for a missing status or a link to
no record, `unknown-status`, `malformed-date`, `missing-person`, and `wrong-number-of-options`. A folder whose numbers
skip a number gets `skipped-adr-number`, and one in which several records share a number gets `duplicate-adr-number`.

The check does not read whether a section says what the template asks for, such as the reason for the selected option.
The skill `review-documents` starts subagents that check this against the comments of the template
([ADR 032](../adr/032-a-judge-for-the-content-of-an-adr.md)).

## Rules that no key changes

- A line indented by two spaces continues the bullet of a changelog above it, also after a blank line.
- A bullet of Involved and Considered Options of an architecture decision record starts with `"- "` or `"* "`.
- The message about an invalid status of an architecture decision record names the statuses of the template.
