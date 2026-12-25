# Which prose does code-slop check?

## Decision Metadata

### Status

Accepted

### Date

2026-12-25

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

Agents write the comments, the messages, the documents, and the commit messages of the repositories that use code-slop.
The plugin ai-slop of ai-slop-skill holds the writing rules for this prose. Its skills review a document, a diff, or a
repository against these rules, write and check the glossary of a repository, and install a check of the commit format
in the Git hook `commit-msg` (ADR 008 of ai-slop-skill). code-slop checks the comments and the Markdown files of a
repository, so a check of code-slop could also decide some writing rules, such as a typed glyph, a sentence above a
word limit, or a deprecated term of a glossary. Two skills of code-slop apply a rule of ai-slop as part of their own
rules.

## Considered Options

* Checks of code-slop with a fixed test for the writing rules that a program decides, such as the deprecated terms of
  a glossary and the format of a commit message.
* A copy of selected rules of ai-slop at a pinned commit, which a Gradle task writes and the build compares with that
  commit, for the skills of code-slop to apply.
* No check of wording and no copy, so that ai-slop reviews the prose, checks the glossary, and checks the commit
  format.

## Decision(s)

The third option. A second implementation of a rule of ai-slop would give a repository that uses both plugins two
findings for one rule. A copy would need a sync and a review of its diff for each update of ai-slop, although the skills
of code-slop apply only two rules of ai-slop.

* code-slop reports no finding on the wording of a text. The one exception is the pattern `TODO:|FIXME:|STOPSHIP:` of
  the detekt rule `ForbiddenComment` in the Kotlin comment profile, which reports markers of unfinished work.
* The checks of Markdown files and comments decide the structure and the length of a text, such as the sections of an
  ADR or the words of a document ([ADR 013](013-word-limits-for-markdown-files.md)), and not the choice of its words.
* A skill of code-slop that applies a rule of ai-slop states the rule in one sentence with its rule ID.
  `review-documents` states `G.be-concrete`, which the rule `timeless-documentation` names, and the briefs of
  `review-diff` state `G.no-figurative-language` for the reviewer of documentation.
* code-slop checks no commit message. A repository runs the commit format check of ai-slop or a tool such as git-sumi.
* The glossary commands and the glossary skills of code-slop moved to ai-slop, which defines the format of a glossary.
* A term that several skill repositories use has one definition, in the section "Shared vocabulary" of `GLOSSARY.md` on
  `main` of ai-slop-skill. The `GLOSSARY.md` of code-slop holds a copy of this section without a change, so that a
  reader and an agent find each term in the repository. A workflow of ai-slop-skill compares the two every week and
  fails when they differ. The other terms of code-slop are in a section of their own.

## Consequences

* A maintainer who wants findings on the wording of a text runs the skills of ai-slop. `review-diff` suggests the skill
  `review-diff` of ai-slop for a change with text that a person reads.
* A rule ID of ai-slop that changes needs an edit of the sentence in the skill of code-slop that states it, and no
  test finds such a sentence.
* The writing rules that this repository follows come from ai-slop through the instructions in `AGENTS.md`. git-sumi
  checks the subject and the line lengths of its commit messages with `config/sumi.toml`, and the copy of the commit
  format check of ai-slop in `.ai-slop/` counts the bullets and their words.
