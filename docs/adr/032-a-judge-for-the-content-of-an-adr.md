# How does code-slop check what an ADR says?

## Decision Metadata

### Status

Accepted

### Date

2026-12-25

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.6 (implementation)

## Context

`check-markdown` compares an ADR with the template of its repository: the sections and their order, the metadata
headings, the form of the status and of the date, and the number of options. An ADR can pass this check without saying
why an option was selected. The template asks for this content in its HTML comments, such as "Which option was selected,
and why?". No linter decides whether a text answers such a question, and by
[ADR 014](014-timeless-documentation.md), an LLM judges only what no tool decides.

The skill `review-documents` already starts subagents as judges, which read each Markdown document of a repository, its
ADRs included.

## Considered Options

* A new skill for ADRs with a brief of its own.
* A step for the ADRs in the brief of `review-documents`, with the comments of the template as the questions.
* A command that finds a missing answer by words such as `because`.
* The reviewers of `review-repo` and `review-diff` only, without the questions of the template.

## Decision(s)

The second option. The judges of `review-documents` read each ADR anyway, so a second skill would read the same files
again. A word such as `because` does not show which question a sentence answers, and many reasons have no such word. A
reviewer of `review-repo` reads an ADR to compare it with the code, not section by section.

* The rule `architecture-decision-record` of `rules/markdown.toml` has the variation "Answer the questions of the
  template in each section" with `detection = "judgment"`. A repository that turns off the rule also turns off the
  variation.
* The session copies the questions from the comments of the template into the brief, so a repository with another
  template gets other questions. Without a template or without questions, the judges do not apply the variation.
* A judge names for each question the sentence that answers it. A finding has the question, the sentence that comes
  closest to an answer, and what is missing. The judge compares the status with the later ADRs, and the date with the
  text and the commits. The fix names a source in the repository that holds the answer, or asks the people involved. A
  judge must not invent a reason or an option.
* The session reads the whole ADR before the report takes such a finding, and drops the finding when a sentence answers
  the question.
* `check-markdown` keeps the structure, and the judges do not report what it decides.

## Consequences

* On 2026-12-25, a judge read the 24 ADRs of seuhd-infra at 7606387 and reported six findings, which the commits and the
  text confirm. Three ADRs have a date before their last change, two have the status `Accepted` although a later ADR
  replaced the decision or a part of it, and one does not state the reason for a part of its decision.
* A second judge read a copy without commits, with eight planted defects: a title that names only a topic, a title with
  another question, a context without the problem, options without content, a decision without a reason, a decision for
  an option that is not in the list, consequences without content, and people without names. It reported all eight, the
  three dates, and one of the two statuses above, but not the other status and not the missing reason. It rightly
  reported no finding for a ninth change, which removed a reason that the list of the options also gives.
* A judge with the brief of 2026-12_rev7, which has no step for the ADRs, reported 48 passages of history in the same
  ADRs. Two judges with this step, the first judge above and one with an earlier version of the other steps, reported 41
  and 46 of these passages, and each of the two reported 2 others. One run therefore does not find every passage.
* A run costs more tokens for each ADR, because a judge lists the answer to each question.
* No check fails a build on an ADR without a reason.
