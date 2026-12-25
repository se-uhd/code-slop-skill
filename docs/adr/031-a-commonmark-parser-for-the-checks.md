# How do `check-markdown` and `check-comments` find the code blocks and the headings of a Markdown file?

## Decision Metadata

### Status

Accepted

### Date

2026-12-25

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.6 (implementation)

## Context

`MarkdownLines` gives `check-markdown` the lines of an ADR outside its code blocks, and `CommentRules.slugs` gives
`check-comments` the anchors of the headings of a document. Up to 2026-12_rev7, both opened or closed a code block at
each line that starts with three backticks or three tildes after any white space. They read these lines otherwise than
CommonMark 0.31.2:

* a fence that is indented by 4 spaces, and a line that starts with a code span of three backticks, opened a block;
* a shorter fence, a fence of the other character, and a fence with an info string inside a block closed the block.

After such a line, `check-markdown` skipped the headings up to the next fence and read the code as text, so it reported
a valid ADR or missed a wrong one. `CommentRules.slugs` also derived an anchor from the source of a heading, such as
`use-of-gitgitmd` for `## Use of [git](git.md)`, while the anchor on GitHub is `use-of-git`.

## Considered Options

* CommonMark rules in own expressions, as `ReportIssues` had them before
  [ADR 030](030-a-commonmark-parser-for-review-reports.md).
* commonmark-java, which the CLI jar holds since ADR 030.

## Decision(s)

The maintainer chose commonmark-java on 2026-12-25. ADR 030 rejects own expressions for `ReportIssues`, because each
rule that they leave out is a place where the check and the rendered file disagree. The same reason holds here, and the
jar already holds the parser.

* `MarkdownLines` leaves out the lines of each code block of the parser, fenced or indented. It parses only the blocks
  of the file, because the nodes of a line with 2,000,000 brackets need more memory than the JVM of the tests has.
* `AdrStructure` gets each heading of the parser outside a list and a quote in the form `## Title`, also one that is
  indented by up to 3 spaces, closed with `#`, or underlined with `=` or `-`. A line in an HTML block is no heading.
* `ChangelogStructure` takes the headings of the second level from the parser, and each other line `## <text>` outside a
  closed comment and a closed code block, because a comment that no line closes would otherwise hide the releases. It
  accepts only the form `## [1.0.0] - 2026-12-25`, so an underlined version heading gives a finding. In the releases up
  to `last-unchecked-release`, only a malformed line `## <text>` and a version in the wrong order give one, because the
  entries stay as they are.
* `CommentRules.slugs` takes each heading and its text from the parser, without the markup and without the text of an
  image.
* `CommonMark` holds the parser for `MarkdownLines` and for `ReportIssues`.

## Consequences

* A repository can get a finding of `check-markdown` that a misread code block hid before.
* A reference of a comment to a heading with a link or with emphasis in `_` now needs the anchor of GitHub.
* CommonMark reads a line of text directly above `---` as a heading, so an ADR with such a line can get the finding
  `section-out-of-order`, and one with a line directly above `===` the finding `wrong-title`.
* `AdrStructure` finds the bullets and the HTML comments of an ADR by the start of a line.
