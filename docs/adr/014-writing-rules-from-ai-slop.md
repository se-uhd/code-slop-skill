# How does code-slop check the prose of a repository without a second copy of the writing rules?

## Decision Metadata

### Status

Accepted

### Date

2026-11-29

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

Agents write the comments, the commit messages, the messages of a program, and the Markdown documents of the
repositories that use code-slop, and their prose carries the tropes that ai-slop-skill describes. ai-slop holds the
writing rules and is their one source, and its author licenses them to code-slop under MIT. The trope catalog of
tropes.fyi is third-party text that ai-slop fetches live and never bundles. A review applies these rules with
judgment, but some of them, such as a typed em dash or a sentence of 50 words, a check decides.

## Considered Options

* Point the skills of code-slop at an installed ai-slop, and check nothing in the build.
* Copy the writing rules of ai-slop by hand into code-slop, with checks of code-slop's own.
* Generate a selection of the rules of ai-slop at a pinned version, check the copy against that version in the build,
  and add code-slop's own deterministic rules for code text, with the catalog of tropes.fyi fetched live.

## Decision(s)

The third option.

* `config/writing-rules.toml` selects the rules of ai-slop by their IDs, with one reason each, in two subsets: one for
  comments, messages, and commit messages with the STE layer, and one for Markdown documents. `gradle syncWritingRules`
  writes `plugins/code-slop/rules/ai-slop/` from the files of the pinned commit, which Gradle downloads from GitHub and
  dependency verification checks. `writingRulesCheck` in `gradle check` fails when the copy no longer matches.
* `plugins/code-slop/rules/writing.toml` holds code-slop's own writing rules for the text of a repository, in its own
  words, each with the kinds of text where it applies, the trope that it follows, and examples per kind. A writing
  detector of a registry finds the cases of each deterministic and heuristic rule.
* The maintainer of a repository opts in per kind of text with `[writing] kinds`. The checks of comments, Markdown
* files, and commit
  messages apply the rules of their kind, and `check-messages` those of the messages of the code. Without the table,
  nothing new fails, which keeps Coffee Kitty as it is (K1).
* The word lists use the avoided words of `check-markdown` and `check-comments`, and the rows of the glossary that
  avoid a word in every sense join them.
* A word of a list that also has a literal or a technical sense gives candidates (`candidate-words`), such as `quietly`
  for the volume of speech. `sentence-case-headings` and `no-stock-phrases` state conventions of ai-slop, so they give
  candidates until `[writing] conventions` of a repository names them.
* `code-slop tropes` fetches the trope catalog with the checks of ai-slop's `fetch_tropes.py`, and the review skills
  stop when it fails, unless `--tropes=<path>` names a local copy. The build never reads the catalog.

## Consequences

* An update of ai-slop is a change of the version and the commit, a run of `syncWritingRules`, and a review of the diff
  of the copy. The build needs the files of the pinned commit once, as it needs the other dependencies.
* A deterministic rule fails only where the measurements of `docs/measurements.md` found no false positive: on the
  five consumers, on the third-party text of Homebrew, oh-my-zsh, and 13 Go modules, and on eight public repositories
  that the tuning never read. A rule or a word that could not get there gives candidates, and the review skills judge
  them. A change of a rule repeats the measurement on all of this text.
* The copy, the tropes, and the rules of code-slop all name their source, so a reader can follow a rule back.
