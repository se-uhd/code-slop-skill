# How long may a Markdown file of code-slop be?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The README, the documents under `docs/`, the ADRs, and the changelog of code-slop are read by people and loaded by
agents, and consumers get the same limits through the plugin or a vendored copy. A limit in lines does not count the
text of a table row.
On 2026-12-16, the section Decision of ADR-010 of pi-mattermost held 3,070 words in 17 lines, 16 of them table rows,
and passed the limit of 20 lines for the section that campus-coffee-consumption sets.

## Considered Options

* A limit in lines for a file and a section.
* A limit in characters or in tokens.
* A limit in words, each with a source outside the files that it limits.
* A limit in words that a measurement of the existing files sets.
* For the count, a word counter of code-slop with a configuration file of limits, or rules of Vale, which a repository
  turns on for its files in `.vale.ini`.
* For the README and each other document, a reading time of 7 minutes, or the soft target of 1,000 words of the Godot
  documentation.

## Decision(s)

Limits in words, each with a source outside the files that it limits, in rules of Vale. A count of characters weighs
long identifiers and links more than the text that a reader reads, and a count of tokens depends on the tokenizer of a
model. A limit in lines lets a table row hold any amount of text, and a count of a row as wrapped lines depends on the
line length and on where each wrap falls, which a rendered table does not show. Vale counts words with its checks of
the kinds `metric` and `occurrence`, so a word counter of code-slop would repeat a count that a tool already makes.

A reading time becomes words at 238 words per minute, the silent reading rate for English non-fiction that
Brysbaert (2019, "How many words do we read per minute? A review and meta-analysis of reading rate", Journal of Memory
and Language 109) gives. The rules in `plugins/code-slop/vale/CodeSlop/` name their sources in their comments:

| Rule | Files | Limit | Source |
| --- | --- | --- | --- |
| `CodeSlop.DocumentWords` | the README and each document under `docs/` other than an ADR | 1,666 words | a reading time of 7 minutes, as the maintainer decided after weighing the evidence below |
| `CodeSlop.AdrWords` | each ADR | 1,190 words | a reading time of 5 minutes, as the maintainer decided |
| `CodeSlop.TableCellWords` | each table cell of an ADR | 35 words | the longest sentence that the Plain Language Association International recommends, "individual sentences no longer than 30–35 words" (<https://plainlanguage.com/what-is-plain-language/>). No source limits a cell, so the maintainer applies this limit of a sentence |
| `CodeSlop.ListItemWords` | each list item of `CHANGELOG.md`, without its nested items | 35 words | the same limit of a sentence, which fits two lines of 120 characters. No source limits a list item, so the maintainer applies this one |

* The 7 minutes of a document are a decision of the maintainer, as the 5 minutes of an ADR are
  ([ADR 023](023-a-source-for-each-number.md)). The maintainer weighed the evidence of the next items, and none of it
  gives a limit for a page of software documentation that a measurement supports.
* Sall (2013, "The Optimal Post is 7 Minutes", Medium Data Lab,
  <https://medium.com/data-lab/the-optimal-post-is-7-minutes-74b9f41509b>) found that the average total time that
  readers spent on a Medium post rose with its reading time, peaked at 7 minutes, and then declined. The study measured
  blog posts on Medium, not documentation.
* According to the content guidelines of the Godot documentation
  (<https://docs.godotengine.org/en/4.4/contributing/documentation/content_guidelines.html>), writers should "keep
  documents under 1000 words in length" and consider a split above that, as a soft target without a measurement.
* A web search on 2026-12-23 for a reading time or a word count that limits one page of software documentation found
  no study that gives such a limit. The studies that it found measure the time on a page (Nam et al. 2024,
  <https://doi.org/10.1145/3613904.3642721>), the length of READMEs (Wang, Wang, and Chen 2023,
  <https://doi.org/10.1016/j.jss.2023.111806>), or the problems that developers report (Uddin and Robillard 2015,
  <https://doi.org/10.1109/MS.2014.80>).
* Vale counts the words of the paragraphs, the list items, and the quotes, and it leaves out the headings, the tables,
  the code, and the targets of links, so a count of `wc -w` is higher.
* The limit of a table applies to a cell, not to a row, because a row of many short cells reads well and one long cell
  does not.
* A measurement of the files must never set a limit, because such a limit only confirms the files that exist. No tool
  can judge a source, so the reviewers of a change to a rule judge its source.
* A document above its limit must be split into linked documents.
* The line limits of a `SKILL.md` (500 lines, the best practices of Agent Skills) and of `CLAUDE.md` with the
  `AGENTS.md` that it imports (200 lines, the memory documentation of Claude Code) are tests in `SkillReferencesTest`,
  because their sources give lines.
* The Vale rules ship in the plugin and in the vendored copy, and `suggest-tools` names Vale for a repository with
  Markdown files. `gradle build` runs Vale in the task `lintMarkdownFiles` with the version that `mise.toml` pins.

## Consequences

* A table adds no words to the limit of its file. Only the cells of an ADR have a limit, so a table in another document
  has none.
* A comment such as `<!-- vale CodeSlop.ListItemWords = NO -->` turns a rule off below it in a file, and only a
  review finds such a comment.
* A repository with other limits writes its own rules of the kinds `metric` and `occurrence`, each with the source of
  its limit.
* `check-markdown` checks no length, and `[markdown] limits` fails as an unknown key
  ([ADR 025](025-no-code-for-an-earlier-release.md)).
