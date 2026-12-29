# How does code-slop find documentation that is not timeless?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

In pi-mattermost, agents kept a file of review findings, which plans cited by review number, and
`docs/verification-log.md`, a file of 296 dated entries with 110,000 words. Documents cited 64 of the entries 115 times
as the only source of manual checks and measurements, such as a test in the iOS app, and the other 232 entries held
what the commit history holds. Plans and ADRs held lines such as `Revised`, `phase N found`, and
`You decided on <date>`, the results of checks, and version histories. The maintainer deleted both files, moved each
cited fact into the document that cites it, and cut the history from the plans and ADRs: "those documents should be
about the plans, spec, decisions, not storytelling what happened when."

The rule of the maintainer for such checks is to use an LLM judge only where no static analysis tool or linter decides.
Existing linters and their packaged rules count, and hand-written string checks, such as regular expressions, word
lists, or patterns of dates and headings, do not, also as custom rules of a linter. On 2026-12-17, no packaged rule of
markdownlint, remark-lint, textlint, proselint, or the packaged styles of Vale decided history in a document. These
rules check the syntax and the layout of Markdown, links, and headings, or match fixed words and formats of dates, so
they flag `currently` in any text and miss a report of past work.

## Considered Options

* String matching: rules of `check-markdown` for the precise forms, and warnings for the rest.
* An LLM as judge: subagents read the documents with one brief, find each passage about history, and decide for each
  file of past events whether it stays, whether its cited facts move first, or whether it goes.
* Judgment in the adversarial review only, without a brief of its own.
* For a new Markdown file, a note to the agent after the tool call that creates it, or a question at the end of the
  turn.
* For the batch of documents that one judge reads, at most 24,000 words, or at most 17,000 words.

## Decision(s)

The second option, for a new Markdown file a question at the end of the turn, and at most 17,000 words per batch. On
2026-12-16, patterns over the tracked Markdown files of code-slop and six consumers found 477 hits of four forms without
a false hit, such as a heading with a date below the title. Every other form of history passes such a pattern. A judge
reads the passage in its document, with a brief that states the rules, their exemptions, the evidence, and the
decisions.

* The rule `timeless-documentation` and its variation for a file of past events belong to the rule category
  `documentation` of `rules/review.toml`, so the reviewers of `review-repo` and `review-diff` apply them to the
  documents in their scope.
* The skill `review-documents` runs the judges on demand with the brief in `references/judge.md`. The judges read every
  document of a repository, so they run apart from an adversarial review, whose reviewers read the documents in their
  scope.
* A batch has at most 17,000 words, so that a judge fits into a context window of 200,000 tokens, the size that
  Anthropic gives for Claude Sonnet 4.5 and Claude Haiku 4.5
  ([Context windows](https://platform.claude.com/docs/en/build-with-claude/context-windows), read on 2026-12-19). On
  2026-12-17 and 2026-12-18, each of five runs read two copies of pi-mattermost, one in batches of 39,596 words on
  average and one in batches of 20,714 words. A judge used 269,000 to 299,000 tokens on average for the larger batches
  and 193,000 to 213,000 for the smaller ones. The line through both averages of a run gives 206,000 to 227,000 tokens
  for a batch of 24,000 words. It reaches 200,000 tokens at 17,362 words in the run with the lowest value.
* A judge reports a folder of past events as kept when the maintainers keep it on purpose and an ADR gives the reason,
  and it names the conflict with the rule as a question.
* A hook cannot run a judge, so `check-changed-files` asks the agent at the end of the turn. With
  `[hook] review-documents = true` and a session, it reports a finding of the kind `new-markdown-file` for each
  untracked Markdown file that Git does not ignore and that changed in the session
  ([ADR 016](016-issues-that-the-hook-commands-report.md)), without a check of the text. No linter decides whether such
  a file records past events, so the agent judges it. The note of the command asks the agent to keep a file that the
  user asked for, to run `review-documents` on any other such file or apply the fix of the variation, which the note
  copies from the rule set, and to say in one line what each kept file is.
* At the end of the turn, a new file is complete, unlike after the tool call that creates it, and the agent answers
  before the user acts on the reply. A block names each file once per session, and the blocks follow the rule of
  [ADR 003](003-end-of-a-turn-without-a-loop.md).
* The question must be off by default, so that nothing changes in a repository without the key, such as the
  repository of a course ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)).

## Consequences

* A run reads every document, so its cost grows with the documents. On 2026-12-17, 5 judges read the 197,980 words of
  pi-mattermost at 3bd93b3 with 1.3 million tokens, and the slowest took 12 minutes. A run over many documents needs
  about 40% more judges with batches of 17,000 words than with batches of 24,000 words, and it costs more.
* The decisions of a judge can differ from run to run, so the skill checks each quote and each count of citations
  before it reports them.
* No check fails a build on history in a document. Such history becomes a finding only in a run of `review-documents`,
  in an adversarial review, or, for a new Markdown file, in the question at the end of a turn.
* The commit that changes the brief must give the reason for the change. Where a run can show the effect, the author
  must also run the old and the new brief on the same documents and give both results in the commit message. For a
  change with an effect that no run can show, the reason is enough.
* With the question on, a turn that leaves a new Markdown file continues once more. A repository in which agents get
  their skills from `install-vendored-copy` must list `review-documents` in `[install] skills`.
